package com.lifesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import java.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
interface BodyWeightDao {
    @Insert
    suspend fun insert(entry: BodyWeightEntry): Long

    @Query("SELECT * FROM body_weight_entries ORDER BY loggedAt DESC")
    fun observeAll(): Flow<List<BodyWeightEntry>>

    @Query("SELECT * FROM body_weight_entries WHERE exportedAt IS NULL ORDER BY loggedAt")
    suspend fun getUnexported(): List<BodyWeightEntry>

    @Query("UPDATE body_weight_entries SET exportedAt = :exportedAt WHERE id = :id")
    suspend fun markExported(id: Long, exportedAt: Instant)
}
