import ollama
import pytest

from parsing.errors import ExtractionError

try:
    ollama.list()
    OLLAMA_UP = True
except Exception:
    OLLAMA_UP = False


FOOD_ENTRY = {
    "idempotency_key": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
    "entry_type": "food",
    "raw_text": "2 eggs and toast",
    "logged_at": "2026-08-17T08:00:00Z",
}

REST_ENTRY = {
    "idempotency_key": "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
    "entry_type": "rest",
    "logged_at": "2026-08-17T20:00:00Z",
}


@pytest.mark.skipif(not OLLAMA_UP, reason="Ollama not reachable")
def test_food_entry_gets_parsed(client, auth, db):
    client.post("/entries", json=FOOD_ENTRY, headers=auth)

    raw = db.execute("SELECT parse_status FROM raw_entries").fetchone()
    assert raw[0] == "parsed"

    meal = db.execute("SELECT calories FROM meals").fetchone()
    assert meal is not None
    assert meal[0] > 0


def test_extraction_failure_sets_parse_status_failed(client, auth, db, monkeypatch):
    def failing_extractor(raw_text, entry_type):
        raise ExtractionError("model unreachable")

    monkeypatch.setattr("parsing.extract.extract", failing_extractor)

    client.post("/entries", json=FOOD_ENTRY, headers=auth)

    row = db.execute(
        "SELECT parse_status, parse_error FROM raw_entries"
    ).fetchone()
    assert row == ("failed", "model unreachable")
    assert db.execute("SELECT count(*) FROM meals").fetchone()[0] == 0


def test_rest_entry_is_parsed_without_extraction(client, auth, db, monkeypatch):
    called = False

    def extractor_should_not_run(raw_text, entry_type):
        nonlocal called
        called = True

    monkeypatch.setattr("parsing.extract.extract", extractor_should_not_run)

    client.post("/entries", json=REST_ENTRY, headers=auth)

    assert called is False
    row = db.execute("SELECT parse_status FROM raw_entries").fetchone()
    assert row[0] == "parsed"
