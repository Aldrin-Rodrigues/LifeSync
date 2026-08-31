package com.lifesync.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One exercise's place in a routine template.
 *
 * A session copies these into [SessionExercise] at start rather than reading
 * through them, so editing a routine never retroactively changes what a past
 * session claims you did (architecture.md §3).
 *
 * The exercise FK is RESTRICT, not CASCADE: an exercise that a routine
 * references can't be deleted out from under it.
 */
@Entity(
    tableName = "routine_exercises",
    foreignKeys = [
        ForeignKey(
            entity = Routine::class,
            parentColumns = ["id"],
            childColumns = ["routineId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = Exercise::class,
            parentColumns = ["id"],
            childColumns = ["exerciseId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index("routineId"), Index("exerciseId")],
)
data class RoutineExercise(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val routineId: Long,
    val exerciseId: Long,
    val orderInRoutine: Int,
    val targetSets: Int,
    val restSeconds: Int,
)
