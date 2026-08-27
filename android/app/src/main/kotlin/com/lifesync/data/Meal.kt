package com.lifesync.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * Extracted nutrition for one food entry. Stored rather than derived because
 * it is LLM output: re-parsing the same text yields different numbers, so
 * these rows are the only record of what was actually charted.
 */
@Entity(
    tableName = "meals",
    foreignKeys = [
        ForeignKey(
            entity = RawEntry::class,
            parentColumns = ["id"],
            childColumns = ["rawEntryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("rawEntryId")],
)
data class Meal(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val rawEntryId: Long,
    val description: String,
    val calories: Int,
    val proteinG: Double,
    val carbsG: Double,
    val fatG: Double,
    val loggedAt: Instant,
    /** Set once this row has reached the Sheets backup. Null = not yet exported. */
    val exportedAt: Instant? = null,
)
