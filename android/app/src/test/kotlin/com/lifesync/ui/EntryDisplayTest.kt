package com.lifesync.ui

import com.lifesync.data.EntryType
import com.lifesync.data.Meal
import com.lifesync.data.ParseStatus
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EntryDisplayTest {

    private val loggedAt: Instant = Instant.parse("2026-08-27T08:00:00Z")

    @Test
    fun pendingFoodShowsParsingState() {
        val status = EntryDisplay.status(EntryType.FOOD, ParseStatus.PENDING, null)
        assertEquals(EntryDisplay.Status.Pending, status)
    }

    @Test
    fun failedFoodShowsFailedState() {
        val status = EntryDisplay.status(EntryType.FOOD, ParseStatus.FAILED, null)
        assertEquals(EntryDisplay.Status.Failed, status)
    }

    @Test
    fun parsedFoodShowsMacros() {
        val status = EntryDisplay.status(EntryType.FOOD, ParseStatus.PARSED, meal(320, 18.5))
        assertEquals(EntryDisplay.Status.Macros("320 kcal · 18.5g protein"), status)
    }

    /** A rest day has nothing to extract, so it must not advertise a parse state. */
    @Test
    fun restDayShowsNothing() {
        assertNull(EntryDisplay.status(EntryType.REST, ParseStatus.PENDING, null))
        assertNull(EntryDisplay.status(EntryType.REST, ParseStatus.PARSED, null))
    }

    /**
     * Workouts left the extraction path (architecture.md §2.7) and carry their
     * own summary as rawText, so they have no parse state to show. The FAILED
     * case matters most: migration 3->4 swept pre-refactor workout rows to
     * FAILED, and those must not offer a retry that can never succeed.
     */
    @Test
    fun workoutShowsNothingWhateverItsParseState() {
        assertNull(EntryDisplay.status(EntryType.WORKOUT, ParseStatus.PARSED, null))
        assertNull(EntryDisplay.status(EntryType.WORKOUT, ParseStatus.PENDING, null))
        assertNull(EntryDisplay.status(EntryType.WORKOUT, ParseStatus.FAILED, null))
    }

    /** Reachable only for an entry with no text; there is nothing useful to show. */
    @Test
    fun parsedWithNoExtractedRowShowsNothing() {
        assertNull(EntryDisplay.status(EntryType.FOOD, ParseStatus.PARSED, null))
    }

    @Test
    fun trimsTrailingZeroOnWholeNumbers() {
        val status = EntryDisplay.status(EntryType.FOOD, ParseStatus.PARSED, meal(320, 18.0))
        assertEquals(EntryDisplay.Status.Macros("320 kcal · 18g protein"), status)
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
}
