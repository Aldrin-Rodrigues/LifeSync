package com.lifesync.sheets

import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

private val JSON = "application/json".toMediaType()

private const val DEFAULT_BASE_URL = "https://sheets.googleapis.com/v4/spreadsheets/"

/**
 * Thin Sheets v4 client — the calls reporting/sheets.py got from gspread,
 * which is Python and doesn't survive the move on-device.
 *
 * Every failure surfaces as SheetsAuthError so the reconcile worker has one
 * error type to handle; a 401 invalidates the cached token so the next run
 * re-mints rather than repeating a stale one.
 */
internal class SheetsApi(
    private val spreadsheetId: String,
    private val auth: ServiceAccountAuth,
    baseUrl: String = DEFAULT_BASE_URL,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private val base = baseUrl.toHttpUrl()

    /** Titles of the tabs that currently exist. */
    fun tabTitles(): Set<String> {
        val url = base.newBuilder()
            .addPathSegment(spreadsheetId)
            .addQueryParameter("fields", "sheets.properties.title")
            .build()
        val body = execute(Request.Builder().url(url).get())
        return JSONObject(body).optJSONArray("sheets").orEmptyArray().mapObjects {
            it.getJSONObject("properties").getString("title")
        }.toSet()
    }

    fun createTab(title: String) {
        val url = base.newBuilder().addPathSegment("$spreadsheetId:batchUpdate").build()
        val payload = JSONObject().put(
            "requests",
            JSONArray().put(
                JSONObject().put(
                    "addSheet",
                    JSONObject().put("properties", JSONObject().put("title", title)),
                ),
            ),
        )
        execute(Request.Builder().url(url).post(payload.toString().toRequestBody(JSON)))
    }

    /** All values in a tab, header included. Empty tab yields an empty list. */
    fun readValues(tab: String): List<List<String>> {
        val url = base.newBuilder()
            .addPathSegment(spreadsheetId)
            .addPathSegments("values/${tab.encodeRange()}")
            .build()
        val body = execute(Request.Builder().url(url).get())
        return JSONObject(body).optJSONArray("values").orEmptyArray().mapArrays { row ->
            (0 until row.length()).map { row.optString(it) }
        }
    }

    fun appendRows(tab: String, rows: List<List<String>>) {
        if (rows.isEmpty()) return
        val url = base.newBuilder()
            .addPathSegment(spreadsheetId)
            .addPathSegments("values/${tab.encodeRange()}:append")
            .addQueryParameter("valueInputOption", "RAW")
            .addQueryParameter("insertDataOption", "INSERT_ROWS")
            .build()
        val payload = JSONObject().put("values", rows.toJsonValues())
        execute(Request.Builder().url(url).post(payload.toString().toRequestBody(JSON)))
    }

    /** One round-trip for many in-place row rewrites, matching gspread's batch_update. */
    fun batchUpdate(tab: String, updates: List<SheetsUpsert.RowUpdate>, lastColumn: String) {
        if (updates.isEmpty()) return
        val url = base.newBuilder()
            .addPathSegment(spreadsheetId)
            .addPathSegments("values:batchUpdate")
            .build()
        val data = JSONArray()
        for (update in updates) {
            data.put(
                JSONObject()
                    .put("range", "$tab!A${update.rowNumber}:$lastColumn${update.rowNumber}")
                    .put("values", listOf(update.values).toJsonValues()),
            )
        }
        val payload = JSONObject().put("valueInputOption", "RAW").put("data", data)
        execute(Request.Builder().url(url).post(payload.toString().toRequestBody(JSON)))
    }

    fun writeRows(tab: String, rows: List<List<String>>, startCell: String = "A1") {
        val url = base.newBuilder()
            .addPathSegment(spreadsheetId)
            .addPathSegments("values/${"$tab!$startCell".encodeRange()}")
            .addQueryParameter("valueInputOption", "RAW")
            .build()
        val payload = JSONObject().put("values", rows.toJsonValues())
        execute(Request.Builder().url(url).put(payload.toString().toRequestBody(JSON)))
    }

    fun clearTab(tab: String) {
        val url = base.newBuilder()
            .addPathSegment(spreadsheetId)
            .addPathSegments("values/${tab.encodeRange()}:clear")
            .build()
        execute(Request.Builder().url(url).post("{}".toRequestBody(JSON)))
    }

    private fun execute(builder: Request.Builder): String {
        val request = builder.header("Authorization", "Bearer ${auth.accessToken()}").build()
        return try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (response.code == 401) {
                    // Token rejected — drop it so the next attempt re-mints
                    // instead of replaying the same stale credential.
                    auth.invalidate()
                }
                if (!response.isSuccessful) {
                    throw SheetsAuthError("Sheets API ${request.method} failed: HTTP ${response.code} $text")
                }
                text
            }
        } catch (e: IOException) {
            throw SheetsAuthError("Sheets API call failed: ${e.message}", cause = e)
        }
    }
}

private fun String.encodeRange(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")

private fun List<List<String>>.toJsonValues(): JSONArray =
    JSONArray().also { outer -> forEach { row -> outer.put(JSONArray().also { r -> row.forEach(r::put) }) } }

private fun JSONArray?.orEmptyArray(): JSONArray = this ?: JSONArray()

private fun <T> JSONArray.mapObjects(transform: (JSONObject) -> T): List<T> =
    (0 until length()).map { transform(getJSONObject(it)) }

private fun <T> JSONArray.mapArrays(transform: (JSONArray) -> T): List<T> =
    (0 until length()).map { transform(getJSONArray(it)) }
