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
        "Decline Barbell Press" to MuscleGroup.CHEST,
        "Dumbbell Bench Press" to MuscleGroup.CHEST,
        "Cable Fly" to MuscleGroup.CHEST,
        "Pec Deck" to MuscleGroup.CHEST,
        "Push-Up" to MuscleGroup.CHEST,
        "Incline Push-Up" to MuscleGroup.CHEST,
        "Chest Press Machine" to MuscleGroup.CHEST,

        "Deadlift" to MuscleGroup.BACK,
        "Pull-Up" to MuscleGroup.BACK,
        "Chin-Up" to MuscleGroup.BACK,
        "Barbell Row" to MuscleGroup.BACK,
        "Pendlay Row" to MuscleGroup.BACK,
        "T-Bar Row" to MuscleGroup.BACK,
        "Dumbbell Row" to MuscleGroup.BACK,
        "Lat Pulldown" to MuscleGroup.BACK,
        "Seated Cable Row" to MuscleGroup.BACK,
        "Straight-Arm Pulldown" to MuscleGroup.BACK,
        "Good Morning" to MuscleGroup.BACK,
        "Hyperextension" to MuscleGroup.BACK,

        "Back Squat" to MuscleGroup.LEGS,
        "Front Squat" to MuscleGroup.LEGS,
        "Goblet Squat" to MuscleGroup.LEGS,
        "Romanian Deadlift" to MuscleGroup.LEGS,
        "Leg Press" to MuscleGroup.LEGS,
        "Walking Lunge" to MuscleGroup.LEGS,
        "Bulgarian Split Squat" to MuscleGroup.LEGS,
        "Leg Curl" to MuscleGroup.LEGS,
        "Leg Extension" to MuscleGroup.LEGS,
        "Hip Thrust" to MuscleGroup.LEGS,
        "Calf Raise" to MuscleGroup.LEGS,
        "Seated Calf Raise" to MuscleGroup.LEGS,
        "Hack Squat" to MuscleGroup.LEGS,

        "Overhead Press" to MuscleGroup.SHOULDERS,
        "Arnold Press" to MuscleGroup.SHOULDERS,
        "Dumbbell Shoulder Press" to MuscleGroup.SHOULDERS,
        "Lateral Raise" to MuscleGroup.SHOULDERS,
        "Front Raise" to MuscleGroup.SHOULDERS,
        "Rear Delt Fly" to MuscleGroup.SHOULDERS,
        "Face Pull" to MuscleGroup.SHOULDERS,
        "Upright Row" to MuscleGroup.SHOULDERS,
        "Shrug" to MuscleGroup.SHOULDERS,

        "Barbell Curl" to MuscleGroup.ARMS,
        "Dumbbell Curl" to MuscleGroup.ARMS,
        "Dumbbell Hammer Curl" to MuscleGroup.ARMS,
        "Preacher Curl" to MuscleGroup.ARMS,
        "Concentration Curl" to MuscleGroup.ARMS,
        "Cable Curl" to MuscleGroup.ARMS,
        "Triceps Pushdown" to MuscleGroup.ARMS,
        "Overhead Triceps Extension" to MuscleGroup.ARMS,
        "Skull Crusher" to MuscleGroup.ARMS,
        "Close-Grip Bench Press" to MuscleGroup.ARMS,
        "Dip" to MuscleGroup.ARMS,
        "Wrist Curl" to MuscleGroup.ARMS,

        "Crunch" to MuscleGroup.CORE,
        "Sit-Up" to MuscleGroup.CORE,
        "Cable Crunch" to MuscleGroup.CORE,
        "Hanging Leg Raise" to MuscleGroup.CORE,
        "Hanging Knee Raise" to MuscleGroup.CORE,
        "Lying Leg Raise" to MuscleGroup.CORE,
        "Russian Twist" to MuscleGroup.CORE,
        "Ab Wheel Rollout" to MuscleGroup.CORE,
        "Woodchopper" to MuscleGroup.CORE,
        "Decline Sit-Up" to MuscleGroup.CORE,
        "Sit-Up Twist" to MuscleGroup.CORE,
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
