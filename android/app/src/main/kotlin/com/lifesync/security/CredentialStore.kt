package com.lifesync.security

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * On-device secrets + config, in EncryptedSharedPreferences rather than plain
 * SharedPreferences — CLAUDE.md invariant.
 *
 * serverUrl/token belong to the laptop sync path and go away once
 * ReconcileWorker replaces SyncWorker (architecture.md §7).
 */
class CredentialStore(context: Context) {
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val prefs = EncryptedSharedPreferences.create(
        context,
        "lifesync_credentials",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    var serverUrl: String?
        get() = prefs.getString(KEY_SERVER_URL, null)
        set(value) = prefs.edit().putString(KEY_SERVER_URL, value).apply()

    var token: String?
        get() = prefs.getString(KEY_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_TOKEN, value).apply()

    var geminiApiKey: String?
        get() = prefs.getString(KEY_GEMINI_API_KEY, null)
        set(value) = prefs.edit().putString(KEY_GEMINI_API_KEY, value).apply()

    /** Full service-account JSON document (several KB). Parsed by the auth layer, not here. */
    var sheetsServiceAccountJson: String?
        get() = prefs.getString(KEY_SHEETS_SERVICE_ACCOUNT_JSON, null)
        set(value) = prefs.edit().putString(KEY_SHEETS_SERVICE_ACCOUNT_JSON, value).apply()

    /** The one spreadsheet the service account is scoped to (architecture.md §2.6). */
    var sheetsSpreadsheetId: String?
        get() = prefs.getString(KEY_SHEETS_SPREADSHEET_ID, null)
        set(value) = prefs.edit().putString(KEY_SHEETS_SPREADSHEET_ID, value).apply()

    fun isConfigured(): Boolean = !serverUrl.isNullOrBlank() && !token.isNullOrBlank()

    fun isGeminiConfigured(): Boolean = !geminiApiKey.isNullOrBlank()

    fun isSheetsConfigured(): Boolean =
        !sheetsServiceAccountJson.isNullOrBlank() && !sheetsSpreadsheetId.isNullOrBlank()

    private companion object {
        const val KEY_SERVER_URL = "server_url"
        const val KEY_TOKEN = "token"
        const val KEY_GEMINI_API_KEY = "gemini_api_key"
        const val KEY_SHEETS_SERVICE_ACCOUNT_JSON = "sheets_service_account_json"
        const val KEY_SHEETS_SPREADSHEET_ID = "sheets_spreadsheet_id"
    }
}
