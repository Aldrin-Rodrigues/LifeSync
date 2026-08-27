package com.lifesync.parse

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val TAG = "GeminiLive"

/**
 * Hits the real Gemini API. Skipped unless a key is supplied:
 *
 *   ./gradlew connectedDebugAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=com.lifesync.parse.GeminiExtractorLiveTest \
 *     -Pandroid.testInstrumentationRunnerArguments.geminiApiKey=YOUR_KEY
 *
 * This is the go/no-go for the on-device pipeline (architecture.md §2.4): it
 * proves the model name resolves, responseSchema is honoured, and the macros
 * are plausible. Assertions are deliberately loose — this checks the contract
 * holds, not that any particular number is right. Read the logged output.
 */
@RunWith(AndroidJUnit4::class)
class GeminiExtractorLiveTest {

    private val apiKey: String
        get() = InstrumentationRegistry.getArguments().getString("geminiApiKey").orEmpty()

    private val foodLogs = listOf(
        "2 eggs and toast",
        "chicken biryani, about a plate and a half",
        "protein shake with a banana",
        "handful of almonds and a black coffee",
        "leftover pizza, 3 slices",
        "dal, rice and a bit of curd",
    )

    private val workoutLogs = listOf(
        "3x8 squats at 80kg",
        "ran 5k, took about 28 minutes",
        "push day - bench 4x6 at 60, some flies after",
        "45 min easy cycling",
    )

    @Test
    fun extractsPlausibleMacrosFromRealLogs() {
        assumeTrue("no geminiApiKey passed — skipping live test", apiKey.isNotBlank())
        val extractor = GeminiExtractor(apiKey)

        for (log in foodLogs) {
            val meal = extractor.extractMeal(log)
            Log.i(TAG, "FOOD | $log -> $meal")

            assertTrue("empty description for '$log'", meal.description.isNotBlank())
            assertTrue("implausible calories ${meal.calories} for '$log'", meal.calories in 1..5000)
            assertTrue("negative protein for '$log'", meal.proteinG >= 0)
            assertTrue("negative carbs for '$log'", meal.carbsG >= 0)
            assertTrue("negative fat for '$log'", meal.fatG >= 0)
        }
    }

    @Test
    fun extractsPlausibleWorkoutsFromRealLogs() {
        assumeTrue("no geminiApiKey passed — skipping live test", apiKey.isNotBlank())
        val extractor = GeminiExtractor(apiKey)

        for (log in workoutLogs) {
            val workout = extractor.extractWorkout(log)
            Log.i(TAG, "WORKOUT | $log -> $workout")

            assertTrue("empty exercise for '$log'", workout.exercise.isNotBlank())
            assertTrue("negative sets for '$log'", workout.sets >= 0)
            assertTrue("negative reps for '$log'", workout.reps >= 0)
            assertTrue("negative weight for '$log'", workout.weightKg >= 0)
            assertTrue("negative duration for '$log'", workout.durationMin >= 0)
        }
    }
}
