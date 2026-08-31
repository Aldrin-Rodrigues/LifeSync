package com.lifesync.ui

import com.lifesync.data.EntryType
import com.lifesync.data.Meal
import com.lifesync.data.ParseStatus

/**
 * What an entry row says, given its parse state and any extracted macros.
 *
 * Kept out of the composable so the wording and the state machine can be
 * tested on the JVM — this is the first surface where the phone shows macros
 * at all, since under the laptop architecture extraction results never came
 * back to the device.
 */
object EntryDisplay {

    /**
     * The macro/status line. Null means "show nothing extra" — a rest day has
     * nothing to extract, so it should not advertise a parse state.
     */
    fun status(
        entryType: EntryType,
        parseStatus: ParseStatus,
        meal: Meal?,
    ): Status? {
        // Neither type has a parse state to advertise. Rest days never had
        // one; workouts stopped having one when they left the extraction path
        // (architecture.md §2.7) and now carry their own summary as rawText.
        // This also stops pre-refactor workout rows — swept to FAILED by
        // migration 3->4 — from offering a retry that can never succeed.
        if (entryType == EntryType.REST || entryType == EntryType.WORKOUT) return null

        return when (parseStatus) {
            ParseStatus.PENDING -> Status.Pending
            ParseStatus.FAILED -> Status.Failed
            ParseStatus.PARSED -> when {
                meal != null -> Status.Macros(macroLine(meal))
                // Parsed but no extracted row: only reachable for an entry
                // whose text was empty. Nothing useful to show.
                else -> null
            }
        }
    }

    sealed class Status {
        data object Pending : Status()
        data object Failed : Status()
        data class Macros(val text: String) : Status()
    }

    fun macroLine(meal: Meal): String =
        "${meal.calories} kcal · ${trim(meal.proteinG)}g protein"

    /** 80.0 -> "80", 18.5 -> "18.5". Trailing ".0" is noise on a dense row. */
    private fun trim(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
}
