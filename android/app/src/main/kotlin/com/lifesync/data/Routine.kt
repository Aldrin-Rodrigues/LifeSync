package com.lifesync.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * A user-authored workout template.
 *
 * Routines are not exported to Sheets — a wipe loses them outright, which is
 * an open question the restore drill has to answer (implementation.md T12).
 */
@Entity(tableName = "routines")
data class Routine(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sortOrder: Int,
    val createdAt: Instant,
)
