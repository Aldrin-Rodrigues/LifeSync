import psycopg
import pytest
from psycopg.rows import dict_row

from parsing.errors import ExtractionError
from parsing.schema import ExtractedMeal
from server.retry_failed import fetch_failed, retry_failed
from tests.conftest import TEST_DB_URL


@pytest.fixture
def dict_db():
    """dict_row connection, matching server/db.py's pool.

    The shared `db` fixture yields tuple rows, but process_entry reaches
    recompute_streaks/recompute_daily_summary, which index rows by column
    name — so retry_failed must be driven the way production drives it.
    """
    with psycopg.connect(TEST_DB_URL, row_factory=dict_row, autocommit=True) as conn:
        yield conn


FOOD_ENTRY = {
    "idempotency_key": "cccccccc-cccc-cccc-cccc-cccccccccccc",
    "entry_type": "food",
    "raw_text": "vada and sambar",
    "logged_at": "2026-08-24T08:00:00Z",
}

SECOND_FOOD_ENTRY = {
    "idempotency_key": "dddddddd-dddd-dddd-dddd-dddddddddddd",
    "entry_type": "food",
    "raw_text": "millet with mutton curry",
    "logged_at": "2026-08-24T13:00:00Z",
}


def _fail(raw_text, entry_type):
    raise ExtractionError("Ollama call failed: Failed to connect to Ollama.")


def _succeed(raw_text, entry_type):
    return ExtractedMeal(
        description=raw_text, calories=500, protein_g=15, carbs_g=60, fat_g=15
    )


def _log_while_ollama_is_down(client, auth, monkeypatch, *entries):
    monkeypatch.setattr("parsing.extract.extract", _fail)
    for entry in entries:
        client.post("/entries", json=entry, headers=auth)
    monkeypatch.undo()


def test_retry_recovers_an_entry_logged_while_ollama_was_down(
    client, auth, db, dict_db, monkeypatch
):
    _log_while_ollama_is_down(client, auth, monkeypatch, FOOD_ENTRY)

    assert db.execute("SELECT parse_status FROM raw_entries").fetchone()[0] == "failed"
    assert db.execute("SELECT count(*) FROM meals").fetchone()[0] == 0

    # Ollama is back: patch the module the pipeline actually calls, then retry.
    monkeypatch.setattr("parsing.extract.extract", _succeed)
    recovered, remaining = retry_failed(dict_db)

    assert (recovered, remaining) == (1, 0)

    row = db.execute("SELECT parse_status, parse_error FROM raw_entries").fetchone()
    assert row[0] == "parsed"
    # The stale failure message must not survive a successful retry.
    assert row[1] is None

    assert db.execute("SELECT count(*) FROM meals").fetchone()[0] == 1


def test_retry_recomputes_the_days_totals(client, auth, db, dict_db, monkeypatch):
    _log_while_ollama_is_down(client, auth, monkeypatch, FOOD_ENTRY, SECOND_FOOD_ENTRY)

    # The day exists but has no nutrition, because nothing parsed.
    assert db.execute("SELECT total_calories FROM daily_summary").fetchone()[0] == 0

    monkeypatch.setattr("parsing.extract.extract", _succeed)
    retry_failed(dict_db)

    assert db.execute("SELECT total_calories FROM daily_summary").fetchone()[0] == 1000


def test_rows_that_still_fail_are_reported_and_keep_their_error(
    client, auth, db, dict_db, monkeypatch
):
    _log_while_ollama_is_down(client, auth, monkeypatch, FOOD_ENTRY)

    # Ollama still down on the retry.
    monkeypatch.setattr("parsing.extract.extract", _fail)
    recovered, remaining = retry_failed(dict_db)

    assert (recovered, remaining) == (0, 1)
    row = db.execute("SELECT parse_status, parse_error FROM raw_entries").fetchone()
    assert row[0] == "failed"
    assert "Ollama" in row[1]


def test_dry_run_changes_nothing(client, auth, db, dict_db, monkeypatch, capsys):
    _log_while_ollama_is_down(client, auth, monkeypatch, FOOD_ENTRY)

    monkeypatch.setattr("parsing.extract.extract", _succeed)
    recovered, remaining = retry_failed(dict_db, dry_run=True)

    assert (recovered, remaining) == (0, 1)
    assert "would retry" in capsys.readouterr().out
    assert db.execute("SELECT parse_status FROM raw_entries").fetchone()[0] == "failed"
    assert db.execute("SELECT count(*) FROM meals").fetchone()[0] == 0


def test_nothing_to_do_is_not_an_error(dict_db):
    assert fetch_failed(dict_db) == []
    assert retry_failed(dict_db) == (0, 0)
