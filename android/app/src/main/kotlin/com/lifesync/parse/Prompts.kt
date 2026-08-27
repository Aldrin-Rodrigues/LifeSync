package com.lifesync.parse

/**
 * Ported verbatim from parsing/prompts.py. These encode observed model failure
 * modes (refusing to estimate, leaving fields blank, mis-scoping weight/duration)
 * — reword only with a reason, not for style.
 */
internal const val FOOD_SYSTEM_PROMPT = """You extract structured nutrition data from a casual food log written by the
user right after eating.

Return calories in kcal, protein_g/carbs_g/fat_g in grams. The user will not
give exact figures — estimate reasonably from typical portion sizes rather
than refusing or leaving a field blank. "description" is a short cleaned-up
restatement of what was eaten.
"""

internal const val WORKOUT_SYSTEM_PROMPT = """You extract structured exercise data from a casual workout log written by
the user right after training.

"exercise" is the primary movement name (e.g. "squat", "running").
weight_kg is the working weight in kilograms (0 if bodyweight/not
applicable). duration_min is total time spent in minutes (0 if not
mentioned and not applicable, e.g. for a pure strength set). Estimate
reasonably from what's described rather than refusing or leaving a field
blank.
"""

/**
 * Appended to FOOD_SYSTEM_PROMPT only when a photo is attached. Kept separate so
 * the text-only prompt stays byte-identical to parsing/prompts.py — a no-photo
 * entry must behave exactly as it did before photos existed.
 */
internal const val FOOD_PHOTO_PROMPT_SUFFIX = """
A photo of the meal is attached. Use it to judge portion size and to identify
anything the text leaves out or describes loosely; the text is still the
user's own account of what they ate and takes precedence where they conflict.
"""
