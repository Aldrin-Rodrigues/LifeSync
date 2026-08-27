package com.lifesync.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * The source of truth. raw_entries holds the only irreplaceable artifact in
 * the system — everything else is derived from it (architecture.md §2.5).
 *
 * idempotencyKey is generated at insert time and keys the Sheets upsert, so a
 * retried export is a safe no-op.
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
    // Laptop sync path; removed with the rest of the server path once
    // ReconcileWorker lands (architecture.md §7).
    val synced: Boolean = false,
    // Local-only display categorization for FOOD entries (breakfast/lunch/dinner/snack) —
    // not part of the server's raw_entries wire schema, so it isn't sent over sync.
    val mealType: MealType? = null,
    /** Optional meal photo. Transient input — never exported (architecture.md §5). */
    val photoUri: String? = null,
    val parseStatus: ParseStatus = ParseStatus.PENDING,
    /** Populated only when parseStatus is FAILED; cleared on a successful retry. */
    val parseError: String? = null,
    /** Set once the raw row has reached the Sheets backup. Exported before parsing. */
    val rawExportedAt: Instant? = null,
)
