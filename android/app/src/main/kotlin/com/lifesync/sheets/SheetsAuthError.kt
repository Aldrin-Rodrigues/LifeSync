package com.lifesync.sheets

/**
 * The service-account key is missing/malformed, or the token exchange failed.
 *
 * Distinct from a transient network failure by intent: a malformed key will
 * never succeed on retry and needs the user to paste a new one, whereas an
 * exchange failure may be temporary. Callers should surface the former.
 */
class SheetsAuthError(
    message: String,
    val permanent: Boolean = false,
    cause: Throwable? = null,
) : Exception(message, cause)
