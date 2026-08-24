"""Request rate limiting.

Exists because the server is reachable from the public internet whenever
Tailscale Funnel is on (see docs/Testing.md §2). The bearer token is strong
enough that guessing it isn't a realistic threat, but nothing stopped an
unauthenticated flood from saturating uvicorn, and every `POST /entries`
that *does* authenticate costs an Ollama call.

Two things shape the design:

- Funnel terminates TLS at Tailscale's edge and proxies plain HTTP to
  loopback, so every request arrives from 127.0.0.1. Per-IP buckets would
  collapse into a single shared bucket, and a flood would throttle the
  phone along with the attacker.
- So the bucket is keyed on whether the request carries the valid token.
  Junk traffic drains the small unauthenticated bucket; the phone draws on
  its own generous one and keeps syncing through an attack.
"""

import secrets
import time
from collections.abc import Callable
from threading import Lock


class TokenBucket:
    """Classic token bucket: `capacity` requests up front, refilled steadily.

    Bursty by design — WorkManager wakes up and POSTs a backlog of entries
    one after another, which a flat per-second cap would reject.
    """

    def __init__(
        self,
        capacity: int,
        refill_per_minute: float,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._capacity = float(capacity)
        self._refill_per_second = refill_per_minute / 60.0
        self._clock = clock
        self._tokens = float(capacity)
        self._updated_at = clock()
        self._lock = Lock()

    def _refill_locked(self) -> None:
        now = self._clock()
        elapsed = now - self._updated_at
        if elapsed > 0:
            self._tokens = min(self._capacity, self._tokens + elapsed * self._refill_per_second)
            self._updated_at = now

    def reset(self) -> None:
        """Refill to capacity. For tests: the buckets are process-global, so
        without this one test's flood leaks into the next.
        """
        with self._lock:
            self._tokens = self._capacity
            self._updated_at = self._clock()

    def take(self) -> bool:
        """Consume one token. False means the caller should be rejected."""
        with self._lock:
            self._refill_locked()
            if self._tokens < 1.0:
                return False
            self._tokens -= 1.0
            return True

    def retry_after_seconds(self) -> int:
        """Whole seconds until at least one token is available, for Retry-After."""
        with self._lock:
            self._refill_locked()
            if self._tokens >= 1.0:
                return 0
            missing = 1.0 - self._tokens
            return max(1, int(missing / self._refill_per_second + 0.999))


def is_authenticated(authorization: str | None, expected_token: str) -> bool:
    """Whether the header carries the configured bearer token.

    Deliberately duplicates the check in server/auth.py rather than reusing
    the dependency: middleware runs before routing, and the point is to
    classify traffic for accounting. auth.py stays the sole authority on
    whether a request is actually allowed through.
    """
    if not authorization:
        return False
    scheme, _, value = authorization.partition(" ")
    if scheme.lower() != "bearer" or not value:
        return False
    return secrets.compare_digest(value, expected_token)


HEALTH_PATH = "/health"


class RateLimitMiddleware:
    """Pure-ASGI middleware applying the two buckets.

    Pure ASGI rather than BaseHTTPMiddleware: BaseHTTPMiddleware wraps every
    request in an extra task and breaks the request/response streaming
    contract in ways that have historically interacted badly with exception
    handling — none of which is worth it to read one header.
    """

    def __init__(
        self,
        app,
        expected_token: str,
        authenticated: TokenBucket,
        unauthenticated: TokenBucket,
    ) -> None:
        self.app = app
        self._expected_token = expected_token
        self._authenticated = authenticated
        self._unauthenticated = unauthenticated

    async def __call__(self, scope, receive, send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return

        # /health is exempt: it's trivially cheap, and letting a flood starve
        # it would make launchd's liveness check restart a healthy server.
        if scope.get("path") == HEALTH_PATH:
            await self.app(scope, receive, send)
            return

        authorization = None
        for name, value in scope.get("headers", []):
            if name == b"authorization":
                authorization = value.decode("latin-1")
                break

        bucket = (
            self._authenticated
            if is_authenticated(authorization, self._expected_token)
            else self._unauthenticated
        )

        if bucket.take():
            await self.app(scope, receive, send)
            return

        await _send_429(send, bucket.retry_after_seconds())


async def _send_429(send, retry_after: int) -> None:
    body = b'{"detail":"Rate limit exceeded"}'
    await send(
        {
            "type": "http.response.start",
            "status": 429,
            "headers": [
                (b"content-type", b"application/json"),
                (b"content-length", str(len(body)).encode()),
                (b"retry-after", str(retry_after).encode()),
            ],
        }
    )
    await send({"type": "http.response.body", "body": body})
