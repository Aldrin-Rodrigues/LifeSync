from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI

from server.api import debug, entries, health
from server.config import get_settings
from server.db import create_pool
from server.ratelimit import RateLimitMiddleware, TokenBucket


@asynccontextmanager
async def lifespan(app: FastAPI) -> AsyncIterator[None]:
    pool = create_pool()
    pool.open(wait=True)
    app.state.pool = pool

    scheduler = None
    if get_settings().google_sheet_id:
        from reporting.scheduler import create_scheduler, run_catch_up_export_if_missed

        run_catch_up_export_if_missed()
        scheduler = create_scheduler()
        scheduler.start()

    try:
        yield
    finally:
        if scheduler is not None:
            scheduler.shutdown()
        pool.close()


app = FastAPI(title="LifeSync sync server", lifespan=lifespan)

_settings = get_settings()
_authenticated_bucket = TokenBucket(
    capacity=_settings.rate_limit_authenticated_per_minute,
    refill_per_minute=_settings.rate_limit_authenticated_per_minute,
)
_unauthenticated_bucket = TokenBucket(
    capacity=_settings.rate_limit_unauthenticated_per_minute,
    refill_per_minute=_settings.rate_limit_unauthenticated_per_minute,
)
# Exposed so tests can refill between cases — the buckets outlive any one
# TestClient, so a flood in one test would otherwise throttle the next.
app.state.rate_limit_buckets = {
    "authenticated": _authenticated_bucket,
    "unauthenticated": _unauthenticated_bucket,
}
app.add_middleware(
    RateLimitMiddleware,
    expected_token=_settings.entries_token,
    authenticated=_authenticated_bucket,
    unauthenticated=_unauthenticated_bucket,
)

app.include_router(health.router)
app.include_router(entries.router)
app.include_router(debug.router)
