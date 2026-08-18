from typing import Literal, overload

import ollama
from pydantic import ValidationError

from parsing.errors import ExtractionError
from parsing.prompts import FOOD_SYSTEM_PROMPT, WORKOUT_SYSTEM_PROMPT
from parsing.schema import (
    FOOD_JSON_SCHEMA,
    WORKOUT_JSON_SCHEMA,
    ExtractedMeal,
    ExtractedWorkout,
)

MODEL = "llama3.2"  # starting model; swap here to A/B test (see architecture.md §2.4)

_CONFIG: dict[str, tuple[str, dict, type]] = {
    "food": (FOOD_SYSTEM_PROMPT, FOOD_JSON_SCHEMA, ExtractedMeal),
    "workout": (WORKOUT_SYSTEM_PROMPT, WORKOUT_JSON_SCHEMA, ExtractedWorkout),
}


@overload
def extract(raw_text: str, entry_type: Literal["food"]) -> ExtractedMeal: ...
@overload
def extract(raw_text: str, entry_type: Literal["workout"]) -> ExtractedWorkout: ...


def extract(
    raw_text: str, entry_type: Literal["food", "workout"]
) -> ExtractedMeal | ExtractedWorkout:
    """Turn a raw log string into validated structured data via Ollama.

    Raises ExtractionError if Ollama is unreachable, returns malformed JSON,
    or returns JSON that doesn't match the expected schema. Callers (Task 6)
    catch this and set raw_entries.parse_status = 'failed'.
    """
    system_prompt, json_schema, model_cls = _CONFIG[entry_type]

    try:
        response = ollama.chat(
            model=MODEL,
            messages=[
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": raw_text},
            ],
            format=json_schema,
        )
    except Exception as exc:  # connection error, model not pulled, etc.
        raise ExtractionError(f"Ollama call failed: {exc}") from exc

    content = response["message"]["content"]

    try:
        return model_cls.model_validate_json(content)
    except ValidationError as exc:
        raise ExtractionError(
            f"Model output failed schema validation: {exc}", raw_output=content
        ) from exc
