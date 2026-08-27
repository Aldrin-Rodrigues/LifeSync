package com.lifesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import java.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkoutDao {
    @Insert
    suspend fun insert(workout: Workout): Long

    @Query("SELECT * FROM workouts WHERE rawEntryId = :rawEntryId")
    suspend fun forEntry(rawEntryId: Long): List<Workout>

    @Query("SELECT * FROM workouts ORDER BY loggedAt DESC")
    fun observeAll(): Flow<List<Workout>>

    @Query("SELECT * FROM workouts WHERE exportedAt IS NULL ORDER BY loggedAt")
    suspend fun getUnexported(): List<Workout>

    @Query("UPDATE workouts SET exportedAt = :exportedAt WHERE id = :id")
    suspend fun markExported(id: Long, exportedAt: Instant)

    @Query("SELECT * FROM workouts ORDER BY loggedAt")
    suspend fun getAll(): List<Workout>
}
