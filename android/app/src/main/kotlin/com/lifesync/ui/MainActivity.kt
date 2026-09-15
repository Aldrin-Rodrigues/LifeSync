package com.lifesync.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.lifesync.data.BodyWeightEntry
import com.lifesync.data.EntryType
import com.lifesync.data.LifeSyncDatabase
import com.lifesync.data.MealType
import com.lifesync.data.RawEntry
import com.lifesync.data.StreakCalculator
import com.lifesync.reminders.ReminderScheduler
import com.lifesync.reminders.Reminders
import com.lifesync.security.CredentialStore
import com.lifesync.sync.ReconcileScheduler
import com.lifesync.data.Routine
import com.lifesync.data.RoutineExercise
import com.lifesync.ui.components.Toast
import com.lifesync.data.SessionCloser
import com.lifesync.data.SessionExercise
import com.lifesync.data.WorkoutSession
import com.lifesync.ui.workout.ActiveSessionScreen
import com.lifesync.ui.workout.ActiveSessionSummary
import com.lifesync.ui.workout.BuilderExercise
import com.lifesync.ui.workout.PostWorkoutWeightScreen
import com.lifesync.ui.workout.RoutineBuilderScreen
import com.lifesync.ui.workout.RoutineSummary
import com.lifesync.ui.workout.SessionExerciseUi
import com.lifesync.ui.workout.WorkoutHomeScreen
import com.lifesync.widget.updateStreakWidgets
import com.lifesync.ui.theme.NocturneColors
import com.lifesync.ui.theme.NocturneTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed class Screen {
    data object Home : Screen()
    data object Log : Screen()
    data object Rest : Screen()
    data object History : Screen()
    data object Settings : Screen()
    data object WorkoutHome : Screen()

    /** [routineId] is null for a routine being created. */
    data class RoutineBuilder(val routineId: Long?) : Screen()

    data class ActiveSession(val sessionId: Long) : Screen()

    data class PostWorkoutWeight(val sessionId: Long) : Screen()
}

class MainActivity : ComponentActivity() {

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* denial just means no nudges */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val db = LifeSyncDatabase.getInstance(applicationContext)
        val credentials = CredentialStore(applicationContext)
        val zone = ZoneId.systemDefault()

        // A session left running overnight is closed at the midnight ending its
        // own day, keeping whatever was logged. The worker sweeps too; doing it
        // here as well means an open app never shows yesterday's session as
        // still running while it waits for the next worker window.
        lifecycleScope.launch { SessionCloser.closeStale(db, zone, Instant.now()) }

        ReconcileScheduler.schedulePeriodic(applicationContext)
        ReconcileScheduler.enqueueImmediate(applicationContext)

        Reminders.ensureChannel(applicationContext)
        ReminderScheduler.schedule(applicationContext)

