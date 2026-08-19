package com.lifesync.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [RawEntry::class], version = 2, exportSchema = true)
@TypeConverters(Converters::class)
abstract class LifeSyncDatabase : RoomDatabase() {
    abstract fun rawEntryDao(): RawEntryDao

    companion object {
        @Volatile private var instance: LifeSyncDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE raw_entries ADD COLUMN mealType TEXT")
            }
        }

        fun getInstance(context: Context): LifeSyncDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LifeSyncDatabase::class.java,
                    "lifesync.db",
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
    }
}
