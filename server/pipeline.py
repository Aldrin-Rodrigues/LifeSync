from typing import Callable

from psycopg import Connection

import parsing.extract as extraction
from parsing.errors import ExtractionError
from parsing.schema import ExtractedMeal, ExtractedWorkout
from server.streaks import recompute_streaks
from server.summary import recompute_daily_summary

INSERT_MEAL = """
    INSERT INTO meals (raw_entry_id, description, calories, protein_g, carbs_g, fat_g, logged_at)
    VALUES (%(raw_entry_id)s, %(description)s, %(calories)s, %(protein_g)s, %(carbs_g)s, %(fat_g)s, %(logged_at)s)
"""

INSERT_WORKOUT = """
    INSERT INTO workouts (raw_entry_id, exercise, sets, reps, weight_kg, duration_min, logged_at)
    VALUES (%(raw_entry_id)s, %(exercise)s, %(sets)s, %(reps)s, %(weight_kg)s, %(duration_min)s, %(logged_at)s)
"""

# parse_error is cleared, not just left behind: a row retried after Ollama
# was down would otherwise read parse_status='parsed' while still carrying
# "Failed to connect to Ollama", which contradicts itself and misleads
# anyone debugging later.
MARK_PARSED = (
    "UPDATE raw_entries SET parse_status = 'parsed', parse_error = NULL WHERE id = %(id)s"
)
MARK_FAILED = (
    "UPDATE raw_entries SET parse_status = 'failed', parse_error = %(error)s"
    " WHERE id = %(id)s"
)


def process_entry(
    conn: Connection,
    raw_entry_id: int,
    entry_type: str,
    raw_text: str | None,
    logged_at,
    extractor: Callable[[str, str], ExtractedMeal | ExtractedWorkout] | None = None,
) -> None:
    """Extract structured data for one raw_entries row and store the result.

    Called synchronously right after POST /entries inserts a new row — no
    background worker, matching the rest of the pipeline's "recompute now,
    not on a timer" approach at this data volume.
    """
    if entry_type == "rest":
        # Nothing to extract; 'parsed' here means "nothing outstanding",
        # not "extraction ran".
        conn.execute(MARK_PARSED, {"id": raw_entry_id})
    else:
        extractor = extractor or extraction.extract
        try:
            result = extractor(raw_text, entry_type)
        except ExtractionError as exc:
            conn.execute(MARK_FAILED, {"id": raw_entry_id, "error": str(exc)})
        else:
            params = {
                "raw_entry_id": raw_entry_id,
                "logged_at": logged_at,
                **result.model_dump(),
            }
            if entry_type == "food":
                conn.execute(INSERT_MEAL, params)
            else:
                conn.execute(INSERT_WORKOUT, params)
            conn.execute(MARK_PARSED, {"id": raw_entry_id})

    # Runs for every entry regardless of parse outcome: food_streak_day /
    # workout_streak_day reflect an entry being *logged*, not successfully
    # parsed (see server/summary.py).
    recompute_daily_summary(conn, logged_at.date())
    recompute_streaks(conn, logged_at.date(), entry_type)
