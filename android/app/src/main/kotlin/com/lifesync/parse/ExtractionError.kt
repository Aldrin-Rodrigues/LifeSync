package com.lifesync.parse

/**
 * Gemini was unreachable, returned malformed JSON, or returned JSON that
 * doesn't match the expected schema.
 *
 * [rawOutput] carries the model's response when there was one, so the caller
 * can store it in raw_entries.parseError for later debugging and retry.
 */
class ExtractionError(
    message: String,
    val rawOutput: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause)
