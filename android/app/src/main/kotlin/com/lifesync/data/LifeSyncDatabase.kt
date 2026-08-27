package com.lifesync.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [RawEntry::class, Meal::class, Workout::class], version = 3, exportSchema = true)
@TypeConverters(Converters::class)
abstract class LifeSyncDatabase : RoomDatabase() {
    abstract fun rawEntryDao(): RawEntryDao
    abstract fun mealDao(): MealDao
    abstract fun workoutDao(): WorkoutDao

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

        fun getInstance(context: Context): LifeSyncDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LifeSyncDatabase::class.java,
                    "lifesync.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { instance = it }
            }
    }
}
