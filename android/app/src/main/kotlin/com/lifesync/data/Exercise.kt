package com.lifesync.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The exercise library. Seeded on first run and user-extensible
 * (architecture.md §2.7).
 *
 * Seeded rows are not deletable: a delete would be silently undone by the next
 * migration or reinstall, since the seed runs from one shared function on both
 * the migration and the fresh-install path. Hiding is the most a seeded row
 * can do.
 *
 * v1 is rep-based only — no duration column, no cardio (architecture.md §6).
 */
@Entity(
    tableName = "exercises",
    indices = [Index(value = ["name"], unique = true)],
)
data class Exercise(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val muscleGroup: MuscleGroup,
    /** True for library rows written by [ExerciseSeed]. */
    val isSeeded: Boolean = false,
)