        // Glance applies updates through a WorkManager SessionWorker, so an
        // update enqueued just before the process dies (app swiped from
        // recents, low memory, reinstall) is simply lost and the widget keeps
        // painting stale counts until its half-hourly refresh. Re-render on
        // every app open so opening the app is always a way out of that.
        lifecycleScope.launch { updateStreakWidgets(applicationContext) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            var screen by remember { mutableStateOf(screenFor(intent)) }
            val entries by db.rawEntryDao().observeAll().collectAsState(initial = emptyList())
            // Macros land asynchronously — ReconcileWorker writes these rows
            // minutes or hours after the entry, and Room's Flow repaints the
            // screen when it happens, with no polling or manual refresh.
            val meals by db.mealDao().observeAll().collectAsState(initial = emptyList())
            val routines by db.routineDao().observeAll().collectAsState(initial = emptyList())
            val routineExerciseNames by db.routineExerciseDao().observeExerciseNames()
                .collectAsState(initial = emptyList())
            val exerciseLibrary by db.exerciseDao().observeAll().collectAsState(initial = emptyList())
            // At most one workout runs at a time; if several are somehow open,
            // the oldest is the one offered for resume.
            val weightEntries by db.bodyWeightDao().observeAll().collectAsState(initial = emptyList())
            // Recomputed each recomposition, same as `today` elsewhere — cheap,
            // and only crosses a day boundary while the app sits open.
            val historyWindowStart = LocalDate.now(zone)
                .minusDays((HISTORY_WINDOW_DAYS - 1).toLong())
                .atStartOfDay(zone)
                .toInstant()
            val muscleGroupSets by db.setEntryDao().observeMuscleGroupsSince(historyWindowStart)
                .collectAsState(initial = emptyList())
            val activeSessions by db.workoutSessionDao().observeActive()
                .collectAsState(initial = emptyList())
            val activeSession = activeSessions.firstOrNull()
            val activeSetCount by (
                activeSession?.let { db.setEntryDao().observeCountForSession(it.id) }
                    ?: kotlinx.coroutines.flow.flowOf(0)
                ).collectAsState(initial = 0)
            var toastMessage by remember { mutableStateOf<String?>(null) }

            LaunchedEffect(toastMessage) {
                if (toastMessage != null) {
                    delay(2200)
                    toastMessage = null
                }
            }

            fun log(
                entryType: EntryType,
                rawText: String?,
                loggedAt: Instant,
                confirmationMessage: String,
                mealType: MealType? = null,
                photoUri: android.net.Uri? = null,
            ) {
                lifecycleScope.launch {
                    db.rawEntryDao().insert(
                        RawEntry(
                            idempotencyKey = UUID.randomUUID().toString(),
                            entryType = entryType,
                            rawText = rawText,
                            loggedAt = loggedAt,
                            mealType = mealType,
                            photoUri = photoUri?.toString(),
                        ),
                    )
                    screen = Screen.Home
                    toastMessage = confirmationMessage
                    ReconcileScheduler.enqueueImmediate(applicationContext)
                    updateStreakWidgets(applicationContext)
                }
            }

            NocturneTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = NocturneColors.Background) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        when (val current = screen) {
                            is Screen.Home -> {
                                val today = LocalDate.now(zone)
                                val todaysEntries = entries
                                    .filter { it.loggedAt.atZone(zone).toLocalDate() == today }
                                    .sortedBy { it.loggedAt }
                                    .map { entry ->
                                        HomeEntry(
                                            id = entry.id,
                                            type = entry.entryType,
                                            text = entry.rawText,
                                            loggedAt = entry.loggedAt,
                                            backedUp = entry.rawExportedAt != null,
                                            parseStatus = entry.parseStatus,
                                            parseError = entry.parseError,
                                            meal = meals.firstOrNull { it.rawEntryId == entry.id },
                                            mealType = entry.mealType,
                                        )
                                    }

                                HomeScreen(
                                    todaysEntries = todaysEntries,
                                    foodStreak = StreakCalculator.foodStreak(entries, zone),
                                    workoutStreak = StreakCalculator.workoutStreak(entries, zone),
                                    workoutGraceUsed = StreakCalculator.workoutGraceUsed(entries, today),
                                    onOpenFood = { screen = Screen.Log },
                                    onOpenWorkout = { screen = Screen.WorkoutHome },
                                    onOpenRest = { screen = Screen.Rest },
                                    onOpenHistory = { screen = Screen.History },
                                    onOpenSettings = { screen = Screen.Settings },
                                    onRetryParse = { entryId ->
                                        lifecycleScope.launch {
                                            db.rawEntryDao().markPendingForRetry(entryId)
                                            ReconcileScheduler.enqueueImmediate(applicationContext)
                                            toastMessage = "Retrying…"
                                        }
                                    },
                                    zone = zone,
                                )
                            }

                            is Screen.History -> {
                                HistoryScreen(
                                    meals = meals,
                                    entries = entries,
                                    weightEntries = weightEntries,
                                    muscleGroupSets = muscleGroupSets,
                                    onBack = { screen = Screen.Home },
                                    zone = zone,
                                )
                            }

                            is Screen.Log -> {
                                LogEntryScreen(
                                    recentFood = recentTexts(entries, EntryType.FOOD),
                                    onBack = { screen = Screen.Home },
                                    onLog = { text, time, mealType, photoUri ->
                                        log(
                                            EntryType.FOOD,
                                            text,
                                            time.atDate(today(zone)).atZone(zone).toInstant(),
                                            "Logged — streak continues",
                                            mealType,
                                            photoUri,
                                        )
                                    },
                                )
                            }

                            is Screen.Rest -> {
                                RestDayScreen(
                                    onCancel = { screen = Screen.Home },
                                    onConfirm = { log(EntryType.REST, null, Instant.now(), "Rest day logged") },
                                )
                            }

                            is Screen.WorkoutHome -> {
                                val previews = routineExerciseNames.groupBy { it.routineId }
                                val activeTitle = activeSession?.routineId
                                    ?.let { id -> routines.firstOrNull { it.id == id }?.name }
                                    ?: WORKOUT_DEFAULT_TITLE
                                WorkoutHomeScreen(
                                    routines = routines.map { routine ->
                                        RoutineSummary(
                                            id = routine.id,
                                            name = routine.name,
                                            exercisePreview = previews[routine.id]
                                                .orEmpty()
                                                .joinToString(", ") { it.exerciseName },
                                        )
                                    },
                                    activeSession = activeSession?.let {
                                        ActiveSessionSummary(
                                            sessionId = it.id,
                                            title = activeTitle,
                                            setCount = activeSetCount,
                                        )
                                    },
                                    onBack = { screen = Screen.Home },
                                    onResumeSession = { screen = Screen.ActiveSession(it) },
                                    onStartEmpty = {
                                        lifecycleScope.launch {
                                            screen = Screen.ActiveSession(startSession(db, null, "Workout"))
                                            updateStreakWidgets(applicationContext)
                                        }
                                    },
                                    onStartRoutine = { routineId ->
                                        lifecycleScope.launch {
                                            val name = routines.firstOrNull { it.id == routineId }?.name
                                                ?: "Workout"
                                            screen = Screen.ActiveSession(startSession(db, routineId, name))
                                            updateStreakWidgets(applicationContext)
                                        }
                                    },
                                    onNewRoutine = { screen = Screen.RoutineBuilder(null) },
                                    onEditRoutine = { screen = Screen.RoutineBuilder(it) },
                                )
                            }

                            is Screen.RoutineBuilder -> {
                                RoutineBuilderEditor(
                                    routineId = current.routineId,
                                    db = db,
                                    library = exerciseLibrary,
                                    onDone = { screen = Screen.WorkoutHome },
                                    onSaved = { toastMessage = it },
                                )
                            }

                            is Screen.ActiveSession -> {
                                ActiveSessionHost(
                                    sessionId = current.sessionId,
                                    db = db,
                                    library = exerciseLibrary,
                                    routines = routines,
                                    onLeave = { screen = Screen.WorkoutHome },
                                    onDiscarded = { message ->
                                        screen = Screen.Home
                                        toastMessage = message
                                        ReconcileScheduler.enqueueImmediate(applicationContext)
                                        lifecycleScope.launch { updateStreakWidgets(applicationContext) }
                                    },
                                    // Discarding skips straight home — there is nothing to
                                    // weigh in against. Finishing detours through the
                                    // weight prompt first (architecture.md §2.8).
                                    onFinished = { screen = Screen.PostWorkoutWeight(current.sessionId) },
                                )
                            }

                            is Screen.PostWorkoutWeight -> {
                                fun backToHome(message: String) {
                                    screen = Screen.Home
                                    toastMessage = message
                                    ReconcileScheduler.enqueueImmediate(applicationContext)
                                    lifecycleScope.launch { updateStreakWidgets(applicationContext) }
                                }
                                PostWorkoutWeightScreen(
                                    onSkip = { backToHome("Workout finished") },
                                    onSave = { weightKg ->
                                        lifecycleScope.launch {
                                            db.bodyWeightDao().insert(
                                                BodyWeightEntry(
                                                    idempotencyKey = UUID.randomUUID().toString(),
                                                    weightKg = weightKg,
                                                    loggedAt = Instant.now(),
                                                    sessionId = current.sessionId,
                                                ),
                                            )
                                            backToHome("Workout finished — weight logged")
                                        }
                                    },
                                )
                            }

                            is Screen.Settings -> {
                                SettingsScreen(
                                    initial = SettingsValues(
                                        geminiApiKey = credentials.geminiApiKey.orEmpty(),
                                        sheetsServiceAccountJson =
                                            credentials.sheetsServiceAccountJson.orEmpty(),
                                        sheetsSpreadsheetId =
                                            credentials.sheetsSpreadsheetId.orEmpty(),
                                    ),
                                    onBack = { screen = Screen.Home },
                                    onSave = { values ->
                                        credentials.geminiApiKey = values.geminiApiKey
                                        credentials.sheetsServiceAccountJson =
                                            values.sheetsServiceAccountJson
                                        credentials.sheetsSpreadsheetId = values.sheetsSpreadsheetId
                                        screen = Screen.Home
                                        toastMessage = "Settings saved"
                                        ReconcileScheduler.enqueueImmediate(applicationContext)
                                    },
                                )
                            }
                        }

