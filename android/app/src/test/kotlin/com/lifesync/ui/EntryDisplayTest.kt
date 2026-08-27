package com.lifesync.ui

import com.lifesync.data.EntryType
import com.lifesync.data.Meal
import com.lifesync.data.ParseStatus
import com.lifesync.data.Workout
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EntryDisplayTest {

    private val loggedAt: Instant = Instant.parse("2026-08-27T08:00:00Z")

    @Test
    fun pendingFoodShowsParsingState() {
        val status = EntryDisplay.status(EntryType.FOOD, ParseStatus.PENDING, null, null)
        assertEquals(EntryDisplay.Status.Pending, status)
    }

    @Test
    fun failedFoodShowsFailedState() {
        val status = EntryDisplay.status(EntryType.FOOD, ParseStatus.FAILED, null, null)
        assertEquals(EntryDisplay.Status.Failed, status)
    }

    @Test
    fun parsedFoodShowsMacros() {
        val status = EntryDisplay.status(EntryType.FOOD, ParseStatus.PARSED, meal(320, 18.5), null)
        assertEquals(EntryDisplay.Status.Macros("320 kcal · 18.5g protein"), status)
    }

    /** A rest day has nothing to extract, so it must not advertise a parse state. */
    @Test
    fun restDayShowsNothing() {
        assertNull(EntryDisplay.status(EntryType.REST, ParseStatus.PENDING, null, null))
        assertNull(EntryDisplay.status(EntryType.REST, ParseStatus.PARSED, null, null))
    }

    /** Reachable only for an entry with no text; there is nothing useful to show. */
    @Test
    fun parsedWithNoExtractedRowShowsNothing() {
        assertNull(EntryDisplay.status(EntryType.FOOD, ParseStatus.PARSED, null, null))
    }

    @Test
    fun trimsTrailingZeroOnWholeNumbers() {
        val status = EntryDisplay.status(EntryType.FOOD, ParseStatus.PARSED, meal(320, 18.0), null)
        assertEquals(EntryDisplay.Status.Macros("320 kcal · 18g protein"), status)
    }

    @Test
    fun strengthWorkoutShowsSetsRepsAndWeight() {
        assertEquals("3×8 @ 80kg", EntryDisplay.workoutLine(workout(sets = 3, reps = 8, weight = 80.0, minutes = 0.0)))
    }

    /**
     * Cardio comes back with sets/reps of 0 or 1 and a duration — the live
     * Gemini run produced both "1x1" for running and "1x0" for cycling. The
     * row must not read "1×1 @ 0kg".
     */
    @Test
    fun cardioShowsDurationOnly() {
        assertEquals("28 min", EntryDisplay.workoutLine(workout(sets = 1, reps = 1, weight = 0.0, minutes = 28.0)))
        assertEquals("45 min", EntryDisplay.workoutLine(workout(sets = 1, reps = 0, weight = 0.0, minutes = 45.0)))
    }

    @Test
    fun bodyweightStrengthOmitsWeight() {
        assertEquals("4×12", EntryDisplay.workoutLine(workout(sets = 4, reps = 12, weight = 0.0, minutes = 0.0)))
    }

    @Test
    fun timedStrengthShowsBoth() {
        assertEquals("3×8 @ 60kg 20 min", EntryDisplay.workoutLine(workout(3, 8, 60.0, 20.0)))
    }

    /** Nothing populated at all still names the movement rather than showing blank. */
    @Test
    fun emptyWorkoutFallsBackToExerciseName() {
        assertEquals("squat", EntryDisplay.workoutLine(workout(0, 0, 0.0, 0.0)))
    }

    private fun meal(calories: Int, protein: Double) = Meal(
        rawEntryId = 1,
        description = "meal",
        calories = calories,
        proteinG = protein,
        carbsG = 0.0,
        fatG = 0.0,
        loggedAt = loggedAt,
    )

    private fun workout(sets: Int, reps: Int, weight: Double, minutes: Double) = Workout(
        rawEntryId = 1,
        exercise = "squat",
        sets = sets,
        reps = reps,
        weightKg = weight,
        durationMin = minutes,
        loggedAt = loggedAt,
    )
}
