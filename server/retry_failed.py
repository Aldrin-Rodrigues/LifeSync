"""Re-run extraction for `raw_entries` rows left at parse_status='failed'.

CLAUDE.md requires a failed parse to stay queryable *and retriable*. It was
queryable from the start, but nothing actually retried it — so an entry
logged while Ollama happened to be down stayed `failed` forever and was
silently missing from every calorie total.

That isn't a rare case: Ollama runs by hand rather than as a managed
service, so it's down after every reboot until someone starts it. The phone
still accepts and syncs entries throughout — by design, the reliability
loop is allowed to lag — which means failures accumulate quietly.

Usage:
    .venv/bin/python -m server.retry_failed          # retry everything failed
    .venv/bin/python -m server.retry_failed --dry-run
"""

import argparse
import logging
from typing import Callable

import psycopg
from psycopg import Connection
from psycopg.rows import dict_row

from server.config import get_settings
from server.pipeline import process_entry

logger = logging.getLogger(__name__)

SELECT_FAILED = """
    SELECT id, entry_type, raw_text, logged_at, parse_error
    FROM raw_entries
    WHERE parse_status = 'failed'
    ORDER BY id
"""


def fetch_failed(conn: Connection) -> list[dict]:
    with conn.cursor(row_factory=dict_row) as cur:
        # Own dict_row cursor so this works whatever row factory the caller's
        # connection was opened with.
        cur.execute(SELECT_FAILED)
        return cur.fetchall()


def retry_failed(
    conn: Connection,
    extractor: Callable | None = None,
    dry_run: bool = False,
) -> tuple[int, int]:
    """Retry every failed row. Returns (recovered, still_failing).

    Each row goes through the same `process_entry` as a fresh POST, so a
    successful retry inserts the meal/workout and recomputes the day's
    summary and streaks exactly as the original ingest would have.
    """
    rows = fetch_failed(conn)
    if dry_run:
        for row in rows:
            print(f"would retry id={row['id']} {row['raw_text']!r} ({row['parse_error']})")
        return 0, len(rows)

    recovered = 0
    for row in rows:
        process_entry(conn, row["id"], row["entry_type"], row["raw_text"], row["logged_at"])
        status = conn.execute(
            "SELECT parse_status FROM raw_entries WHERE id = %s", (row["id"],)
        ).fetchone()
        # Tolerate either row factory for this one-column read.
        parse_status = status["parse_status"] if isinstance(status, dict) else status[0]
        if parse_status == "parsed":
            recovered += 1
            logger.info("recovered raw_entry %s", row["id"])
        else:
            logger.warning("raw_entry %s still failing", row["id"])

    return recovered, len(rows) - recovered


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="list what would be retried without calling Ollama or writing anything",
    )
    args = parser.parse_args()

    logging.basicConfig(level=logging.INFO, format="%(message)s")

    # dict_row to match server/db.py's pool: process_entry reaches
    # recompute_streaks/recompute_daily_summary, which index rows by column
    # name and raise TypeError on a tuple-row connection.
    with psycopg.connect(
        get_settings().database_url, row_factory=dict_row, autocommit=True
    ) as conn:
        recovered, remaining = retry_failed(conn, dry_run=args.dry_run)

    if args.dry_run:
        print(f"{remaining} failed row(s) would be retried")
    else:
        print(f"recovered {recovered}, still failing {remaining}")


if __name__ == "__main__":
    main()
