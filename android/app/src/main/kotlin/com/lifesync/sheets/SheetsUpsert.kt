package com.lifesync.sheets

/**
 * Ported from reporting/sheets.py's `_sync_daily_summary`.
 *
 * Upserts by key instead of clearing the tab: one row grows onto the end per
 * new day, and only a day whose data actually changed (almost always just
 * today's) gets rewritten in place. Keeps write volume flat as history
 * accumulates, rather than re-sending the whole table on every export.
 *
 * Kept free of any HTTP or Android dependency so the diff — the part with the
 * historically fiddly edge cases — is unit-testable on the JVM.
 */
internal object SheetsUpsert {

    data class RowUpdate(val rowNumber: Int, val values: List<String>)

    data class Plan(
        val headerNeedsRestore: Boolean,
        val updates: List<RowUpdate>,
        val appends: List<List<String>>,
    ) {
        val isEmpty: Boolean get() = !headerNeedsRestore && updates.isEmpty() && appends.isEmpty()
    }

    /**
     * @param existing rows exactly as the API returned them, header included.
     * @param desired rows to be present, header excluded. Column 0 is the key.
     */
    fun plan(header: List<String>, existing: List<List<String>>, desired: List<List<String>>): Plan {
        // A tab cleared by hand comes back as [[]] (or rows of empty strings),
        // not [] — so emptiness has to mean "no row has any content", not
        // "the outer list is empty". Without restoring the header here the
        // first appended row lands in A1, where the next run reads it as the
        // header: that key then never updates and gets appended a second time.
        val isEmpty = existing.none { row -> row.any { it.isNotEmpty() } }
        val rows = if (isEmpty) emptyList() else existing.drop(1)

        // Sheets rows are 1-based and row 1 is the header, so data starts at 2.
        val existingByKey = rows.withIndex().associate { (index, row) ->
            row.firstOrNull().orEmpty() to (index + 2 to row)
        }

        val updates = mutableListOf<RowUpdate>()
        val appends = mutableListOf<List<String>>()

        for (row in desired) {
            val match = existingByKey[row.firstOrNull().orEmpty()]
            when {
                match == null -> appends += row
                // Compare padded: the API truncates trailing empty cells, so a
                // stored ["2026-08-27", "0", ""] comes back as ["2026-08-27", "0"]
                // and would otherwise look changed on every single run.
                match.second.padTo(header.size) != row.padTo(header.size) ->
                    updates += RowUpdate(match.first, row)
            }
        }

        return Plan(headerNeedsRestore = isEmpty, updates = updates, appends = appends)
    }

    private fun List<String>.padTo(size: Int): List<String> =
        if (this.size >= size) this else this + List(size - this.size) { "" }
}
