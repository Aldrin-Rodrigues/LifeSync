package com.lifesync.parse

import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GeminiExtractorTest {
    private lateinit var server: MockWebServer
    private lateinit var extractor: GeminiExtractor

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        extractor = GeminiExtractor("test-key", server.url("/v1beta/").toString())
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun parsesMealFromCandidateText() {
        server.enqueue(candidate("""{"description":"2 eggs and toast","calories":320,"protein_g":18.5,"carbs_g":26,"fat_g":14.2}"""))

        val meal = extractor.extractMeal("2 eggs and toast")

        assertEquals("2 eggs and toast", meal.description)
        assertEquals(320, meal.calories)
        assertEquals(18.5, meal.proteinG, 0.001)
        assertEquals(26.0, meal.carbsG, 0.001)
        assertEquals(14.2, meal.fatG, 0.001)
    }

    @Test
    fun parsesWorkoutFromCandidateText() {
        server.enqueue(candidate("""{"exercise":"squat","sets":3,"reps":8,"weight_kg":80,"duration_min":0}"""))

        val workout = extractor.extractWorkout("3x8 squats at 80kg")

        assertEquals("squat", workout.exercise)
        assertEquals(3, workout.sets)
        assertEquals(8, workout.reps)
        assertEquals(80.0, workout.weightKg, 0.001)
        assertEquals(0.0, workout.durationMin, 0.001)
    }

    @Test
    fun sendsKeyAsHeaderNotQueryParam() {
        server.enqueue(candidate("""{"description":"x","calories":1,"protein_g":1,"carbs_g":1,"fat_g":1}"""))

        extractor.extractMeal("x")

        val request = server.takeRequest()
        assertEquals("test-key", request.getHeader("x-goog-api-key"))
        assertTrue("key leaked into the URL", !request.path!!.contains("test-key"))
    }

    @Test
    fun sendsSystemPromptAndResponseSchema() {
        server.enqueue(candidate("""{"description":"x","calories":1,"protein_g":1,"carbs_g":1,"fat_g":1}"""))

        extractor.extractMeal("x")

        val body = JSONObject(server.takeRequest().body.readUtf8())
        val system = body.getJSONObject("systemInstruction")
            .getJSONArray("parts").getJSONObject(0).getString("text")
        assertTrue("food prompt not sent", system.contains("estimate reasonably from typical portion sizes"))

        val config = body.getJSONObject("generationConfig")
        assertEquals("application/json", config.getString("responseMimeType"))
        val required = config.getJSONObject("responseSchema").getJSONArray("required")
        assertEquals(5, required.length())
    }

    /** Quota exhaustion on the free tier. Must fail cleanly, not write a partial row. */
    @Test
    fun rateLimitRaisesExtractionError() {
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"quota"}}"""))

        val error = assertThrows(ExtractionError::class.java) { extractor.extractMeal("x") }

        assertTrue(error.message!!.contains("429"))
        assertNotNull("response body should be kept for parse_error", error.rawOutput)
    }

    @Test
    fun malformedModelOutputRaisesExtractionErrorCarryingOutput() {
        server.enqueue(candidate("not json at all"))

        val error = assertThrows(ExtractionError::class.java) { extractor.extractMeal("x") }

        assertTrue(error.message!!.contains("not valid JSON"))
        assertEquals("not json at all", error.rawOutput)
    }

    /** JSON-mode guarantees syntax, not our shape — this is the actual validation step. */
    @Test
    fun schemaMismatchRaisesExtractionError() {
        server.enqueue(candidate("""{"description":"x","calories":320}"""))

        val error = assertThrows(ExtractionError::class.java) { extractor.extractMeal("x") }

        assertTrue(error.message!!.contains("schema validation"))
    }

    @Test
    fun safetyBlockWithNoCandidateRaisesExtractionError() {
        server.enqueue(MockResponse().setBody("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))

        val error = assertThrows(ExtractionError::class.java) { extractor.extractMeal("x") }

        assertTrue(error.message!!.contains("no usable candidate"))
    }

    @Test
    fun networkFailureRaisesExtractionError() {
        server.shutdown()

        val error = assertThrows(ExtractionError::class.java) { extractor.extractMeal("x") }

        assertTrue(error.message!!.contains("Gemini call failed"))
    }

    private fun candidate(text: String) = MockResponse().setBody(
        JSONObject().put(
            "candidates",
            org.json.JSONArray().put(
                JSONObject().put(
                    "content",
                    JSONObject().put(
                        "parts",
                        org.json.JSONArray().put(JSONObject().put("text", text)),
                    ),
                ),
            ),
        ).toString(),
    )
}
