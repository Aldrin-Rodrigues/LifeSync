package com.lifesync.data

/**
 * Extraction state for a raw entry. PARSED on a REST entry means "nothing
 * outstanding", not "extraction ran" — rest days have nothing to extract.
 */
enum class ParseStatus(val wireValue: String) {
    PENDING("pending"),
    PARSED("parsed"),
    FAILED("failed"),
}
