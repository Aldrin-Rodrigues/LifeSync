import logging
from datetime import datetime

import psycopg
from apscheduler.schedulers.background import BackgroundScheduler
from apscheduler.triggers.cron import CronTrigger
from psycopg import Connection
from psycopg.rows import dict_row

from reporting.sheets import get_client, run_export
from server.config import get_settings

logger = logging.getLogger(__name__)


def has_exported_today(conn: Connection) -> bool:
    # Uses its own dict_row cursor so this works regardless of the caller's
    # connection-level row factory (tuples in tests' `db` fixture vs. the
    # dict rows used elsewhere in reporting/server).
    with conn.cursor(row_factory=dict_row) as cur:
        cur.execute(
            "SELECT EXISTS (SELECT 1 FROM export_runs WHERE ran_at::date = CURRENT_DATE) AS exported"
        )
        return bool(cur.fetchone()["exported"])


def run_export_job() -> None:
    settings = get_settings()
    try:
        client = get_client(settings.google_credentials_file)
        with psycopg.connect(settings.database_url, row_factory=dict_row) as conn:
            run_export(conn, client, settings.google_sheet_id)
            conn.execute("INSERT INTO export_runs DEFAULT VALUES")
    except Exception:
        # APScheduler already logs job exceptions, but log explicitly too
        # so a failed export is never silent in the server's own log.
        logger.exception("Sheets export failed")


def run_catch_up_export_if_missed() -> None:
    """Run the export immediately if today's scheduled cron fire was missed.

    BackgroundScheduler's in-memory CronTrigger only fires while the process
    is alive and running — if the laptop was asleep/off (or the server
    wasn't running yet) through today's scheduled time, that occurrence is
    silently dropped rather than replayed, and the next fire is tomorrow's.
    Called once at server startup, before the regular scheduler starts, so
    a wake-up doesn't wait a full extra day for the data to catch up.
    """
    settings = get_settings()
    scheduled_today = datetime.now().replace(
        hour=settings.sheets_export_hour,
        minute=settings.sheets_export_minute,
        second=0,
        microsecond=0,
    )
    if datetime.now() < scheduled_today:
        return

    with psycopg.connect(settings.database_url, row_factory=dict_row) as conn:
        if has_exported_today(conn):
            return

    logger.info("Missed today's scheduled Sheets export — running a catch-up export now")
    run_export_job()


def create_scheduler() -> BackgroundScheduler:
    settings = get_settings()
    scheduler = BackgroundScheduler()
    scheduler.add_job(
        run_export_job,
        CronTrigger(hour=settings.sheets_export_hour, minute=settings.sheets_export_minute),
        id="sheets_export",
    )
    return scheduler
