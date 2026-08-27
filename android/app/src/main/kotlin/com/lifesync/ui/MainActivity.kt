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
import com.lifesync.data.EntryType
import com.lifesync.data.LifeSyncDatabase
import com.lifesync.data.MealType
import com.lifesync.data.RawEntry
import com.lifesync.data.StreakCalculator
import com.lifesync.reminders.ReminderScheduler
import com.lifesync.reminders.Reminders
import com.lifesync.security.CredentialStore
import com.lifesync.sync.ReconcileScheduler
import com.lifesync.ui.components.Toast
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
    data class Log(val type: EntryType) : Screen()
    data object Rest : Screen()
    data object Settings : Screen()
}

class MainActivity : ComponentActivity() {

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* denial just means no nudges */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val db = LifeSyncDatabase.getInstance(applicationContext)
        val credentials = CredentialStore(applicationContext)
        val zone = ZoneId.systemDefault()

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
            val workouts by db.workoutDao().observeAll().collectAsState(initial = emptyList())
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
                                            workout = workouts.firstOrNull { it.rawEntryId == entry.id },
                                            mealType = entry.mealType,
                                        )
                                    }

                                HomeScreen(
                                    todaysEntries = todaysEntries,
                                    foodStreak = StreakCalculator.foodStreak(entries, zone),
                                    workoutStreak = StreakCalculator.workoutStreak(entries, zone),
                                    workoutGraceUsed = StreakCalculator.workoutGraceUsed(entries, today),
                                    onOpenFood = { screen = Screen.Log(EntryType.FOOD) },
                                    onOpenWorkout = { screen = Screen.Log(EntryType.WORKOUT) },
                                    onOpenRest = { screen = Screen.Rest },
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

                            is Screen.Log -> {
                                val recentFood = recentTexts(entries, EntryType.FOOD)
                                val recentWorkout = recentTexts(entries, EntryType.WORKOUT)

                                LogEntryScreen(
                                    initialType = current.type,
                                    recentFood = recentFood,
                                    recentWorkout = recentWorkout,
                                    onBack = { screen = Screen.Home },
                                    onLog = { entryType, text, time, mealType, photoUri ->
                                        log(
                                            entryType,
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

                            is Screen.Settings -> {
                                SettingsScreen(
                                    initial = SettingsValues(
                                        serverUrl = credentials.serverUrl.orEmpty(),
                                        token = credentials.token.orEmpty(),
                                        geminiApiKey = credentials.geminiApiKey.orEmpty(),
                                        sheetsServiceAccountJson =
                                            credentials.sheetsServiceAccountJson.orEmpty(),
                                        sheetsSpreadsheetId =
                                            credentials.sheetsSpreadsheetId.orEmpty(),
                                    ),
                                    onBack = { screen = Screen.Home },
                                    onSave = { values ->
                                        credentials.serverUrl = values.serverUrl
                                        credentials.token = values.token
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
    MainActivity.OPEN_LOG_FOOD -> Screen.Log(EntryType.FOOD)
    MainActivity.OPEN_LOG_WORKOUT -> Screen.Log(EntryType.WORKOUT)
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
