package com.lifesync.data

import androidx.room.withTransaction
import java.time.Instant
import java.time.ZoneId

/**
 * The one place a workout session is closed (architecture.md §2.7).
 *
 * Closing is two writes that must never happen apart: stamping `endedAt`, and
 * replacing the placeholder rawText with a real summary. A session closed
 * without its summary would export "(in progress)" into the append-only
 * `Raw Entries` tab, where it could never be corrected — so both happen in one
 * transaction, and both the Finish button and the stale sweep come through
 * here rather than each writing their own half.
 */
internal object SessionCloser {

    /** Title for a session with no routine behind it. */
    const val DEFAULT_TITLE = "Workout"

    /**
     * Local midnight *ending* the day [startedAt] falls on.
     *
     * Derived from `startedAt`, never from the current time: a session left
     * open for three days must still land on its own day in `Daily Totals`,
     * and `Instant.now()` would file it under whenever the sweep happened to
     * run.
     */
    fun endOfDay(startedAt: Instant, zone: ZoneId): Instant =
        startedAt.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()

    /** No-op if the session is gone or already closed, so retries are safe. */
    suspend fun close(db: LifeSyncDatabase, sessionId: Long, endedAt: Instant) {
        db.withTransaction {
            val session = db.workoutSessionDao().byId(sessionId) ?: return@withTransaction
            if (session.endedAt != null) return@withTransaction

            val title = session.routineId
                ?.let { db.routineDao().byId(it)?.name }
                ?: DEFAULT_TITLE
            val exercises = db.sessionExerciseDao().forSession(sessionId).size
            val sets = db.setEntryDao().countForSession(sessionId)

            db.workoutSessionDao().close(sessionId, endedAt)
            db.rawEntryDao().updateRawText(session.rawEntryId, summaryText(title, exercises, sets))
        }
    }

    /**
     * Closes every session still open from an earlier day, each at its own
     * midnight, keeping whatever sets were logged.
     *
     * A forgotten session is otherwise invisible forever: its raw row is held
     * back by the export gate, so the workout never reaches Sheets at all.
     * Runs from both `ReconcileWorker` and app open — an idle phone still
     * sweeps, and an opened one doesn't wait for the next worker window.
     *
     * @return how many sessions this call closed; zero on a second run.
     */
    suspend fun closeStale(db: LifeSyncDatabase, zone: ZoneId, now: Instant): Int {
        val today = now.atZone(zone).toLocalDate()
        var closed = 0
        for (session in db.workoutSessionDao().getActive()) {
            if (!session.startedAt.atZone(zone).toLocalDate().isBefore(today)) continue
            close(db, session.id, endOfDay(session.startedAt, zone))
            closed++
        }
        return closed
    }

    /** "Push Day — 5 exercises, 18 sets". Singulars matter; this is read in a spreadsheet. */
    fun summaryText(title: String, exercises: Int, sets: Int): String {
        val exercisePart = "$exercises ${if (exercises == 1) "exercise" else "exercises"}"
        val setPart = "$sets ${if (sets == 1) "set" else "sets"}"
        return "$title — $exercisePart, $setPart"
    }
}
