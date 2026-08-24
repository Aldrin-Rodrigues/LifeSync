package com.lifesync.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.lifesync.R
import com.lifesync.ui.MainActivity
import com.lifesync.widget.StreakWidgetData

object Reminders {
    const val CHANNEL_ID = "streak_reminders"
    private const val NOTIFICATION_ID = 1

    fun ensureChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Streak reminders",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "A daily nudge when the day's food or workout hasn't been logged yet."
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /**
     * Posts the day's reminder, or does nothing if both streaks are already
     * covered. Copy leads with what's at stake rather than a generic
     * "don't forget to log" — the streak number is the whole motivation.
     */
    fun notifyIfNeeded(context: Context, data: StreakWidgetData) {
        val foodMissing = !data.foodLoggedToday
        val workoutMissing = !data.workoutCoveredToday
        if (!foodMissing && !workoutMissing) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val (title, body) = copyFor(data, foodMissing, workoutMissing)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_fire)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setColor(NOTIFICATION_ACCENT)
            .setAutoCancel(true)
            .setContentIntent(openApp(context, MainActivity.OPEN_HOME, requestCode = 0))

        if (foodMissing) {
            builder.addAction(
                R.drawable.ic_fork_knife,
                "Log food",
                openApp(context, MainActivity.OPEN_LOG_FOOD, requestCode = 1),
            )
        }
        if (workoutMissing) {
            builder.addAction(
                R.drawable.ic_barbell,
                "Log workout",
                openApp(context, MainActivity.OPEN_LOG_WORKOUT, requestCode = 2),
            )
        }

        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
    }

    internal fun copyFor(
        data: StreakWidgetData,
        foodMissing: Boolean,
        workoutMissing: Boolean,
    ): Pair<String, String> = when {
        foodMissing && workoutMissing && data.foodStreak == 0 && data.workoutStreak == 0 ->
            "Nothing logged today" to "Log a meal or a workout to start a streak."

        foodMissing && workoutMissing ->
            "Both streaks on the line" to
                "Nothing logged today. Your ${data.foodStreak}-day food streak and " +
                "${data.workoutStreak}-day workout streak both end at midnight."

        foodMissing && data.foodStreak == 0 ->
            "No food logged today" to "One entry starts the streak."

        foodMissing ->
            "${data.foodStreak}-day food streak at risk" to
                "No food logged today. One entry keeps it alive."

        data.workoutGraceUsed >= StreakWidgetData.WORKOUT_GRACE_DAYS ->
            "${data.workoutStreak}-day workout streak breaks tonight" to
                "Grace is used up. Log a workout or a rest day before midnight."

        data.workoutStreak == 0 ->
            "No workout logged today" to "Log a workout, or a rest day if you're taking one."

        else ->
            "${data.workoutStreak}-day workout streak at risk" to
                "No workout today — ${data.workoutGraceUsed} of " +
                "${StreakWidgetData.WORKOUT_GRACE_DAYS} grace days used. " +
                "A rest day counts too."
    }

    private fun openApp(context: Context, target: String, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            MainActivity.deepLink(context, target),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    // Nocturne --color-accent; NotificationCompat takes a packed int, not a Compose Color.
    private const val NOTIFICATION_ACCENT = 0xFF9184D9.toInt()
}
