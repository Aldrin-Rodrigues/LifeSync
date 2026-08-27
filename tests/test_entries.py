FOOD_ENTRY = {
    "idempotency_key": "11111111-1111-1111-1111-111111111111",
    "entry_type": "food",
    "raw_text": "2 eggs and toast",
    "logged_at": "2026-08-17T08:00:00Z",
}


def test_new_entry_is_stored_and_parsed(client, auth, db, monkeypatch):
    # Extraction (Task 6) now runs synchronously in the same request, so by
    # response time parse_status has already moved past 'pending'. Stub the
    # extractor so this test stays about entry storage, not Ollama behavior.
    from parsing.schema import ExtractedMeal

    monkeypatch.setattr(
        "parsing.extract.extract",
        lambda raw_text, entry_type: ExtractedMeal(
            description="stub", calories=1, protein_g=1, carbs_g=1, fat_g=1
        ),
    )

    response = client.post("/entries", json=FOOD_ENTRY, headers=auth)

    assert response.status_code == 201
    assert response.json()["created"] is True

    row = db.execute(
        "SELECT entry_type, raw_text, parse_status, parse_error FROM raw_entries"
        " WHERE idempotency_key = %s",
        (FOOD_ENTRY["idempotency_key"],),
    ).fetchone()
    assert row == (
        "food",
        "2 eggs and toast",
        "parsed",
        None,
    )


def test_new_entry_triggers_a_sheets_export_when_configured(client, auth, monkeypatch):
    monkeypatch.setattr(
        "server.api.entries.get_settings",
        lambda: type("Settings", (), {"google_sheet_id": "sheet-id"})(),
    )
    ran = []
    monkeypatch.setattr("reporting.scheduler.run_export_job", lambda: ran.append(True))

    response = client.post("/entries", json=FOOD_ENTRY, headers=auth)

    assert response.status_code == 201
    # TestClient runs BackgroundTasks synchronously as part of the request,
    # so the export has already happened by the time we get the response.
    assert ran == [True]


def test_new_entry_skips_export_when_sheets_is_unconfigured(client, auth, monkeypatch):
    monkeypatch.setattr(
        "server.api.entries.get_settings",
        lambda: type("Settings", (), {"google_sheet_id": ""})(),
    )
    ran = []
    monkeypatch.setattr("reporting.scheduler.run_export_job", lambda: ran.append(True))

    response = client.post("/entries", json=FOOD_ENTRY, headers=auth)

    assert response.status_code == 201
    assert ran == []


def test_reposting_same_key_does_not_duplicate(client, auth, db):
    """A WorkManager retry of an already-accepted POST must be a no-op."""
    first = client.post("/entries", json=FOOD_ENTRY, headers=auth)
    second = client.post("/entries", json=FOOD_ENTRY, headers=auth)

    assert first.status_code == 201
    assert first.json()["created"] is True

    assert second.status_code == 200
    assert second.json()["created"] is False
    assert second.json()["id"] == first.json()["id"]

    count = db.execute("SELECT count(*) FROM raw_entries").fetchone()[0]
    assert count == 1


def test_rest_entry_needs_no_raw_text(client, auth, db):
    response = client.post(
        "/entries",
        json={
            "idempotency_key": "22222222-2222-2222-2222-222222222222",
            "entry_type": "rest",
            "logged_at": "2026-08-17T20:00:00Z",
        },
        headers=auth,
    )

    assert response.status_code == 201
    row = db.execute(
        "SELECT entry_type, raw_text FROM raw_entries"
    ).fetchone()
    assert row == ("rest", None)


def test_invalid_entry_type_is_rejected(client, auth, db):
    response = client.post(
        "/entries", json={**FOOD_ENTRY, "entry_type": "nonsense"}, headers=auth
    )

    assert response.status_code == 422
    assert db.execute("SELECT count(*) FROM raw_entries").fetchone()[0] == 0


def test_food_entry_requires_raw_text(client, auth):
    payload = {k: v for k, v in FOOD_ENTRY.items() if k != "raw_text"}
    assert client.post("/entries", json=payload, headers=auth).status_code == 422


def test_rest_entry_rejects_raw_text(client, auth):
    response = client.post(
        "/entries",
        json={**FOOD_ENTRY, "entry_type": "rest"},
        headers=auth,
    )
    assert response.status_code == 422
