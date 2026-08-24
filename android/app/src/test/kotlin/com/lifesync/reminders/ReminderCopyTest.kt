package com.lifesync.reminders

import com.lifesync.widget.StreakWidgetData
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reminder's whole job is to name what's at stake — pin that copy down. */
class ReminderCopyTest {

    private fun data(
        foodStreak: Int = 0,
        workoutStreak: Int = 0,
        foodLoggedToday: Boolean = false,
        workoutLoggedToday: Boolean = false,
        restLoggedToday: Boolean = false,
        workoutGraceUsed: Int = 0,
    ) = StreakWidgetData(
        foodStreak = foodStreak,
        workoutStreak = workoutStreak,
        foodLoggedToday = foodLoggedToday,
        workoutLoggedToday = workoutLoggedToday,
        restLoggedToday = restLoggedToday,
        mealsToday = emptyList(),
        workoutGraceUsed = workoutGraceUsed,
        lastSevenDaysLogged = List(7) { false },
        today = LocalDate.of(2026, 1, 10),
        lastSyncedAt = null,
    )

    @Test
    fun `an existing food streak is named in the title`() {
        val (title, body) = Reminders.copyFor(
            data(foodStreak = 14, workoutLoggedToday = true),
            foodMissing = true,
            workoutMissing = false,
        )

        assertEquals("14-day food streak at risk", title)
        assertTrue(body.contains("keeps it alive"))
    }

    @Test
    fun `with no streak yet the copy invites rather than threatens`() {
        val (title, body) = Reminders.copyFor(
            data(foodStreak = 0, workoutLoggedToday = true),
            foodMissing = true,
            workoutMissing = false,
        )

        assertEquals("No food logged today", title)
        assertEquals("One entry starts the streak.", body)
    }

    @Test
    fun `an exhausted grace budget escalates from at-risk to breaking tonight`() {
        val (title, body) = Reminders.copyFor(
            data(workoutStreak = 6, foodLoggedToday = true, workoutGraceUsed = 2),
            foodMissing = false,
            workoutMissing = true,
        )

        assertEquals("6-day workout streak breaks tonight", title)
        assertTrue(body.contains("rest day"))
    }

    @Test
    fun `a partly-used grace budget says how much is left and that rest counts`() {
        val (_, body) = Reminders.copyFor(
            data(workoutStreak = 6, foodLoggedToday = true, workoutGraceUsed = 1),
            foodMissing = false,
            workoutMissing = true,
        )

        assertTrue(body.contains("1 of 2 grace days used"))
        assertTrue(body.contains("rest day counts too"))
    }

    @Test
    fun `both streaks missing folds into one message naming both`() {
        val (title, body) = Reminders.copyFor(
            data(foodStreak = 14, workoutStreak = 6),
            foodMissing = true,
            workoutMissing = true,
        )

        assertEquals("Both streaks on the line", title)
        assertTrue(body.contains("14-day food streak"))
        assertTrue(body.contains("6-day workout streak"))
    }
}
