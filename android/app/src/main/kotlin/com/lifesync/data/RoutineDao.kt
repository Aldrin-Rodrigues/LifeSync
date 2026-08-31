package com.lifesync.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RoutineDao {
    @Insert
    suspend fun insert(routine: Routine): Long

    @Update
    suspend fun update(routine: Routine)

    @Delete
    suspend fun delete(routine: Routine)

    /** Drives the Workout home list. */
    @Query("SELECT * FROM routines ORDER BY sortOrder, createdAt")
    fun observeAll(): Flow<List<Routine>>

    @Query("SELECT * FROM routines WHERE id = :id")
    suspend fun byId(id: Long): Routine?

    @Query("SELECT COALESCE(MAX(sortOrder), -1) + 1 FROM routines")
    suspend fun nextSortOrder(): Int
}
