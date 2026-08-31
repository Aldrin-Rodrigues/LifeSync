package com.lifesync.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mirrors the semantics of server/summary.py's RECOMPUTE query. */
class DailySummaryCalculatorTest {

    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    private val day: LocalDate = LocalDate.of(2026, 8, 27)

    @Test
    fun sumsCaloriesAndProteinForTheDay() {
        val entries = listOf(entry(EntryType.FOOD, at(9)), entry(EntryType.FOOD, at(14)))
        val meals = listOf(meal(at(9), calories = 320, protein = 18.5), meal(at(14), calories = 610, protein = 31.5))

        val summary = DailySummaryCalculator.forDate(day, entries, meals, emptyList(), zone)

        assertEquals(930, summary.totalCalories)
        assertEquals(50.0, summary.totalProteinG, 0.001)
    }

    @Test
    fun countsWorkouts() {
        val entries = listOf(entry(EntryType.WORKOUT, at(7)), entry(EntryType.WORKOUT, at(18)))
        val sessions = listOf(session(at(7)), session(at(18)))

        val summary = DailySummaryCalculator.forDate(day, entries, emptyList(), sessions, zone)

        assertEquals(2, summary.workoutCount)
    }

    /**
     * The load-bearing rule: streak days reflect an entry being *logged*, not
     * parsed. A day whose extraction failed still counts.
     */
    @Test
    fun failedParseStillCountsAsAStreakDay() {
        val entries = listOf(entry(EntryType.FOOD, at(9), ParseStatus.FAILED))

        val summary = DailySummaryCalculator.forDate(day, entries, emptyList(), emptyList(), zone)

        assertTrue(summary.foodStreakDay)
        assertEquals("no meal row exists for a failed parse", 0, summary.totalCalories)
    }

    @Test
    fun restDayCountsTowardTheWorkoutStreakButNotFood() {
        val entries = listOf(entry(EntryType.REST, at(21)))

        val summary = DailySummaryCalculator.forDate(day, entries, emptyList(), emptyList(), zone)

        assertTrue(summary.restDay)
        assertTrue(summary.workoutStreakDay)
        assertFalse(summary.foodStreakDay)
    }

    @Test
    fun workoutCountsTowardTheWorkoutStreakAndIsNotARestDay() {
        val entries = listOf(entry(EntryType.WORKOUT, at(7)))

        val summary = DailySummaryCalculator.forDate(day, entries, emptyList(), emptyList(), zone)

        assertTrue(summary.workoutStreakDay)
        assertFalse(summary.restDay)
    }

    @Test
    fun emptyDayIsAllZeroes() {
        val summary = DailySummaryCalculator.forDate(day, emptyList(), emptyList(), emptyList(), zone)

        assertEquals(0, summary.totalCalories)
        assertEquals(0.0, summary.totalProteinG, 0.001)
        assertEquals(0, summary.workoutCount)
        assertFalse(summary.restDay)
        assertFalse(summary.foodStreakDay)
        assertFalse(summary.workoutStreakDay)
    }

    @Test
    fun otherDaysAreExcluded() {
        val entries = listOf(entry(EntryType.FOOD, at(9)), entry(EntryType.FOOD, at(9).plusSeconds(86_400)))
        val meals = listOf(meal(at(9), 320, 18.5), meal(at(9).plusSeconds(86_400), 900, 40.0))

        val summary = DailySummaryCalculator.forDate(day, entries, meals, emptyList(), zone)

        assertEquals(320, summary.totalCalories)
    }

    @Test
    fun allEmitsOneRowPerDayWithEntriesOldestFirst() {
        val entries = listOf(
            entry(EntryType.FOOD, at(9).plusSeconds(86_400)),
            entry(EntryType.FOOD, at(9)),
            entry(EntryType.REST, at(21)),
        )

        val summaries = DailySummaryCalculator.all(entries, emptyList(), emptyList(), zone)

        assertEquals(2, summaries.size)
        assertEquals(day, summaries[0].date)
        assertEquals(day.plusDays(1), summaries[1].date)
    }

    @Test
    fun allOmitsDaysWithNoEntriesEvenWhenTheyHaveNoGap() {
        val entries = listOf(entry(EntryType.FOOD, at(9)), entry(EntryType.FOOD, at(9).plusSeconds(3 * 86_400)))

        val summaries = DailySummaryCalculator.all(entries, emptyList(), emptyList(), zone)

        assertEquals(2, summaries.size)
    }

    /**
     * Bucketing must follow the supplied zone, not UTC — 02:00 IST is the
     * previous day in UTC, and the summary has to agree with StreakCalculator.
     */
    @Test
    fun bucketsByLocalDateNotUtc() {
        val earlyMorningIst = Instant.parse("2026-08-27T02:00:00+05:30")
        val entries = listOf(entry(EntryType.FOOD, earlyMorningIst))

        val summary = DailySummaryCalculator.forDate(day, entries, emptyList(), emptyList(), zone)
        assertTrue("02:00 IST belongs to 2026-08-27", summary.foodStreakDay)

        val utcSummary = DailySummaryCalculator.forDate(day, entries, emptyList(), emptyList(), ZoneId.of("UTC"))
        assertFalse("in UTC the same instant is 2026-08-26", utcSummary.foodStreakDay)
    }

    @Test
    fun agreesWithStreakCalculatorOnWhichDaysCount() {
        val entries = listOf(entry(EntryType.FOOD, at(9)), entry(EntryType.REST, at(21)))

        val summary = DailySummaryCalculator.forDate(day, entries, emptyList(), emptyList(), zone)
        val foodStreak = StreakCalculator.foodStreak(entries, zone)
        val workoutStreak = StreakCalculator.workoutStreak(entries, zone)

        assertEquals(summary.foodStreakDay, foodStreak.lastLoggedDate == day)
        assertEquals(summary.workoutStreakDay, workoutStreak.lastLoggedDate == day)
    }

    private fun at(hour: Int): Instant =
        day.atTime(hour, 0).atZone(zone).toInstant()

    private fun entry(type: EntryType, loggedAt: Instant, status: ParseStatus = ParseStatus.PARSED) = RawEntry(
        idempotencyKey = "key-$type-$loggedAt",
        entryType = type,
        rawText = if (type == EntryType.REST) null else "logged",
        loggedAt = loggedAt,
        parseStatus = status,
    )

    private fun meal(loggedAt: Instant, calories: Int, protein: Double) = Meal(
        rawEntryId = 1,
        description = "meal",
        calories = calories,
        proteinG = protein,
        carbsG = 0.0,
        fatG = 0.0,
        loggedAt = loggedAt,
    )

    /**
     * A completed session. workout_count counts these now, bucketed by
     * startedAt — the same day the streak-carrying raw_entries row was
     * written (architecture.md §2.7).
     */
    private fun session(startedAt: Instant) = WorkoutSession(
        routineId = null,
        rawEntryId = 1,
        startedAt = startedAt,
        endedAt = startedAt.plusSeconds(3600),
    )
}
