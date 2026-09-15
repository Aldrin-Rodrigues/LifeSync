package com.lifesync.data

/**
 * Grouping for the exercise library. An enum rather than a free String so the
 * seed can't drift on a typo and the picker has a stable display order — same
 * pattern as [EntryType] and [MealType].
 */
enum class MuscleGroup(val wireValue: String, val label: String) {
    CHEST("chest", "Chest"),
    BACK("back", "Back"),
    LEGS("legs", "Legs"),
    SHOULDERS("shoulders", "Shoulders"),
    ARMS("arms", "Arms"),
    CORE("core", "Core"),
}
