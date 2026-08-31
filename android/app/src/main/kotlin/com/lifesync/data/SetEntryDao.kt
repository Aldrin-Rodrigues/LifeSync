package com.lifesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SetEntryDao {
    @Insert
    suspend fun insert(setEntry: SetEntry): Long

    /** Uncheck deletes the row — see [SetEntry]. */
    @Query("DELETE FROM set_entries WHERE sessionExerciseId = :sessionExerciseId AND setNumber = :setNumber")
    suspend fun delete(sessionExerciseId: Long, setNumber: Int)

    @Query(
        """
        SELECT se.* FROM set_entries se
        JOIN session_exercises sx ON sx.id = se.sessionExerciseId
        WHERE sx.sessionId = :sessionId
        ORDER BY sx.orderInSession, se.setNumber
        """,
    )
    fun observeForSession(sessionId: Long): Flow<List<SetEntry>>

    @Query(
        """
        SELECT se.* FROM set_entries se
        JOIN session_exercises sx ON sx.id = se.sessionExerciseId
        WHERE sx.sessionId = :sessionId
        ORDER BY sx.orderInSession, se.setNumber
        """,
    )
    suspend fun forSession(sessionId: Long): List<SetEntry>

    @Query("SELECT COUNT(*) FROM set_entries se JOIN session_exercises sx ON sx.id = se.sessionExerciseId WHERE sx.sessionId = :sessionId")
    suspend fun countForSession(sessionId: Long): Int

    /** Drives the resume card's "N sets logged" without a manual refresh. */
    @Query("SELECT COUNT(*) FROM set_entries se JOIN session_exercises sx ON sx.id = se.sessionExerciseId WHERE sx.sessionId = :sessionId")
    fun observeCountForSession(sessionId: Long): Flow<Int>
}
