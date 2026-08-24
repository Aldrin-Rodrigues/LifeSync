from server.ratelimit import TokenBucket, is_authenticated
from tests.conftest import TEST_TOKEN


class _FakeClock:
    """Manually advanced monotonic clock, so refill is tested without sleeping."""

    def __init__(self) -> None:
        self.now = 0.0

    def __call__(self) -> float:
        return self.now

    def advance(self, seconds: float) -> None:
        self.now += seconds


def test_bucket_allows_a_full_burst_then_rejects():
    bucket = TokenBucket(capacity=3, refill_per_minute=3, clock=_FakeClock())

    assert [bucket.take() for _ in range(4)] == [True, True, True, False]


def test_bucket_refills_over_time():
    clock = _FakeClock()
    bucket = TokenBucket(capacity=2, refill_per_minute=60, clock=clock)

    assert bucket.take() and bucket.take()
    assert bucket.take() is False

    clock.advance(1.0)  # 60/min == one token a second
    assert bucket.take() is True


def test_bucket_does_not_refill_past_capacity():
    clock = _FakeClock()
    bucket = TokenBucket(capacity=2, refill_per_minute=60, clock=clock)

    clock.advance(3600)

    assert [bucket.take() for _ in range(3)] == [True, True, False]


def test_retry_after_is_a_whole_number_of_seconds_and_never_zero_when_empty():
    clock = _FakeClock()
    bucket = TokenBucket(capacity=1, refill_per_minute=60, clock=clock)

    assert bucket.retry_after_seconds() == 0  # a token is available
    assert bucket.take() is True
    assert bucket.retry_after_seconds() == 1


def test_is_authenticated_accepts_only_the_exact_bearer_token():
    assert is_authenticated(f"Bearer {TEST_TOKEN}", TEST_TOKEN) is True
    # Scheme is case-insensitive per RFC 7235.
    assert is_authenticated(f"bearer {TEST_TOKEN}", TEST_TOKEN) is True

    assert is_authenticated(None, TEST_TOKEN) is False
    assert is_authenticated("", TEST_TOKEN) is False
    assert is_authenticated("Bearer", TEST_TOKEN) is False
    assert is_authenticated("Bearer ", TEST_TOKEN) is False
    assert is_authenticated(f"Basic {TEST_TOKEN}", TEST_TOKEN) is False
    assert is_authenticated(f"Bearer {TEST_TOKEN}x", TEST_TOKEN) is False


def test_unauthenticated_flood_is_rejected(client):
    # The unauthenticated allowance is small; exhaust it and expect a 429
    # carrying Retry-After rather than the endpoint's own 401.
    codes = [client.get("/debug/streaks").status_code for _ in range(40)]

    assert 401 in codes, "the first few should reach the endpoint's auth check"
    assert 429 in codes, "the bucket should start rejecting"

    limited = client.get("/debug/streaks")
    assert limited.status_code == 429
    assert int(limited.headers["retry-after"]) >= 1


def test_health_is_exempt_so_a_flood_cannot_trip_the_liveness_check(client):
    for _ in range(40):
        client.get("/debug/streaks")  # drain the unauthenticated bucket

    assert client.get("/debug/streaks").status_code == 429
    assert client.get("/health").status_code == 200


def test_a_flood_does_not_lock_out_the_authenticated_phone(client, auth):
    # The whole point of keying on the token rather than the client IP:
    # behind Tailscale Funnel every request looks like it came from
    # 127.0.0.1, so a shared bucket would let junk traffic block real syncs.
    for _ in range(40):
        client.get("/debug/streaks")

    assert client.get("/debug/streaks").status_code == 429
    assert client.get("/debug/streaks", headers=auth).status_code == 200
