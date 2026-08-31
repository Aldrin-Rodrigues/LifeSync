package com.lifesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ExerciseDao {
    @Insert
    suspend fun insert(exercise: Exercise): Long

    /** Drives the exercise picker. Ordered for display, not by id. */
    @Query("SELECT * FROM exercises ORDER BY muscleGroup, name")
    fun observeAll(): Flow<List<Exercise>>

    @Query("SELECT * FROM exercises ORDER BY muscleGroup, name")
    suspend fun getAll(): List<Exercise>

    @Query("SELECT * FROM exercises WHERE id = :id")
    suspend fun byId(id: Long): Exercise?

    /**
     * Seeded rows are excluded: deleting one would be silently undone by the
     * next migration or reinstall, so the DAO refuses rather than the UI
     * remembering to.
     */
    @Query("DELETE FROM exercises WHERE id = :id AND isSeeded = 0")
    suspend fun deleteUserExercise(id: Long): Int
}
