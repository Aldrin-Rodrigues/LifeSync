package com.lifesync.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What the active-session screen relies on the data layer to guarantee.
 *
 * The screen holds no state of its own beyond un-checked text, so these are the
 * behaviours that make it survive process death, and the export gate that keeps
 * a running session's placeholder out of the backup.
 */
@RunWith(AndroidJUnit4::class)
class ActiveSessionTest {
    private lateinit var db: LifeSyncDatabase
    private lateinit var entries: RawEntryDao
    private lateinit var exercises: ExerciseDao
    private lateinit var sessions: WorkoutSessionDao
    private lateinit var sessionExercises: SessionExerciseDao
    private lateinit var sets: SetEntryDao

    private val startedAt: Instant = Instant.parse("2026-08-31T18:00:00Z")

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            LifeSyncDatabase::class.java,
        ).build()
        entries = db.rawEntryDao()
        exercises = db.exerciseDao()
        sessions = db.workoutSessionDao()
        sessionExercises = db.sessionExerciseDao()
        sets = db.setEntryDao()
    }

    @After
    fun tearDown() = db.close()

    /**
     * The core durability claim: completed sets are in Room the moment they are
     * checked, so rebuilding the screen from scratch reproduces it exactly.
     */
    @Test
    fun completedSetsRebuildTheScreenAfterProcessDeath() = runBlocking {
        val (_, sessionExerciseId) = session()
        sets.insert(SetEntry(sessionExerciseId = sessionExerciseId, setNumber = 1, weightKg = 60.0, reps = 10, completedAt = startedAt))
        sets.insert(SetEntry(sessionExerciseId = sessionExerciseId, setNumber = 2, weightKg = 60.0, reps = 10, completedAt = startedAt))
        sets.insert(SetEntry(sessionExerciseId = sessionExerciseId, setNumber = 3, weightKg = null, reps = 8, completedAt = startedAt))

        // Reopening the DAO is the closest in-process stand-in for a relaunch:
        // nothing is cached in the UI, every value comes back from SQLite.
        val rebuilt = db.setEntryDao().forSession(sessions.getActive().single().id)

        assertEquals(3, rebuilt.size)
        assertEquals(listOf(1, 2, 3), rebuilt.map { it.setNumber })
        assertEquals(60.0, rebuilt[0].weightKg!!, 0.001)
        assertNull("bodyweight must survive as NULL, not 0.0", rebuilt[2].weightKg)
        assertEquals(8, rebuilt[2].reps)
    }

    @Test
    fun uncheckingASetDeletesItsRow() = runBlocking {
        val (sessionId, sessionExerciseId) = session()
        sets.insert(SetEntry(sessionExerciseId = sessionExerciseId, setNumber = 1, weightKg = 60.0, reps = 10, completedAt = startedAt))
        sets.insert(SetEntry(sessionExerciseId = sessionExerciseId, setNumber = 2, weightKg = 60.0, reps = 10, completedAt = startedAt))

        sets.delete(sessionExerciseId, 2)

        assertEquals(1, sets.countForSession(sessionId))
        // The freed set number must be reusable, or re-checking would hit the
        // unique index and throw.
        sets.insert(SetEntry(sessionExerciseId = sessionExerciseId, setNumber = 2, weightKg = 65.0, reps = 8, completedAt = startedAt))
        assertEquals(2, sets.countForSession(sessionId))
    }

    /** Discard must leave nothing behind in any of the four tables. */
    @Test
    fun discardingLeavesNoOrphans() = runBlocking {
        val (sessionId, sessionExerciseId) = session()
        sets.insert(SetEntry(sessionExerciseId = sessionExerciseId, setNumber = 1, weightKg = 60.0, reps = 10, completedAt = startedAt))
        val rawEntryId = sessions.byId(sessionId)!!.rawEntryId

        sessions.discardActive(sessionId)
        entries.deleteById(rawEntryId)

        assertNull(sessions.byId(sessionId))
        assertTrue(sessionExercises.forSession(sessionId).isEmpty())
        assertEquals(0, sets.countForSession(sessionId))
        assertTrue("the streak-carrying row must go too", entries.getAll().none { it.id == rawEntryId })
    }

    /**
     * The gate that keeps a placeholder out of the backup. `Raw Entries` is
     * append-only, so a row exported while its session is still running would
     * pin "(in progress)" there permanently.
     */
    @Test
    fun openSessionsRawEntryIsNotExportable() = runBlocking {
        val (sessionId, _) = session()

        assertTrue(
            "an open session's row must not be offered to the exporter",
            entries.getUnexportedRaw().none { it.rawText?.contains("in progress") == true },
        )

        sessions.close(sessionId, startedAt.plusSeconds(3600))
        entries.updateRawText(sessions.byId(sessionId)!!.rawEntryId, "Push Day — 1 exercise, 3 sets")

        val exportable = entries.getUnexportedRaw()
        assertEquals(1, exportable.size)
        assertEquals("Push Day — 1 exercise, 3 sets", exportable.single().rawText)
    }

    /** A food entry must never be caught by the session gate. */
    @Test
    fun foodEntriesAreUnaffectedByTheSessionGate() = runBlocking {
        session()
        val foodId = entries.insert(
            RawEntry(
                idempotencyKey = UUID.randomUUID().toString(),
                entryType = EntryType.FOOD,
                rawText = "2 eggs and toast",
                loggedAt = startedAt,
            ),
        )

        assertTrue(entries.getUnexportedRaw().any { it.id == foodId })
    }

    /** @return sessionId to sessionExerciseId. */
    private suspend fun session(): Pair<Long, Long> {
        val rawEntryId = entries.insert(
            RawEntry(
                idempotencyKey = UUID.randomUUID().toString(),
                entryType = EntryType.WORKOUT,
                rawText = "Push Day (in progress)",
                loggedAt = startedAt,
                parseStatus = ParseStatus.PARSED,
            ),
        )
        val sessionId = sessions.insert(
            WorkoutSession(routineId = null, rawEntryId = rawEntryId, startedAt = startedAt),
        )
        val exerciseId = exercises.insert(
            Exercise(name = "Bench Press ${UUID.randomUUID()}", muscleGroup = MuscleGroup.CHEST),
        )
        val sessionExerciseId = sessionExercises.insert(
            SessionExercise(sessionId = sessionId, exerciseId = exerciseId, orderInSession = 0, targetSets = 3),
        )
        return sessionId to sessionExerciseId
    }
}
