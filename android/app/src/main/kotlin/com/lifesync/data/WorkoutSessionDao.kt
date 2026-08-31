package com.lifesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import java.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkoutSessionDao {
    @Insert
    suspend fun insert(session: WorkoutSession): Long

    @Query("SELECT * FROM workout_sessions WHERE id = :id")
    suspend fun byId(id: Long): WorkoutSession?

    @Query("SELECT * FROM workout_sessions WHERE id = :id")
    fun observeById(id: Long): Flow<WorkoutSession?>

    /** At most one in practice; a Flow so the UI can offer "resume" without polling. */
    @Query("SELECT * FROM workout_sessions WHERE endedAt IS NULL ORDER BY startedAt")
    fun observeActive(): Flow<List<WorkoutSession>>

    @Query("SELECT * FROM workout_sessions WHERE endedAt IS NULL ORDER BY startedAt")
    suspend fun getActive(): List<WorkoutSession>

    @Query("UPDATE workout_sessions SET endedAt = :endedAt WHERE id = :id AND endedAt IS NULL")
    suspend fun close(id: Long, endedAt: Instant): Int

    /** Discard is only reachable while active, so nothing has been exported yet. */
    @Query("DELETE FROM workout_sessions WHERE id = :id AND endedAt IS NULL")
    suspend fun discardActive(id: Long): Int

    @Query("SELECT * FROM workout_sessions WHERE endedAt IS NOT NULL AND exportedAt IS NULL ORDER BY startedAt")
    suspend fun getUnexported(): List<WorkoutSession>

    @Query("UPDATE workout_sessions SET exportedAt = :exportedAt WHERE id = :id")
    suspend fun markExported(id: Long, exportedAt: Instant)

    /** Completed sessions only — an open session hasn't happened yet as far as totals go. */
    @Query("SELECT * FROM workout_sessions WHERE endedAt IS NOT NULL ORDER BY startedAt")
    suspend fun getCompleted(): List<WorkoutSession>
}
