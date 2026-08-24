package com.lifesync.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.time.Instant
import kotlinx.coroutines.flow.first

private val Context.syncStateStore: DataStore<Preferences> by preferencesDataStore("sync_state")

/**
 * When sync last got everything through to the laptop. Read by the widget
 * header only — nothing in the feedback loop is gated on it, per the "two
 * independent loops" invariant: a stale or absent timestamp means the
 * reliability loop is lagging, which is explicitly allowed.
 */
object SyncState {
    private val LAST_SUCCESS_AT = longPreferencesKey("last_success_at")

    suspend fun recordSuccess(context: Context, at: Instant = Instant.now()) {
        context.syncStateStore.edit { it[LAST_SUCCESS_AT] = at.toEpochMilli() }
    }

    suspend fun lastSuccessAt(context: Context): Instant? =
        context.syncStateStore.data.first()[LAST_SUCCESS_AT]?.let(Instant::ofEpochMilli)
}
