from fastapi import APIRouter, Depends
from psycopg import Connection

from server.auth import require_token
from server.db import get_conn
from server.schemas.debug import MealOut, RawEntryOut, StreakOut, WorkoutOut

# Read-only views into the data for development/verification, e.g. confirming
# the phone->laptop sync or the Ollama parse actually landed. Not part of the
# phone or Sheets data flow. Same auth as /entries since this exposes raw
# personal health data.
router = APIRouter(prefix="/debug", dependencies=[Depends(require_token)])


@router.get("/raw_entries", response_model=list[RawEntryOut])
def list_raw_entries(conn: Connection = Depends(get_conn)) -> list[dict]:
    with conn.cursor() as cur:
        cur.execute("SELECT * FROM raw_entries ORDER BY id")
        return cur.fetchall()


@router.get("/meals", response_model=list[MealOut])
def list_meals(conn: Connection = Depends(get_conn)) -> list[dict]:
    with conn.cursor() as cur:
        cur.execute("SELECT * FROM meals ORDER BY id")
        return cur.fetchall()


@router.get("/workouts", response_model=list[WorkoutOut])
def list_workouts(conn: Connection = Depends(get_conn)) -> list[dict]:
    with conn.cursor() as cur:
        cur.execute("SELECT * FROM workouts ORDER BY id")
        return cur.fetchall()


@router.get("/streaks", response_model=list[StreakOut])
def list_streaks(conn: Connection = Depends(get_conn)) -> list[dict]:
    with conn.cursor() as cur:
        cur.execute("SELECT * FROM streaks ORDER BY streak_type")
        return cur.fetchall()
