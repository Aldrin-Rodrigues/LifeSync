package com.lifesync.security

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CredentialStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = CredentialStore(context)

    @Before
    fun setUp() {
        store.geminiApiKey = null
        store.sheetsServiceAccountJson = null
        store.sheetsSpreadsheetId = null
    }

    @Test
    fun roundTripsGeminiKey() {
        store.geminiApiKey = "AIzaTestKey"
        assertEquals("AIzaTestKey", store.geminiApiKey)
    }

    @Test
    fun roundTripsSpreadsheetId() {
        store.sheetsSpreadsheetId = "1AbC_dEf-GhIjK"
        assertEquals("1AbC_dEf-GhIjK", store.sheetsSpreadsheetId)
    }

    /** A real service-account key is multi-KB multi-line JSON — the PEM private
     *  key alone is ~1.7KB. Guards against any truncation in the storage layer. */
    @Test
    fun storesLargeMultiLineServiceAccountJsonIntact() {
        val json = serviceAccountJson()
        assertTrue("fixture too small to be a useful test", json.length > 2000)

        store.sheetsServiceAccountJson = json

        val read = store.sheetsServiceAccountJson
        assertEquals(json.length, read?.length)
        assertEquals(json, read)
        assertTrue("newlines lost", read!!.contains("\n"))
    }

    /** New instance = fresh prefs read, which is what survives a process restart. */
    @Test
    fun valuesSurviveNewStoreInstance() {
        val json = serviceAccountJson()
        store.geminiApiKey = "persisted-key"
        store.sheetsServiceAccountJson = json
        store.sheetsSpreadsheetId = "persisted-sheet"

        val reopened = CredentialStore(context)
        assertEquals("persisted-key", reopened.geminiApiKey)
        assertEquals(json, reopened.sheetsServiceAccountJson)
        assertEquals("persisted-sheet", reopened.sheetsSpreadsheetId)
    }

    @Test
    fun configuredChecksRequireBothSheetsValues() {
        assertFalse(store.isGeminiConfigured())
        assertFalse(store.isSheetsConfigured())

        store.geminiApiKey = "k"
        assertTrue(store.isGeminiConfigured())

        store.sheetsServiceAccountJson = serviceAccountJson()
        assertFalse("spreadsheet id still missing", store.isSheetsConfigured())

        store.sheetsSpreadsheetId = "sheet-id"
        assertTrue(store.isSheetsConfigured())
    }

    @Test
    fun blankIsNotConfigured() {
        store.geminiApiKey = "   "
        assertFalse(store.isGeminiConfigured())
    }

    private fun serviceAccountJson(): String {
        val pemBody = (1..44).joinToString("\n") { "MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQC$it" }
        return """
            {
              "type": "service_account",
              "project_id": "lifesync-test",
              "private_key_id": "0123456789abcdef0123456789abcdef01234567",
              "private_key": "-----BEGIN PRIVATE KEY-----\n$pemBody\n-----END PRIVATE KEY-----\n",
              "client_email": "lifesync@lifesync-test.iam.gserviceaccount.com",
              "client_id": "123456789012345678901",
              "token_uri": "https://oauth2.googleapis.com/token"
            }
        """.trimIndent()
    }
}
