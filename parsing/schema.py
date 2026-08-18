from pydantic import BaseModel

# Passed to Ollama's `format` parameter to constrain generation to valid JSON
# matching this shape. Mirrors the `meals` / `workouts` columns exactly.

FOOD_JSON_SCHEMA = {
    "type": "object",
    "properties": {
        "description": {"type": "string"},
        "calories": {"type": "integer"},
        "protein_g": {"type": "number"},
        "carbs_g": {"type": "number"},
        "fat_g": {"type": "number"},
    },
    "required": ["description", "calories", "protein_g", "carbs_g", "fat_g"],
}

WORKOUT_JSON_SCHEMA = {
    "type": "object",
    "properties": {
        "exercise": {"type": "string"},
        "sets": {"type": "integer"},
        "reps": {"type": "integer"},
        "weight_kg": {"type": "number"},
        "duration_min": {"type": "number"},
    },
    "required": ["exercise", "sets", "reps", "weight_kg", "duration_min"],
}


class ExtractedMeal(BaseModel):
    """Validated shape of a model response for a food entry.

    Ollama's JSON-mode guarantees syntactically valid JSON, not that it
    matches our schema (e.g. calories returned as a string) — this model is
    the actual validation step.
    """

    description: str
    calories: int
    protein_g: float
    carbs_g: float
    fat_g: float


class ExtractedWorkout(BaseModel):
    exercise: str
    sets: int
    reps: int
    weight_kg: float
    duration_min: float
