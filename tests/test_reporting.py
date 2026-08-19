from unittest.mock import MagicMock

import gspread
import psycopg
from psycopg.rows import dict_row

from reporting.sheets import (
    DAILY_SUMMARY_HEADER,
    STREAKS_HEADER,
    _write_worksheet,
    rows_to_values,
    run_export,
)
from tests.conftest import TEST_DB_URL


def test_rows_to_values_formats_bools_and_nulls():
    rows = [
        {"date": "2026-08-17", "total_calories": 300, "rest_day": False},
        {"date": "2026-08-18", "total_calories": None, "rest_day": True},
    ]
    values = rows_to_values(["date", "total_calories", "rest_day"], rows)

    assert values == [
        ["date", "total_calories", "rest_day"],
        ["2026-08-17", "300", "FALSE"],
        ["2026-08-18", "", "TRUE"],
    ]


def test_write_worksheet_creates_missing_tab_then_overwrites():
    spreadsheet = MagicMock()
    spreadsheet.worksheet.side_effect = gspread.WorksheetNotFound()
    values = [["a", "b"], ["1", "2"]]

    _write_worksheet(spreadsheet, "Daily Summary", values)

    spreadsheet.add_worksheet.assert_called_once_with("Daily Summary", rows=2, cols=2)
    worksheet = spreadsheet.add_worksheet.return_value
    worksheet.clear.assert_called_once()
    worksheet.update.assert_called_once_with(values)


def test_run_export_pushes_daily_summary_and_streaks(client, auth):
    client.post(
        "/entries",
        json={
            "idempotency_key": "40000000-0000-0000-0000-000000000001",
            "entry_type": "rest",
            "logged_at": "2026-08-17T20:00:00Z",
        },
        headers=auth,
    )

    fake_client = MagicMock()
    spreadsheet = fake_client.open_by_key.return_value
    spreadsheet.worksheet.side_effect = gspread.WorksheetNotFound()

    with psycopg.connect(TEST_DB_URL, row_factory=dict_row) as dict_conn:
        run_export(dict_conn, fake_client, "sheet-id")

    fake_client.open_by_key.assert_called_once_with("sheet-id")
    titles = [call.args[0] for call in spreadsheet.add_worksheet.call_args_list]
    assert titles == ["Daily Summary", "Streaks"]

    daily_summary_values = spreadsheet.add_worksheet.return_value.update.call_args_list[0].args[0]
    assert daily_summary_values[0] == DAILY_SUMMARY_HEADER
    assert daily_summary_values[1][0] == "2026-08-17"

    streaks_values = spreadsheet.add_worksheet.return_value.update.call_args_list[1].args[0]
    assert streaks_values[0] == STREAKS_HEADER
    assert {row[0] for row in streaks_values[1:]} == {"food", "workout"}
