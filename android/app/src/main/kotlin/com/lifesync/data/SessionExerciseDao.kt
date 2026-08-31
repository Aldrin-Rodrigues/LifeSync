package com.lifesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionExerciseDao {
    @Insert
    suspend fun insert(sessionExercise: SessionExercise): Long

    @Insert
    suspend fun insertAll(sessionExercises: List<SessionExercise>)

    @Query("DELETE FROM session_exercises WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM session_exercises WHERE sessionId = :sessionId ORDER BY orderInSession")
    fun observeForSession(sessionId: Long): Flow<List<SessionExercise>>

    @Query("SELECT * FROM session_exercises WHERE sessionId = :sessionId ORDER BY orderInSession")
    suspend fun forSession(sessionId: Long): List<SessionExercise>

    @Query("SELECT COALESCE(MAX(orderInSession), -1) + 1 FROM session_exercises WHERE sessionId = :sessionId")
    suspend fun nextOrder(sessionId: Long): Int
}
