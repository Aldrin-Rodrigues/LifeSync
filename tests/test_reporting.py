from datetime import datetime
from unittest.mock import MagicMock

import gspread
import psycopg
from psycopg.rows import dict_row

import reporting.scheduler as scheduler_module
from reporting.scheduler import has_exported_today, run_catch_up_export_if_missed
from reporting.sheets import (
    DAILY_SUMMARY_HEADER,
    STREAKS_HEADER,
    _sync_daily_summary,
    _write_worksheet,
    rows_to_values,
    run_export,
)
from tests.conftest import TEST_DB_URL


class _FrozenDateTime:
    """Stand-in for the `datetime` module attribute used in reporting.scheduler,
    so `datetime.now()` returns a fixed value without touching the real clock.
    """

    def __init__(self, fixed: datetime):
        self._fixed = fixed

    def now(self) -> datetime:
        return self._fixed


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


def test_sync_daily_summary_appends_all_rows_to_a_new_tab():
    spreadsheet = MagicMock()
    spreadsheet.worksheet.side_effect = gspread.WorksheetNotFound()
    worksheet = spreadsheet.add_worksheet.return_value
    worksheet.get_all_values.return_value = [DAILY_SUMMARY_HEADER]

    rows = [
        {
            "date": "2026-08-17",
            "total_calories": 300,
            "total_protein_g": 10,
            "workout_count": 1,
            "rest_day": False,
            "food_streak_day": True,
            "workout_streak_day": True,
        }
    ]
    _sync_daily_summary(spreadsheet, rows)

    spreadsheet.add_worksheet.assert_called_once_with("Daily Summary", rows=1, cols=7)
    worksheet.append_row.assert_called_once_with(DAILY_SUMMARY_HEADER)
    worksheet.append_rows.assert_called_once_with(
        [["2026-08-17", "300", "10", "1", "FALSE", "TRUE", "TRUE"]]
    )
    worksheet.batch_update.assert_not_called()


def test_sync_daily_summary_restores_the_header_when_the_tab_was_cleared_by_hand():
    spreadsheet = MagicMock()
    worksheet = spreadsheet.worksheet.return_value
    # What gspread actually returns for a tab cleared in the UI — one empty
    # row, not an empty list.
    worksheet.get_all_values.return_value = [[]]

    rows = [
        {
            "date": "2026-08-24",
            "total_calories": 500,
            "total_protein_g": 30,
            "workout_count": 1,
            "rest_day": False,
            "food_streak_day": True,
            "workout_streak_day": True,
        }
    ]
    _sync_daily_summary(spreadsheet, rows)

    worksheet.update.assert_called_once_with([DAILY_SUMMARY_HEADER], "A1")
    # The day lands in row 2, under the restored header — not in A1, where the
    # next export would mistake it for the header.
    worksheet.append_rows.assert_called_once_with(
        [["2026-08-24", "500", "30", "1", "FALSE", "TRUE", "TRUE"]]
    )
    worksheet.batch_update.assert_not_called()


def test_sync_daily_summary_updates_only_changed_rows_and_appends_new_dates():
    spreadsheet = MagicMock()
    worksheet = spreadsheet.worksheet.return_value
    worksheet.get_all_values.return_value = [
        DAILY_SUMMARY_HEADER,
        ["2026-08-17", "300", "10", "1", "FALSE", "TRUE", "TRUE"],  # unchanged below
        ["2026-08-18", "0", "0", "0", "TRUE", "FALSE", "TRUE"],  # will change
    ]

    rows = [
        {
            "date": "2026-08-17",
            "total_calories": 300,
            "total_protein_g": 10,
            "workout_count": 1,
            "rest_day": False,
            "food_streak_day": True,
            "workout_streak_day": True,
        },
        {
            "date": "2026-08-18",
            "total_calories": 450,
            "total_protein_g": 20,
            "workout_count": 0,
            "rest_day": False,
            "food_streak_day": True,
            "workout_streak_day": True,
        },
        {
            "date": "2026-08-19",
            "total_calories": 200,
            "total_protein_g": 5,
            "workout_count": 0,
            "rest_day": False,
            "food_streak_day": True,
            "workout_streak_day": False,
        },
    ]
    _sync_daily_summary(spreadsheet, rows)

    spreadsheet.add_worksheet.assert_not_called()
    worksheet.batch_update.assert_called_once_with(
        [
            {
                "range": "A3:G3",
                "values": [["2026-08-18", "450", "20", "0", "FALSE", "TRUE", "TRUE"]],
            }
        ]
    )
    worksheet.append_rows.assert_called_once_with(
        [["2026-08-19", "200", "5", "0", "FALSE", "TRUE", "FALSE"]]
    )


