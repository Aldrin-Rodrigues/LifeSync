import logging
from datetime import datetime, timedelta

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


def last_export_at(conn: Connection) -> datetime | None:
    with conn.cursor(row_factory=dict_row) as cur:
        cur.execute("SELECT MAX(ran_at) AS last_ran FROM export_runs")
        return cur.fetchone()["last_ran"]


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


def _most_recent_scheduled_occurrence(now: datetime, hour: int, minute: int) -> datetime:
    scheduled_today = now.replace(hour=hour, minute=minute, second=0, microsecond=0)
    return scheduled_today if now >= scheduled_today else scheduled_today - timedelta(days=1)


def run_catch_up_export_if_missed() -> None:
    """Run the export immediately if the most recent scheduled cron fire was missed.

    BackgroundScheduler's in-memory CronTrigger only fires while the process
    is alive and running — if the laptop was asleep/off through a scheduled
    time, that occurrence is silently dropped rather than replayed. Checking
    only "did *today's* slot get missed" isn't enough: if the process
    restarts the next calendar day, before that day's own scheduled time has
    arrived, that check sees "today's time hasn't passed yet" and defers to
    tonight — silently ignoring the fact that yesterday's occurrence was
    never run at all. Instead this looks at the most recent scheduled
    occurrence (today's if it's already passed, otherwise yesterday's) and
    catches up whenever no export has run since then. Called once at server
    startup, before the regular scheduler starts.
    """
    settings = get_settings()
    now = datetime.now().astimezone()
    most_recent_occurrence = _most_recent_scheduled_occurrence(
        now, settings.sheets_export_hour, settings.sheets_export_minute
    )

    with psycopg.connect(settings.database_url, row_factory=dict_row) as conn:
        last_ran = last_export_at(conn)

    if last_ran is not None and last_ran >= most_recent_occurrence:
        return

    logger.info("Missed the last scheduled Sheets export — running a catch-up export now")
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
