package com.lifesync.data

import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The starter exercise library, and the single place it is written from.
 *
 * Called by BOTH `MIGRATION_3_4` and `RoomDatabase.Callback.onCreate`. That is
 * not belt-and-braces — it is the only arrangement that seeds every device:
 *  - `onCreate` fires only for a freshly created database, so on a phone that
 *    already holds a v3 DB it never runs and the library would be empty on the
 *    one device that matters;
 *  - `createFromAsset` (a prepackaged DB) cannot be applied to an existing
 *    database at all.
 *
 * Seeding runs inside the migration's transaction, so there is no window in
 * which `exercises` exists but is empty.
 *
 * v1 is rep-based only. Planks, running, and cycling are deliberately absent —
 * they don't fit set/weight/reps and need a schema decision first
 * (architecture.md §6).
 */
internal object ExerciseSeed {

    /** name to muscle group. Order here is the order they were written, nothing more. */
    val EXERCISES: List<Pair<String, MuscleGroup>> = listOf(
        "Barbell Bench Press" to MuscleGroup.CHEST,
        "Incline Dumbbell Press" to MuscleGroup.CHEST,
        "Cable Fly" to MuscleGroup.CHEST,
        "Push-Up" to MuscleGroup.CHEST,

        "Deadlift" to MuscleGroup.BACK,
        "Pull-Up" to MuscleGroup.BACK,
        "Barbell Row" to MuscleGroup.BACK,
        "Lat Pulldown" to MuscleGroup.BACK,
        "Seated Cable Row" to MuscleGroup.BACK,

        "Back Squat" to MuscleGroup.LEGS,
        "Romanian Deadlift" to MuscleGroup.LEGS,
        "Leg Press" to MuscleGroup.LEGS,
        "Walking Lunge" to MuscleGroup.LEGS,
        "Leg Curl" to MuscleGroup.LEGS,

        "Overhead Press" to MuscleGroup.SHOULDERS,
        "Lateral Raise" to MuscleGroup.SHOULDERS,
        "Face Pull" to MuscleGroup.SHOULDERS,

        "Barbell Curl" to MuscleGroup.ARMS,
        "Dumbbell Hammer Curl" to MuscleGroup.ARMS,
        "Triceps Pushdown" to MuscleGroup.ARMS,
        "Dip" to MuscleGroup.ARMS,
    )

    /**
     * `INSERT OR IGNORE` against the unique index on `name`, so running this
     * twice — or over a library a user has already extended — adds nothing and
     * overwrites nothing.
     */
    fun seed(db: SupportSQLiteDatabase) {
        for ((name, group) in EXERCISES) {
            db.execSQL(
                "INSERT OR IGNORE INTO exercises (name, muscleGroup, isSeeded) VALUES (?, ?, 1)",
                arrayOf(name, group.wireValue),
            )
        }
    }
}
