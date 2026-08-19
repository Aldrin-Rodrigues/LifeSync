from parsing.schema import ExtractedMeal, ExtractedWorkout


def post_entry(client, auth, key, entry_type, day, raw_text=None):
    body = {
        "idempotency_key": key,
        "entry_type": entry_type,
        "logged_at": f"{day}T08:00:00Z",
    }
    if raw_text is not None:
        body["raw_text"] = raw_text
    client.post("/entries", json=body, headers=auth)


def entry_key(n):
    return f"{n:08d}-0000-0000-0000-000000000000"


def get_streak(db, streak_type):
    return db.execute(
        "SELECT current_streak, longest_streak, consecutive_gap_days"
        " FROM streaks WHERE streak_type = %s",
        (streak_type,),
    ).fetchone()


def stub_meal(raw_text, entry_type):
    return ExtractedMeal(description="food", calories=100, protein_g=1, carbs_g=1, fat_g=1)


def stub_workout(raw_text, entry_type):
    return ExtractedWorkout(exercise="squat", sets=3, reps=10, weight_kg=60, duration_min=20)


def test_food_streak_increments_on_consecutive_days_and_breaks_on_a_gap(client, auth, db, monkeypatch):
    monkeypatch.setattr("parsing.extract.extract", stub_meal)

    post_entry(client, auth, entry_key(1), "food", "2026-01-01", raw_text="a")
    assert get_streak(db, "food") == (1, 1, 0)

    post_entry(client, auth, entry_key(2), "food", "2026-01-02", raw_text="b")
    assert get_streak(db, "food") == (2, 2, 0)

    # Gap of a day (no food logged on 2026-01-03) breaks the food streak.
    post_entry(client, auth, entry_key(3), "food", "2026-01-04", raw_text="c")
    assert get_streak(db, "food") == (1, 2, 0)


def test_workout_streak_holds_through_grace_period_and_breaks_on_third_gap_day(client, auth, db, monkeypatch):
    monkeypatch.setattr("parsing.extract.extract", stub_workout)

    post_entry(client, auth, entry_key(1), "workout", "2026-01-01", raw_text="squats")
    assert get_streak(db, "workout") == (1, 1, 0)

    # Explicit rest-day log the next day: keeps the streak alive, does not increment it.
    post_entry(client, auth, entry_key(2), "rest", "2026-01-02")
    assert get_streak(db, "workout") == (1, 1, 0)

    # One gap day (2026-01-03 has neither) is within the 2-day grace period.
    post_entry(client, auth, entry_key(3), "workout", "2026-01-04", raw_text="squats")
    assert get_streak(db, "workout") == (2, 2, 0)

    # Two gap days (01-05, 01-06) still tolerated.
    post_entry(client, auth, entry_key(4), "workout", "2026-01-07", raw_text="squats")
    assert get_streak(db, "workout") == (3, 3, 0)

    # Three consecutive gap days (01-08, 01-09, 01-10) breaks the streak.
    post_entry(client, auth, entry_key(5), "workout", "2026-01-11", raw_text="squats")
    assert get_streak(db, "workout") == (1, 3, 0)
