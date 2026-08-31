package com.lifesync.data

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The workout tracker's schema constraints, which the UI relies on rather than
 * re-checking: the unique set index, the cascades that make a discard clean,
 * and the RESTRICT that stops an exercise being deleted out from under history.
 */
@RunWith(AndroidJUnit4::class)
class WorkoutTrackerDaoTest {
    private lateinit var db: LifeSyncDatabase
    private lateinit var entries: RawEntryDao
    private lateinit var exercises: ExerciseDao
    private lateinit var routines: RoutineDao
    private lateinit var routineExercises: RoutineExerciseDao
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
        routines = db.routineDao()
        routineExercises = db.routineExerciseDao()
        sessions = db.workoutSessionDao()
        sessionExercises = db.sessionExerciseDao()
        sets = db.setEntryDao()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun bodyweightSetStoresNullWeightNotZero() = runBlocking {
        val sx = sessionExercise()
        sets.insert(SetEntry(sessionExerciseId = sx, setNumber = 1, weightKg = null, reps = 12, completedAt = startedAt))

        val stored = sets.forSession(sessionIdOf(sx)).single()
        assertNull("bodyweight must stay distinct from 0.0", stored.weightKg)
        assertEquals(12, stored.reps)
    }

    /** A double-tap must not be able to create a phantom set. */
    @Test(expected = SQLiteConstraintException::class)
    fun duplicateSetNumberIsRejected() = runBlocking {
        val sx = sessionExercise()
        sets.insert(SetEntry(sessionExerciseId = sx, setNumber = 1, weightKg = 60.0, reps = 8, completedAt = startedAt))
        sets.insert(SetEntry(sessionExerciseId = sx, setNumber = 1, weightKg = 60.0, reps = 8, completedAt = startedAt))
        Unit
    }

    /** The same exercise twice in one session is two rows, not one collapsed set list. */
    @Test
    fun sameExerciseTwiceInASessionKeepsSeparateSets() = runBlocking {
        val sessionId = session()
        val exerciseId = exercises.insert(Exercise(name = "Bench Press", muscleGroup = MuscleGroup.CHEST))
        val first = sessionExercises.insert(SessionExercise(sessionId = sessionId, exerciseId = exerciseId, orderInSession = 0, targetSets = 3, restSeconds = 90))
        val second = sessionExercises.insert(SessionExercise(sessionId = sessionId, exerciseId = exerciseId, orderInSession = 1, targetSets = 2, restSeconds = 90))

        sets.insert(SetEntry(sessionExerciseId = first, setNumber = 1, weightKg = 80.0, reps = 5, completedAt = startedAt))
        sets.insert(SetEntry(sessionExerciseId = second, setNumber = 1, weightKg = 60.0, reps = 10, completedAt = startedAt))

        assertEquals(2, sets.countForSession(sessionId))
    }

    @Test
    fun uncheckDeletesTheRow() = runBlocking {
        val sx = sessionExercise()
        sets.insert(SetEntry(sessionExerciseId = sx, setNumber = 1, weightKg = 80.0, reps = 5, completedAt = startedAt))

        sets.delete(sx, 1)

        assertEquals(0, sets.countForSession(sessionIdOf(sx)))
    }

    /** Discard while active must leave nothing behind in any table. */
    @Test
    fun discardingAnActiveSessionCascades() = runBlocking {
        val sx = sessionExercise()
        val sessionId = sessionIdOf(sx)
        sets.insert(SetEntry(sessionExerciseId = sx, setNumber = 1, weightKg = 80.0, reps = 5, completedAt = startedAt))

        assertEquals(1, sessions.discardActive(sessionId))

        assertTrue(sessionExercises.forSession(sessionId).isEmpty())
        assertEquals(0, sets.countForSession(sessionId))
    }

    /** Once closed, discard is no longer available — it may already be exported. */
    @Test
    fun discardDoesNothingToAClosedSession() = runBlocking {
        val sessionId = session()
        sessions.close(sessionId, startedAt.plusSeconds(3600))

        assertEquals(0, sessions.discardActive(sessionId))
        assertNotNull(sessions.byId(sessionId))
    }

