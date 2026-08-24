package com.lifesync.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.lifesync.data.LifeSyncDatabase
import com.lifesync.security.CredentialStore
import com.lifesync.widget.updateStreakWidgets

private const val TAG = "SyncWorker"

/**
 * Pushes unsynced Room rows to `POST /entries`. Safe to run repeatedly and
 * concurrently-retried: idempotency_key makes a re-POST of an already-synced
 * row a no-op server-side, so a partial run followed by a retry never
 * duplicates data.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val credentials = CredentialStore(applicationContext)
        val serverUrl = credentials.serverUrl
        val token = credentials.token
        if (serverUrl.isNullOrBlank() || token.isNullOrBlank()) {
            // Nothing configured yet — retrying won't help until the user
            // sets a server URL/token in Settings, which itself triggers a
            // fresh enqueue.
            return Result.failure()
        }

        val dao = LifeSyncDatabase.getInstance(applicationContext).rawEntryDao()
        val api = EntriesApiClient(serverUrl, token)

        var anyFailure = false
        var anySynced = false
        for (entry in dao.getUnsynced()) {
            when (val result = api.postEntry(entry)) {
                is SyncResult.Accepted -> {
                    dao.markSynced(entry.id)
                    anySynced = true
                }
                is SyncResult.NetworkFailure -> {
                    Log.w(TAG, "network failure syncing entry ${entry.id}", result.cause)
                    anyFailure = true
                }
                is SyncResult.Rejected -> {
                    Log.w(TAG, "server rejected entry ${entry.id}: ${result.code} ${result.body}")
                    anyFailure = true
                }
            }
        }

        if (!anyFailure) {
            SyncState.recordSuccess(applicationContext)
        }
        if (anySynced) {
            // Repaint the widget's synced-status line without waiting for its
            // half-hourly refresh.
            updateStreakWidgets(applicationContext)
        }

        return if (anyFailure) Result.retry() else Result.success()
    }
}
