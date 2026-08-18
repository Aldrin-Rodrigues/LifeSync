from tests.conftest import TEST_TOKEN

ENTRY = {
    "idempotency_key": "00000000-0000-0000-0000-0000000000aa",
    "entry_type": "food",
    "raw_text": "2 eggs and toast",
    "logged_at": "2026-08-17T08:00:00Z",
}


def test_health_needs_no_auth(client):
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json() == {"status": "ok"}


def test_entries_rejects_missing_token(client):
    assert client.post("/entries", json=ENTRY).status_code == 401


def test_entries_rejects_wrong_token(client):
    response = client.post(
        "/entries", json=ENTRY, headers={"Authorization": "Bearer wrong-token"}
    )
    assert response.status_code == 401


def test_entries_accepts_correct_token(client):
    response = client.post(
        "/entries", json=ENTRY, headers={"Authorization": f"Bearer {TEST_TOKEN}"}
    )
    assert response.status_code == 201