    @Test
    fun closeIsIdempotent() = runBlocking {
        val sessionId = session()
        val endedAt = startedAt.plusSeconds(3600)

        assertEquals(1, sessions.close(sessionId, endedAt))
        assertEquals("a second close must not move endedAt", 0, sessions.close(sessionId, endedAt.plusSeconds(7200)))
        assertEquals(endedAt, sessions.byId(sessionId)?.endedAt)
    }

    /** Only closed sessions are exportable, and only completed ones count toward totals. */
    @Test
    fun openSessionsAreNeitherExportableNorCounted() = runBlocking {
        val open = session()
        val closed = session()
        sessions.close(closed, startedAt.plusSeconds(3600))

        assertEquals(listOf(closed), sessions.getUnexported().map { it.id })
        assertEquals(listOf(closed), sessions.getCompleted().map { it.id })
        assertNotNull(sessions.byId(open))
    }

    /** Deleting a routine must not take its history with it. */
    @Test
    fun deletingARoutineLeavesItsSessionsIntact() = runBlocking {
        val routine = Routine(name = "Push Day", sortOrder = 0, createdAt = startedAt)
        val routineId = routines.insert(routine)
        val sessionId = sessions.insert(
            WorkoutSession(routineId = routineId, rawEntryId = rawEntry(), startedAt = startedAt),
        )

        routines.delete(routine.copy(id = routineId))

        assertNull("routineId should go NULL, not cascade", sessions.byId(sessionId)?.routineId)
    }

    /** An exercise a session has performed can't be deleted out from under it. */
    @Test(expected = SQLiteConstraintException::class)
    fun deletingAnExerciseInUseIsRejected() = runBlocking {
        val sx = sessionExercise()
        val exerciseId = sessionExercises.forSession(sessionIdOf(sx)).single().exerciseId

        db.compileStatement("DELETE FROM exercises WHERE id = $exerciseId").executeUpdateDelete()
        Unit
    }

    /** Seeded rows survive a delete attempt; the DAO refuses rather than the UI remembering to. */
    @Test
    fun seededExercisesAreNotDeletable() = runBlocking {
        val seeded = exercises.insert(Exercise(name = "Back Squat", muscleGroup = MuscleGroup.LEGS, isSeeded = true))
        val userAdded = exercises.insert(Exercise(name = "Zercher Squat", muscleGroup = MuscleGroup.LEGS))

        assertEquals(0, exercises.deleteUserExercise(seeded))
        assertEquals(1, exercises.deleteUserExercise(userAdded))
        assertNotNull(exercises.byId(seeded))
    }

    // ── fixtures ────────────────────────────────────────────────────────────

    private suspend fun rawEntry(): Long = entries.insert(
        RawEntry(
            idempotencyKey = UUID.randomUUID().toString(),
            entryType = EntryType.WORKOUT,
            rawText = "Push Day",
            loggedAt = startedAt,
            parseStatus = ParseStatus.PARSED,
        ),
    )

    private suspend fun session(): Long =
        sessions.insert(WorkoutSession(routineId = null, rawEntryId = rawEntry(), startedAt = startedAt))

    /** A session with one exercise in it. Returns the SessionExercise id. */
    private suspend fun sessionExercise(): Long {
        val sessionId = session()
        val exerciseId = exercises.insert(Exercise(name = "Back Squat ${UUID.randomUUID()}", muscleGroup = MuscleGroup.LEGS))
        return sessionExercises.insert(
            SessionExercise(sessionId = sessionId, exerciseId = exerciseId, orderInSession = 0, targetSets = 3, restSeconds = 120),
        )
    }

    private suspend fun sessionIdOf(sessionExerciseId: Long): Long =
        sessions.getActive().first { session ->
            sessionExercises.forSession(session.id).any { it.id == sessionExerciseId }
        }.id
}
