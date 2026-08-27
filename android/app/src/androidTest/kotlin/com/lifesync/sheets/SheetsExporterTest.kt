package com.lifesync.sheets

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lifesync.data.DailySummary
import com.lifesync.data.EntryType
import com.lifesync.data.Meal
import com.lifesync.data.ParseStatus
import com.lifesync.data.RawEntry
import com.lifesync.data.StreakCalculator
import com.lifesync.data.Workout
import java.security.KeyPairGenerator
import java.time.Instant
import java.time.LocalDate
import java.util.Base64
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SheetsExporterTest {
    private lateinit var server: MockWebServer
    private lateinit var exporter: SheetsExporter
    private lateinit var auth: ServiceAccountAuth

    private val loggedAt: Instant = Instant.parse("2026-08-27T08:00:00Z")

    private companion object {
        val keyPair: java.security.KeyPair =
            KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        // First response is always the token exchange.
        server.enqueue(tokenResponse())
        auth = ServiceAccountAuth(serviceAccountJson())
        exporter = SheetsExporter(
            SheetsApi("sheet-id", auth, server.url("/v4/spreadsheets/").toString()),
        )
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun createsMissingTabAndWritesHeaderBeforeAppending() {
        enqueueTabs()
        server.enqueue(ok())  // createTab
        server.enqueue(ok())  // header write
        server.enqueue(ok())  // append

        exporter.exportRawEntries(listOf(entry("key-1", EntryType.FOOD, "2 eggs and toast")))

        server.takeRequest() // token
        assertTrue(server.takeRequest().path!!.contains("fields=sheets.properties.title"))

        val create = server.takeRequest()
        assertTrue(create.path!!.contains(":batchUpdate"))
        assertTrue(create.body.readUtf8().contains("\"title\":\"Raw Entries\""))

        val header = server.takeRequest().body.readUtf8()
        assertTrue("header row must be written first", header.contains("idempotency_key"))

        val append = server.takeRequest()
        assertTrue(append.path!!.contains(":append"))
        val values = JSONObject(append.body.readUtf8()).getJSONArray("values").getJSONArray(0)
        assertEquals("key-1", values.getString(0))
        assertEquals("food", values.getString(1))
        assertEquals("2 eggs and toast", values.getString(2))
        assertEquals("parse state is no longer exported", 4, values.length())
    }

    @Test
    fun existingTabIsNotRecreated() {
        enqueueTabs(TabSchemas.RAW_ENTRIES)
        server.enqueue(ok()) // append only

        exporter.exportRawEntries(listOf(entry("key-1", EntryType.FOOD, "eggs")))

        server.takeRequest() // token
        server.takeRequest() // tab list
        assertTrue(server.takeRequest().path!!.contains(":append"))
        assertEquals("no extra calls expected", 3, server.requestCount)
    }

    @Test
    fun emptyExportMakesNoCallsAtAll() {
        exporter.exportRawEntries(emptyList())

        assertEquals(0, server.requestCount)
    }

    @Test
    fun dailySummaryAppendsANewDate() {
        enqueueTabs(TabSchemas.DAILY_SUMMARY)
        server.enqueue(valuesResponse(listOf(TabSchemas.DAILY_SUMMARY_HEADER)))
        server.enqueue(ok()) // append

        exporter.exportDailySummary(listOf(summary(LocalDate.of(2026, 8, 27), 2100)))

        server.takeRequest() // token
        server.takeRequest() // tab list
        assertTrue(server.takeRequest().path!!.contains("values/"))
        val append = server.takeRequest()
        assertTrue(append.path!!.contains(":append"))
        val row = JSONObject(append.body.readUtf8()).getJSONArray("values").getJSONArray(0)
        assertEquals("2026-08-27", row.getString(0))
        assertEquals("2100", row.getString(1))
        assertEquals("TRUE", row.getString(5))
    }

    /** Re-running an export must not rewrite rows that haven't changed. */
    @Test
    fun dailySummaryReRunIsANoOp() {
        enqueueTabs(TabSchemas.DAILY_SUMMARY)
        server.enqueue(
            valuesResponse(
                listOf(
                    TabSchemas.DAILY_SUMMARY_HEADER,
                    TabSchemas.dailySummaryRow(summary(LocalDate.of(2026, 8, 27), 2100)),
                ),
            ),
        )

        exporter.exportDailySummary(listOf(summary(LocalDate.of(2026, 8, 27), 2100)))

        // token + tab list + read, and nothing more.
        assertEquals(3, server.requestCount)
    }

    @Test
    fun dailySummaryUpdatesAChangedDayInPlace() {
        enqueueTabs(TabSchemas.DAILY_SUMMARY)
        server.enqueue(
            valuesResponse(
                listOf(
                    TabSchemas.DAILY_SUMMARY_HEADER,
                    TabSchemas.dailySummaryRow(summary(LocalDate.of(2026, 8, 27), 2100)),
                ),
            ),
        )
        server.enqueue(ok()) // batchUpdate

        exporter.exportDailySummary(listOf(summary(LocalDate.of(2026, 8, 27), 2400)))

        repeat(3) { server.takeRequest() }
        val update = server.takeRequest()
        assertTrue(update.path!!.contains("values:batchUpdate"))
        val body = JSONObject(update.body.readUtf8())
        assertEquals(
            "${TabSchemas.DAILY_SUMMARY}!A2:G2",
            body.getJSONArray("data").getJSONObject(0).getString("range"),
        )
    }

    /** The tab that actually broke: the totals read is a GET on the range. */
    @Test
    fun dailyTotalsReadUsesASingleEncodedRange() {
        enqueueTabs(TabSchemas.DAILY_SUMMARY)
        server.enqueue(valuesResponse(listOf(TabSchemas.DAILY_SUMMARY_HEADER)))
        server.enqueue(ok())

        exporter.exportDailySummary(listOf(summary(LocalDate.of(2026, 8, 27), 2100)))

        server.takeRequest() // token
        server.takeRequest() // tab list
        val readPath = server.takeRequest().path!!

        assertTrue("double-encoded: $readPath", !readPath.contains("%2520"))
        assertEquals(
            TabSchemas.DAILY_SUMMARY,
            java.net.URLDecoder.decode(readPath.substringAfter("values/"), "UTF-8"),
        )
    }

    @Test
    fun streaksAreClearedThenRewritten() {
        enqueueTabs(TabSchemas.STREAKS)
        server.enqueue(ok()) // clear
        server.enqueue(ok()) // write

        exporter.exportStreaks(
            StreakCalculator.StreakState(4, 9, LocalDate.of(2026, 8, 27)),
            StreakCalculator.StreakState(2, 6, LocalDate.of(2026, 8, 26)),
        )

        server.takeRequest() // token
        server.takeRequest() // tab list
        assertTrue(server.takeRequest().path!!.contains(":clear"))

        val write = server.takeRequest()
        val values = JSONObject(write.body.readUtf8()).getJSONArray("values")
        assertEquals("header plus two streak rows", 3, values.length())
        assertEquals("food", values.getJSONArray(1).getString(0))
        assertEquals("4", values.getJSONArray(1).getString(1))
        assertEquals("workout", values.getJSONArray(2).getString(0))
    }

    /** Extracted rows join back to raw_entries by key, not by local row id. */
    @Test
    fun parsedRowsCarryTheParentIdempotencyKey() {
        enqueueTabs(TabSchemas.MEALS)
        server.enqueue(ok())

        exporter.exportMeals(listOf(meal(rawEntryId = 7)), mapOf(7L to "key-meal"))

        server.takeRequest() // token
        server.takeRequest() // tab list
        val row = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("values").getJSONArray(0)
        assertEquals("key-meal", row.getString(0))
        assertEquals("320", row.getString(2))
    }

    /**
     * Regression: tab names go into the path raw and are percent-encoded once
     * by OkHttp. Pre-encoding produced %2520, which Google decoded to the
     * literal text "Daily%20Totals" and rejected with "Unable to parse range".
     * Every tab whose name contains a space failed in production.
     */
    @Test
    fun spacedTabNameIsEncodedExactlyOnce() {
        enqueueTabs(TabSchemas.RAW_ENTRIES)
        server.enqueue(ok())

        exporter.exportRawEntries(listOf(entry("key-1", EntryType.FOOD, "eggs")))

        server.takeRequest() // token
        server.takeRequest() // tab list
        val path = server.takeRequest().path!!

        assertTrue("double-encoded: $path", !path.contains("%2520"))
        assertEquals(
            "${TabSchemas.RAW_ENTRIES}:append",
            java.net.URLDecoder.decode(path.substringAfter("values/").substringBefore("?"), "UTF-8"),
        )
    }

    /** A stale token must be dropped so the next run re-mints rather than replaying it. */
    @Test
    fun unauthorizedInvalidatesTheCachedToken() {
        enqueueTabs(TabSchemas.RAW_ENTRIES)
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"expired"}"""))
        server.enqueue(tokenResponse("second-token"))
        server.enqueue(ok())

        assertThrows(SheetsAuthError::class.java) {
            exporter.exportRawEntries(listOf(entry("key-1", EntryType.FOOD, "eggs")))
        }

        assertEquals("second-token", auth.accessToken())
    }

    @Test
    fun httpFailureSurfacesAsSheetsAuthError() {
        enqueueTabs(TabSchemas.RAW_ENTRIES)
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))

        val error = assertThrows(SheetsAuthError::class.java) {
            exporter.exportRawEntries(listOf(entry("key-1", EntryType.FOOD, "eggs")))
        }
        assertTrue(error.message!!.contains("500"))
    }

    private fun enqueueTabs(vararg titles: String) {
        val sheets = titles.joinToString(",") { """{"properties":{"title":"$it"}}""" }
        server.enqueue(MockResponse().setBody("""{"sheets":[$sheets]}"""))
    }

    private fun ok() = MockResponse().setBody("{}")

    private fun valuesResponse(rows: List<List<String>>): MockResponse {
        val values = rows.joinToString(",") { row -> row.joinToString(",", "[", "]") { "\"$it\"" } }
        return MockResponse().setBody("""{"values":[$values]}""")
    }

    private fun tokenResponse(token: String = "ya29.test") = MockResponse().setBody(
        JSONObject().put("access_token", token).put("expires_in", 3600).toString(),
    )

    private fun serviceAccountJson() = JSONObject()
        .put("client_email", "lifesync@test.iam.gserviceaccount.com")
        .put("private_key", pem())
        .put("token_uri", server.url("/token").toString())
        .toString()

    private fun pem(): String {
        val body = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(keyPair.private.encoded)
        return "-----BEGIN PRIVATE KEY-----\n$body\n-----END PRIVATE KEY-----\n"
    }

    private fun entry(key: String, type: EntryType, text: String?) = RawEntry(
        idempotencyKey = key,
        entryType = type,
        rawText = text,
        loggedAt = loggedAt,
        parseStatus = ParseStatus.PENDING,
    )

    private fun meal(rawEntryId: Long) = Meal(
        rawEntryId = rawEntryId,
        description = "2 eggs and toast",
        calories = 320,
        proteinG = 18.5,
        carbsG = 26.0,
        fatG = 14.2,
        loggedAt = loggedAt,
    )

    private fun workout(rawEntryId: Long) = Workout(
        rawEntryId = rawEntryId,
        exercise = "squat",
        sets = 3,
        reps = 8,
        weightKg = 80.0,
        durationMin = 0.0,
        loggedAt = loggedAt,
    )

    private fun summary(date: LocalDate, calories: Int) = DailySummary(
        date = date,
        totalCalories = calories,
        totalProteinG = 110.0,
        workoutCount = 1,
        restDay = false,
        foodStreakDay = true,
        workoutStreakDay = true,
    )
}
