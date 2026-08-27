package com.lifesync.sheets

import com.lifesync.data.DailySummary
import com.lifesync.data.Meal
import com.lifesync.data.RawEntry
import com.lifesync.data.StreakCalculator
import com.lifesync.data.Workout

/**
 * What the reconcile worker needs from the Sheets side. Exists so the worker's
 * pass ordering can be tested without standing up an HTTP server for a
 * concern the exporter's own tests already cover.
 */
internal interface SheetsExport {
    fun exportRawEntries(entries: List<RawEntry>)

    fun exportMeals(meals: List<Meal>, idempotencyKeys: Map<Long, String>)

    fun exportWorkouts(workouts: List<Workout>, idempotencyKeys: Map<Long, String>)

    fun exportDailySummary(summaries: List<DailySummary>)

    fun exportStreaks(food: StreakCalculator.StreakState, workout: StreakCalculator.StreakState)
}
