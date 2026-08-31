package com.lifesync.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * One workout performed. Created on start, not on finish — streak credit is
 * earned by starting (architecture.md §2.7).
 *
 * [rawEntryId] points at the raw_entries row that carries that credit. The row
 * is inserted alongside this one with parseStatus = PARSED so it stays
 * invisible to the parse pass, and its rawText is rewritten from a placeholder
 * to a real summary when the session ends.
 *
 * [endedAt] is the export gate: while it is NULL the session is active, its
 * sets are still mutable, and RawEntryDao.getUnexportedRaw() must not hand its
 * raw_entries row to the exporter. Open sessions auto-close at local midnight.
 *
 * [exportedAt] is a session-level watermark. The exported unit is the SetEntry,
 * but a closed session is immutable, so one watermark covers the whole batch —
 * a partial failure just re-exports it whole, which the idempotency key makes
 * a safe no-op.
 *
 * A deleted routine leaves history intact: routineId goes NULL rather than
 * cascading the session away.
 */
@Entity(
    tableName = "workout_sessions",
    foreignKeys = [
        ForeignKey(
            entity = Routine::class,
            parentColumns = ["id"],
            childColumns = ["routineId"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = RawEntry::class,
            parentColumns = ["id"],
            childColumns = ["rawEntryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("routineId"), Index("rawEntryId")],
)
data class WorkoutSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** NULL for an empty workout, or once the routine it came from is deleted. */
    val routineId: Long?,
    val rawEntryId: Long,
    val startedAt: Instant,
    val endedAt: Instant? = null,
    val exportedAt: Instant? = null,
)
