package com.lifesync.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.withLock

private const val IMMEDIATE_WORK_NAME = "reconcile-now"
private const val PERIODIC_WORK_NAME = "reconcile-periodic"

// WorkManager only serialises within a unique-work name, so the on-save run
// and the hourly tick are separate chains and could otherwise overlap — both
// reading getUnexported() before either marks, and appending the same rows
// twice. A process-wide lock is enough: both run in this one app process.
private val reconcileLock = kotlinx.coroutines.sync.Mutex()

internal suspend fun <T> withReconcileLock(block: suspend () -> T): T =
    reconcileLock.withLock { block() }

/**
 * Triggers for the reconcile worker: on every save, plus an hourly tick.
 *
 * Every enqueue requires NetworkType.CONNECTED, so WorkManager holds the work
 * until connectivity returns — logging itself never waits on any of this.
 */
object ReconcileScheduler {
    private val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    /** Call after logging an entry or saving credentials. */
    fun enqueueImmediate(context: Context) {
        val request = OneTimeWorkRequestBuilder<ReconcileWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context)
            .enqueueUniqueWork(IMMEDIATE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    /** Hourly safety net for anything an immediate run left behind. */
    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<ReconcileWorker>(1, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}
