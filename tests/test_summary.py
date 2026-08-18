from parsing.errors import ExtractionError
from parsing.schema import ExtractedMeal, ExtractedWorkout

DATE = "2026-08-17"


def stub_extractor(raw_text, entry_type):
    if entry_type == "food":
        return ExtractedMeal(
            description="oatmeal", calories=300, protein_g=10, carbs_g=50, fat_g=5
        )
    return ExtractedWorkout(
        exercise="squat", sets=3, reps=10, weight_kg=60, duration_min=20
    )


def test_summary_reflects_food_and_workout_on_same_day(client, auth, db, monkeypatch):
    monkeypatch.setattr("parsing.extract.extract", stub_extractor)

    client.post(
        "/entries",
        json={
            "idempotency_key": "10000000-0000-0000-0000-000000000001",
            "entry_type": "food",
            "raw_text": "oatmeal",
            "logged_at": f"{DATE}T08:00:00Z",
        },
        headers=auth,
    )
    client.post(
        "/entries",
        json={
            "idempotency_key": "10000000-0000-0000-0000-000000000002",
            "entry_type": "workout",
            "raw_text": "squats",
            "logged_at": f"{DATE}T18:00:00Z",
        },
        headers=auth,
    )

    rows = db.execute("SELECT count(*) FROM daily_summary").fetchone()
    assert rows[0] == 1

    row = db.execute(
        "SELECT total_calories, total_protein_g, workout_count,"
        " rest_day, food_streak_day, workout_streak_day"
        " FROM daily_summary WHERE date = %s",
        (DATE,),
    ).fetchone()
    assert row == (300, 10, 1, False, True, True)


def test_rest_entry_sets_workout_streak_day_without_a_workout(client, auth, db):
    client.post(
        "/entries",
        json={
            "idempotency_key": "20000000-0000-0000-0000-000000000001",
            "entry_type": "rest",
            "logged_at": f"{DATE}T20:00:00Z",
        },
        headers=auth,
    )

    row = db.execute(
        "SELECT workout_count, rest_day, food_streak_day, workout_streak_day"
        " FROM daily_summary WHERE date = %s",
        (DATE,),
    ).fetchone()
    assert row == (0, True, False, True)


def test_failed_parse_still_counts_as_food_streak_day(client, auth, db, monkeypatch):
    def failing_extractor(raw_text, entry_type):
        raise ExtractionError("boom")

    monkeypatch.setattr("parsing.extract.extract", failing_extractor)

    client.post(
        "/entries",
        json={
            "idempotency_key": "30000000-0000-0000-0000-000000000001",
            "entry_type": "food",
            "raw_text": "something unparseable",
            "logged_at": f"{DATE}T08:00:00Z",
        },
        headers=auth,
    )

    assert db.execute("SELECT count(*) FROM meals").fetchone()[0] == 0

    row = db.execute(
        "SELECT total_calories, food_streak_day FROM daily_summary WHERE date = %s",
        (DATE,),
    ).fetchone()
    assert row == (0, True)
