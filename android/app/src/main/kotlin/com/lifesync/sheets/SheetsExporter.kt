package com.lifesync.sheets

import com.lifesync.data.BodyWeightEntry
import com.lifesync.data.DailySummary
import com.lifesync.data.Meal
import com.lifesync.data.RawEntry
import com.lifesync.data.StreakCalculator

/**
 * Writes the six exporter-owned tabs (architecture.md §2.6).
 *
 * Split so the reconcile worker can run each piece independently: the raw
 * export must not wait on Gemini (raw_text is the irreplaceable artifact),
 * and each append must be watermarked before the next step runs.
 *
 * Both halves are safe to re-run. The three watermarked tabs are fed only
 * unexported rows so they append; daily_summary upserts by date; streaks is
 * two rows and is rewritten wholesale.
 */
internal class SheetsExporter(private val api: SheetsApi) : SheetsExport {

    /** Pass 1. Append raw entries that haven't reached the Sheet yet. */
    override fun exportRawEntries(entries: List<RawEntry>) {
        if (entries.isEmpty()) return
        ensureTab(TabSchemas.RAW_ENTRIES, TabSchemas.RAW_ENTRIES_HEADER)
        api.appendRows(TabSchemas.RAW_ENTRIES, entries.map(TabSchemas::rawEntryRow))
    }

    /**
     * Pass 3a. Each append is a separate call so the worker can watermark the
     * rows it just sent before attempting anything else — a failure in a later
     * step must never cause an already-appended row to be sent twice.
     *
     * [idempotencyKeys] maps rawEntryId to the parent entry's key, which is
     * what joins these tabs back to raw_entries on a restore — local row ids
     * are reassigned, the key isn't.
     */
    override fun exportMeals(meals: List<Meal>, idempotencyKeys: Map<Long, String>) {
        if (meals.isEmpty()) return
        ensureTab(TabSchemas.MEALS, TabSchemas.MEALS_HEADER)
        api.appendRows(
            TabSchemas.MEALS,
            meals.mapNotNull { meal ->
                idempotencyKeys[meal.rawEntryId]?.let { TabSchemas.mealRow(meal, it) }
            },
        )
    }

    /**
     * Pass 3b. A session is closed — and therefore immutable — before it is
     * ever offered here, so the whole batch goes in one append and the
     * watermark that follows covers all of it.
     */
    override fun exportWorkoutSets(sets: List<ExportableSet>) {
        if (sets.isEmpty()) return
        ensureTab(TabSchemas.WORKOUT_SETS, TabSchemas.WORKOUT_SETS_HEADER)
        api.appendRows(TabSchemas.WORKOUT_SETS, sets.map(TabSchemas::workoutSetRow))
    }

    /** Pass 3c. Append-only, keyed on its own idempotency key (architecture.md §2.8). */
    override fun exportBodyWeights(entries: List<BodyWeightEntry>) {
        if (entries.isEmpty()) return
        ensureTab(TabSchemas.BODY_WEIGHT, TabSchemas.BODY_WEIGHT_HEADER)
        api.appendRows(TabSchemas.BODY_WEIGHT, entries.map(TabSchemas::bodyWeightRow))
    }

    /**
     * Upsert by date — see SheetsUpsert for why this isn't a clear-and-rewrite.
     *
     * Summaries come from the device, which is the source of truth
     * (architecture.md §2.5). A device that has lost history will therefore
     * write shorter totals over longer ones; that is accepted, since in normal
     * use the phone holds everything.
     */
    override fun exportDailySummary(summaries: List<DailySummary>) {
        if (summaries.isEmpty()) return
        val header = TabSchemas.DAILY_SUMMARY_HEADER
        ensureTab(TabSchemas.DAILY_SUMMARY, header)

        val plan = SheetsUpsert.plan(
            header = header,
            existing = api.readValues(TabSchemas.DAILY_SUMMARY),
            desired = summaries.map(TabSchemas::dailySummaryRow),
        )
        if (plan.isEmpty) return

        if (plan.headerNeedsRestore) {
            api.writeRows(TabSchemas.DAILY_SUMMARY, listOf(header))
        }
        api.batchUpdate(TabSchemas.DAILY_SUMMARY, plan.updates, lastColumn(header.size))
        api.appendRows(TabSchemas.DAILY_SUMMARY, plan.appends)
    }

    /** Always exactly two rows, so a clear + rewrite stays cheap regardless of history. */
    override fun exportStreaks(food: StreakCalculator.StreakState, workout: StreakCalculator.StreakState) {
        ensureTab(TabSchemas.STREAKS, TabSchemas.STREAKS_HEADER)
        api.clearTab(TabSchemas.STREAKS)
        api.writeRows(
            TabSchemas.STREAKS,
            listOf(TabSchemas.STREAKS_HEADER) + TabSchemas.streakRows(food, workout),
        )
    }

    private fun ensureTab(title: String, header: List<String>) {
        if (title in existingTabs()) return
        api.createTab(title)
        api.writeRows(title, listOf(header))
        cachedTabs = cachedTabs?.plus(title)
    }

    // One metadata read per export rather than one per tab.
    private var cachedTabs: Set<String>? = null

    private fun existingTabs(): Set<String> = cachedTabs ?: api.tabTitles().also { cachedTabs = it }

    private fun lastColumn(size: Int): String = ('A' + (size - 1)).toString()
}
