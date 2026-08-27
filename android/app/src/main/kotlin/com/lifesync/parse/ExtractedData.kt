package com.lifesync.parse

/** Validated shape of a model response for a food entry. Mirrors the `meals` columns. */
data class ExtractedMeal(
    val description: String,
    val calories: Int,
    val proteinG: Double,
    val carbsG: Double,
    val fatG: Double,
)

/** Validated shape of a model response for a workout entry. Mirrors the `workouts` columns. */
data class ExtractedWorkout(
    val exercise: String,
    val sets: Int,
    val reps: Int,
    val weightKg: Double,
    val durationMin: Double,
)
