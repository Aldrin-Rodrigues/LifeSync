package com.lifesync.reminders

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderSchedulerTest {

    private fun at(dateTime: String): ZonedDateTime =
        LocalDateTime.parse(dateTime).atZone(ZoneOffset.UTC)

    @Test
    fun `before the reminder time the alarm lands today`() {
        assertEquals(
            at("2026-01-10T20:00:00"),
            ReminderScheduler.nextTriggerAt(at("2026-01-10T09:15:00")),
        )
    }

    @Test
    fun `after the reminder time the alarm rolls to tomorrow`() {
        assertEquals(
            at("2026-01-11T20:00:00"),
            ReminderScheduler.nextTriggerAt(at("2026-01-10T20:30:00")),
        )
    }

    @Test
    fun `re-arming exactly at the fire time schedules the next day, not a loop`() {
        // ReminderReceiver re-arms right after firing — if this returned today
        // the alarm would immediately re-fire in a tight loop.
        assertEquals(
            LocalDate.of(2026, 1, 11),
            ReminderScheduler.nextTriggerDate(at("2026-01-10T20:00:00")),
        )
    }
}
