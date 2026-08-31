package com.lifesync.data

import androidx.room.TypeConverter
import java.time.Instant

class Converters {
    @TypeConverter
    fun fromInstant(value: Instant?): Long? = value?.toEpochMilli()

    @TypeConverter
    fun toInstant(value: Long?): Instant? = value?.let(Instant::ofEpochMilli)

    @TypeConverter
    fun fromEntryType(value: EntryType): String = value.wireValue

    @TypeConverter
    fun toEntryType(value: String): EntryType =
        EntryType.entries.first { it.wireValue == value }

    @TypeConverter
    fun fromParseStatus(value: ParseStatus): String = value.wireValue

    @TypeConverter
    fun toParseStatus(value: String): ParseStatus =
        ParseStatus.entries.first { it.wireValue == value }

    @TypeConverter
    fun fromMuscleGroup(value: MuscleGroup): String = value.wireValue

    @TypeConverter
    fun toMuscleGroup(value: String): MuscleGroup =
        MuscleGroup.entries.first { it.wireValue == value }

    @TypeConverter
    fun fromMealType(value: MealType?): String? = value?.wireValue

    @TypeConverter
    fun toMealType(value: String?): MealType? =
        value?.let { v -> MealType.entries.first { it.wireValue == v } }
}
