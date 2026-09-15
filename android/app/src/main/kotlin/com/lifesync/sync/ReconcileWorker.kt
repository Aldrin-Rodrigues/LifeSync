package com.lifesync.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.lifesync.data.EntryType
import com.lifesync.data.LifeSyncDatabase
import com.lifesync.data.Meal
import com.lifesync.data.RawEntry
import com.lifesync.data.SessionCloser
import com.lifesync.data.StreakCalculator
import com.lifesync.parse.ExtractedMeal
import com.lifesync.parse.ExtractionError
import com.lifesync.parse.GeminiExtractor
import com.lifesync.security.CredentialStore
import com.lifesync.sheets.SheetsAuthError
import com.lifesync.sheets.SheetsExport
import com.lifesync.sheets.SheetsExporter
import com.lifesync.widget.updateStreakWidgets
import java.time.Instant
import java.time.ZoneId

private const val TAG = "ReconcileWorker"

/**
 * The reliability loop, in one idempotent worker (architecture.md §4).
 *
 * Four convergent passes, in this order:
 *   0. close stale sessions     1. export raw entries
 *   2. parse pending            3. export parsed + derived
 *
 * A reconciler rather than a chain: network loss mid-run, a reboot, or a 429
 * are then all just "some passes haven't completed yet", and the next run
 * resumes wherever it stopped instead of each being a distinct broken state.
 *
 * Raw is exported *before* parsing on purpose — raw_text is the only
 * irreplaceable artifact, so its data-loss window must not depend on the
 * slowest, least reliable step. A Gemini outage must never delay it.
 *
 * The passes also degrade independently: a missing Gemini key skips parsing
 * but still exports, and missing Sheets credentials still let parsing run.
 */
