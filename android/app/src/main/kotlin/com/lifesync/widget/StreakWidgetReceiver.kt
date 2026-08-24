package com.lifesync.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.updateAll

class StreakWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StreakWidget()
}

/**
 * Redraws every placed widget. Called after any local write that changes
 * what the widget shows — a log, or a sync marking rows synced — so the
 * widget never waits for its half-hourly `updatePeriodMillis` refresh.
 */
suspend fun updateStreakWidgets(context: Context) {
    StreakWidget().updateAll(context)
}
