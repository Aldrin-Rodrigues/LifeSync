package com.lifesync.data

/** Local-only display categorization for food entries — not part of the server's `raw_entries` wire schema. */
enum class MealType(val wireValue: String, val label: String) {
    BREAKFAST("breakfast", "Breakfast"),
    LUNCH("lunch", "Lunch"),
    DINNER("dinner", "Dinner"),
    SNACK("snack", "Snack"),
}
