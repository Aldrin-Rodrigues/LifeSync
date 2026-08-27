"""Test fixtures.

Tests run against a dedicated `lifesync_test` database in the same Docker
container as the dev database, so they never touch real logged data.
"""

import os
from collections.abc import Iterator
from pathlib import Path

import psycopg
import pytest
from fastapi.testclient import TestClient
from psycopg import sql

ADMIN_URL = "postgresql://lifesync:lifesync@localhost:5432/postgres"
TEST_DB = "lifesync_test"
TEST_DB_URL = f"postgresql://lifesync:lifesync@localhost:5432/{TEST_DB}"
TEST_TOKEN = "test-token-value"

MIGRATIONS_DIR = Path(__file__).resolve().parents[1] / "server" / "migrations"


@pytest.fixture(scope="session", autouse=True)
def test_database() -> Iterator[None]:
    """Point the app at a freshly migrated test database for the whole run."""
    # Set before importing settings so both the DI layer and the app lifespan
    # (which builds the pool directly) see the test values.
    os.environ["DATABASE_URL"] = TEST_DB_URL
    os.environ["ENTRIES_TOKEN"] = TEST_TOKEN
    # Force Sheets export off for the whole suite regardless of what's in
    # .env: without this, every client-fixture lifespan and (since the
    # per-entry export trigger) every POST /entries hits the real Google
    # Sheets API — slow, quota-exhausting, and racing test teardown's
    # TRUNCATE for the same rows (real deadlocks were observed). Tests that
    # want to exercise the export path opt in explicitly via monkeypatch.
    os.environ["GOOGLE_SHEET_ID"] = ""

    from server.config import get_settings

    get_settings.cache_clear()

    with psycopg.connect(ADMIN_URL, autocommit=True) as conn:
        conn.execute(
            sql.SQL("DROP DATABASE IF EXISTS {}").format(sql.Identifier(TEST_DB))
        )
        conn.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(TEST_DB)))

    with psycopg.connect(TEST_DB_URL, autocommit=True) as conn:
        for migration in sorted(MIGRATIONS_DIR.glob("*.sql")):
            conn.execute(migration.read_text())

    yield

    get_settings.cache_clear()


@pytest.fixture
def db() -> Iterator[psycopg.Connection]:
    """Direct connection for asserting on rows the API wrote."""
    with psycopg.connect(TEST_DB_URL, autocommit=True) as conn:
        yield conn


@pytest.fixture(autouse=True)
def reset_tables() -> Iterator[None]:
    """Leave the database empty between tests, with streaks back at seed state."""
    yield
    with psycopg.connect(TEST_DB_URL, autocommit=True) as conn:
        conn.execute(
            "TRUNCATE meals, workouts, daily_summary, raw_entries, export_runs"
            " RESTART IDENTITY CASCADE"
        )
        conn.execute(
            "UPDATE streaks SET current_streak = 0, longest_streak = 0,"
            " last_logged_date = NULL, consecutive_gap_days = 0"
        )


@pytest.fixture(autouse=True)
def reset_rate_limits() -> Iterator[None]:
    """Refill the rate-limit buckets before every test.

    They're module-level singletons in server.main, so they outlive any one
    TestClient: without this, a test that deliberately floods the server
    leaves the next one throttled, and the suite starts failing on ordering
    rather than on behaviour.
    """
    from server.main import app

    for bucket in getattr(app.state, "rate_limit_buckets", {}).values():
        bucket.reset()
    yield


@pytest.fixture
def client() -> Iterator[TestClient]:
    from server.main import app

    # Context manager so the lifespan runs and the connection pool is opened.
    with TestClient(app) as test_client:
        yield test_client


@pytest.fixture
def auth() -> dict[str, str]:
    return {"Authorization": f"Bearer {TEST_TOKEN}"}
