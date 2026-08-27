package com.lifesync.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MealWorkoutDaoTest {
    private lateinit var db: LifeSyncDatabase
    private lateinit var entries: RawEntryDao
    private lateinit var meals: MealDao
    private lateinit var workouts: WorkoutDao

    private val loggedAt: Instant = Instant.parse("2026-08-27T08:00:00Z")

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            LifeSyncDatabase::class.java,
        ).build()
        entries = db.rawEntryDao()
        meals = db.mealDao()
        workouts = db.workoutDao()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun roundTripsAMeal() = runBlocking {
        val entryId = insertEntry(EntryType.FOOD, "2 eggs and toast")
        meals.insert(meal(entryId))

        val stored = meals.forEntry(entryId).single()
        assertEquals("2 eggs and toast", stored.description)
        assertEquals(320, stored.calories)
        assertEquals(18.5, stored.proteinG, 0.001)
        assertNull("a new row is unexported", stored.exportedAt)
    }

    @Test
    fun roundTripsAWorkout() = runBlocking {
        val entryId = insertEntry(EntryType.WORKOUT, "3x8 squats at 80kg")
        workouts.insert(workout(entryId))

        val stored = workouts.forEntry(entryId).single()
        assertEquals("squat", stored.exercise)
        assertEquals(3, stored.sets)
        assertEquals(80.0, stored.weightKg, 0.001)
    }

    /** Reconcile pass 3 selects on this, so the watermark has to actually filter. */
    @Test
    fun unexportedExcludesExportedRows() = runBlocking {
        val first = insertEntry(EntryType.FOOD, "eggs")
        val second = insertEntry(EntryType.FOOD, "toast")
        val exportedId = meals.insert(meal(first))
        meals.insert(meal(second))

        assertEquals(2, meals.getUnexported().size)

        meals.markExported(exportedId, Instant.parse("2026-08-27T09:00:00Z"))

        val remaining = meals.getUnexported()
        assertEquals(1, remaining.size)
        assertEquals(second, remaining.single().rawEntryId)
    }

    /**
     * Deleting an entry must not orphan its macros — derived state is what
     * makes the edit/delete path cheap (architecture.md §2.5).
     */
    @Test
    fun deletingAnEntryCascadesToItsMeal() = runBlocking {
        val entryId = insertEntry(EntryType.FOOD, "eggs")
        meals.insert(meal(entryId))
        assertEquals(1, meals.getAll().size)

        entries.deleteById(entryId)

        assertTrue("meal outlived its raw entry", meals.getAll().isEmpty())
    }

    @Test
    fun deletingAnEntryCascadesToItsWorkout() = runBlocking {
        val entryId = insertEntry(EntryType.WORKOUT, "squats")
        workouts.insert(workout(entryId))

        entries.deleteById(entryId)

        assertTrue("workout outlived its raw entry", workouts.getAll().isEmpty())
    }

    @Test
    fun newEntryStartsPendingWithNoError() = runBlocking {
        val entryId = insertEntry(EntryType.FOOD, "eggs")

        val stored = entries.getAll().single { it.id == entryId }
        assertEquals(ParseStatus.PENDING, stored.parseStatus)
        assertNull(stored.parseError)
        assertNull(stored.rawExportedAt)
        assertNull(stored.photoUri)
    }

    private suspend fun insertEntry(type: EntryType, text: String): Long =
        entries.insert(
            RawEntry(
                idempotencyKey = java.util.UUID.randomUUID().toString(),
                entryType = type,
                rawText = text,
                loggedAt = loggedAt,
            ),
        )

    private fun meal(rawEntryId: Long) = Meal(
        rawEntryId = rawEntryId,
        description = "2 eggs and toast",
        calories = 320,
        proteinG = 18.5,
        carbsG = 26.0,
        fatG = 14.2,
        loggedAt = loggedAt,
    )

    private fun workout(rawEntryId: Long) = Workout(
        rawEntryId = rawEntryId,
        exercise = "squat",
        sets = 3,
        reps = 8,
        weightKg = 80.0,
        durationMin = 0.0,
        loggedAt = loggedAt,
    )
}
