package com.lifesync.sync

import com.lifesync.data.RawEntry
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

private val JSON = "application/json".toMediaType()

/** Whether the server accepted the entry — 2xx means it's stored (new or a safe replay). */
sealed class SyncResult {
    data object Accepted : SyncResult()
    data class Rejected(val code: Int, val body: String) : SyncResult()
    data class NetworkFailure(val cause: IOException) : SyncResult()
}

/** Thin client for `POST /entries`, matching server/schemas/entries.py's EntryCreate. */
class EntriesApiClient(
    private val serverUrl: String,
    private val token: String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build(),
) {
    fun postEntry(entry: RawEntry): SyncResult {
        val body = JSONObject().apply {
            put("idempotency_key", entry.idempotencyKey)
            put("entry_type", entry.entryType.wireValue)
            put("raw_text", entry.rawText ?: JSONObject.NULL)
            put("logged_at", entry.loggedAt.toString())
        }

        val request = Request.Builder()
            .url(serverUrl.trimEnd('/') + "/entries")
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(JSON))
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    SyncResult.Accepted
                } else {
                    SyncResult.Rejected(response.code, response.body?.string().orEmpty())
                }
            }
        } catch (e: IOException) {
            SyncResult.NetworkFailure(e)
        }
    }
}
