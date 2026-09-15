package com.lifesync.sync

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.lifesync.data.DailySummary
import com.lifesync.data.EntryType
import com.lifesync.data.Exercise
import com.lifesync.data.MuscleGroup
import com.lifesync.data.SessionExercise
import com.lifesync.data.SetEntry
import com.lifesync.data.WorkoutSession
import com.lifesync.data.LifeSyncDatabase
import com.lifesync.data.Meal
import com.lifesync.data.ParseStatus
import com.lifesync.data.RawEntry
import com.lifesync.data.StreakCalculator
import com.lifesync.parse.ExtractionError
import com.lifesync.parse.GeminiExtractor
import com.lifesync.security.CredentialStore
import com.lifesync.sheets.SheetsAuthError
import com.lifesync.sheets.SheetsExport
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReconcileWorkerTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = LifeSyncDatabase.getInstance(context)
    private val entries = db.rawEntryDao()
    private val credentials = CredentialStore(context)

    private lateinit var gemini: MockWebServer
    private lateinit var recorder: CallRecorder

    private val loggedAt: Instant = Instant.parse("2026-08-27T08:00:00Z")
    private val now: Instant = Instant.parse("2026-08-27T12:00:00Z")

    /** Records pass order so the raw-before-parse guarantee can be asserted. */
    class CallRecorder {
        val calls = mutableListOf<String>()
        /** Every key ever appended — a duplicate here is a duplicate row in the Sheet. */
        val exportedMealKeys = mutableListOf<String>()
        /** Every set row ever appended — duplicates here are duplicate sheet rows. */
        internal val exportedSets = mutableListOf<com.lifesync.sheets.ExportableSet>()
        var rawExportFails = false
        var mealExportFails = false
        var dailySummaryFails = false
    }

    @Before
    fun setUp() {
        db.clearAllTables()
        recorder = CallRecorder()
        gemini = MockWebServer()
        gemini.start()
        credentials.geminiApiKey = "test-key"
        credentials.sheetsServiceAccountJson = """{"stub":true}"""
        credentials.sheetsSpreadsheetId = "sheet-id"
    }

    @After
    fun tearDown() {
        gemini.shutdown()
        credentials.geminiApiKey = null
        credentials.sheetsServiceAccountJson = null
        credentials.sheetsSpreadsheetId = null
    }

    @Test
    fun exportsRawParsesThenExportsParsed() = runBlocking {
        insert(EntryType.FOOD, "2 eggs and toast")
        gemini.enqueue(mealResponse())

        val result = runWorker()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(
            listOf("exportRaw", "exportMeals", "exportDailySummary", "exportStreaks"),
            recorder.calls,
        )

        val entry = entries.getAll().single()
        assertEquals(ParseStatus.PARSED, entry.parseStatus)
        assertNull(entry.parseError)
        assertNotNull("raw row should be watermarked", entry.rawExportedAt)

        val meal = db.mealDao().getAll().single()
        assertEquals(320, meal.calories)
        assertNotNull("meal should be watermarked", meal.exportedAt)
    }

    /**
     * The load-bearing ordering guarantee: a Gemini outage must not delay the
     * raw export, because raw_text is the only irreplaceable artifact.
     */
    @Test
    fun rawIsExportedEvenWhenParsingFails() = runBlocking {
        insert(EntryType.FOOD, "2 eggs and toast")
        gemini.enqueue(MockResponse().setResponseCode(429).setBody("quota"))

        val result = runWorker()

        assertEquals("a failed parse should retry, not succeed", ListenableWorker.Result.retry(), result)
        assertTrue("raw export must run first", recorder.calls.first() == "exportRaw")

        val entry = entries.getAll().single()
        assertNotNull("raw exported despite the parse failure", entry.rawExportedAt)
        assertEquals(ParseStatus.FAILED, entry.parseStatus)
        assertTrue(entry.parseError!!.contains("429"))
    }

    /** Pass 2 must still run when Sheets is unconfigured. */
    @Test
    fun parsesWithoutSheetsCredentials() = runBlocking {
        credentials.sheetsServiceAccountJson = null
        credentials.sheetsSpreadsheetId = null
        insert(EntryType.FOOD, "2 eggs and toast")
        gemini.enqueue(mealResponse())

        val result = runWorker()

        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue("no export should be attempted", recorder.calls.isEmpty())
        assertEquals(ParseStatus.PARSED, entries.getAll().single().parseStatus)
    }

    /** Pass 1 and 3 must still run when Gemini is unconfigured. */
    @Test
    fun exportsWithoutGeminiKey() = runBlocking {
        credentials.geminiApiKey = null
        insert(EntryType.FOOD, "2 eggs and toast")

        val result = runWorker()

        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue(recorder.calls.contains("exportRaw"))

        val entry = entries.getAll().single()
        assertNotNull(entry.rawExportedAt)
        assertEquals("stays pending for a later run", ParseStatus.PENDING, entry.parseStatus)
    }

    /** Re-running must not re-export or re-parse anything. */
    @Test
    fun secondRunIsANoOp() = runBlocking {
        insert(EntryType.FOOD, "2 eggs and toast")
        gemini.enqueue(mealResponse())
        runWorker()

        recorder.calls.clear()
        val result = runWorker()

        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue("nothing left to raw-export", !recorder.calls.contains("exportRaw"))
        assertEquals("no duplicate meal", 1, db.mealDao().getAll().size)
        assertEquals(0, gemini.requestCount - 1)
    }

    /** A failed raw export must leave the row unwatermarked for the next run. */
    @Test
    fun rawExportFailureLeavesRowForRetry() = runBlocking {
        recorder.rawExportFails = true
        insert(EntryType.FOOD, "2 eggs and toast")
        gemini.enqueue(mealResponse())

        val result = runWorker()

        assertEquals(ListenableWorker.Result.retry(), result)
        assertNull("must stay unexported", entries.getAll().single().rawExportedAt)
        assertEquals("parsing still ran", ParseStatus.PARSED, entries.getAll().single().parseStatus)
    }

    /**
     * The production bug: a meal was appended, then the daily-totals step
     * threw, so the watermark was never written and every WorkManager retry
     * appended the same row again. Three identical rows reached the Sheet.
     */
    @Test
    fun laterFailureDoesNotCauseTheSameMealToBeAppendedTwice() = runBlocking {
        recorder.dailySummaryFails = true
        insert(EntryType.FOOD, "millets and chicken breast")
        gemini.enqueue(mealResponse())

        assertEquals(ListenableWorker.Result.retry(), runWorker())
        assertEquals(1, recorder.exportedMealKeys.size)

        // WorkManager retries; the meal is already in the Sheet.
        runWorker()

        assertEquals(
            "meal re-appended after a later step failed",
            1,
            recorder.exportedMealKeys.distinct().size,
        )
        assertEquals("meal appended twice", 1, recorder.exportedMealKeys.size)
    }

    /** A failed meal append must leave the row unwatermarked so it retries. */
    @Test
    fun mealExportFailureLeavesRowForRetry() = runBlocking {
        recorder.mealExportFails = true
        insert(EntryType.FOOD, "2 eggs and toast")
        gemini.enqueue(mealResponse())

        assertEquals(ListenableWorker.Result.retry(), runWorker())
        assertNull("must stay unexported", db.mealDao().getAll().single().exportedAt)
    }

    @Test
    fun restEntryIsMarkedParsedWithoutCallingGemini() = runBlocking {
        insert(EntryType.REST, null)

        val result = runWorker()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(ParseStatus.PARSED, entries.getAll().single().parseStatus)
        assertEquals("rest days have nothing to extract", 0, gemini.requestCount)
    }

    /**
     * Workouts left the extraction path (architecture.md §2.7). A workout row
     * that somehow reaches the parse pass must fail with a reason rather than
     * fall through a `when` that no longer handles it — and must never call
     * Gemini.
     */
    @Test
    fun workoutEntryIsNotExtracted() = runBlocking {
        insert(EntryType.WORKOUT, "3x8 squats at 80kg")

        runWorker()

        val entry = entries.getAll().single()
        assertEquals(ParseStatus.FAILED, entry.parseStatus)
        assertEquals("Workout extraction retired", entry.parseError)
        assertEquals("workouts must not reach Gemini", 0, gemini.requestCount)
    }

    /** A previously failed row is retried and its stale error cleared. */
    @Test
    fun failedEntryIsRetriedAndErrorCleared() = runBlocking {
        insert(EntryType.FOOD, "2 eggs and toast")
        gemini.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
        runWorker()
        assertEquals(ParseStatus.FAILED, entries.getAll().single().parseStatus)

        entries.markPendingForRetry(entries.getAll().single().id)
        gemini.enqueue(mealResponse())
        runWorker()

        val entry = entries.getAll().single()
        assertEquals(ParseStatus.PARSED, entry.parseStatus)
        assertNull("stale error must be cleared", entry.parseError)
    }

    @Test
    fun entryWithNoTextFailsWithoutCallingGemini() = runBlocking {
        entries.insert(
            RawEntry(
                idempotencyKey = UUID.randomUUID().toString(),
                entryType = EntryType.FOOD,
                rawText = null,
                loggedAt = loggedAt,
            ),
        )

        runWorker()

        assertEquals(ParseStatus.FAILED, entries.getAll().single().parseStatus)
        assertEquals(0, gemini.requestCount)
    }

    // ── Workout Sets export ─────────────────────────────────────────────────

    /**
     * A closed session exports its sets once and never again — the watermark
     * is what keeps the second run from duplicating rows in the sheet.
     */
    @Test
    fun closedSessionExportsItsSetsExactlyOnce() = runBlocking {
        val sessionId = closedSessionWithSets()

        runWorker()

        assertEquals(3, recorder.exportedSets.size)
        assertEquals(listOf(1, 2, 3), recorder.exportedSets.map { it.setNumber })
        assertEquals("Bench Press", recorder.exportedSets.first().exerciseName)
        assertNull("bodyweight must export as a blank cell, not 0", recorder.exportedSets[2].weightKg)
        assertNotNull(db.workoutSessionDao().byId(sessionId)?.exportedAt)

        recorder.exportedSets.clear()
        runWorker()
        assertTrue("a second run must append nothing", recorder.exportedSets.isEmpty())
    }

    /** An open session is not exportable, however many sets it holds. */
    @Test
    fun openSessionExportsNothing() = runBlocking {
        closedSessionWithSets(close = false)

        runWorker()

        assertTrue(recorder.exportedSets.isEmpty())
        assertTrue(
            "its placeholder raw row must be held back too",
            recorder.calls.none { it == "exportWorkoutSets" },
        )
    }

    /**
     * A session finished with nothing logged still has to be watermarked, or
     * the worker retries it on every tick forever.
     */
    @Test
    fun emptyClosedSessionIsWatermarkedWithoutAppending() = runBlocking {
        val rawEntryId = insert(EntryType.WORKOUT, "Workout (in progress)")
        val sessionId = db.workoutSessionDao().insert(
            WorkoutSession(routineId = null, rawEntryId = rawEntryId, startedAt = loggedAt),
        )
        db.workoutSessionDao().close(sessionId, loggedAt.plusSeconds(60))

        runWorker()

        assertTrue(recorder.exportedSets.isEmpty())
        assertNotNull(db.workoutSessionDao().byId(sessionId)?.exportedAt)
    }

    /** @return the session id. */
    private suspend fun closedSessionWithSets(close: Boolean = true): Long {
        val rawEntryId = insert(EntryType.WORKOUT, "Push Day (in progress)")
        val sessionId = db.workoutSessionDao().insert(
            WorkoutSession(routineId = null, rawEntryId = rawEntryId, startedAt = loggedAt),
        )
        val exerciseId = db.exerciseDao().insert(
            Exercise(name = "Bench Press", muscleGroup = MuscleGroup.CHEST),
        )
        val sessionExerciseId = db.sessionExerciseDao().insert(
            SessionExercise(sessionId = sessionId, exerciseId = exerciseId, orderInSession = 0, targetSets = 3),
        )
        db.setEntryDao().insert(SetEntry(sessionExerciseId = sessionExerciseId, setNumber = 1, weightKg = 60.0, reps = 10, completedAt = loggedAt))
        db.setEntryDao().insert(SetEntry(sessionExerciseId = sessionExerciseId, setNumber = 2, weightKg = 60.0, reps = 10, completedAt = loggedAt))
        db.setEntryDao().insert(SetEntry(sessionExerciseId = sessionExerciseId, setNumber = 3, weightKg = null, reps = 8, completedAt = loggedAt))
        if (close) db.workoutSessionDao().close(sessionId, loggedAt.plusSeconds(3600))
        return sessionId
    }

    private suspend fun insert(type: EntryType, text: String?) = entries.insert(
        RawEntry(
            idempotencyKey = UUID.randomUUID().toString(),
            entryType = type,
            rawText = text,
            loggedAt = loggedAt,
        ),
    )

    private suspend fun runWorker(): ListenableWorker.Result {
        val deps = ReconcileWorker.Deps(
            extractorFor = { key -> GeminiExtractor(key, gemini.url("/v1beta/").toString()) },
            exporterFor = { _, _ -> FakeExporter(recorder) },
            zone = ZoneId.of("UTC"),
            now = { now },
        )
        return TestListenableWorkerBuilder<ReconcileWorker>(context)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters,
                ) = ReconcileWorker(appContext, workerParameters, deps)
            })
            .build()
            .doWork()
    }

    private fun mealResponse() = candidate(
        """{"description":"2 eggs and toast","calories":320,"protein_g":18.5,"carbs_g":26,"fat_g":14.2}""",
    )

    private fun candidate(text: String) = MockResponse().setBody(
        JSONObject().put(
            "candidates",
            org.json.JSONArray().put(
                JSONObject().put(
                    "content",
                    JSONObject().put("parts", org.json.JSONArray().put(JSONObject().put("text", text))),
                ),
            ),
        ).toString(),
    )
}