class ReconcileWorker internal constructor(
    context: Context,
    params: WorkerParameters,
    private val deps: Deps,
) : CoroutineWorker(context, params) {

    /** The constructor WorkManager's default factory uses. */
    constructor(context: Context, params: WorkerParameters) :
        this(context, params, Deps.production(context))

    /** Seam so tests can inject fakes without global mutable configuration. */
    internal class Deps(
        val extractorFor: (String) -> GeminiExtractor,
        val exporterFor: (String, String) -> SheetsExport,
        val zone: ZoneId = ZoneId.systemDefault(),
        val now: () -> Instant = Instant::now,
    ) {
        companion object {
            fun production(context: Context) = Deps(
                extractorFor = { apiKey -> GeminiExtractor(apiKey) },
                exporterFor = { json, sheetId ->
                    SheetsExporter(
                        com.lifesync.sheets.SheetsApi(
                            sheetId,
                            com.lifesync.sheets.ServiceAccountAuth(json),
                        ),
                    )
                },
            )
        }
    }

    override suspend fun doWork(): Result = withReconcileLock {
        val db = LifeSyncDatabase.getInstance(applicationContext)
        val credentials = CredentialStore(applicationContext)
        val entries = db.rawEntryDao()

        var anyFailure = false
        var anyProgress = false

        val exporter = runCatching {
            val json = credentials.sheetsServiceAccountJson
            val sheetId = credentials.sheetsSpreadsheetId
            if (json.isNullOrBlank() || sheetId.isNullOrBlank()) null
            else deps.exporterFor(json, sheetId)
        }.getOrElse {
            // A malformed key can't be fixed by retrying — it needs a new
            // paste in Settings. Log and carry on with the passes that work.
            Log.w(TAG, "Sheets credentials unusable", it)
            null
        }

        // Pass 0 — close sessions left open past their own day. Runs before
        // the export pass because the export gate holds back an open session's
        // raw row: until this closes it, the workout reaches Sheets nowhere.
        if (SessionCloser.closeStale(db, deps.zone, deps.now()) > 0) anyProgress = true

        // Pass 1 — raw export.
        if (exporter != null) {
            val unexported = entries.getUnexportedRaw()
            if (unexported.isNotEmpty()) {
                try {
                    exporter.exportRawEntries(unexported)
                    val at = deps.now()
                    unexported.forEach { entries.markRawExported(it.id, at) }
                    anyProgress = true
                } catch (e: SheetsAuthError) {
                    Log.w(TAG, "raw export failed", e)
                    anyFailure = true
                }
            }
        }

        // Pass 2 — parse.
        val apiKey = credentials.geminiApiKey
        val pending = entries.getPending()
        if (pending.isNotEmpty()) {
            if (apiKey.isNullOrBlank()) {
                Log.i(TAG, "${pending.size} entries pending, no Gemini key configured")
            } else {
                val extractor = deps.extractorFor(apiKey)
                for (entry in pending) {
                    if (parse(db, entries, extractor, entry)) anyProgress = true else anyFailure = true
                }
            }
        }

        // Pass 3 — parsed + derived export.
        if (exporter != null) {
            try {
                if (exportParsed(db, exporter)) anyProgress = true
            } catch (e: SheetsAuthError) {
                Log.w(TAG, "parsed export failed", e)
                anyFailure = true
            }
        }

        if (anyProgress) {
            updateStreakWidgets(applicationContext)
        }
        if (!anyFailure) {
            SyncState.recordSuccess(applicationContext, deps.now())
        }
        if (anyFailure) Result.retry() else Result.success()
    }

    /** @return true when the entry reached a terminal state without error. */
    private suspend fun parse(
        db: LifeSyncDatabase,
        entries: com.lifesync.data.RawEntryDao,
        extractor: GeminiExtractor,
        entry: RawEntry,
    ): Boolean {
        // A rest day has nothing to extract; 'parsed' here means "nothing
        // outstanding", not "extraction ran".
        if (entry.entryType == EntryType.REST) {
            entries.markParsed(entry.id)
            return true
        }

        // Workouts are entered directly as routines and sets and never reach
        // an extractor (architecture.md §2.7). Anything arriving here is a
        // pre-refactor row; migration 3->4 retired the rest. This returns
        // early rather than falling through to the markParsed() below.
        if (entry.entryType == EntryType.WORKOUT) {
            entries.markFailed(entry.id, "Workout extraction retired")
            return true
        }

        val text = entry.rawText
        if (text.isNullOrBlank()) {
            entries.markFailed(entry.id, "Entry has no text to parse")
            return true
        }

        return try {
            // Food is the only extractable type left.
            // Photo is optional: a missing or unreadable one just means the
            // estimate comes from the text alone, as it always did.
            val photo = entry.photoUri
                ?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() }
                ?.let { com.lifesync.ui.MealPhoto.read(applicationContext, it) }
            db.mealDao().insert(extractor.extractMeal(text, photo).toMeal(entry))
            entries.markParsed(entry.id)
            true
        } catch (e: ExtractionError) {
            // Recorded, not dropped: the row stays queryable and retriable,
            // and T10 surfaces it for a manual retry.
            entries.markFailed(entry.id, e.message.orEmpty())
            Log.w(TAG, "parse failed for entry ${entry.id}", e)
            false
        }
    }

    /**
     * Each append is watermarked immediately after it succeeds. Batching the
     * marks until the end meant that a failure in a later step left rows that
     * were already in the Sheet still flagged unexported — so every retry
     * appended them again. That produced real duplicate rows in production.
     *
     * Daily totals and streaks need no watermark: one upserts by date, the
     * other clears and rewrites, so both are safe to repeat.
     */
    private suspend fun exportParsed(db: LifeSyncDatabase, exporter: SheetsExport): Boolean {
        val meals = db.mealDao().getUnexported()
        val allEntries = db.rawEntryDao().getAll()
        if (allEntries.isEmpty()) return false

        val keys = db.rawEntryDao()
            .idempotencyKeysFor(meals.map { it.rawEntryId }.distinct())
            .associate { it.id to it.idempotencyKey }

        var progressed = false

        if (meals.isNotEmpty()) {
            exporter.exportMeals(meals, keys)
            val at = deps.now()
            meals.forEach { db.mealDao().markExported(it.id, at) }
            progressed = true
        }

        // One closed session at a time, each watermarked before the next is
        // attempted: a failure partway through re-sends only the session that
        // didn't complete, and the idempotency key makes even that safe.
        for (session in db.workoutSessionDao().getUnexported()) {
            val rows = db.setEntryDao().exportRowsForSession(session.id)
            if (rows.isEmpty()) {
                // A finished session with nothing logged. Nothing to append,
                // but it must still be watermarked or it is retried forever.
                db.workoutSessionDao().markExported(session.id, deps.now())
                progressed = true
                continue
            }
            val key = db.rawEntryDao().idempotencyKeysFor(listOf(session.rawEntryId))
                .firstOrNull()?.idempotencyKey ?: continue
            val routineName = session.routineId
                ?.let { db.routineDao().byId(it)?.name }
                .orEmpty()

            exporter.exportWorkoutSets(
                rows.map { row ->
                    com.lifesync.sheets.ExportableSet(
                        idempotencyKey = key,
                        routineName = routineName,
                        exerciseName = row.exerciseName,
                        setNumber = row.setNumber,
                        weightKg = row.weightKg,
                        reps = row.reps,
                        completedAt = row.completedAt,
                    )
                },
            )
            db.workoutSessionDao().markExported(session.id, deps.now())
            progressed = true
        }

        val bodyWeights = db.bodyWeightDao().getUnexported()
        if (bodyWeights.isNotEmpty()) {
            exporter.exportBodyWeights(bodyWeights)
            val at = deps.now()
            bodyWeights.forEach { db.bodyWeightDao().markExported(it.id, at) }
            progressed = true
        }

        exporter.exportDailySummary(
            com.lifesync.data.DailySummaryCalculator.all(
                allEntries,
                db.mealDao().getAll(),
                db.workoutSessionDao().getCompleted(),
                deps.zone,
            ),
        )
        exporter.exportStreaks(
            StreakCalculator.foodStreak(allEntries, deps.zone),
            StreakCalculator.workoutStreak(allEntries, deps.zone),
        )
        return progressed
    }
}

private fun ExtractedMeal.toMeal(entry: RawEntry) = Meal(
    rawEntryId = entry.id,
    description = description,
    calories = calories,
    proteinG = proteinG,
    carbsG = carbsG,
    fatG = fatG,
    loggedAt = entry.loggedAt,
)
