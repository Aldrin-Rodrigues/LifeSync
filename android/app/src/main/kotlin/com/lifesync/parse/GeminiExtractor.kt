package com.lifesync.parse

import android.util.Log
import com.lifesync.BuildConfig
import com.lifesync.data.EntryType
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject

private val JSON = "application/json".toMediaType()

private const val TAG = "GeminiExtractor"

private const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/"

// An alias, not a pinned version, and deliberately so: both gemini-2.0-flash
// and gemini-2.5-flash-lite 404'd against a fresh key ("no longer available to
// new users"). A pinned name eventually stops parsing entries altogether; the
// alias only drifts the estimates, and already-parsed rows are stored and
// exported, so past numbers never move. Swap here to A/B test, the way
// parsing/extract.py's MODEL constant did.
const val DEFAULT_GEMINI_MODEL = "gemini-flash-lite-latest"

/**
 * Turns a raw log string into validated structured data via the Gemini API.
 *
 * Replaces the Ollama call in parsing/extract.py. Every failure path — network,
 * HTTP error, malformed JSON, schema mismatch — surfaces as ExtractionError so
 * the caller can record parse_error and retry later, rather than writing a
 * partial row.
 */
class GeminiExtractor(
    private val apiKey: String,
    baseUrl: String = DEFAULT_BASE_URL,
    private val model: String = DEFAULT_GEMINI_MODEL,
    private val client: OkHttpClient = OkHttpClient.Builder()
        // Generation is slower than a plain REST call; a tight read timeout
        // would turn ordinary latency into a spurious parse failure.
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build(),
) {
    private val baseHttpUrl: HttpUrl = baseUrl.toHttpUrl()

    /** [photoJpeg] is optional; when absent the request is identical to a text-only one. */
    fun extractMeal(rawText: String, photoJpeg: ByteArray? = null): ExtractedMeal {
        val prompt =
            if (photoJpeg == null) FOOD_SYSTEM_PROMPT else FOOD_SYSTEM_PROMPT + FOOD_PHOTO_PROMPT_SUFFIX
        // Whether the image actually made it into the payload isn't visible
        // from the stored entry — photoUri only says one was attached.
        //
        // The entry text itself is logged only in debug builds. logcat is
        // readable over adb by anyone with the phone, and what you ate is not
        // something a release build should be leaving in the system log.
        Log.i(
            TAG,
            "extract food: photo=" + (photoJpeg?.let { "${it.size} bytes" } ?: "none") +
                ", text=${rawText.length} chars",
        )
        if (BuildConfig.DEBUG) Log.i(TAG, "extract food text: \"$rawText\"")
        val json = generate(rawText, prompt, ExtractionSchema.FOOD, photoJpeg)
        return try {
            ExtractedMeal(
                description = json.getString("description"),
                calories = json.getInt("calories"),
                proteinG = json.getDouble("protein_g"),
                carbsG = json.getDouble("carbs_g"),
                fatG = json.getDouble("fat_g"),
            ).also {
                // Same reasoning: the description and macros are health data.
                if (BuildConfig.DEBUG) Log.i(TAG, "extracted: $it") else Log.i(TAG, "extracted ok")
            }
        } catch (e: JSONException) {
            throw ExtractionError("Model output failed schema validation: ${e.message}", json.toString(), e)
        }
    }

    /**
     * Dispatch by entry type. Food is the only extractable type: workouts are
     * entered directly as routines and sets and never reach this class
     * (architecture.md §2.7), and rest days have nothing to extract.
     */
    fun extract(rawText: String, entryType: EntryType): Any = when (entryType) {
        EntryType.FOOD -> extractMeal(rawText)
        EntryType.WORKOUT -> throw ExtractionError("Workouts are not extracted")
        EntryType.REST -> throw ExtractionError("Rest entries have nothing to extract")
    }

    private fun generate(
        rawText: String,
        systemPrompt: String,
        schema: JSONObject,
        photoJpeg: ByteArray? = null,
    ): JSONObject {
        val body = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", listOf(JSONObject().put("text", systemPrompt)).toJsonArray()),
            )
            .put(
                "contents",
                listOf(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", buildParts(rawText, photoJpeg)),
                ).toJsonArray(),
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", schema),
            )

        val url = baseHttpUrl.newBuilder()
            .addPathSegments("models/$model:generateContent")
            .build()

        val request = Request.Builder()
            .url(url)
            // Header rather than a ?key= query param, so the key stays out of
            // URLs, logs, and crash reports.
            .header("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody(JSON))
            .build()

        val responseBody = try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    // 429 (free-tier quota) lands here like any other refusal:
                    // the entry stays PENDING/FAILED and is retried later.
                    throw ExtractionError("Gemini call failed: HTTP ${response.code}", text)
                }
                text
            }
        } catch (e: IOException) {
            throw ExtractionError("Gemini call failed: ${e.message}", null, e)
        }

        return parseCandidate(responseBody)
    }

    /** Unwrap candidates[0].content.parts[0].text, which itself holds the JSON we asked for. */
    private fun parseCandidate(responseBody: String): JSONObject {
        val envelope = try {
            JSONObject(responseBody)
        } catch (e: JSONException) {
            throw ExtractionError("Gemini response was not JSON", responseBody, e)
        }

        val text = try {
            envelope.getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        } catch (e: JSONException) {
            // Also the shape when the model returns no candidate at all —
            // e.g. a safety block, which has no parts to read.
            throw ExtractionError("Gemini returned no usable candidate", responseBody, e)
        }

        return try {
            JSONObject(text)
        } catch (e: JSONException) {
            throw ExtractionError("Model output was not valid JSON", text, e)
        }
    }
}

/** Text first, then the image — the text is the user's own account and leads. */
private fun buildParts(rawText: String, photoJpeg: ByteArray?): org.json.JSONArray {
    val parts = mutableListOf(JSONObject().put("text", rawText))
    if (photoJpeg != null) {
        parts += JSONObject().put(
            "inlineData",
            JSONObject()
                .put("mimeType", "image/jpeg")
                .put("data", android.util.Base64.encodeToString(photoJpeg, android.util.Base64.NO_WRAP)),
        )
    }
    return parts.toJsonArray()
}

private fun List<JSONObject>.toJsonArray() = org.json.JSONArray().also { array -> forEach(array::put) }
