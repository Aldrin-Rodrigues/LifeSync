import logging

import psycopg
from apscheduler.schedulers.background import BackgroundScheduler
from apscheduler.triggers.cron import CronTrigger
from psycopg.rows import dict_row

from reporting.sheets import get_client, run_export
from server.config import get_settings

logger = logging.getLogger(__name__)


def run_export_job() -> None:
    settings = get_settings()
    try:
        client = get_client(settings.google_credentials_file)
        with psycopg.connect(settings.database_url, row_factory=dict_row) as conn:
            run_export(conn, client, settings.google_sheet_id)
    except Exception:
        # APScheduler already logs job exceptions, but log explicitly too
        # so a failed export is never silent in the server's own log.
        logger.exception("Sheets export failed")


def create_scheduler() -> BackgroundScheduler:
    settings = get_settings()
    scheduler = BackgroundScheduler()
    scheduler.add_job(
        run_export_job,
        CronTrigger(hour=settings.sheets_export_hour, minute=settings.sheets_export_minute),
        id="sheets_export",
    )
    return scheduler
