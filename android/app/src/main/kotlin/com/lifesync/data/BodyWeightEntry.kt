package com.lifesync.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * A body-weight reading, optionally taken right after a workout. Skippable —
 * nothing in the workout flow blocks on it (architecture.md §2.8).
 *
 * Unlike [Meal] and [SetEntry], this carries its own [idempotencyKey] rather
 * than joining back to a `raw_entries` row: it has no parent entry, since it
 * never touches the parse path or the streak counters.
 *
 * [sessionId] is context, not ownership — deleting the session it followed
 * (only possible while active, per §5) sets it NULL rather than cascading the
 * weight away.
 */
@Entity(
    tableName = "body_weight_entries",
    foreignKeys = [
        ForeignKey(
            entity = WorkoutSession::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("sessionId")],
)
data class BodyWeightEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val idempotencyKey: String,
    val weightKg: Double,
    val loggedAt: Instant,
    val sessionId: Long?,
    /** Set once this row has reached the Sheets backup. Null = not yet exported. */
    val exportedAt: Instant? = null,
)
