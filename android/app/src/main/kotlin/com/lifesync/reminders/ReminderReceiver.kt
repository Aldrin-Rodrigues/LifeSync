package com.lifesync.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.lifesync.widget.StreakWidgetData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REMIND) return

        val appContext = context.applicationContext
        val pendingResult = goAsync()

        // Reading Room and posting the notification both need to happen off
        // the main thread; goAsync() keeps the receiver alive until we're done.
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Reminders.ensureChannel(appContext)
                Reminders.notifyIfNeeded(appContext, StreakWidgetData.load(appContext))
            } finally {
                // Re-arm before releasing, so a crash in the notification path
                // can never silently end the daily reminder chain.
                ReminderScheduler.schedule(appContext)
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_REMIND = "com.lifesync.action.REMIND"
    }
}
