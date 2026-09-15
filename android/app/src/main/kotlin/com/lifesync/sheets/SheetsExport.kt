package com.lifesync.sheets

import com.lifesync.data.BodyWeightEntry
import com.lifesync.data.DailySummary
import com.lifesync.data.Meal
import com.lifesync.data.RawEntry
import com.lifesync.data.StreakCalculator

/**
 * What the reconcile worker needs from the Sheets side. Exists so the worker's
 * pass ordering can be tested without standing up an HTTP server for a
 * concern the exporter's own tests already cover.
 */
internal interface SheetsExport {
    fun exportRawEntries(entries: List<RawEntry>)

    fun exportMeals(meals: List<Meal>, idempotencyKeys: Map<Long, String>)

    /** One closed session's sets, appended as a single batch. */
    fun exportWorkoutSets(sets: List<ExportableSet>)

    fun exportBodyWeights(entries: List<BodyWeightEntry>)

    fun exportDailySummary(summaries: List<DailySummary>)

    fun exportStreaks(food: StreakCalculator.StreakState, workout: StreakCalculator.StreakState)
}
