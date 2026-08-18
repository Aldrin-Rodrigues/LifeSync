def test_debug_routes_require_token(client):
    assert client.get("/debug/raw_entries").status_code == 401
    assert client.get("/debug/meals").status_code == 401
    assert client.get("/debug/workouts").status_code == 401
    assert client.get("/debug/streaks").status_code == 401


def test_list_raw_entries(client, auth, db):
    db.execute(
        "INSERT INTO raw_entries (idempotency_key, entry_type, raw_text, logged_at)"
        " VALUES (gen_random_uuid(), 'food', '2 eggs', now())"
    )

    response = client.get("/debug/raw_entries", headers=auth)

    assert response.status_code == 200
    body = response.json()
    assert len(body) == 1
    assert body[0]["entry_type"] == "food"
    assert body[0]["raw_text"] == "2 eggs"
    assert body[0]["parse_status"] == "pending"


def test_list_meals(client, auth, db):
    raw_id = db.execute(
        "INSERT INTO raw_entries (idempotency_key, entry_type, raw_text, logged_at)"
        " VALUES (gen_random_uuid(), 'food', '2 eggs', now()) RETURNING id"
    ).fetchone()[0]
    db.execute(
        "INSERT INTO meals (raw_entry_id, description, calories, protein_g,"
        " carbs_g, fat_g, logged_at)"
        " VALUES (%s, '2 eggs', 140, 12.5, 1.0, 10.0, now())",
        (raw_id,),
    )

    response = client.get("/debug/meals", headers=auth)

    assert response.status_code == 200
    body = response.json()
    assert len(body) == 1
    assert body[0]["raw_entry_id"] == raw_id
    assert body[0]["calories"] == 140


def test_list_workouts(client, auth, db):
    raw_id = db.execute(
        "INSERT INTO raw_entries (idempotency_key, entry_type, raw_text, logged_at)"
        " VALUES (gen_random_uuid(), 'workout', '3x10 squats', now()) RETURNING id"
    ).fetchone()[0]
    db.execute(
        "INSERT INTO workouts (raw_entry_id, exercise, sets, reps, weight_kg,"
        " logged_at)"
        " VALUES (%s, 'squats', 3, 10, 60.0, now())",
        (raw_id,),
    )

    response = client.get("/debug/workouts", headers=auth)

    assert response.status_code == 200
    body = response.json()
    assert len(body) == 1
    assert body[0]["exercise"] == "squats"
    assert body[0]["sets"] == 3


def test_list_streaks_returns_seeded_rows(client, auth):
    response = client.get("/debug/streaks", headers=auth)

    assert response.status_code == 200
    body = response.json()
    assert [row["streak_type"] for row in body] == ["food", "workout"]
    assert all(row["current_streak"] == 0 for row in body)
