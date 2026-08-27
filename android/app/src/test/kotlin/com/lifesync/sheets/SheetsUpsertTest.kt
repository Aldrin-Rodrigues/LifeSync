package com.lifesync.sheets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the edge cases reporting/sheets.py hit in production. */
class SheetsUpsertTest {

    private val header = listOf("date", "total_calories", "total_protein_g")

    @Test
    fun appendsRowsWithUnseenKeys() {
        val plan = SheetsUpsert.plan(
            header,
            existing = listOf(header, row("2026-08-26", "1800", "90")),
            desired = listOf(row("2026-08-27", "2100", "110")),
        )

        assertEquals(listOf(row("2026-08-27", "2100", "110")), plan.appends)
        assertTrue(plan.updates.isEmpty())
    }

    @Test
    fun updatesAChangedRowInPlaceAtItsSheetRowNumber() {
        val plan = SheetsUpsert.plan(
            header,
            existing = listOf(header, row("2026-08-26", "1800", "90"), row("2026-08-27", "2100", "110")),
            desired = listOf(row("2026-08-27", "2400", "125")),
        )

        assertTrue(plan.appends.isEmpty())
        val update = plan.updates.single()
        // Header is row 1, first data row is 2, so the second data row is 3.
        assertEquals(3, update.rowNumber)
        assertEquals(row("2026-08-27", "2400", "125"), update.values)
    }

    /** Re-running an export must be a no-op, not a full rewrite. */
    @Test
    fun unchangedRowsProduceNoWrites() {
        val existing = listOf(header, row("2026-08-26", "1800", "90"), row("2026-08-27", "2100", "110"))

        val plan = SheetsUpsert.plan(
            header,
            existing = existing,
            desired = listOf(row("2026-08-26", "1800", "90"), row("2026-08-27", "2100", "110")),
        )

        assertTrue(plan.isEmpty)
    }

    /**
     * The `[[]]`-vs-`[]` fix. A hand-cleared tab returns a row of empty
     * strings rather than no rows; treating that as populated would put the
     * first appended row in A1, where the next run reads it as the header.
     */
    @Test
    fun handClearedTabIsTreatedAsEmptyAndRestoresTheHeader() {
        val plan = SheetsUpsert.plan(
            header,
            existing = listOf(listOf("")),
            desired = listOf(row("2026-08-27", "2100", "110")),
        )

        assertTrue("header must be rewritten", plan.headerNeedsRestore)
        assertEquals(listOf(row("2026-08-27", "2100", "110")), plan.appends)
        assertTrue("nothing to update in an empty tab", plan.updates.isEmpty())
    }

    @Test
    fun genuinelyEmptyTabAlsoRestoresTheHeader() {
        val plan = SheetsUpsert.plan(header, existing = emptyList(), desired = listOf(row("2026-08-27", "2100", "110")))

        assertTrue(plan.headerNeedsRestore)
        assertEquals(1, plan.appends.size)
    }

    @Test
    fun populatedTabDoesNotRestoreTheHeader() {
        val plan = SheetsUpsert.plan(
            header,
            existing = listOf(header, row("2026-08-26", "1800", "90")),
            desired = listOf(row("2026-08-26", "1800", "90")),
        )

        assertFalse(plan.headerNeedsRestore)
    }

    /**
     * Sheets truncates trailing empty cells on read. Without padding both
     * sides before comparing, a row ending in a blank looks changed on every
     * run and gets rewritten forever.
     */
    @Test
    fun trailingEmptyCellsDoNotLookLikeAChange() {
        val plan = SheetsUpsert.plan(
            header,
            existing = listOf(header, listOf("2026-08-27", "2100")),
            desired = listOf(row("2026-08-27", "2100", "")),
        )

        assertTrue("trailing blank should not trigger a rewrite", plan.isEmpty)
    }

    @Test
    fun mixesAppendsAndUpdatesInOnePlan() {
        val plan = SheetsUpsert.plan(
            header,
            existing = listOf(header, row("2026-08-26", "1800", "90")),
            desired = listOf(row("2026-08-26", "1850", "95"), row("2026-08-27", "2100", "110")),
        )

        assertEquals(1, plan.updates.size)
        assertEquals(2, plan.updates.single().rowNumber)
        assertEquals(listOf(row("2026-08-27", "2100", "110")), plan.appends)
    }

    @Test
    fun emptyDesiredIsANoOpOnAPopulatedTab() {
        val plan = SheetsUpsert.plan(
            header,
            existing = listOf(header, row("2026-08-26", "1800", "90")),
            desired = emptyList(),
        )

        assertTrue(plan.isEmpty)
    }

    private fun row(vararg values: String) = values.toList()
}
