package com.lifesync.widget

import android.content.Context
import com.lifesync.data.EntryType
import com.lifesync.data.LifeSyncDatabase
import com.lifesync.data.RawEntry
import com.lifesync.data.StreakCalculator
import com.lifesync.sync.SyncState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Everything the three widget size variants read, resolved in one pass. */
data class StreakWidgetData(
    val foodStreak: Int,
    val workoutStreak: Int,
    val foodLoggedToday: Boolean,
    val workoutLoggedToday: Boolean,
    val restLoggedToday: Boolean,
    val mealsToday: List<String>,
    val workoutGraceUsed: Int,
    /** Seven days ending today, oldest first — `true` where anything was logged. */
    val lastSevenDaysLogged: List<Boolean>,
    val today: LocalDate,
    val lastSyncedAt: Instant?,
) {
    companion object {
        const val WORKOUT_GRACE_DAYS = 2

        /**
         * Built entirely from local Room data plus a local timestamp — never
         * from the server. The widget is part of the phone-local feedback
         * loop and must render correctly with the laptop unreachable.
         */
        suspend fun load(context: Context, zone: ZoneId = ZoneId.systemDefault()): StreakWidgetData =
            from(
                entries = LifeSyncDatabase.getInstance(context).rawEntryDao().getAll(),
                today = LocalDate.now(zone),
                lastSyncedAt = SyncState.lastSuccessAt(context),
                zone = zone,
            )

        /** The pure half of [load] — everything derived, nothing fetched. */
        fun from(
            entries: List<RawEntry>,
            today: LocalDate,
            lastSyncedAt: Instant?,
            zone: ZoneId = ZoneId.systemDefault(),
        ): StreakWidgetData {
            val todays = entries.filter { it.loggedAt.atZone(zone).toLocalDate() == today }
            val loggedDates = entries.mapTo(mutableSetOf()) { it.loggedAt.atZone(zone).toLocalDate() }

            return StreakWidgetData(
                foodStreak = StreakCalculator.foodStreak(entries, zone).current,
                workoutStreak = StreakCalculator.workoutStreak(entries, zone).current,
                foodLoggedToday = todays.any { it.entryType == EntryType.FOOD },
                workoutLoggedToday = todays.any { it.entryType == EntryType.WORKOUT },
                restLoggedToday = todays.any { it.entryType == EntryType.REST },
                mealsToday = mealLabels(todays),
                workoutGraceUsed = StreakCalculator.workoutGraceUsed(entries, today),
                lastSevenDaysLogged = (6L downTo 0L).map { today.minusDays(it) in loggedDates },
                today = today,
                lastSyncedAt = lastSyncedAt,
            )
        }

        private fun mealLabels(todays: List<RawEntry>): List<String> =
            todays.asSequence()
                .filter { it.entryType == EntryType.FOOD }
                .sortedBy { it.loggedAt }
                .map { it.mealType?.label ?: "Food" }
                .distinct()
                .toList()
    }

    /** Status line under the food count — the only food text that changes through the day. */
    val foodStatus: String
        get() = when {
            mealsToday.size == 1 -> "1 meal today"
            mealsToday.isNotEmpty() -> "${mealsToday.size} meals today"
            foodLoggedToday -> "Logged today"
            else -> "Not logged today"
        }

    /** Status line under the workout count, carrying the grace-period budget. */
    val workoutStatus: String
        get() = when {
            workoutLoggedToday -> "Logged today"
            restLoggedToday -> "Rest day logged"
            else -> "Not logged · $workoutGraceUsed/$WORKOUT_GRACE_DAYS grace"
        }

    /**
     * What the widget's TODAY row shows. Beyond three meals the names no
     * longer fit the row and ellipsize mid-word ("Breakfast · Lunch ·
     * Dinner · S…"), so past that it falls back to a count.
     */
    val todayMealsLabel: String
        get() = when {
            mealsToday.isEmpty() -> "Nothing logged"
            mealsToday.size <= 3 -> mealsToday.joinToString(" · ")
            else -> "${mealsToday.size} meals"
        }

    /** Whether the workout streak counts today as covered (workout or explicit rest). */
    val workoutCoveredToday: Boolean
        get() = workoutLoggedToday || restLoggedToday
}
