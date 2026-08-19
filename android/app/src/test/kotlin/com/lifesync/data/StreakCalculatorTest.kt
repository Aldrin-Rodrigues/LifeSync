package com.lifesync.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

/** Mirrors tests/test_streaks.py's scenarios against the ported logic. */
class StreakCalculatorTest {

    private val zone = ZoneOffset.UTC

    private fun entry(type: EntryType, day: String, text: String? = "x") = RawEntry(
        idempotencyKey = "$type-$day",
        entryType = type,
        rawText = text,
        loggedAt = Instant.parse("${day}T08:00:00Z"),
    )

    @Test
    fun `food streak increments on consecutive days and breaks on a gap`() {
        val entries = mutableListOf<RawEntry>()

        entries += entry(EntryType.FOOD, "2026-01-01")
        assertEquals(StreakCalculator.StreakState(1, 1, LocalDate.of(2026, 1, 1)), StreakCalculator.foodStreak(entries, zone))

        entries += entry(EntryType.FOOD, "2026-01-02")
        assertEquals(StreakCalculator.StreakState(2, 2, LocalDate.of(2026, 1, 2)), StreakCalculator.foodStreak(entries, zone))

        // Gap of a day (no food logged on 2026-01-03) breaks the food streak.
        entries += entry(EntryType.FOOD, "2026-01-04")
        assertEquals(StreakCalculator.StreakState(1, 2, LocalDate.of(2026, 1, 4)), StreakCalculator.foodStreak(entries, zone))
    }

    @Test
    fun `workout streak holds through grace period and breaks on third gap day`() {
        val entries = mutableListOf<RawEntry>()

        entries += entry(EntryType.WORKOUT, "2026-01-01")
        assertEquals(StreakCalculator.StreakState(1, 1, LocalDate.of(2026, 1, 1)), StreakCalculator.workoutStreak(entries, zone))

        // Explicit rest-day log the next day: keeps the streak alive, does not increment it.
        entries += entry(EntryType.REST, "2026-01-02", text = null)
        assertEquals(StreakCalculator.StreakState(1, 1, LocalDate.of(2026, 1, 2)), StreakCalculator.workoutStreak(entries, zone))

        // One gap day (2026-01-03 has neither) is within the 2-day grace period.
        entries += entry(EntryType.WORKOUT, "2026-01-04")
        assertEquals(StreakCalculator.StreakState(2, 2, LocalDate.of(2026, 1, 4)), StreakCalculator.workoutStreak(entries, zone))

        // Two gap days (01-05, 01-06) still tolerated.
        entries += entry(EntryType.WORKOUT, "2026-01-07")
        assertEquals(StreakCalculator.StreakState(3, 3, LocalDate.of(2026, 1, 7)), StreakCalculator.workoutStreak(entries, zone))

        // Three consecutive gap days (01-08, 01-09, 01-10) breaks the streak.
        entries += entry(EntryType.WORKOUT, "2026-01-11")
        assertEquals(StreakCalculator.StreakState(1, 3, LocalDate.of(2026, 1, 11)), StreakCalculator.workoutStreak(entries, zone))
    }

    @Test
    fun `workout grace used counts consecutive gap days since the last log`() {
        val entries = mutableListOf(entry(EntryType.WORKOUT, "2026-01-01"))

        assertEquals(0, StreakCalculator.workoutGraceUsed(entries, LocalDate.of(2026, 1, 1)))
        assertEquals(0, StreakCalculator.workoutGraceUsed(entries, LocalDate.of(2026, 1, 2)))
        assertEquals(1, StreakCalculator.workoutGraceUsed(entries, LocalDate.of(2026, 1, 3)))
        assertEquals(2, StreakCalculator.workoutGraceUsed(entries, LocalDate.of(2026, 1, 4)))
        // Grace is capped at the 2-day allowance even once it's actually broken.
        assertEquals(2, StreakCalculator.workoutGraceUsed(entries, LocalDate.of(2026, 1, 5)))
    }
}
