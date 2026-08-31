package com.lifesync.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * One completed set. Written the instant a set is checked and deleted on
 * uncheck — rows exist only for sets that actually happened, which is what
 * keeps the Workout Sets export trivially correct.
 *
 * Persisting on check rather than flushing on finish is also what lets the
 * workout screens hold no state of their own: process death costs at most one
 * un-checked text field (architecture.md §4).
 *
 * The unique index on (sessionExerciseId, setNumber) makes a double-tap or a
 * retry incapable of creating a phantom set.
 *
 * [weightKg] is nullable: NULL means bodyweight, which is a real distinction
 * from 0.0 ("I forgot to type it"). [reps] is required — v1 is rep-based only.
 */
@Entity(
    tableName = "set_entries",
    foreignKeys = [
        ForeignKey(
            entity = SessionExercise::class,
            parentColumns = ["id"],
            childColumns = ["sessionExerciseId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["sessionExerciseId", "setNumber"], unique = true)],
)
data class SetEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionExerciseId: Long,
    val setNumber: Int,
    val weightKg: Double?,
    val reps: Int,
    val completedAt: Instant,
)
