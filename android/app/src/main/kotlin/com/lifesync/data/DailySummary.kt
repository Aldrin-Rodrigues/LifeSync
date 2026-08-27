package com.lifesync.data

import java.time.LocalDate

/**
 * One day's rollup. Derived on read, never stored — it is a pure function of
 * raw_entries/meals/workouts (architecture.md §2.5).
 *
 * The streak-day flags come from raw_entries (an entry was *logged*), not from
 * meals/workouts (which exist only on a successful parse): a day whose parse
 * failed still counts toward the streak.
 */
data class DailySummary(
    val date: LocalDate,
    val totalCalories: Int,
    val totalProteinG: Double,
    val workoutCount: Int,
    val restDay: Boolean,
    val foodStreakDay: Boolean,
    val workoutStreakDay: Boolean,
)