def test_run_export_syncs_daily_summary_and_overwrites_streaks(client, auth, monkeypatch):
    client.post(
        "/entries",
        json={
            "idempotency_key": "40000000-0000-0000-0000-000000000001",
            "entry_type": "rest",
            "logged_at": "2026-08-17T20:00:00Z",
        },
        headers=auth,
    )

    sync_calls = []
    write_calls = []
    monkeypatch.setattr(
        "reporting.sheets._sync_daily_summary",
        lambda spreadsheet, rows: sync_calls.append((spreadsheet, rows)),
    )
    monkeypatch.setattr(
        "reporting.sheets._write_worksheet",
        lambda spreadsheet, title, values: write_calls.append((spreadsheet, title, values)),
    )

    fake_client = MagicMock()
    spreadsheet = fake_client.open_by_key.return_value

    with psycopg.connect(TEST_DB_URL, row_factory=dict_row) as dict_conn:
        run_export(dict_conn, fake_client, "sheet-id")

    fake_client.open_by_key.assert_called_once_with("sheet-id")

    assert len(sync_calls) == 1
    assert sync_calls[0][0] is spreadsheet
    assert sync_calls[0][1][0]["date"].isoformat() == "2026-08-17"

    assert len(write_calls) == 1
    assert write_calls[0][1] == "Streaks"
    streaks_values = write_calls[0][2]
    assert streaks_values[0] == STREAKS_HEADER
    assert {row[0] for row in streaks_values[1:]} == {"food", "workout"}


def test_has_exported_today_reflects_export_runs_table(db):
    assert has_exported_today(db) is False

    db.execute("INSERT INTO export_runs DEFAULT VALUES")

    assert has_exported_today(db) is True


def test_catch_up_skips_when_last_scheduled_occurrence_already_exported(monkeypatch, db):
    monkeypatch.setenv("SHEETS_EXPORT_HOUR", "23")
    monkeypatch.setenv("SHEETS_EXPORT_MINUTE", "50")
    scheduler_module.get_settings.cache_clear()

    # Simulates last night's export having actually succeeded: a real,
    # current export_runs row is always after any 2026-08-* frozen date used
    # in these tests.
    db.execute("INSERT INTO export_runs DEFAULT VALUES")

    monkeypatch.setattr(
        scheduler_module, "datetime", _FrozenDateTime(datetime(2026, 8, 20, 23, 40))
    )
    ran = []
    monkeypatch.setattr(scheduler_module, "run_export_job", lambda: ran.append(True))

    run_catch_up_export_if_missed()

    assert ran == []


def test_catch_up_runs_export_when_todays_scheduled_time_was_missed(monkeypatch):
    monkeypatch.setenv("SHEETS_EXPORT_HOUR", "23")
    monkeypatch.setenv("SHEETS_EXPORT_MINUTE", "50")
    scheduler_module.get_settings.cache_clear()

    monkeypatch.setattr(
        scheduler_module, "datetime", _FrozenDateTime(datetime(2026, 8, 20, 23, 55))
    )
    ran = []
    monkeypatch.setattr(scheduler_module, "run_export_job", lambda: ran.append(True))

    run_catch_up_export_if_missed()

    assert ran == [True]


def test_catch_up_runs_when_a_prior_days_scheduled_time_was_missed(monkeypatch):
    monkeypatch.setenv("SHEETS_EXPORT_HOUR", "23")
    monkeypatch.setenv("SHEETS_EXPORT_MINUTE", "50")
    scheduler_module.get_settings.cache_clear()

    # Restarted the next morning, before today's own scheduled time — the
    # bug this guards: checking only "did today's slot pass" would see
    # 09:00 < 23:50 and defer to tonight, silently skipping yesterday's
    # entirely-missed occurrence.
    monkeypatch.setattr(
        scheduler_module, "datetime", _FrozenDateTime(datetime(2026, 8, 25, 9, 0))
    )
    ran = []
    monkeypatch.setattr(scheduler_module, "run_export_job", lambda: ran.append(True))

    run_catch_up_export_if_missed()

    assert ran == [True]


def test_catch_up_is_a_no_op_if_already_exported_today(monkeypatch, db):
    monkeypatch.setenv("SHEETS_EXPORT_HOUR", "23")
    monkeypatch.setenv("SHEETS_EXPORT_MINUTE", "50")
    scheduler_module.get_settings.cache_clear()

    db.execute("INSERT INTO export_runs DEFAULT VALUES")

    monkeypatch.setattr(
        scheduler_module, "datetime", _FrozenDateTime(datetime(2026, 8, 20, 23, 55))
    )
    ran = []
    monkeypatch.setattr(scheduler_module, "run_export_job", lambda: ran.append(True))

    run_catch_up_export_if_missed()

    assert ran == []
