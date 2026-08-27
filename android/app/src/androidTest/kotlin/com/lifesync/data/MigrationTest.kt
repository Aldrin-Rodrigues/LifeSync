package com.lifesync.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lifesync.data.LifeSyncDatabase.Companion.MIGRATION_1_2
import com.lifesync.data.LifeSyncDatabase.Companion.MIGRATION_2_3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TEST_DB = "migration-test.db"

@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        LifeSyncDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    /**
     * The migration runs against real logged entries, so the assertion that
     * matters is that nothing is lost — a wipe-and-recreate would also "pass"
     * a schema-shape check while destroying the only copy of the data.
     */
    @Test
    fun migrate2To3PreservesExistingEntries() {
        helper.createDatabase(TEST_DB, 2).use { db ->
            db.execSQL(
                "INSERT INTO raw_entries (idempotencyKey, entryType, rawText, loggedAt, synced, mealType) " +
                    "VALUES ('key-1', 'food', '2 eggs and toast', 1756296000000, 1, 'breakfast')",
            )
            db.execSQL(
                "INSERT INTO raw_entries (idempotencyKey, entryType, rawText, loggedAt, synced, mealType) " +
                    "VALUES ('key-2', 'rest', NULL, 1756382400000, 0, NULL)",
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true, MIGRATION_2_3)

        db.query("SELECT idempotencyKey, entryType, rawText, loggedAt, synced, mealType FROM raw_entries ORDER BY id")
            .use { cursor ->
                assertEquals(2, cursor.count)

                assertTrue(cursor.moveToFirst())
                assertEquals("key-1", cursor.getString(0))
                assertEquals("food", cursor.getString(1))
                assertEquals("2 eggs and toast", cursor.getString(2))
                assertEquals(1756296000000L, cursor.getLong(3))
                assertEquals(1, cursor.getInt(4))
                assertEquals("breakfast", cursor.getString(5))

                assertTrue(cursor.moveToNext())
                assertEquals("key-2", cursor.getString(0))
                assertEquals("rest", cursor.getString(1))
                assertTrue("rawText should stay NULL for a rest entry", cursor.isNull(2))
            }
    }

    /** Pre-existing rows must become PENDING so the first reconcile parses them. */
    @Test
    fun migratedEntriesDefaultToPending() {
        helper.createDatabase(TEST_DB, 2).use { db ->
            db.execSQL(
                "INSERT INTO raw_entries (idempotencyKey, entryType, rawText, loggedAt, synced) " +
                    "VALUES ('key-1', 'food', 'dal and rice', 1756296000000, 1)",
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true, MIGRATION_2_3)

        db.query("SELECT parseStatus, parseError, photoUri, rawExportedAt FROM raw_entries").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("pending", cursor.getString(0))
            assertTrue("parseError should start empty", cursor.isNull(1))
            assertTrue("photoUri should start empty", cursor.isNull(2))
            assertTrue("rawExportedAt should start empty", cursor.isNull(3))
        }
    }

    @Test
    fun migrate2To3CreatesEmptyMealsAndWorkouts() {
        helper.createDatabase(TEST_DB, 2).close()

        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true, MIGRATION_2_3)

        db.query("SELECT COUNT(*) FROM meals").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        db.query("SELECT COUNT(*) FROM workouts").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
    }

    /** A v1 database must reach v3 through both migrations, not fall back to a wipe. */
    @Test
    fun migrate1To3ChainsBothMigrations() {
        helper.createDatabase(TEST_DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO raw_entries (idempotencyKey, entryType, rawText, loggedAt, synced) " +
                    "VALUES ('key-old', 'workout', '3x8 squats', 1756296000000, 0)",
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true, MIGRATION_1_2, MIGRATION_2_3)

        db.query("SELECT idempotencyKey, mealType, parseStatus FROM raw_entries").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("key-old", cursor.getString(0))
            assertNull(cursor.getString(1))
            assertEquals("pending", cursor.getString(2))
        }
    }
}