                        Toast(
                            message = toastMessage,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 12.dp),
                        )
                    }
                }
            }
        }
    }

    // singleTop keeps one instance, so a widget/notification tap arrives here
    // rather than stacking another copy of the app.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    companion object {
        const val EXTRA_OPEN = "com.lifesync.extra.OPEN"
        const val OPEN_HOME = "home"
        const val OPEN_LOG_FOOD = "log_food"
        const val OPEN_LOG_WORKOUT = "log_workout"
        const val OPEN_LOG_REST = "log_rest"

        /**
         * Intent for a widget button or notification action. Each target gets
         * its own action string: PendingIntents compare by Intent.filterEquals,
         * which ignores extras, so without it every button would collapse onto
         * whichever PendingIntent was created first.
         */
        fun deepLink(context: Context, target: String): Intent =
            Intent(context, MainActivity::class.java)
                .setAction("com.lifesync.action.OPEN_$target")
                .putExtra(EXTRA_OPEN, target)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}

private fun screenFor(intent: Intent?): Screen = when (intent?.getStringExtra(MainActivity.EXTRA_OPEN)) {
    MainActivity.OPEN_LOG_FOOD -> Screen.Log
    // The widget's workout button now opens the tracker, not a text form —
    // workouts no longer go through the parse path (architecture.md §2.7).
    MainActivity.OPEN_LOG_WORKOUT -> Screen.WorkoutHome
    MainActivity.OPEN_LOG_REST -> Screen.Rest
    else -> Screen.Home
}

