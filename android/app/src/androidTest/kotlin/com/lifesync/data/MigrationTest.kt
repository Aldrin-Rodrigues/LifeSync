package com.lifesync.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lifesync.data.LifeSyncDatabase.Companion.MIGRATION_1_2
import com.lifesync.data.LifeSyncDatabase.Companion.MIGRATION_2_3
import com.lifesync.data.LifeSyncDatabase.Companion.MIGRATION_3_4
import com.lifesync.data.LifeSyncDatabase.Companion.MIGRATION_4_5
import com.lifesync.data.LifeSyncDatabase.Companion.MIGRATION_5_6
import org.junit.Assert.assertEquals
import org.junit.Assert.assertEquals as assertEq
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.runBlocking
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

    // ── v3 -> v4: the workout tracker (architecture.md §2.7) ────────────────

    /**
     * The migration that matters most: it runs on a phone that already holds
     * real data. `onCreate` never fires there, so if the seed didn't run here
     * the exercise library would be empty on the one device in existence.
     */
    @Test
    fun migrate3To4SeedsTheExerciseLibrary() {
        helper.createDatabase(TEST_DB, 3).close()

        val db = helper.runMigrationsAndValidate(TEST_DB, 4, true, MIGRATION_3_4)

        db.query("SELECT COUNT(*) FROM exercises").use {
            it.moveToFirst()
            assertEquals(ExerciseSeed.EXERCISES.size, it.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM exercises WHERE isSeeded = 1").use {
            it.moveToFirst()
            assertEquals("every seeded row must be marked as such", ExerciseSeed.EXERCISES.size, it.getInt(0))
        }
    }

    /**
     * Once the extractor branch is gone, getPending() would keep returning
     * these rows to a parse() that can no longer classify them. Failed with a
     * reason stays queryable; a row the worker silently can't handle does not.
     */
    @Test
    fun migrate3To4RetiresPendingWorkoutRows() {
        helper.createDatabase(TEST_DB, 3).use { db ->
            db.execSQL(
                "INSERT INTO raw_entries (idempotencyKey, entryType, rawText, loggedAt, synced, parseStatus) " +
                    "VALUES ('w-pending', 'workout', '3x8 squats', 1756296000000, 0, 'pending')",
            )
            db.execSQL(
                "INSERT INTO raw_entries (idempotencyKey, entryType, rawText, loggedAt, synced, parseStatus) " +
                    "VALUES ('w-parsed', 'workout', 'bench 5x5', 1756296000000, 0, 'parsed')",
            )
            db.execSQL(
                "INSERT INTO raw_entries (idempotencyKey, entryType, rawText, loggedAt, synced, parseStatus) " +
                    "VALUES ('f-pending', 'food', 'dal and rice', 1756296000000, 0, 'pending')",
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 4, true, MIGRATION_3_4)

        db.query("SELECT idempotencyKey, parseStatus, parseError FROM raw_entries ORDER BY id").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("w-pending", cursor.getString(0))
            assertEquals("failed", cursor.getString(1))
            assertEquals("Workout extraction retired", cursor.getString(2))

            assertTrue(cursor.moveToNext())
            assertEquals("an already-parsed workout must not be touched", "parsed", cursor.getString(1))

            assertTrue(cursor.moveToNext())
            assertEquals("food must keep parsing", "pending", cursor.getString(1))
            assertTrue(cursor.isNull(2))
        }
    }

    @Test
    fun migrate3To4DropsTheWorkoutsTable() {
        helper.createDatabase(TEST_DB, 3).close()

        val db = helper.runMigrationsAndValidate(TEST_DB, 4, true, MIGRATION_3_4)

        db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'workouts'").use {
            assertEquals("the workouts table should be gone", 0, it.count)
        }
    }

    /** raw_entries and meals are irreplaceable; the workout refactor must not touch them. */
    @Test
    fun migrate3To4PreservesFoodData() {
        helper.createDatabase(TEST_DB, 3).use { db ->
            db.execSQL(
                "INSERT INTO raw_entries (idempotencyKey, entryType, rawText, loggedAt, synced, parseStatus) " +
                    "VALUES ('key-1', 'food', '2 eggs and toast', 1756296000000, 1, 'parsed')",
            )
            db.execSQL(
                "INSERT INTO meals (rawEntryId, description, calories, proteinG, carbsG, fatG, loggedAt) " +
                    "VALUES (1, '2 eggs and toast', 320, 18.5, 26.0, 14.2, 1756296000000)",
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 4, true, MIGRATION_3_4)

        db.query("SELECT rawText FROM raw_entries").use {
            assertTrue(it.moveToFirst())
            assertEquals("2 eggs and toast", it.getString(0))
        }
        db.query("SELECT calories FROM meals").use {
            assertTrue(it.moveToFirst())
            assertEquals(320, it.getInt(0))
        }
    }

    // ── v5 -> v6: expanded exercise library (adds MuscleGroup.CORE) ─────────

    /**
     * Re-running the seed on an already-populated library must add the new
     * rows and touch nothing else — `INSERT OR IGNORE` against the unique
     * index on `name` is what makes that safe.
     */
    @Test
    fun migrate5To6AddsNewExercisesWithoutDuplicating() {
        helper.createDatabase(TEST_DB, 3).close()
        helper.runMigrationsAndValidate(TEST_DB, 4, true, MIGRATION_3_4).close()
        helper.runMigrationsAndValidate(TEST_DB, 5, true, MIGRATION_4_5).close()

        val db = helper.runMigrationsAndValidate(TEST_DB, 6, true, MIGRATION_5_6)

        db.query("SELECT COUNT(*) FROM exercises").use {
            it.moveToFirst()
            assertEquals(ExerciseSeed.EXERCISES.size, it.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM exercises WHERE muscleGroup = 'core'").use {
            it.moveToFirst()
            assertTrue(it.getInt(0) > 0)
        }
        db.query("SELECT COUNT(DISTINCT name) FROM exercises").use {
            it.moveToFirst()
            assertEquals(ExerciseSeed.EXERCISES.size, it.getInt(0))
        }
    }

    /**
     * The upgrade path and the fresh-install path seed from the same function,
     * so they cannot drift — but only a test proves the callback is actually
     * wired to it. connectedAndroidTest wipes app data, so the fresh path is
     * the one that runs on every test device.
     */
    @Test
    fun freshInstallSeedsTheSameLibraryAsTheMigration() {
        val migrated = helper.createDatabase(TEST_DB, 3).let {
            it.close()
            helper.runMigrationsAndValidate(TEST_DB, 4, true, MIGRATION_3_4).close()
            helper.runMigrationsAndValidate(TEST_DB, 5, true, MIGRATION_4_5).close()
            helper.runMigrationsAndValidate(TEST_DB, 6, true, MIGRATION_5_6)
        }
        val fromMigration = namesIn(migrated)

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("fresh-seed-test.db")
        // Through the production builder, so this covers the callback wiring
        // and not just ExerciseSeed itself.
        val fresh = LifeSyncDatabase.builder(context, "fresh-seed-test.db").build()
        try {
            val fromCallback = runBlocking { fresh.exerciseDao().getAll() }.map { it.name }
            assertEq(fromMigration, fromCallback)
        } finally {
            fresh.close()
            context.deleteDatabase("fresh-seed-test.db")
        }
    }

    // ── v4 -> v5: body-weight logging (architecture.md §2.8) ────────────────

    @Test
    fun migrate4To5CreatesEmptyBodyWeightTable() {
        helper.createDatabase(TEST_DB, 4).close()

        val db = helper.runMigrationsAndValidate(TEST_DB, 5, true, MIGRATION_4_5)

        db.query("SELECT COUNT(*) FROM body_weight_entries").use {
            it.moveToFirst()
            assertEquals(0, it.getInt(0))
        }
    }

    /** A weight logged against a session that is later discarded must survive, orphaned. */
    @Test
    fun migrate4To5NullsSessionIdWhenTheSessionIsDeleted() {
        helper.createDatabase(TEST_DB, 4).use { db ->
            db.execSQL(
                "INSERT INTO raw_entries (idempotencyKey, entryType, rawText, loggedAt, synced, parseStatus) " +
                    "VALUES ('w-1', 'workout', 'Push Day (in progress)', 1756296000000, 0, 'parsed')",
            )
            db.execSQL(
                "INSERT INTO workout_sessions (routineId, rawEntryId, startedAt) VALUES (NULL, 1, 1756296000000)",
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 5, true, MIGRATION_4_5)
        db.execSQL(
            "INSERT INTO body_weight_entries (idempotencyKey, weightKg, loggedAt, sessionId) " +
                "VALUES ('bw-1', 82.4, 1756296000000, 1)",
        )

        db.execSQL("DELETE FROM workout_sessions WHERE id = 1")

        db.query("SELECT weightKg, sessionId FROM body_weight_entries").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(82.4, cursor.getDouble(0), 0.001)
            assertTrue("sessionId should be nulled, not the row deleted", cursor.isNull(1))
        }
    }

    private fun namesIn(db: androidx.sqlite.db.SupportSQLiteDatabase): List<String> =
        db.query("SELECT name FROM exercises ORDER BY muscleGroup, name").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }
}
