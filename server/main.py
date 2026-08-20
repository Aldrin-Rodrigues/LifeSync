from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI

from server.api import debug, entries, health
from server.config import get_settings
from server.db import create_pool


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
app.include_router(health.router)
app.include_router(entries.router)
app.include_router(debug.router)
