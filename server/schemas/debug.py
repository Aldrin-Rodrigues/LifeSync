from datetime import date, datetime
from decimal import Decimal
from uuid import UUID

from pydantic import BaseModel


class RawEntryOut(BaseModel):
    id: int
    idempotency_key: UUID
    entry_type: str
    raw_text: str | None
    logged_at: datetime
    synced_at: datetime
    parse_status: str
    parse_error: str | None


class MealOut(BaseModel):
    id: int
    raw_entry_id: int
    description: str | None
    calories: int | None
    protein_g: Decimal | None
    carbs_g: Decimal | None
    fat_g: Decimal | None
    logged_at: datetime


class WorkoutOut(BaseModel):
    id: int
    raw_entry_id: int
    exercise: str | None
    sets: int | None
    reps: int | None
    weight_kg: Decimal | None
    duration_min: Decimal | None
    logged_at: datetime


class StreakOut(BaseModel):
    streak_type: str
    current_streak: int
    longest_streak: int
    last_logged_date: date | None
    consecutive_gap_days: int
