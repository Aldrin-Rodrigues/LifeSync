package com.lifesync.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The session's own snapshot of what it contains, copied from
 * [RoutineExercise] at start or created empty-workout-style on demand.
 *
 * It exists rather than being derived (architecture.md §3) because:
 *  - an empty workout has no routine, so its exercise list has nowhere else
 *    to live;
 *  - deriving it from set_entries would mean an exercise added but not yet
 *    performed exists only in memory, and Room is the only state here;
 *  - it makes routine edits non-retroactive;
 *  - routine-backed and empty sessions become one code path.
 *
 * [SetEntry] keys on this rather than on exerciseId, so the same exercise
 * twice in one session is two rows, not one collapsed set list.
 */
@Entity(
    tableName = "session_exercises",
    foreignKeys = [
        ForeignKey(
            entity = WorkoutSession::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = Exercise::class,
            parentColumns = ["id"],
            childColumns = ["exerciseId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index("sessionId"), Index("exerciseId")],
)
data class SessionExercise(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val exerciseId: Long,
    val orderInSession: Int,
    val targetSets: Int,
    val restSeconds: Int,
)
