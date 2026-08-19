"""Manual smoke test: python -m reporting.cli"""

import psycopg
from psycopg.rows import dict_row

from reporting.sheets import get_client, run_export
from server.config import get_settings


def main() -> None:
    settings = get_settings()
    if not settings.google_sheet_id:
        raise SystemExit("GOOGLE_SHEET_ID is not set in .env")

    client = get_client(settings.google_credentials_file)
    with psycopg.connect(settings.database_url, row_factory=dict_row) as conn:
        run_export(conn, client, settings.google_sheet_id)

    print(f"Exported to https://docs.google.com/spreadsheets/d/{settings.google_sheet_id}")


if __name__ == "__main__":
    main()
