from datetime import date

from psycopg import Connection

# Workout streak only: up to this many consecutive days with neither a
# workout nor an explicit rest-day log are tolerated before the streak
# breaks (architecture.md §4). Food streak has no grace period.
WORKOUT_GRACE_DAYS = 2

SELECT_STREAK = """
    SELECT current_streak, longest_streak, last_logged_date, consecutive_gap_days
    FROM streaks WHERE streak_type = %(streak_type)s
    FOR UPDATE
"""
UPDATE_STREAK = """
    UPDATE streaks
    SET current_streak = %(current_streak)s,
        longest_streak = %(longest_streak)s,
        last_logged_date = %(last_logged_date)s,
        consecutive_gap_days = %(consecutive_gap_days)s
    WHERE streak_type = %(streak_type)s
"""


def recompute_streaks(conn: Connection, entry_date: date, entry_type: str) -> None:
    """Update the relevant streak row(s) for one newly-logged entry.

    Called synchronously alongside daily_summary recompute (Task 7's
    trigger point) — same "recompute now, not on a timer" approach.
    """
    if entry_type == "food":
        _apply(conn, "food", entry_date, counts_toward_streak=True, grace_days=0)
    elif entry_type == "workout":
        _apply(conn, "workout", entry_date, counts_toward_streak=True, grace_days=WORKOUT_GRACE_DAYS)
    elif entry_type == "rest":
        _apply(conn, "workout", entry_date, counts_toward_streak=False, grace_days=WORKOUT_GRACE_DAYS)


def _apply(
    conn: Connection,
    streak_type: str,
    entry_date: date,
    counts_toward_streak: bool,
    grace_days: int,
) -> None:
    with conn.cursor() as cur:
        cur.execute(SELECT_STREAK, {"streak_type": streak_type})
        row = cur.fetchone()
        current_streak = row["current_streak"]
        longest_streak = row["longest_streak"]
        last_logged_date = row["last_logged_date"]

        if last_logged_date is not None and entry_date <= last_logged_date:
            # Same-day resubmit is a no-op; an out-of-order backdated entry
            # is out of scope for v1 (would need a full history replay).
            return

        if last_logged_date is None:
            broken = False
        else:
            missed_days = (entry_date - last_logged_date).days - 1
            broken = missed_days > grace_days

        if broken:
            current_streak = 1 if counts_toward_streak else 0
        elif counts_toward_streak:
            current_streak += 1
        # else: a rest-day log within the grace period keeps the streak
        # alive without incrementing it (architecture.md §3 schema comment).

        longest_streak = max(longest_streak, current_streak)

        cur.execute(
            UPDATE_STREAK,
            {
                "streak_type": streak_type,
                "current_streak": current_streak,
                "longest_streak": longest_streak,
                "last_logged_date": entry_date,
                "consecutive_gap_days": 0,
            },
        )
