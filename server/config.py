from functools import lru_cache

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Runtime configuration, loaded from the environment or a .env file."""

    model_config = SettingsConfigDict(
        env_file=".env", env_file_encoding="utf-8", extra="ignore"
    )

    # Shared secret the phone sends as `Authorization: Bearer <token>`.
    # No default on purpose: the server refuses to start without one rather
    # than silently accepting a well-known value.
    entries_token: str

    database_url: str = "postgresql://lifesync:lifesync@localhost:5432/lifesync"

    # Bind address. Defaults to loopback for local development; in real use
    # this is set to the laptop's Tailscale IP so the server is never
    # reachable from the local LAN or the public internet.
    host: str = "127.0.0.1"
    port: int = 8000

    # Sheets export (Task 10). Empty sheet id means the feature is unwired
    # (e.g. in tests) and the export scheduler is skipped at startup.
    google_credentials_file: str = "credentials.json"
    google_sheet_id: str = ""
    sheets_export_hour: int = 23
    sheets_export_minute: int = 50


@lru_cache
def get_settings() -> Settings:
    return Settings()
