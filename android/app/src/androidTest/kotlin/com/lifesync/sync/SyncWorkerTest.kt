package com.lifesync.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.lifesync.data.EntryType
import com.lifesync.data.LifeSyncDatabase
import com.lifesync.data.RawEntry
import com.lifesync.security.CredentialStore
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncWorkerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = LifeSyncDatabase.getInstance(context)
    private val dao = db.rawEntryDao()
    private val credentials = CredentialStore(context)
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        db.clearAllTables()
        server = MockWebServer()
        server.start()
        credentials.serverUrl = server.url("/").toString()
        credentials.token = "test-token"
    }

    @After
    fun tearDown() {
        try {
            server.shutdown()
        } catch (e: java.io.IOException) {
            // Already shut down by a test that simulates the laptop going offline.
        }
    }

    @Test
    fun syncsUnsyncedEntryAndMarksItSynced() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":1,"created":true}"""))

        dao.insert(
            RawEntry(
                idempotencyKey = "55555555-5555-5555-5555-555555555555",
                entryType = EntryType.FOOD,
                rawText = "chicken and rice",
                loggedAt = Instant.parse("2026-08-20T12:00:00Z"),
            ),
        )

        val worker = TestListenableWorkerBuilder<SyncWorker>(context).build()
        val result = worker.startWork().get()

        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue(dao.getUnsynced().isEmpty())

        val request = server.takeRequest()
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals("55555555-5555-5555-5555-555555555555", body.getString("idempotency_key"))
        assertEquals("food", body.getString("entry_type"))
        assertEquals("chicken and rice", body.getString("raw_text"))
    }

    @Test
    fun retriesWhenServerUnreachable() = runBlocking {
        // Shutting the server down before the request simulates the laptop
        // being off/asleep — the worker must not crash, and the row must
        // stay unsynced so a later retry can pick it up.
        server.shutdown()

        dao.insert(
            RawEntry(
                idempotencyKey = "66666666-6666-6666-6666-666666666666",
                entryType = EntryType.WORKOUT,
                rawText = "5k run",
                loggedAt = Instant.parse("2026-08-20T12:00:00Z"),
            ),
        )

        val worker = TestListenableWorkerBuilder<SyncWorker>(context).build()
        val result = worker.startWork().get()

        assertEquals(ListenableWorker.Result.retry(), result)
        assertEquals(1, dao.getUnsynced().size)
    }
}
