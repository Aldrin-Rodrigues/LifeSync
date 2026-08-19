package com.lifesync.data

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RawEntryDaoTest {
    private lateinit var db: LifeSyncDatabase
    private lateinit var dao: RawEntryDao

    @Before
    fun createDb() {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, LifeSyncDatabase::class.java).build()
        dao = db.rawEntryDao()
    }

    @After
    fun closeDb() {
        db.close()
    }

    @Test
    fun insertAndReadRoundTrips() = runBlocking {
        val entry = RawEntry(
            idempotencyKey = "11111111-1111-1111-1111-111111111111",
            entryType = EntryType.FOOD,
            rawText = "2 eggs and toast",
            loggedAt = Instant.parse("2026-08-19T08:00:00Z"),
        )
        dao.insert(entry)

        val stored = dao.getAll()
        assertEquals(1, stored.size)
        assertEquals(entry.idempotencyKey, stored[0].idempotencyKey)
        assertEquals(entry.entryType, stored[0].entryType)
        assertEquals(entry.rawText, stored[0].rawText)
        assertEquals(entry.loggedAt, stored[0].loggedAt)
        assertEquals(false, stored[0].synced)
    }

    @Test
    fun duplicateIdempotencyKeyIsRejected() = runBlocking {
        val key = "22222222-2222-2222-2222-222222222222"
        dao.insert(
            RawEntry(idempotencyKey = key, entryType = EntryType.REST, rawText = null, loggedAt = Instant.now()),
        )

        var threw = false
        try {
            dao.insert(
                RawEntry(idempotencyKey = key, entryType = EntryType.REST, rawText = null, loggedAt = Instant.now()),
            )
        } catch (e: android.database.sqlite.SQLiteConstraintException) {
            threw = true
        }

        assertTrue("expected a unique-constraint violation on the second insert", threw)
        assertEquals(1, dao.getAll().size)
    }

    @Test
    fun getUnsyncedReturnsOnlyRowsNotYetSynced() = runBlocking {
        dao.insert(
            RawEntry(
                idempotencyKey = "33333333-3333-3333-3333-333333333333",
                entryType = EntryType.WORKOUT,
                rawText = "squats",
                loggedAt = Instant.now(),
                synced = true,
            ),
        )
        dao.insert(
            RawEntry(
                idempotencyKey = "44444444-4444-4444-4444-444444444444",
                entryType = EntryType.WORKOUT,
                rawText = "lunges",
                loggedAt = Instant.now(),
                synced = false,
            ),
        )

        val unsynced = dao.getUnsynced()
        assertEquals(1, unsynced.size)
        assertEquals("44444444-4444-4444-4444-444444444444", unsynced[0].idempotencyKey)
    }
}
