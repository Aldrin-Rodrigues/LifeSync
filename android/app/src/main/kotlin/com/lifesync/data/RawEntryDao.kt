package com.lifesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RawEntryDao {
    // Default ABORT strategy: a duplicate idempotencyKey throws rather than
    // silently overwriting, since a UUID collision here would indicate a bug,
    // not an expected retry (retries are deduplicated server-side instead).
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entry: RawEntry): Long

    @Query("SELECT * FROM raw_entries ORDER BY loggedAt DESC")
    suspend fun getAll(): List<RawEntry>

    // Room re-emits on every raw_entries write, including markSynced() from
    // SyncWorker running on a background WorkManager thread — this is what
    // lets the synced-status dot update live without a manual refresh.
    @Query("SELECT * FROM raw_entries ORDER BY loggedAt DESC")
    fun observeAll(): Flow<List<RawEntry>>

    @Query("SELECT * FROM raw_entries WHERE synced = 0")
    suspend fun getUnsynced(): List<RawEntry>

    @Query("UPDATE raw_entries SET synced = 1 WHERE id = :id")
    suspend fun markSynced(id: Long)

    // meals/workouts cascade on delete, so this can't orphan extracted rows.
    @Query("DELETE FROM raw_entries WHERE id = :id")
    suspend fun deleteById(id: Long)
}
