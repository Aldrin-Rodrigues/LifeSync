package com.lifesync.data

/** Mirrors the `entry_type` CHECK constraint on the server's raw_entries table. */
enum class EntryType(val wireValue: String) {
    FOOD("food"),
    WORKOUT("workout"),
    REST("rest"),
}
