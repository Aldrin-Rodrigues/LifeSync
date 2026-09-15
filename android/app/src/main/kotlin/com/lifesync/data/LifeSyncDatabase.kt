package com.lifesync.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        RawEntry::class,
        Meal::class,
        Exercise::class,
        Routine::class,
        RoutineExercise::class,
        WorkoutSession::class,
        SessionExercise::class,
        SetEntry::class,
        BodyWeightEntry::class,
    ],
    version = 6,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class LifeSyncDatabase : RoomDatabase() {
    abstract fun rawEntryDao(): RawEntryDao
    abstract fun mealDao(): MealDao
    abstract fun exerciseDao(): ExerciseDao
    abstract fun routineDao(): RoutineDao
    abstract fun routineExerciseDao(): RoutineExerciseDao
    abstract fun workoutSessionDao(): WorkoutSessionDao
    abstract fun sessionExerciseDao(): SessionExerciseDao
    abstract fun setEntryDao(): SetEntryDao
    abstract fun bodyWeightDao(): BodyWeightDao

    companion object {
        @Volatile private var instance: LifeSyncDatabase? = null

        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE raw_entries ADD COLUMN mealType TEXT")
            }
        }

        // Adds the on-device parse pipeline: meals/workouts tables plus the
        // parse-state and export-watermark columns on raw_entries. Existing
        // rows default to PENDING, so anything logged under the laptop
        // architecture gets picked up and parsed by the first reconcile.
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE raw_entries ADD COLUMN photoUri TEXT")
                db.execSQL(
                    "ALTER TABLE raw_entries ADD COLUMN parseStatus TEXT NOT NULL DEFAULT 'pending'",
                )
                db.execSQL("ALTER TABLE raw_entries ADD COLUMN parseError TEXT")
                db.execSQL("ALTER TABLE raw_entries ADD COLUMN rawExportedAt INTEGER")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS meals (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        rawEntryId INTEGER NOT NULL,
                        description TEXT NOT NULL,
                        calories INTEGER NOT NULL,
                        proteinG REAL NOT NULL,
                        carbsG REAL NOT NULL,
                        fatG REAL NOT NULL,
                        loggedAt INTEGER NOT NULL,
                        exportedAt INTEGER,
                        FOREIGN KEY(rawEntryId) REFERENCES raw_entries(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_meals_rawEntryId ON meals(rawEntryId)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS workouts (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        rawEntryId INTEGER NOT NULL,
                        exercise TEXT NOT NULL,
                        sets INTEGER NOT NULL,
                        reps INTEGER NOT NULL,
                        weightKg REAL NOT NULL,
                        durationMin REAL NOT NULL,
                        loggedAt INTEGER NOT NULL,
                        exportedAt INTEGER,
                        FOREIGN KEY(rawEntryId) REFERENCES raw_entries(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_workouts_rawEntryId ON workouts(rawEntryId)",
                )
            }
        }

        // Replaces the Gemini workout extraction path with the structured
        // tracker (architecture.md §2.7). Four things, one transaction:
        // create the six tables, seed the library, retire any workout row
        // still waiting on an extractor that no longer exists, and drop the
        // table those extractions used to land in.
        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS exercises (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        muscleGroup TEXT NOT NULL,
                        isSeeded INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_exercises_name ON exercises(name)",
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS routines (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        sortOrder INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS routine_exercises (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        routineId INTEGER NOT NULL,
                        exerciseId INTEGER NOT NULL,
                        orderInRoutine INTEGER NOT NULL,
                        targetSets INTEGER NOT NULL,
                        FOREIGN KEY(routineId) REFERENCES routines(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(exerciseId) REFERENCES exercises(id)
                            ON UPDATE NO ACTION ON DELETE RESTRICT
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_routine_exercises_routineId " +
                        "ON routine_exercises(routineId)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_routine_exercises_exerciseId " +
                        "ON routine_exercises(exerciseId)",
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS workout_sessions (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        routineId INTEGER,
                        rawEntryId INTEGER NOT NULL,
                        startedAt INTEGER NOT NULL,
                        endedAt INTEGER,
                        exportedAt INTEGER,
                        FOREIGN KEY(routineId) REFERENCES routines(id)
                            ON UPDATE NO ACTION ON DELETE SET NULL,
                        FOREIGN KEY(rawEntryId) REFERENCES raw_entries(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_workout_sessions_routineId " +
                        "ON workout_sessions(routineId)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_workout_sessions_rawEntryId " +
                        "ON workout_sessions(rawEntryId)",
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS session_exercises (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        sessionId INTEGER NOT NULL,
                        exerciseId INTEGER NOT NULL,
                        orderInSession INTEGER NOT NULL,
                        targetSets INTEGER NOT NULL,
                        FOREIGN KEY(sessionId) REFERENCES workout_sessions(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(exerciseId) REFERENCES exercises(id)
                            ON UPDATE NO ACTION ON DELETE RESTRICT
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_session_exercises_sessionId " +
                        "ON session_exercises(sessionId)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_session_exercises_exerciseId " +
                        "ON session_exercises(exerciseId)",
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS set_entries (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        sessionExerciseId INTEGER NOT NULL,
                        setNumber INTEGER NOT NULL,
                        weightKg REAL,
                        reps INTEGER NOT NULL,
                        completedAt INTEGER NOT NULL,
                        FOREIGN KEY(sessionExerciseId) REFERENCES session_exercises(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "index_set_entries_sessionExerciseId_setNumber " +
                        "ON set_entries(sessionExerciseId, setNumber)",
                )

                ExerciseSeed.seed(db)

                // Without this, getPending() keeps returning workout rows that
                // parse() can no longer classify — the extractor branch is
                // gone. Failed-with-a-reason stays queryable and honest; a row
                // the worker silently can't handle does not.
                db.execSQL(
                    """
                    UPDATE raw_entries
                    SET parseStatus = 'failed', parseError = 'Workout extraction retired'
                    WHERE entryType = 'workout' AND parseStatus = 'pending'
                    """.trimIndent(),
                )

                db.execSQL("DROP TABLE IF EXISTS workouts")
            }
        }

        // Adds body-weight logging (architecture.md §2.8). sessionId is
        // nullable and SET_NULL on delete: only an active session can be
        // deleted (§5), and a weight already logged against it must outlive
        // that discard.
        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS body_weight_entries (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        idempotencyKey TEXT NOT NULL,
                        weightKg REAL NOT NULL,
                        loggedAt INTEGER NOT NULL,
                        sessionId INTEGER,
                        exportedAt INTEGER,
                        FOREIGN KEY(sessionId) REFERENCES workout_sessions(id)
                            ON UPDATE NO ACTION ON DELETE SET NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_body_weight_entries_idempotencyKey " +
                        "ON body_weight_entries(idempotencyKey)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_body_weight_entries_sessionId " +
                        "ON body_weight_entries(sessionId)",
                )
            }
        }

        // Expands the exercise library (adds MuscleGroup.CORE and fills out
        // the other groups). INSERT OR IGNORE means re-running the seed over
        // an existing library adds only the new rows.
        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ExerciseSeed.seed(db)
            }
        }

        /**
         * Seeds a database created from scratch — a fresh install, a restore,
         * or connectedAndroidTest, which wipes app data on every run. The
         * migration path seeds separately; both call [ExerciseSeed] so the two
         * can't drift.
         */
        private val SEED_CALLBACK = object : RoomDatabase.Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                ExerciseSeed.seed(db)
            }
        }

        /**
         * The one place migrations and the seed callback are wired up. Tests
         * build through this rather than assembling their own builder, so a
         * callback that production forgot can't pass a test that remembered it.
         */
        internal fun builder(context: Context, name: String) =
            Room.databaseBuilder(context.applicationContext, LifeSyncDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .addCallback(SEED_CALLBACK)

        fun getInstance(context: Context): LifeSyncDatabase =
            instance ?: synchronized(this) {
                instance ?: builder(context, "lifesync.db").build().also { instance = it }
            }
    }
}
