package com.lifesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface RawEntryDao {
    // Default ABORT strategy: a duplicate idempotencyKey throws rather than
    // silently overwriting, since a UUID collision here would indicate a bug,
    // not an expected retry (retries are deduplicated server-side instead).
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entry: RawEntry): Long

    @Query("SELECT * FROM raw_entries ORDER BY loggedAt DESC")
    suspend fun getAll(): List<RawEntry>

    @Query("SELECT * FROM raw_entries WHERE synced = 0")
    suspend fun getUnsynced(): List<RawEntry>
}
