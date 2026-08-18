from datetime import date

from psycopg import Connection

# food_streak_day / workout_streak_day are derived from raw_entries (an entry
# was *logged*), not from meals/workouts (which only exist on a successful
# parse) — matching the architecture's streak rule "any food entry logged
# that calendar day", independent of parse outcome.
RECOMPUTE = """
    INSERT INTO daily_summary (
        date, total_calories, total_protein_g, workout_count,
        rest_day, food_streak_day, workout_streak_day
    )
    SELECT
        %(entry_date)s,
        (SELECT COALESCE(SUM(calories), 0) FROM meals
            WHERE logged_at::date = %(entry_date)s),
        (SELECT COALESCE(SUM(protein_g), 0) FROM meals
            WHERE logged_at::date = %(entry_date)s),
        (SELECT COUNT(*) FROM workouts WHERE logged_at::date = %(entry_date)s),
        EXISTS (SELECT 1 FROM raw_entries
            WHERE entry_type = 'rest' AND logged_at::date = %(entry_date)s),
        EXISTS (SELECT 1 FROM raw_entries
            WHERE entry_type = 'food' AND logged_at::date = %(entry_date)s),
        EXISTS (SELECT 1 FROM raw_entries
            WHERE entry_type IN ('workout', 'rest') AND logged_at::date = %(entry_date)s)
    ON CONFLICT (date) DO UPDATE SET
        total_calories = EXCLUDED.total_calories,
        total_protein_g = EXCLUDED.total_protein_g,
        workout_count = EXCLUDED.workout_count,
        rest_day = EXCLUDED.rest_day,
        food_streak_day = EXCLUDED.food_streak_day,
        workout_streak_day = EXCLUDED.workout_streak_day
"""


def recompute_daily_summary(conn: Connection, entry_date: date) -> None:
    """Recompute one day's daily_summary row from raw_entries/meals/workouts.

    Called synchronously after every entry is processed (Task 6's pipeline),
    not on a timer — matching the locked architecture decision.
    """
    conn.execute(RECOMPUTE, {"entry_date": entry_date})
