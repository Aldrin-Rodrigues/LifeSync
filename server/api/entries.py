from fastapi import APIRouter, BackgroundTasks, Depends, Response, status
from psycopg import Connection

from server.auth import require_token
from server.config import get_settings
from server.db import get_conn
from server.pipeline import process_entry
from server.schemas.entries import EntryCreate, EntryCreateResponse

router = APIRouter(dependencies=[Depends(require_token)])

INSERT_ENTRY = """
    INSERT INTO raw_entries (idempotency_key, entry_type, raw_text, logged_at)
    VALUES (%(idempotency_key)s, %(entry_type)s, %(raw_text)s, %(logged_at)s)
    ON CONFLICT (idempotency_key) DO NOTHING
    RETURNING id
"""

SELECT_EXISTING = "SELECT id FROM raw_entries WHERE idempotency_key = %(key)s"


def _export_to_sheets() -> None:
    # Imported lazily, same as the startup scheduler wiring in server/main.py,
    # so the core server has no hard dependency on the reporting package when
    # Sheets export is unconfigured.
    from reporting.scheduler import run_export_job

    run_export_job()


@router.post("/entries", response_model=EntryCreateResponse)
def create_entry(
    entry: EntryCreate,
    response: Response,
    background_tasks: BackgroundTasks,
    conn: Connection = Depends(get_conn),
) -> EntryCreateResponse:
    """Accept an entry from the phone, ignoring re-sends of one already stored.

    WorkManager retries a POST whenever it cannot confirm success, so the same
    entry can legitimately arrive more than once; the unique idempotency_key
    makes those retries no-ops instead of duplicate rows.
    """
    with conn.cursor() as cur:
        cur.execute(INSERT_ENTRY, entry.model_dump(mode="python"))
        row = cur.fetchone()

        if row is not None:
            process_entry(
                conn, row["id"], entry.entry_type, entry.raw_text, entry.logged_at
            )
            # Runs after the response is already on its way back to the phone
            # (BackgroundTasks fire post-response) — the export is tied to
            # this sync event, not a nightly timer, but never adds latency to
            # the phone's request.
            if get_settings().google_sheet_id:
                background_tasks.add_task(_export_to_sheets)
            response.status_code = status.HTTP_201_CREATED
            return EntryCreateResponse(id=row["id"], created=True)

        # ON CONFLICT swallowed the insert: this key is already stored.
        cur.execute(SELECT_EXISTING, {"key": entry.idempotency_key})
        existing = cur.fetchone()

    return EntryCreateResponse(id=existing["id"], created=False)
