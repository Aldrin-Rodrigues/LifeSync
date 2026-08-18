from fastapi import APIRouter

router = APIRouter()


@router.get("/health")
def health() -> dict[str, str]:
    """Unauthenticated liveness check (used by the Task 9 process manager)."""
    return {"status": "ok"}
