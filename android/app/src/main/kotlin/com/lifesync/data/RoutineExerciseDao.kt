package com.lifesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RoutineExerciseDao {
    @Insert
    suspend fun insert(routineExercise: RoutineExercise): Long

    @Insert
    suspend fun insertAll(routineExercises: List<RoutineExercise>)

    @Update
    suspend fun update(routineExercise: RoutineExercise)

    @Query("DELETE FROM routine_exercises WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM routine_exercises WHERE routineId = :routineId")
    suspend fun deleteForRoutine(routineId: Long)

    @Query("SELECT * FROM routine_exercises WHERE routineId = :routineId ORDER BY orderInRoutine")
    fun observeForRoutine(routineId: Long): Flow<List<RoutineExercise>>

    @Query("SELECT * FROM routine_exercises WHERE routineId = :routineId ORDER BY orderInRoutine")
    suspend fun forRoutine(routineId: Long): List<RoutineExercise>

    /** Feeds the routine cards' comma-separated exercise preview in one query. */
    @Query(
        """
        SELECT re.routineId AS routineId, e.name AS exerciseName
        FROM routine_exercises re
        JOIN exercises e ON e.id = re.exerciseId
        ORDER BY re.routineId, re.orderInRoutine
        """,
    )
    fun observeExerciseNames(): Flow<List<RoutineExerciseName>>
}

/** Projection for the home-screen preview line. */
data class RoutineExerciseName(val routineId: Long, val exerciseName: String)
