from typing import Any

import gspread
from psycopg import Connection

DAILY_SUMMARY_HEADER = [
    "date",
    "total_calories",
    "total_protein_g",
    "workout_count",
    "rest_day",
    "food_streak_day",
    "workout_streak_day",
]

STREAKS_HEADER = [
    "streak_type",
    "current_streak",
    "longest_streak",
    "last_logged_date",
    "consecutive_gap_days",
]

FETCH_DAILY_SUMMARY = f"SELECT {', '.join(DAILY_SUMMARY_HEADER)} FROM daily_summary ORDER BY date"
FETCH_STREAKS = f"SELECT {', '.join(STREAKS_HEADER)} FROM streaks ORDER BY streak_type"


def get_client(credentials_file: str) -> gspread.Client:
    return gspread.service_account(filename=credentials_file)


def fetch_daily_summary(conn: Connection) -> list[dict[str, Any]]:
    return conn.execute(FETCH_DAILY_SUMMARY).fetchall()


def fetch_streaks(conn: Connection) -> list[dict[str, Any]]:
    return conn.execute(FETCH_STREAKS).fetchall()


def _cell(value: Any) -> str:
    if value is None:
        return ""
    if isinstance(value, bool):
        return "TRUE" if value else "FALSE"
    return str(value)


def rows_to_values(header: list[str], rows: list[dict[str, Any]]) -> list[list[str]]:
    return [header] + [[_cell(row[column]) for column in header] for row in rows]


def _write_worksheet(
    spreadsheet: gspread.Spreadsheet, title: str, values: list[list[str]]
) -> None:
    try:
        worksheet = spreadsheet.worksheet(title)
    except gspread.WorksheetNotFound:
        worksheet = spreadsheet.add_worksheet(title, rows=len(values) or 1, cols=len(values[0]))
    worksheet.clear()
    worksheet.update(values)


def run_export(conn: Connection, client: gspread.Client, sheet_id: str) -> None:
    """Push the current daily_summary and streaks tables to the Sheet.

    Full overwrite of each tab rather than an incremental append — the
    source tables are small (a few hundred days at most) and this keeps
    the export idempotent with no local "what's already synced" state to
    track.
    """
    spreadsheet = client.open_by_key(sheet_id)
    _write_worksheet(
        spreadsheet,
        "Daily Summary",
        rows_to_values(DAILY_SUMMARY_HEADER, fetch_daily_summary(conn)),
    )
    _write_worksheet(
        spreadsheet, "Streaks", rows_to_values(STREAKS_HEADER, fetch_streaks(conn))
    )
