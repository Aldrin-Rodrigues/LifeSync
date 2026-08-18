"""Runs against the real local Ollama — skipped if it's not reachable."""

import ollama
import pytest

from parsing.extract import extract
from parsing.schema import ExtractedMeal, ExtractedWorkout

try:
    ollama.list()
    OLLAMA_UP = True
except Exception:
    OLLAMA_UP = False

pytestmark = pytest.mark.skipif(not OLLAMA_UP, reason="Ollama not reachable")


def test_extract_food():
    result = extract("2 eggs and toast", "food")
    assert isinstance(result, ExtractedMeal)
    assert result.calories > 0


def test_extract_workout():
    result = extract("3 sets of 10 squats at 60kg", "workout")
    assert isinstance(result, ExtractedWorkout)
    assert result.sets == 3