private fun today(zone: ZoneId): LocalDate = LocalDate.now(zone)

private fun recentTexts(entries: List<RawEntry>, type: EntryType, limit: Int = 4): List<String> =
    entries
        .asSequence()
        .filter { it.entryType == type && !it.rawText.isNullOrBlank() }
        .sortedByDescending { it.loggedAt }
        .map { it.rawText!! }
        .distinct()
        .take(limit)
        .toList()

/**
 * Loads a routine's rows for the builder and writes them back on save.
 *
 * Kept out of [RoutineBuilderScreen] so that screen stays a pure form over a
 * draft list — the same shape as the other screens here, which take data in and
 * hand edits back out.
 */
@androidx.compose.runtime.Composable
private fun RoutineBuilderEditor(
    routineId: Long?,
    db: LifeSyncDatabase,
    library: List<com.lifesync.data.Exercise>,
    onDone: () -> Unit,
    onSaved: (String) -> Unit,
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var loaded by remember { mutableStateOf(routineId == null) }
    var initialName by remember { mutableStateOf("") }
    var initialExercises by remember { mutableStateOf(emptyList<BuilderExercise>()) }

    LaunchedEffect(routineId, library) {
        if (routineId == null || library.isEmpty()) return@LaunchedEffect
        val byId = library.associateBy { it.id }
        initialName = db.routineDao().byId(routineId)?.name.orEmpty()
        initialExercises = db.routineExerciseDao().forRoutine(routineId).mapNotNull { row ->
            byId[row.exerciseId]?.let { exercise ->
                BuilderExercise(
                    key = row.id,
                    exerciseId = exercise.id,
                    name = exercise.name,
                    muscleGroup = exercise.muscleGroup,
                    targetSets = row.targetSets,
                )
            }
        }
        loaded = true
    }

    if (!loaded) return

    RoutineBuilderScreen(
        initialName = initialName,
        initialExercises = initialExercises,
        library = library,
        onBack = onDone,
        onSave = { name, exercises ->
            scope.launch {
                // Replace-in-place rather than diffing: routine_exercises rows
                // are referenced by nothing (a session copies their values into
                // session_exercises), so reassigning ids is free.
                val id = if (routineId == null) {
                    db.routineDao().insert(
                        Routine(
                            name = name,
                            sortOrder = db.routineDao().nextSortOrder(),
                            createdAt = Instant.now(),
                        ),
                    )
                } else {
                    db.routineDao().byId(routineId)?.let { db.routineDao().update(it.copy(name = name)) }
                    db.routineExerciseDao().deleteForRoutine(routineId)
                    routineId
                }
                db.routineExerciseDao().insertAll(
                    exercises.mapIndexed { index, exercise ->
                        RoutineExercise(
                            routineId = id,
                            exerciseId = exercise.exerciseId,
                            orderInRoutine = index,
                            targetSets = exercise.targetSets,
                        )
                    },
                )
                onSaved("Routine saved")
                onDone()
            }
        },
    )
}

/**
 * Creates a session and the `raw_entries` row that carries its streak credit,
 * in one transaction (architecture.md §2.7).
 *
 * The raw row is written `PARSED` so the parse pass never sees it, and its
 * rawText is a placeholder until the session ends. Streak credit lands here, at
 * *start* — the widget and Daily Totals both read it immediately.
 *
 * @return the new session's id.
 */
