package com.lifesync.data

import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Local (phone-side) port of `server/streaks.py`'s `_apply` logic. Computed
 * from the full on-device `raw_entries` history on every screen load — per
 * the "two independent loops" architecture invariant, the streak/feedback
 * loop must never be gated on the laptop being reachable.
 */
object StreakCalculator {
    // Workout streak only: up to this many consecutive days with neither a
    // workout nor an explicit rest-day log are tolerated before the streak
    // breaks. Food streak has no grace period.
    private const val WORKOUT_GRACE_DAYS = 2

    data class StreakState(val current: Int, val longest: Int, val lastLoggedDate: LocalDate?)

    fun foodStreak(entries: List<RawEntry>, zone: ZoneId = ZoneId.systemDefault()): StreakState =
        compute(
            entries.filter { it.entryType == EntryType.FOOD }
                .map { it.loggedAt.atZone(zone).toLocalDate() to true },
            graceDays = 0,
        )

    fun workoutStreak(entries: List<RawEntry>, zone: ZoneId = ZoneId.systemDefault()): StreakState =
        compute(
            entries.filter { it.entryType == EntryType.WORKOUT || it.entryType == EntryType.REST }
                .map { it.loggedAt.atZone(zone).toLocalDate() to (it.entryType == EntryType.WORKOUT) },
            graceDays = WORKOUT_GRACE_DAYS,
        )

    /** Consecutive gap days since the last workout/rest log, up to [today] (exclusive of it). */
    fun workoutGraceUsed(entries: List<RawEntry>, today: LocalDate): Int {
        val lastLoggedDate = workoutStreak(entries).lastLoggedDate ?: return 0
        val missedDays = ChronoUnit.DAYS.between(lastLoggedDate, today) - 1
        return missedDays.coerceIn(0, WORKOUT_GRACE_DAYS.toLong()).toInt()
    }

    private fun compute(datesWithCount: List<Pair<LocalDate, Boolean>>, graceDays: Int): StreakState {
        val byDate = datesWithCount
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, counts) -> counts.any { it } }
            .toSortedMap()

        var current = 0
        var longest = 0
        var lastLoggedDate: LocalDate? = null

        for ((date, countsTowardStreak) in byDate) {
            val broken = lastLoggedDate?.let {
                val missedDays = ChronoUnit.DAYS.between(it, date) - 1
                missedDays > graceDays
            } ?: false

            current = when {
                broken -> if (countsTowardStreak) 1 else 0
                countsTowardStreak -> current + 1
                // A rest-day log within the grace period keeps the streak
                // alive without incrementing it.
                else -> current
            }
            longest = maxOf(longest, current)
            lastLoggedDate = date
        }
        return StreakState(current, longest, lastLoggedDate)
    }
}
