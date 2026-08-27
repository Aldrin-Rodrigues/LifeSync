package com.lifesync.sheets

import com.lifesync.data.DailySummary
import com.lifesync.data.Meal
import com.lifesync.data.RawEntry
import com.lifesync.data.StreakCalculator
import com.lifesync.data.Workout
import java.time.Instant

/**
 * The five exporter-owned tabs (architecture.md §2.6).
 *
 * Column order and headers are a stable interface: the user's own analytics
 * tabs reference these ranges by formula, so reordering or renaming a column
 * is a breaking change, not a cosmetic one.
 *
 * raw_entries is restore-authoritative — it carries the only irreplaceable
 * artifact, and every other tab is derived from it.
 */
internal object TabSchemas {

    const val RAW_ENTRIES = "Raw Entries"
    const val MEALS = "Meals"
    const val WORKOUTS = "Workouts"
    // Deliberately not "Daily Summary"/"Streaks": those tabs already exist in
    // the spreadsheet, written by the laptop exporter, and the app's Streaks
    // schema differs (no consecutive_gap_days, which is derived now). Distinct
    // names keep the old export intact instead of overwriting it.
    const val DAILY_SUMMARY = "Daily Totals"
    const val STREAKS = "Streak State"

    // Only fields that never change after export, which keeps this tab safely
    // append-only. parse_status used to live here and was always written as
    // 'pending', because the raw row is exported before parsing and never
    // revisited — a permanently wrong column. Parse state stays on-device.
    val RAW_ENTRIES_HEADER = listOf(
        "idempotency_key", "entry_type", "raw_text", "logged_at",
    )
    val MEALS_HEADER = listOf(
        "idempotency_key", "description", "calories", "protein_g", "carbs_g", "fat_g", "logged_at",
    )
    val WORKOUTS_HEADER = listOf(
        "idempotency_key", "exercise", "sets", "reps", "weight_kg", "duration_min", "logged_at",
    )
    val DAILY_SUMMARY_HEADER = listOf(
        "date", "total_calories", "total_protein_g", "workout_count",
        "rest_day", "food_streak_day", "workout_streak_day",
    )
    val STREAKS_HEADER = listOf(
        "streak_type", "current_streak", "longest_streak", "last_logged_date",
    )

    fun rawEntryRow(entry: RawEntry) = listOf(
        entry.idempotencyKey,
        entry.entryType.wireValue,
        cell(entry.rawText),
        cell(entry.loggedAt),
    )

    /**
     * Keyed by the parent entry's idempotencyKey rather than the local row id:
     * ids are reassigned on a restore, the key is not.
     */
    fun mealRow(meal: Meal, idempotencyKey: String) = listOf(
        idempotencyKey,
        meal.description,
        cell(meal.calories),
        cell(meal.proteinG),
        cell(meal.carbsG),
        cell(meal.fatG),
        cell(meal.loggedAt),
    )

    fun workoutRow(workout: Workout, idempotencyKey: String) = listOf(
        idempotencyKey,
        workout.exercise,
        cell(workout.sets),
        cell(workout.reps),
        cell(workout.weightKg),
        cell(workout.durationMin),
        cell(workout.loggedAt),
    )

    fun dailySummaryRow(summary: DailySummary) = listOf(
        summary.date.toString(),
        cell(summary.totalCalories),
        cell(summary.totalProteinG),
        cell(summary.workoutCount),
        cell(summary.restDay),
        cell(summary.foodStreakDay),
        cell(summary.workoutStreakDay),
    )

    fun streakRows(food: StreakCalculator.StreakState, workout: StreakCalculator.StreakState) = listOf(
        listOf("food", cell(food.current), cell(food.longest), cell(food.lastLoggedDate)),
        listOf("workout", cell(workout.current), cell(workout.longest), cell(workout.lastLoggedDate)),
    )

    /** Ported from `_cell` in reporting/sheets.py. */
    private fun cell(value: Any?): String = when (value) {
        null -> ""
        is Boolean -> if (value) "TRUE" else "FALSE"
        is Instant -> value.toString()
        else -> value.toString()
    }
}
