from collections.abc import Iterator

from fastapi import Request
from psycopg import Connection
from psycopg.rows import dict_row
from psycopg_pool import ConnectionPool

from server.config import get_settings


def create_pool() -> ConnectionPool:
    """Build the connection pool. Opened/closed by the app lifespan."""
    settings = get_settings()
    return ConnectionPool(
        settings.database_url,
        min_size=1,
        max_size=4,
        kwargs={"row_factory": dict_row},
        open=False,
    )


def get_conn(request: Request) -> Iterator[Connection]:
    """Hand a pooled connection to a route handler, committing on success."""
    pool: ConnectionPool = request.app.state.pool
    with pool.connection() as conn:
        yield conn
