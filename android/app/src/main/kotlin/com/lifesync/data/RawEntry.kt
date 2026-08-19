package com.lifesync.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * On-device mirror of the server's raw_entries table. idempotencyKey is
 * generated here at insert time and travels with the row through
 * WorkManager sync (Task 12) so a retried POST is a safe no-op.
 */
@Entity(
    tableName = "raw_entries",
    indices = [Index(value = ["idempotencyKey"], unique = true)],
)
data class RawEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val idempotencyKey: String,
    val entryType: EntryType,
    val rawText: String?,
    val loggedAt: Instant,
    val synced: Boolean = false,
    // Local-only display categorization for FOOD entries (breakfast/lunch/dinner/snack) —
    // not part of the server's raw_entries wire schema, so it isn't sent over sync.
    val mealType: MealType? = null,
)
