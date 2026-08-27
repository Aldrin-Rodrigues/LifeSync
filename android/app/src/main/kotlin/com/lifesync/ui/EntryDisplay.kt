package com.lifesync.ui

import com.lifesync.data.EntryType
import com.lifesync.data.Meal
import com.lifesync.data.ParseStatus
import com.lifesync.data.Workout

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
        workout: Workout?,
    ): Status? {
        if (entryType == EntryType.REST) return null

        return when (parseStatus) {
            ParseStatus.PENDING -> Status.Pending
            ParseStatus.FAILED -> Status.Failed
            ParseStatus.PARSED -> when {
                meal != null -> Status.Macros(macroLine(meal))
                workout != null -> Status.Macros(workoutLine(workout))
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

    /**
     * Cardio logs come back with sets/reps of 0 or 1 and a duration; strength
     * logs the reverse. Show whichever the model actually populated rather
     * than printing "1x1 @ 0.0kg for 28 min".
     */
    fun workoutLine(workout: Workout): String {
        // A duration with no real set scheme is cardio. The model emits
        // sets/reps of 1x1 for running and 1x0 for cycling, so "> 0" is not
        // enough to tell a set scheme from a placeholder.
        val isCardio = workout.durationMin > 0 && workout.sets <= 1 && workout.reps <= 1
        if (isCardio) return "${trim(workout.durationMin)} min"

        val parts = mutableListOf<String>()
        if (workout.sets > 0 && workout.reps > 0) {
            parts += "${workout.sets}×${workout.reps}"
        }
        if (workout.weightKg > 0) {
            parts += "@ ${trim(workout.weightKg)}kg"
        }
        if (workout.durationMin > 0) {
            parts += "${trim(workout.durationMin)} min"
        }
        return if (parts.isEmpty()) workout.exercise else parts.joinToString(" ")
    }

    /** 80.0 -> "80", 18.5 -> "18.5". Trailing ".0" is noise on a dense row. */
    private fun trim(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
}
