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
    """Full clear + rewrite. Only used for Streaks, which is always exactly
    2 rows regardless of how long the tracker has been running.
    """
    try:
        worksheet = spreadsheet.worksheet(title)
    except gspread.WorksheetNotFound:
        worksheet = spreadsheet.add_worksheet(title, rows=len(values) or 1, cols=len(values[0]))
    worksheet.clear()
    worksheet.update(values)


def _get_or_create_worksheet(
    spreadsheet: gspread.Spreadsheet, title: str, cols: int
) -> gspread.Worksheet:
    try:
        return spreadsheet.worksheet(title)
    except gspread.WorksheetNotFound:
        worksheet = spreadsheet.add_worksheet(title, rows=1, cols=cols)
        worksheet.append_row(DAILY_SUMMARY_HEADER)
        return worksheet


def _sync_daily_summary(spreadsheet: gspread.Spreadsheet, rows: list[dict[str, Any]]) -> None:
    """Upsert by date instead of clearing the tab: one row grows onto the
    end of the sheet per new day, and only a day whose data actually
    changed (almost always just today's) gets its row rewritten in place.
    Keeps the write volume flat as daily_summary accumulates years of
    history, instead of re-sending the whole table on every export.
    """
    worksheet = _get_or_create_worksheet(spreadsheet, "Daily Summary", len(DAILY_SUMMARY_HEADER))
    existing = worksheet.get_all_values()
    # A tab cleared by hand comes back as [[]], not [] — so an emptiness check
    # has to look for any non-empty row, not just an empty outer list. Without
    # restoring the header here the first appended row lands in A1, where the
    # next run reads it as the header: that date then never updates and gets
    # appended a second time.
    if not any(existing):
        worksheet.update([DAILY_SUMMARY_HEADER], "A1")
        existing = [DAILY_SUMMARY_HEADER]

    existing_by_date = {row[0]: (i, row) for i, row in enumerate(existing[1:], start=2)}
    last_column = chr(ord("A") + len(DAILY_SUMMARY_HEADER) - 1)

    updates = []
    appends = []
    for value_row in rows_to_values(DAILY_SUMMARY_HEADER, rows)[1:]:
        match = existing_by_date.get(value_row[0])
        if match is None:
            appends.append(value_row)
        elif match[1] != value_row:
            row_number = match[0]
            updates.append(
                {"range": f"A{row_number}:{last_column}{row_number}", "values": [value_row]}
            )

    if updates:
        worksheet.batch_update(updates)
    if appends:
        worksheet.append_rows(appends)


def run_export(conn: Connection, client: gspread.Client, sheet_id: str) -> None:
    """Push the current daily_summary and streaks tables to the Sheet."""
    spreadsheet = client.open_by_key(sheet_id)
    _sync_daily_summary(spreadsheet, fetch_daily_summary(conn))
    _write_worksheet(
        spreadsheet, "Streaks", rows_to_values(STREAKS_HEADER, fetch_streaks(conn))
    )
