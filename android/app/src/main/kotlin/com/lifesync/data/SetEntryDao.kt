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

    /**
     * Everything the Workout Sets export needs for one session, joined and
     * ordered the way it should appear in the sheet.
     */
    @Query(
        """
        SELECT se.setNumber AS setNumber, se.weightKg AS weightKg, se.reps AS reps,
               se.completedAt AS completedAt, e.name AS exerciseName
        FROM set_entries se
        JOIN session_exercises sx ON sx.id = se.sessionExerciseId
        JOIN exercises e ON e.id = sx.exerciseId
        WHERE sx.sessionId = :sessionId
        ORDER BY sx.orderInSession, se.setNumber
        """,
    )
    suspend fun exportRowsForSession(sessionId: Long): List<ExportedSetRow>

    /** Drives the resume card's "N sets logged" without a manual refresh. */
    @Query("SELECT COUNT(*) FROM set_entries se JOIN session_exercises sx ON sx.id = se.sessionExerciseId WHERE sx.sessionId = :sessionId")
    fun observeCountForSession(sessionId: Long): Flow<Int>

    /** Drives the History tab's muscle-group heatmap — one row per completed set. */
    @Query(
        """
        SELECT se.completedAt AS completedAt, e.muscleGroup AS muscleGroup
        FROM set_entries se
        JOIN session_exercises sx ON sx.id = se.sessionExerciseId
        JOIN exercises e ON e.id = sx.exerciseId
        WHERE se.completedAt >= :since
        """,
    )
    fun observeMuscleGroupsSince(since: java.time.Instant): Flow<List<SetMuscleGroupRow>>
}

/** Projection for the History tab's muscle-group heatmap. */
data class SetMuscleGroupRow(val completedAt: java.time.Instant, val muscleGroup: MuscleGroup)

/** Projection for the Workout Sets export. */
data class ExportedSetRow(
    val setNumber: Int,
    val weightKg: Double?,
    val reps: Int,
    val completedAt: java.time.Instant,
    val exerciseName: String,
)
