package com.lifesync.widget

import com.lifesync.data.EntryType
import com.lifesync.data.MealType
import com.lifesync.data.RawEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreakWidgetDataTest {

    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 1, 10)

    private fun entry(type: EntryType, day: String, mealType: MealType? = null) = RawEntry(
        idempotencyKey = "$type-$day-$mealType",
        entryType = type,
        rawText = "x",
        loggedAt = Instant.parse("${day}T08:00:00Z"),
        mealType = mealType,
    )

    private fun from(entries: List<RawEntry>) =
        StreakWidgetData.from(entries, today, lastSyncedAt = null, zone = zone)

    @Test
    fun `last seven strip runs oldest-first and ends on today`() {
        val data = from(
            listOf(
                entry(EntryType.FOOD, "2026-01-04"), // 6 days back — the strip's first cell
                entry(EntryType.FOOD, "2026-01-07"),
                entry(EntryType.FOOD, "2026-01-10"), // today — the strip's last cell
            ),
        )

        assertEquals(7, data.lastSevenDaysLogged.size)
        assertEquals(
            listOf(true, false, false, true, false, false, true),
            data.lastSevenDaysLogged,
        )
    }

    @Test
    fun `days older than the window are excluded from the strip`() {
        val data = from(listOf(entry(EntryType.FOOD, "2026-01-03")))

        assertTrue(data.lastSevenDaysLogged.none { it })
    }

    @Test
    fun `meals today are labelled, deduplicated and ordered by time`() {
        val data = from(
            listOf(
                entry(EntryType.FOOD, "2026-01-10", MealType.BREAKFAST),
                entry(EntryType.FOOD, "2026-01-10", MealType.BREAKFAST),
                entry(EntryType.FOOD, "2026-01-10", MealType.LUNCH),
                entry(EntryType.WORKOUT, "2026-01-10"),
                entry(EntryType.FOOD, "2026-01-09", MealType.DINNER),
            ),
        )

        assertEquals(listOf("Breakfast", "Lunch"), data.mealsToday)
        assertEquals("2 meals today", data.foodStatus)
        assertEquals("Breakfast · Lunch", data.todayMealsLabel)
    }

    @Test
    fun `beyond three meals the today row falls back to a count`() {
        val data = from(
            listOf(
                entry(EntryType.FOOD, "2026-01-10", MealType.BREAKFAST),
                entry(EntryType.FOOD, "2026-01-10", MealType.LUNCH),
                entry(EntryType.FOOD, "2026-01-10", MealType.DINNER),
                entry(EntryType.FOOD, "2026-01-10", MealType.SNACK),
            ),
        )

        assertEquals("4 meals", data.todayMealsLabel)
    }

    @Test
    fun `an empty day says so rather than rendering a blank row`() {
        assertEquals("Nothing logged", from(emptyList()).todayMealsLabel)
    }

    @Test
    fun `a single meal reads in the singular`() {
        val data = from(listOf(entry(EntryType.FOOD, "2026-01-10", MealType.BREAKFAST)))

        assertEquals("1 meal today", data.foodStatus)
    }

    @Test
    fun `an unlogged day reports the grace budget in the workout status`() {
        // Last workout on 01-08 leaves 01-09 as the one gap day before today.
        val data = from(listOf(entry(EntryType.WORKOUT, "2026-01-08")))

        assertFalse(data.workoutCoveredToday)
        assertEquals("Not logged today", data.foodStatus)
        assertEquals("Not logged · 1/2 grace", data.workoutStatus)
    }

    @Test
    fun `an explicit rest day covers the workout streak for today`() {
        val data = from(
            listOf(
                entry(EntryType.WORKOUT, "2026-01-09"),
                entry(EntryType.REST, "2026-01-10"),
            ),
        )

        assertTrue(data.workoutCoveredToday)
        assertFalse(data.workoutLoggedToday)
        assertEquals("Rest day logged", data.workoutStatus)
    }
}
