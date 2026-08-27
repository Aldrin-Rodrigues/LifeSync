package com.lifesync.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant

/** Extracted exercise data for one workout entry. Stored for the same reason as [Meal]. */
@Entity(
    tableName = "workouts",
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
data class Workout(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val rawEntryId: Long,
    val exercise: String,
    val sets: Int,
    val reps: Int,
    val weightKg: Double,
    val durationMin: Double,
    val loggedAt: Instant,
    val exportedAt: Instant? = null,
)
