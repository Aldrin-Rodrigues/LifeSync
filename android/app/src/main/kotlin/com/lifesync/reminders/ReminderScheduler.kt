package com.lifesync.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Schedules the daily reminder. One alarm at a time, re-armed by
 * [ReminderReceiver] after each fire and by `BootReceiver` after a reboot
 * (AlarmManager drops everything on reboot).
 *
 * Deliberately inexact — `setAndAllowWhileIdle` rather than
 * `setExactAndAllowWhileIdle` — so the app never needs the
 * SCHEDULE_EXACT_ALARM permission. A nudge that lands a few minutes late is
 * fine; a permission prompt for it would not be.
 */
object ReminderScheduler {
    val REMINDER_TIME: LocalTime = LocalTime.of(20, 0)

    fun schedule(context: Context, zone: ZoneId = ZoneId.systemDefault()) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        alarmManager.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            nextTriggerAt(ZonedDateTime.now(zone)).toInstant().toEpochMilli(),
            pendingIntent(context),
        )
    }

    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(pendingIntent(context))
    }

    /** Today's [REMINDER_TIME] if it's still ahead, otherwise tomorrow's. */
    internal fun nextTriggerAt(now: ZonedDateTime): ZonedDateTime {
        val todaysFire = now.with(REMINDER_TIME)
        return if (now < todaysFire) todaysFire else todaysFire.plusDays(1)
    }

    /** Convenience for tests/readability: the date the next fire lands on. */
    internal fun nextTriggerDate(now: ZonedDateTime): LocalDate = nextTriggerAt(now).toLocalDate()

    private fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_REMIND),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
