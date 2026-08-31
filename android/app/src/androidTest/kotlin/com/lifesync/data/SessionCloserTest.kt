package com.lifesync.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The midnight sweep (architecture.md §2.7).
 *
 * The claim under test is that a forgotten session lands on the day it was
 * *started*, whenever the sweep happens to run — the alternative, `Instant.now()`,
 * would file a Tuesday workout under Thursday in `Daily Totals`.
 */
@RunWith(AndroidJUnit4::class)
class SessionCloserTest {
    private lateinit var db: LifeSyncDatabase
    private lateinit var sessions: WorkoutSessionDao

    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")

    /** 2026-08-30 23:10 local, so the naive UTC-date reading would be a day off. */
    private val yesterdayEvening: Instant = Instant.parse("2026-08-30T17:40:00Z")

    /** Local midnight ending 2026-08-30 in Asia/Kolkata. */
    private val yesterdayMidnight: Instant = Instant.parse("2026-08-30T18:30:00Z")

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            LifeSyncDatabase::class.java,
        ).build()
        sessions = db.workoutSessionDao()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun aSessionLeftOpenClosesAtTheMidnightEndingItsOwnDay() = runBlocking {
        val sessionId = session(startedAt = yesterdayEvening, routineName = "Push Day")
        db.setEntryDao().insert(
            SetEntry(
                sessionExerciseId = db.sessionExerciseDao().forSession(sessionId).single().id,
                setNumber = 1,
                weightKg = 60.0,
                reps = 10,
                completedAt = yesterdayEvening,
            ),
        )

        // Three days later — the answer must not move with the sweep's clock.
        val closed = SessionCloser.closeStale(db, zone, Instant.parse("2026-09-02T09:00:00Z"))

        assertEquals(1, closed)
        assertEquals(yesterdayMidnight, sessions.byId(sessionId)!!.endedAt)
        assertEquals(
            "Push Day — 1 exercise, 1 set",
            db.rawEntryDao().getAll().single { it.entryType == EntryType.WORKOUT }.rawText,
        )
    }

    /** Sets logged before the sweep are kept, not discarded with the session. */
    @Test
    fun sweptSessionsKeepWhateverWasLogged() = runBlocking {
        val sessionId = session(startedAt = yesterdayEvening, routineName = null)
        val sessionExerciseId = db.sessionExerciseDao().forSession(sessionId).single().id
        repeat(3) { i ->
            db.setEntryDao().insert(
                SetEntry(
                    sessionExerciseId = sessionExerciseId,
                    setNumber = i + 1,
                    weightKg = null,
                    reps = 8,
                    completedAt = yesterdayEvening,
                ),
            )
        }

        SessionCloser.closeStale(db, zone, Instant.parse("2026-08-31T09:00:00Z"))

        assertEquals(3, db.setEntryDao().countForSession(sessionId))
        assertEquals(
            "Workout — 1 exercise, 3 sets",
            db.rawEntryDao().getAll().single { it.entryType == EntryType.WORKOUT }.rawText,
        )
    }

    @Test
    fun todaysSessionIsLeftRunning() = runBlocking {
        // 2026-08-31 08:00 local — same local day as the sweep, despite the
        // UTC instant falling on the 30th.
        val sessionId = session(startedAt = Instant.parse("2026-08-31T02:30:00Z"), routineName = null)

        val closed = SessionCloser.closeStale(db, zone, Instant.parse("2026-08-31T09:00:00Z"))

        assertEquals(0, closed)
        assertNull(sessions.byId(sessionId)!!.endedAt)
    }

    /** The pass runs on every worker tick, so a second run must change nothing. */
    @Test
    fun sweepingTwiceIsANoOp() = runBlocking {
        val sessionId = session(startedAt = yesterdayEvening, routineName = "Push Day")
        val now = Instant.parse("2026-08-31T09:00:00Z")

        assertEquals(1, SessionCloser.closeStale(db, zone, now))
        val afterFirst = sessions.byId(sessionId)!!
        val textAfterFirst = db.rawEntryDao().getAll().single { it.entryType == EntryType.WORKOUT }.rawText

        assertEquals(0, SessionCloser.closeStale(db, zone, now))
        assertEquals(afterFirst.endedAt, sessions.byId(sessionId)!!.endedAt)
        assertEquals(
            textAfterFirst,
            db.rawEntryDao().getAll().single { it.entryType == EntryType.WORKOUT }.rawText,
        )
    }

    /** Closing is what releases the raw row to the exporter. */
    @Test
    fun sweepingReleasesTheRawRowToTheExporter() = runBlocking {
        session(startedAt = yesterdayEvening, routineName = "Push Day")

        assertEquals(0, db.rawEntryDao().getUnexportedRaw().size)

        SessionCloser.closeStale(db, zone, Instant.parse("2026-08-31T09:00:00Z"))

        val exportable = db.rawEntryDao().getUnexportedRaw().single()
        assertNotNull(exportable.rawText)
        assertEquals("Push Day — 1 exercise, 0 sets", exportable.rawText)
    }

    /** @return the new session's id; it always carries exactly one exercise. */
    private suspend fun session(startedAt: Instant, routineName: String?): Long {
        val routineId = routineName?.let {
            db.routineDao().insert(Routine(name = it, sortOrder = 0, createdAt = startedAt))
        }
        val rawEntryId = db.rawEntryDao().insert(
            RawEntry(
                idempotencyKey = UUID.randomUUID().toString(),
                entryType = EntryType.WORKOUT,
                rawText = "${routineName ?: "Workout"} (in progress)",
                loggedAt = startedAt,
                parseStatus = ParseStatus.PARSED,
            ),
        )
        val sessionId = sessions.insert(
            WorkoutSession(routineId = routineId, rawEntryId = rawEntryId, startedAt = startedAt),
        )
        val exerciseId = db.exerciseDao().insert(
            Exercise(name = "Bench Press ${UUID.randomUUID()}", muscleGroup = MuscleGroup.CHEST),
        )
        db.sessionExerciseDao().insert(
            SessionExercise(sessionId = sessionId, exerciseId = exerciseId, orderInSession = 0, targetSets = 3),
        )
        return sessionId
    }
}
