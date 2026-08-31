package com.lifesync.data

import java.time.LocalDate
import java.time.ZoneId

/**
 * Port of server/summary.py, computed in Kotlin rather than SQL.
 *
 * The Postgres version bucketed with `logged_at::date`, i.e. the laptop's
 * timezone. Room stores Instant as epoch millis, so the equivalent aggregate
 * would need timezone-aware date maths in SQLite. More importantly this has to
 * agree with StreakCalculator, which already buckets via ZoneId — if the two
 * disagreed, the widget and the Sheet would report different days.
 */
object DailySummaryCalculator {

    /** One row per date that has at least one raw entry, oldest first. */
    fun all(
        entries: List<RawEntry>,
        meals: List<Meal>,
        sessions: List<WorkoutSession>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<DailySummary> {
        val entriesByDate = entries.groupBy { it.loggedAt.toLocalDate(zone) }
        val mealsByDate = meals.groupBy { it.loggedAt.toLocalDate(zone) }
        val sessionsByDate = sessions.groupBy { it.startedAt.toLocalDate(zone) }

        return entriesByDate.keys.sorted().map { date ->
            summarize(date, entriesByDate[date].orEmpty(), mealsByDate[date].orEmpty(), sessionsByDate[date].orEmpty())
        }
    }

    /** One specific day. Returns an empty summary when nothing was logged. */
    fun forDate(
        date: LocalDate,
        entries: List<RawEntry>,
        meals: List<Meal>,
        sessions: List<WorkoutSession>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): DailySummary = summarize(
        date,
        entries.filter { it.loggedAt.toLocalDate(zone) == date },
        meals.filter { it.loggedAt.toLocalDate(zone) == date },
        sessions.filter { it.startedAt.toLocalDate(zone) == date },
    )

    private fun summarize(
        date: LocalDate,
        entries: List<RawEntry>,
        meals: List<Meal>,
        sessions: List<WorkoutSession>,
    ) = DailySummary(
        date = date,
        totalCalories = meals.sumOf { it.calories },
        totalProteinG = meals.sumOf { it.proteinG },
        // Completed sessions only, bucketed by startedAt — the same day the
        // streak-carrying raw_entries row was written (architecture.md §2.7).
        // Preserves the column's prior meaning: one workout logged, one count.
        workoutCount = sessions.size,
        restDay = entries.any { it.entryType == EntryType.REST },
        foodStreakDay = entries.any { it.entryType == EntryType.FOOD },
        workoutStreakDay = entries.any {
            it.entryType == EntryType.WORKOUT || it.entryType == EntryType.REST
        },
    )

    private fun java.time.Instant.toLocalDate(zone: ZoneId): LocalDate = atZone(zone).toLocalDate()
}