private suspend fun startSession(
    db: LifeSyncDatabase,
    routineId: Long?,
    routineName: String,
): Long = db.withTransaction {
    val rawEntryId = db.rawEntryDao().insert(
        RawEntry(
            idempotencyKey = UUID.randomUUID().toString(),
            entryType = EntryType.WORKOUT,
            rawText = "$routineName (in progress)",
            loggedAt = Instant.now(),
            parseStatus = com.lifesync.data.ParseStatus.PARSED,
        ),
    )
    val sessionId = db.workoutSessionDao().insert(
        WorkoutSession(routineId = routineId, rawEntryId = rawEntryId, startedAt = Instant.now()),
    )
    if (routineId != null) {
        db.sessionExerciseDao().insertAll(
            db.routineExerciseDao().forRoutine(routineId).map { row ->
                SessionExercise(
                    sessionId = sessionId,
                    exerciseId = row.exerciseId,
                    orderInSession = row.orderInRoutine,
                    targetSets = row.targetSets,
                )
            },
        )
    }
    sessionId
}

/**
 * Assembles the running session from Room and applies the screen's edits.
 *
 * Everything the screen shows is a Flow, so a set written here comes back
 * through Room rather than being mirrored in UI state — that is what makes the
 * screen survive process death with nothing but an un-checked text field lost.
 */
@androidx.compose.runtime.Composable
private fun ActiveSessionHost(
    sessionId: Long,
    db: LifeSyncDatabase,
    library: List<com.lifesync.data.Exercise>,
    routines: List<Routine>,
    onLeave: () -> Unit,
    onDiscarded: (String) -> Unit,
    onFinished: () -> Unit,
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val session by db.workoutSessionDao().observeById(sessionId).collectAsState(initial = null)
    val sessionExercises by db.sessionExerciseDao().observeForSession(sessionId)
        .collectAsState(initial = emptyList())
    val sets by db.setEntryDao().observeForSession(sessionId).collectAsState(initial = emptyList())

    val current = session ?: return
    val byId = library.associateBy { it.id }
    val title = current.routineId?.let { id -> routines.firstOrNull { it.id == id }?.name } ?: "Workout"

    ActiveSessionScreen(
        title = title,
        exercises = sessionExercises.mapNotNull { sessionExercise ->
            byId[sessionExercise.exerciseId]?.let { exercise ->
                SessionExerciseUi(
                    sessionExerciseId = sessionExercise.id,
                    name = exercise.name,
                    muscleGroup = exercise.muscleGroup,
                    targetSets = sessionExercise.targetSets,
                    completed = sets.filter { it.sessionExerciseId == sessionExercise.id }
                        .sortedBy { it.setNumber },
                )
            }
        },
        library = library,
        onClose = onLeave,
        onFinish = {
            scope.launch {
                SessionCloser.close(db, sessionId, Instant.now())
                onFinished()
            }
        },
        onDiscard = {
            scope.launch {
                // Only ever reachable while the session is open, so nothing has
                // been exported and the cascade is clean. Deleting the raw row
                // takes the session with it (architecture.md §5).
                db.workoutSessionDao().byId(sessionId)?.let { open ->
                    db.workoutSessionDao().discardActive(sessionId)
                    db.rawEntryDao().deleteById(open.rawEntryId)
                }
                onDiscarded("Workout discarded")
            }
        },
        onCompleteSet = { sessionExerciseId, setNumber, weightKg, reps ->
            scope.launch {
                db.setEntryDao().insert(
                    com.lifesync.data.SetEntry(
                        sessionExerciseId = sessionExerciseId,
                        setNumber = setNumber,
                        weightKg = weightKg,
                        reps = reps,
                        completedAt = Instant.now(),
                    ),
                )
            }
        },
        onUncompleteSet = { sessionExerciseId, setNumber ->
            scope.launch { db.setEntryDao().delete(sessionExerciseId, setNumber) }
        },
        onAddExercise = { exercise ->
            scope.launch {
                db.sessionExerciseDao().insert(
                    SessionExercise(
                        sessionId = sessionId,
                        exerciseId = exercise.id,
                        orderInSession = db.sessionExerciseDao().nextOrder(sessionId),
                        targetSets = DEFAULT_SESSION_TARGET_SETS,
                    ),
                )
            }
        },
    )
}

private const val DEFAULT_SESSION_TARGET_SETS = 3

/** Title for a session with no routine behind it. */
private const val WORKOUT_DEFAULT_TITLE = SessionCloser.DEFAULT_TITLE