/** Stands in for the Sheets side so the test asserts pass order, not HTTP. */
private class FakeExporter(private val recorder: ReconcileWorkerTest.CallRecorder) : SheetsExport {

    override fun exportRawEntries(entries: List<RawEntry>) {
        recorder.calls += "exportRaw"
        if (recorder.rawExportFails) throw SheetsAuthError("raw export unavailable")
    }

    override fun exportMeals(meals: List<Meal>, idempotencyKeys: Map<Long, String>) {
        recorder.calls += "exportMeals"
        recorder.exportedMealKeys += meals.mapNotNull { idempotencyKeys[it.rawEntryId] }
        if (recorder.mealExportFails) throw SheetsAuthError("meals export unavailable")
    }

    override fun exportWorkoutSets(sets: List<com.lifesync.sheets.ExportableSet>) {
        recorder.calls += "exportWorkoutSets"
        recorder.exportedSets += sets
    }

    override fun exportBodyWeights(entries: List<com.lifesync.data.BodyWeightEntry>) {
        recorder.calls += "exportBodyWeights"
    }

    override fun exportDailySummary(summaries: List<DailySummary>) {
        recorder.calls += "exportDailySummary"
        if (recorder.dailySummaryFails) throw SheetsAuthError("daily totals unavailable")
    }

    override fun exportStreaks(
        food: StreakCalculator.StreakState,
        workout: StreakCalculator.StreakState,
    ) {
        recorder.calls += "exportStreaks"
    }
}
