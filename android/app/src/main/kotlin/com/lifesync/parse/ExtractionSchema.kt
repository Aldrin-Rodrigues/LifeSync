package com.lifesync.parse

import org.json.JSONArray
import org.json.JSONObject

/**
 * Response schemas passed to Gemini's `generationConfig.responseSchema`, which
 * constrains generation to this shape. Ported from parsing/schema.py — same
 * fields, same required-ness; the type names are Gemini's OpenAPI-subset
 * spelling rather than JSON Schema's.
 *
 * Constraining generation is not the same as guaranteeing it: parsing still
 * validates, and a mismatch raises ExtractionError rather than yielding a
 * half-populated row.
 */
internal object ExtractionSchema {

    val FOOD: JSONObject
        get() = schema(
            "description" to "STRING",
            "calories" to "INTEGER",
            "protein_g" to "NUMBER",
            "carbs_g" to "NUMBER",
            "fat_g" to "NUMBER",
        )

    val WORKOUT: JSONObject
        get() = schema(
            "exercise" to "STRING",
            "sets" to "INTEGER",
            "reps" to "INTEGER",
            "weight_kg" to "NUMBER",
            "duration_min" to "NUMBER",
        )

    /** All fields are required — see the prompts' "rather than leaving a field blank". */
    private fun schema(vararg fields: Pair<String, String>): JSONObject {
        val properties = JSONObject()
        val order = JSONArray()
        for ((name, type) in fields) {
            properties.put(name, JSONObject().put("type", type))
            order.put(name)
        }
        return JSONObject()
            .put("type", "OBJECT")
            .put("properties", properties)
            .put("required", order)
            .put("propertyOrdering", order)
    }
}
