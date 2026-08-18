from datetime import datetime
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, model_validator

EntryType = Literal["food", "workout", "rest"]


class EntryCreate(BaseModel):
    """A single logged entry as posted by the phone."""

    idempotency_key: UUID
    entry_type: EntryType
    raw_text: str | None = None
    logged_at: datetime

    @model_validator(mode="after")
    def check_raw_text_matches_entry_type(self) -> "EntryCreate":
        # Mirrors the intent of the schema: food/workout carry text for the
        # LLM to parse, a rest day is just a marker with nothing to extract.
        if self.entry_type == "rest":
            if self.raw_text:
                raise ValueError("raw_text must be omitted for rest entries")
        elif not self.raw_text or not self.raw_text.strip():
            raise ValueError(f"raw_text is required for {self.entry_type} entries")
        return self


class EntryCreateResponse(BaseModel):
    id: int
    # False when this idempotency_key had already been accepted — the POST
    # was a retry and was safely ignored.
    created: bool
