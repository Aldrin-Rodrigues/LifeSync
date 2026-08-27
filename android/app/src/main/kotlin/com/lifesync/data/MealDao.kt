package com.lifesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import java.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
interface MealDao {
    @Insert
    suspend fun insert(meal: Meal): Long

    @Query("SELECT * FROM meals WHERE rawEntryId = :rawEntryId")
    suspend fun forEntry(rawEntryId: Long): List<Meal>

    /** Drives the macro display; re-emits when a parse completes. */
    @Query("SELECT * FROM meals ORDER BY loggedAt DESC")
    fun observeAll(): Flow<List<Meal>>

    @Query("SELECT * FROM meals WHERE exportedAt IS NULL ORDER BY loggedAt")
    suspend fun getUnexported(): List<Meal>

    @Query("UPDATE meals SET exportedAt = :exportedAt WHERE id = :id")
    suspend fun markExported(id: Long, exportedAt: Instant)

    @Query("SELECT * FROM meals ORDER BY loggedAt")
    suspend fun getAll(): List<Meal>
}
