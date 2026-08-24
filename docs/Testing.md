# Testing


## §1 — Postgres schema

Postgres runs via Docker Compose (`docker-compose.yml` at repo root),
not a native install — container `lifesync-postgres-1`, db `lifesync`.

```bash
# start Postgres
docker compose up -d

# apply the migration
docker exec -i lifesync-postgres-1 psql -U lifesync -d lifesync \
  < server/migrations/0001_init.sql

# confirm all 5 tables exist
docker exec -i lifesync-postgres-1 psql -U lifesync -d lifesync -c "\dt"

# confirm CHECK constraints reject bad data (expect an ERROR, no row inserted)
docker exec -i lifesync-postgres-1 psql -U lifesync -d lifesync -c \
  "INSERT INTO raw_entries (idempotency_key, entry_type, logged_at) VALUES (gen_random_uuid(), 'invalid_type', now());"

# confirm streaks seeded correctly (expect exactly 2 rows: food, workout, both current_streak = 0)
docker exec -i lifesync-postgres-1 psql -U lifesync -d lifesync -c \
  "SELECT streak_type, current_streak FROM streaks;"
```

Verified 2026-08-17: all 5 tables created, invalid `entry_type` correctly
rejected by the CHECK constraint, `streaks` seeded with `food`/`workout`
rows at `current_streak = 0`.

## §2 — FastAPI skeleton + auth

Python 3.12 venv at `.venv`. Config comes from `.env` (gitignored; see
`.env.example` for the template).

```bash
# one-time setup
/opt/homebrew/bin/python3.12 -m venv .venv
.venv/bin/pip install -r requirements.txt
cp .env.example .env   # then fill in ENTRIES_TOKEN

# automated tests (no live server needed)
.venv/bin/pytest -v
# ^ expect 4 passed: health-without-auth, 401 missing token,
#   401 wrong token, 200 correct token
```

Live-server checks:

```bash
.venv/bin/uvicorn server.main:app --host 127.0.0.1 --port 8000
TOKEN=$(grep ENTRIES_TOKEN .env | cut -d= -f2)

curl -s -o /dev/null -w "%{http_code}\n" http://127.0.0.1:8000/health
# ^ expect 200 (no auth required)

curl -s -o /dev/null -w "%{http_code}\n" http://127.0.0.1:8000/entries
# ^ expect 401

curl -s -o /dev/null -w "%{http_code}\n" \
  -H "Authorization: Bearer wrong" http://127.0.0.1:8000/entries
# ^ expect 401

curl -s -o /dev/null -w "%{http_code}\n" \
  -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8000/entries
# ^ expect 200
```

Bind-restriction check (the architecture requires the server not be
reachable outside the Tailscale interface):

```bash
# confirm it listens on loopback only, not 0.0.0.0
lsof -nP -iTCP:8000 -sTCP:LISTEN

# confirm the LAN IP refuses the connection
curl -s -m 3 -o /dev/null -w "%{http_code}\n" \
  "http://$(ipconfig getifaddr en0):8000/health"
# ^ expect 000 (connection refused)
```

### Rate limiting

`server/ratelimit.py` adds two token buckets, applied as pure-ASGI
middleware ahead of routing. Defaults: 120/min for requests carrying the
valid bearer token, 10/min for everything else, both configurable via
`RATE_LIMIT_AUTHENTICATED_PER_MINUTE` / `RATE_LIMIT_UNAUTHENTICATED_PER_MINUTE`.
Rejections are `429` with a `Retry-After` header. `/health` is exempt so a
flood can't starve launchd's liveness check into restarting a healthy
server.

**Why it's keyed on the token, not the client IP.** With Tailscale Funnel
on, TLS terminates at Tailscale's edge and plain HTTP is proxied to
loopback — so every request arrives from 127.0.0.1 and per-IP buckets all
collapse into one. Worse, a shared bucket means junk traffic throttles the
phone. Keying on "does this carry the valid token" gives the property that
matters: an unauthenticated flood drains only the small bucket while the
phone keeps syncing on its own.

```bash
.venv/bin/pytest tests/test_ratelimit.py -v
# ^ expect 8 passed: bucket burst/refill/cap/Retry-After, bearer parsing,
#   the unauthenticated flood, /health staying exempt, and an authenticated
#   request still succeeding mid-flood

# the buckets are process-global, so prove they don't leak across tests
.venv/bin/pytest tests/test_ratelimit.py tests/ -q
# ^ the flood tests run first; expect the full suite still green
#   (tests/conftest.py refills them via an autouse fixture)
```

Live check against the public Funnel hostname:

```bash
BASE=https://<your-machine>.<tailnet>.ts.net
TOK=$(grep ENTRIES_TOKEN .env | cut -d= -f2-)

for i in $(seq 1 20); do
  printf "%s " "$(curl -sS -m 15 -o /dev/null -w '%{http_code}' "$BASE/debug/streaks")"
done; echo
# ^ expect ten 401s (reaching the auth check) then 429s

curl -sS -D - -o /dev/null "$BASE/debug/streaks" | grep -i retry-after
# ^ expect 6 (10/min == one token per 6s)

curl -sS -o /dev/null -w "%{http_code}\n" -H "Authorization: Bearer $TOK" "$BASE/debug/streaks"
# ^ expect 200 — the flood must not lock the phone out
```

Verified 2026-08-24 against the live Funnel endpoint: ten 401s then ten
429s, `Retry-After: 6`, authenticated request 200 during the flood, and
`/health` 200 throughout.

**Deviation from the architecture, recorded deliberately.** `CLAUDE.md`
says the server binds only to the Tailscale interface and
`architecture.md` calls for no cloud broker. Running `tailscale funnel
8000` publishes it to the public internet instead, to avoid installing
Tailscale on the phone. The bearer token (43 chars, ~273 bits) is the only
access control; mutual TLS is not an option because Funnel terminates TLS
at its edge, so the origin never sees the handshake and cannot demand a
client certificate. The `ts.net` hostname is not secret either — Funnel
provisions a TLS certificate for it, and every issued certificate is
published to public Certificate Transparency logs. Rate limiting is a
mitigation, not a fix. Turn Funnel off (`tailscale funnel --bg off`) when
the phone doesn't need to sync from outside the tailnet.

## §3 — `POST /entries`

Automated tests run against a dedicated `lifesync_test` database, created
and migrated by `tests/conftest.py` in the same Docker container — the dev
`lifesync` database is never touched.

```bash
.venv/bin/pytest -v
# ^ expect 10 passed (4 auth + 6 entries)
```

Coverage: new entry stored as `parse_status='pending'`; repeat POST of the
same `idempotency_key` returns the same id with `created: false` and leaves
exactly one row; `rest` entry accepted with no `raw_text`; invalid
`entry_type` → 422 with no row written; food entry without `raw_text` → 422;
`rest` entry *with* `raw_text` → 422.

Live checks against the dev database:

```bash
docker compose up -d
.venv/bin/uvicorn server.main:app --host 127.0.0.1 --port 8000

TOKEN=$(grep ENTRIES_TOKEN .env | cut -d= -f2)
BODY='{"idempotency_key":"11111111-1111-1111-1111-111111111111","entry_type":"food","raw_text":"2 eggs and toast","logged_at":"2026-08-17T08:00:00Z"}'

curl -s -w "\nHTTP %{http_code}\n" -X POST http://127.0.0.1:8000/entries \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d "$BODY"
# ^ expect HTTP 201, {"id":N,"created":true}

curl -s -w "\nHTTP %{http_code}\n" -X POST http://127.0.0.1:8000/entries \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d "$BODY"
# ^ expect HTTP 200, {"id":N,"created":false} — same id, no duplicate

docker exec -i lifesync-postgres-1 psql -U lifesync -d lifesync -c \
  "SELECT id, entry_type, raw_text, parse_status FROM raw_entries;"
# ^ expect exactly 1 row, parse_status = 'pending'
```

If a POST unexpectedly returns 405, check for a stale uvicorn holding the
port (`lsof -nP -iTCP:8000 -sTCP:LISTEN`) — an old process serves old
routes, and the new one silently fails to bind.

Verified 2026-08-17: 10/10 pytest cases pass; live POST returned 201 then
200 with a matching id and a single `pending` row; invalid `entry_type`
422; missing token 401.

## §4 — Debug read endpoints

```bash
.venv/bin/pytest -v
# ^ expect 15 passed (4 auth + 5 debug + 6 entries)
```

Coverage: all four `/debug/*` routes 401 without a token; each returns the
correct JSON shape and values for seeded `raw_entries`/`meals`/`workouts`
rows; `/debug/streaks` returns the two seeded rows (`food`, `workout`) at
`current_streak = 0`.

Live check:

```bash
docker compose up -d
.venv/bin/uvicorn server.main:app --host 127.0.0.1 --port 8000
TOKEN=$(grep ENTRIES_TOKEN .env | cut -d= -f2)

curl -s http://127.0.0.1:8000/debug/raw_entries -H "Authorization: Bearer $TOKEN"
curl -s http://127.0.0.1:8000/debug/streaks -H "Authorization: Bearer $TOKEN"
curl -s -o /dev/null -w "HTTP %{http_code}\n" http://127.0.0.1:8000/debug/meals
# ^ last one: no token, expect 401
```

Verified 2026-08-17: 15/15 pytest cases pass; live GETs returned correct
JSON for a posted entry and the seeded streaks; `/debug/meals` without a
token returned 401.

**Note:** while building this task, `server/api/entries.py` was found
edited on disk with a params-dict/placeholder mismatch (`SELECT_EXISTING`
expects `%(key)s` but was being passed a dict keyed `idempotency_key`),
which broke `test_reposting_same_key_does_not_duplicate`. Fixed by
restoring the `{"key": entry.idempotency_key}` params dict.

## §5 — Ollama extraction module

```bash
ollama serve &          # if not already running
ollama list              # confirm llama3.2:latest is pulled

.venv/bin/pytest tests/test_extraction.py -v
# ^ expect 2 passed (skipped instead if Ollama isn't reachable)
```

Manual smoke test:

```bash
.venv/bin/python -m parsing.cli "2 eggs and toast" --type food
.venv/bin/python -m parsing.cli "3 sets of 10 squats at 60kg" --type workout
```

Verified 2026-08-18: both automated tests pass against the real local
model (`llama3.2:latest`); CLI smoke test on food and workout strings
produced correctly-shaped, plausible JSON.

**Note on the "malformed input" failure path:** tried feeding the model
nonsense (`"asdkj qwe zzz"`) expecting `ExtractionError`. It didn't
error — Ollama's schema-constrained JSON mode guarantees valid *shape*,
so the model just confidently hallucinated a plausible-looking meal
("Bread", 120 kcal) instead of refusing. `ExtractionError` still covers
real failures (Ollama unreachable, output that fails Pydantic validation),
but it cannot catch confident hallucination on garbage input — that's a
property of small local LLMs, not a gap in this module. Worth keeping in
mind for Task 6: a "successful" parse isn't proof the input was
sensible.

## §6 — Pipeline wiring (extraction on ingest)

Extraction now runs synchronously inside `POST /entries`, right after
insert — no background worker.

```bash
.venv/bin/pytest -v
# ^ expect 20 passed (includes 3 new tests/test_pipeline.py cases)
```

Coverage: a real food entry (real Ollama) ends up `parse_status='parsed'`
with a populated `meals` row; an injected failing extractor
(`monkeypatch`) ends up `parse_status='failed'` with `parse_error` set and
no `meals` row — this is the deterministic way to hit the failure path,
since real Ollama doesn't reliably fail on bad input (see §5's note); a
`rest` entry ends up `parsed` immediately with the extractor never
called.

Live check:

```bash
docker compose up -d
.venv/bin/uvicorn server.main:app --host 127.0.0.1 --port 8000
TOKEN=$(grep ENTRIES_TOKEN .env | cut -d= -f2)

curl -s -X POST http://127.0.0.1:8000/entries \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"idempotency_key":"55555555-5555-5555-5555-555555555555","entry_type":"food","raw_text":"grilled chicken breast with rice","logged_at":"2026-08-17T12:00:00Z"}'

docker exec -i lifesync-postgres-1 psql -U lifesync -d lifesync -c \
  "SELECT entry_type, parse_status FROM raw_entries WHERE idempotency_key = '55555555-5555-5555-5555-555555555555';"
docker exec -i lifesync-postgres-1 psql -U lifesync -d lifesync -c "SELECT * FROM meals;"
```

Verified 2026-08-18: 20/20 pytest cases pass; live POST produced
`parse_status='parsed'` and a populated `meals` row with plausible
calorie/macro values.

**Note:** `tests/test_entries.py::test_new_entry_is_stored_as_pending`
(Task 3) was renamed to `test_new_entry_is_stored_and_parsed` and updated
to stub the extractor — extraction now runs in the same request, so
`parse_status` is never `'pending'` by the time the response returns; the
old assertion was testing behavior that no longer exists.

### Retrying failed parses

Ollama runs by hand, not as a managed service, so it is down after every
reboot until someone starts it. The phone keeps accepting and syncing
entries throughout — the reliability loop is allowed to lag by design — so
those entries land with `parse_status='failed'` and are silently absent
from every calorie total. CLAUDE.md requires a failed parse to stay
queryable *and retriable*; it was queryable from the start, but until now
nothing retried it.

`server/retry_failed.py` re-runs extraction for every `failed` row through
the same `process_entry` as a fresh POST, so a recovered row inserts its
meal/workout and recomputes that day's summary and streaks exactly as the
original ingest would have.

```bash
.venv/bin/python -m server.retry_failed --dry-run   # list, touch nothing
.venv/bin/python -m server.retry_failed             # retry; prints recovered/still-failing

.venv/bin/pytest tests/test_retry_failed.py -v
# ^ expect 5 passed: recovery clears the error and inserts the meal, the
#   day's totals recompute, a still-failing row keeps its error, --dry-run
#   writes nothing, and an empty queue is not an error
```

Two bugs this surfaced, both fixed:

- **`parse_error` survived a successful retry.** `MARK_PARSED` set only
  `parse_status`, so a recovered row read `parsed` while still carrying
  "Failed to connect to Ollama" — self-contradictory, and actively
  misleading when debugging later. It now clears `parse_error`.
- **`retry_failed`'s CLI connected without a row factory.** `process_entry`
  reaches `recompute_streaks`/`recompute_daily_summary`, which index rows
  by column name, so a tuple-row connection raises `TypeError` — the same
  shape of bug as `has_exported_today` (§10). It now uses `dict_row` to
  match `server/db.py`'s pool. Caught because the shared `db` fixture
  yields tuple rows; `tests/test_retry_failed.py` drives the retry through
  its own `dict_db` fixture for that reason.

Verified 2026-08-24 against the real database: four entries logged from the
phone while Ollama was down came back `failed`, and after starting Ollama
all four recovered to `parsed` with populated `meals` rows and
`daily_summary` totalling 2200 kcal / 84 g protein.

## §7 — `daily_summary` recompute

Runs synchronously at the end of every `process_entry` call (Task 6),
regardless of entry type or parse outcome — `food_streak_day` /
`workout_streak_day` are derived from `raw_entries` (an entry was
*logged*), not from `meals`/`workouts` (which only exist on a successful
parse).

```bash
.venv/bin/pytest tests/test_summary.py -v
# ^ expect 3 passed
```

Coverage: a food entry + a workout entry on the same day produce exactly
one `daily_summary` row with correct totals; a `rest` entry alone sets
`rest_day` and `workout_streak_day` true with `workout_count = 0`; a food
entry that fails to parse still sets `food_streak_day = true` despite no
`meals` row existing.

Live check:

```bash
docker compose up -d
.venv/bin/uvicorn server.main:app --host 127.0.0.1 --port 8000
TOKEN=$(grep ENTRIES_TOKEN .env | cut -d= -f2)

curl -s -X POST http://127.0.0.1:8000/entries -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"idempotency_key":"66666666-6666-6666-6666-666666666666","entry_type":"food","raw_text":"oatmeal with banana","logged_at":"2026-08-17T08:00:00Z"}'
curl -s -X POST http://127.0.0.1:8000/entries -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"idempotency_key":"77777777-7777-7777-7777-777777777777","entry_type":"workout","raw_text":"3x10 squats at 60kg","logged_at":"2026-08-17T18:00:00Z"}'

docker exec -i lifesync-postgres-1 psql -U lifesync -d lifesync -c "SELECT * FROM daily_summary;"
# ^ expect exactly one row for 2026-08-17 with correct totals
```

Verified 2026-08-18: 3/3 pytest cases (23/23 full suite) pass; live check
produced exactly one `daily_summary` row combining both entries
(`total_calories=420`, `workout_count=1`, `food_streak_day=t`,
`workout_streak_day=t`).

## §8 — Streak recompute logic

Runs synchronously right after Task 7's `daily_summary` recompute, inside
the same `POST /entries` request. Two independent counters (`streaks`
rows `food`/`workout`); no grace period for food, a 2-day grace period
for workout (a workout log OR an explicit rest-day log resets the gap
without breaking the streak; the 3rd consecutive gap day breaks it). A
rest-day log keeps the workout streak alive but does not increment it
(architecture.md §3 schema comment).

```bash
.venv/bin/pytest tests/test_streaks.py -v
# ^ expect 2 passed
```

Coverage: food streak increments on consecutive days and resets to 1 on
any gap; workout streak increments on a workout log, is held (not
incremented) by an explicit rest-day log, tolerates 1 and then 2 gap
days in a row, and breaks back to 1 (with `longest_streak` preserved) on
the 3rd consecutive gap day.

Live check:

```bash
docker compose up -d
.venv/bin/uvicorn server.main:app --host 127.0.0.1 --port 8000
TOKEN=$(grep ENTRIES_TOKEN .env | cut -d= -f2)

# workout on 01-01, rest on 01-02, workout on 01-04 (1 gap day, tolerated)
curl -s -X POST http://127.0.0.1:8000/entries -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"idempotency_key":"aaaaaaaa-0000-0000-0000-000000000001","entry_type":"workout","raw_text":"3x10 squats at 60kg","logged_at":"2026-01-01T08:00:00Z"}'
curl -s -X POST http://127.0.0.1:8000/entries -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"idempotency_key":"aaaaaaaa-0000-0000-0000-000000000002","entry_type":"rest","logged_at":"2026-01-02T08:00:00Z"}'
curl -s -X POST http://127.0.0.1:8000/entries -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"idempotency_key":"aaaaaaaa-0000-0000-0000-000000000003","entry_type":"workout","raw_text":"3x10 squats at 65kg","logged_at":"2026-01-04T08:00:00Z"}'

docker exec -i lifesync-postgres-1 psql -U lifesync -d lifesync -c \
  "SELECT streak_type, current_streak, longest_streak, last_logged_date FROM streaks;"
# ^ expect workout current_streak=2, longest_streak=2, last_logged_date=2026-01-04
```

Verified 2026-08-19: 2/2 pytest cases (25/25 full suite) pass; live check
matched expected transitions — workout streak reached `current_streak=2`
after the 1-gap-day sequence above, then a workout on `2026-01-08`
(3 consecutive gap days: 01-05, 01-06, 01-07) correctly broke it back to
`current_streak=1` with `longest_streak=2` preserved, and a food entry
the same day started `food` at `current_streak=1`.

## §9 — Process resilience

## §10 — Sheets export

`reporting/` pushes `daily_summary` and `streaks` to a Google Sheet via a
service-account credential. Runs on an APScheduler `CronTrigger` started
from the app lifespan (`server/main.py`) only when `GOOGLE_SHEET_ID` is
set — left empty, the scheduler is skipped entirely (e.g. in tests, which
never touch Google).

Daily Summary is synced incrementally (upsert by date: new dates are
appended, only a date whose row content actually changed is rewritten in
place) rather than clearing and resending the whole tab on every export —
keeps write volume flat as the table accumulates years of history.
Streaks stays a full clear + rewrite since it's always exactly 2 rows, so
there's no growth concern to design around.

```bash
.venv/bin/pytest tests/test_reporting.py -v
# ^ expect 9 passed
```

Coverage: `rows_to_values` formats `NULL`→`""` and booleans→`"TRUE"`/
`"FALSE"` for Sheets; `_write_worksheet` (Streaks) creates the tab on
`WorksheetNotFound` then always calls `clear()` + `update()`;
`_sync_daily_summary` appends every row to a brand-new tab, and against
an existing tab appends only genuinely new dates while updating (via
`batch_update` on that row's exact range) only a date whose values
differ from what's already there, leaving unchanged rows alone;
`run_export` (mocking both sync functions) confirms it fetches from the
DB and dispatches each table to the right one.

**Startup catch-up for a missed export:** `BackgroundScheduler`'s
`CronTrigger` only fires while the server process is alive — if the
laptop was asleep/off through the scheduled time (default 23:50), that
occurrence is dropped, not queued, and normally the next run is a full
day later (confirmed against the installed APScheduler 3.11.3: default
`misfire_grace_time` is 1 second, far too short to survive a sleep/wake
gap). `server/migrations/0002_export_runs.sql` adds an `export_runs`
table (one row per successful export); `reporting.scheduler.run_export_job`
inserts a row on success, and the new
`run_catch_up_export_if_missed()` — called once at startup, before the
regular scheduler starts — runs the export immediately if today's
scheduled time has already passed and `export_runs` shows nothing ran
today yet. `tests/conftest.py`'s `test_database` fixture now applies
every `*.sql` file under `server/migrations/` in order (was hardcoded to
just `0001_init.sql`), and `reset_tables` truncates `export_runs` too.

Coverage: `test_has_exported_today_reflects_export_runs_table` confirms
the flag flips after an insert; `test_catch_up_skips_when_scheduled_time_not_yet_reached`
freezes "now" before 23:50 and asserts `run_export_job` is never called;
`test_catch_up_runs_export_when_todays_scheduled_time_was_missed` freezes
"now" after 23:50 with an empty `export_runs` and asserts it *is* called;
`test_catch_up_is_a_no_op_if_already_exported_today` seeds `export_runs`
first and confirms no duplicate run.

Manual credential setup (one-time, done 2026-08-19): GCP project
`lifesync`, Sheets + Drive APIs enabled, service account
`lifesync-sheets@lifesync-506009.iam.gserviceaccount.com`, key downloaded
to `credentials.json` (gitignored), target Sheet shared with that email
as Editor. `.env` holds `GOOGLE_CREDENTIALS_FILE`, `GOOGLE_SHEET_ID`,
`SHEETS_EXPORT_HOUR`/`MINUTE` (default 23:50 nightly).

Live check:

```bash
docker compose up -d
.venv/bin/python -m reporting.cli
# ^ prints the sheet URL on success; open it and confirm "Daily Summary"
#   and "Streaks" tabs match the current DB state

# confirm the scheduled job is live without waiting for 23:50:
launchctl kickstart -k gui/$(id -u)/com.lifesync.server
tail -f ~/Library/Logs/lifesync-server.log
# ^ expect clean startup, no scheduler errors (job only fires at the
#   configured cron time; a failed export logs "Sheets export failed"
#   with a traceback rather than crashing the server)
```

Verified 2026-08-19: 5/5 pytest cases pass (30/30 full suite); launchd
restart after wiring the scheduler into the lifespan showed clean
startup logs with no errors. Live incremental behavior confirmed against
the real Sheet: a `POST /entries` for `2026-08-19` (food) then an export
populated both tabs from empty; a second export with no new data made
no changes to the existing row; a `POST /entries` for a different date
(`2026-08-18`, workout) followed by a third export appended a new row
for `2026-08-18` while leaving the `2026-08-19` row untouched.

Verified 2026-08-20 (catch-up addition): 9/9 pytest cases pass (34/34
full suite). `0002_export_runs.sql` applied to the real dev DB
(`docker exec lifesync-postgres-1 psql -U lifesync -d lifesync < server/migrations/0002_export_runs.sql`)
and the launchd service restarted
(`launchctl kickstart -k gui/$(id -u)/com.lifesync.server`) — clean
startup, `/health` returns 200, no catch-up fired since it wasn't yet
past the 23:50 scheduled time, which is the expected no-op path.

## §11 — Android: Room + local logging

`android/app` is a Kotlin/Compose app (package `com.lifesync`, minSdk 26,
compileSdk/targetSdk 34). `data/RawEntry.kt` mirrors the server's
`raw_entries` table (plus a `synced` flag Task 12's sync worker will use)
via a Room `@Entity` with a unique index on `idempotencyKey`; `EntryType`
is a 3-value enum wire-mapped to `"food"/"workout"/"rest"`. `ui/MainActivity.kt`
+ `ui/LogEntryScreen.kt` give a minimal Compose screen (segmented
type picker, optional text field, Log button) that writes straight to
Room on tap — no network involved.

```bash
cd android
./gradlew connectedDebugAndroidTest
# ^ expect 3 passed (tests/data/RawEntryDaoTest.kt, run on a real emulator)
```

Coverage: insert then read round-trips every field including `synced`
defaulting to `false`; inserting a duplicate `idempotencyKey` throws
`SQLiteConstraintException` (the unique index holds) and leaves the table
at 1 row; `getUnsynced()` returns only rows with `synced = 0`.

Live check:

```bash
~/Library/Android/sdk/emulator/emulator -avd Pixel_3a_API_VanillaIceCream &
./gradlew installDebug
adb shell am start -n com.lifesync/.ui.MainActivity
# log an entry in the UI, then inspect the on-device DB directly:
adb exec-out run-as com.lifesync cat /data/data/com.lifesync/databases/lifesync.db > /tmp/lifesync.db
adb exec-out run-as com.lifesync cat /data/data/com.lifesync/databases/lifesync.db-wal > /tmp/lifesync.db-wal
sqlite3 /tmp/lifesync.db "SELECT * FROM raw_entries;"
```

Verified 2026-08-19: 3/3 instrumented tests pass on a real
`Pixel_3a_API_VanillaIceCream` AVD (not just compiled — actually executed
on-device). Manual check: logged two food entries through the UI; both
rows confirmed present in the pulled SQLite file with correct
`entryType`/`rawText`/`loggedAt`/`synced=0`, writes return instantly with
no network involved.

**Note:** the app initially showed no confirmation after tapping Log — a
`Toast` was firing but landed unreliably (logcat showed "Toast already
killed" the moment it was dismissed, easy to miss). Replaced with a
Material3 `Scaffold` + `SnackbarHost` showing "Logged" after a successful
insert, which is what's in the code now.

**Note:** `testInstrumentationRunner` had to be explicitly set to
`androidx.test.runner.AndroidJUnitRunner` in `app/build.gradle.kts` — left
unset, AGP defaults to the legacy `android.test.InstrumentationTestRunner`,
which can't run a JUnit4 test class and hangs the instrumentation process
on startup (observed as an ANR + "Process crashed" with zero tests run).

## §12 — Android: token storage + WorkManager sync

`security/CredentialStore.kt` wraps `EncryptedSharedPreferences` (Jetpack
Security, Keystore-backed AES256) to hold the server base URL and bearer
token — never plain `SharedPreferences`, per CLAUDE.md. `sync/EntriesApiClient.kt`
POSTs a `RawEntry` to `/entries` with an OkHttp client, serializing it to
match `server/schemas/entries.py`'s `EntryCreate` exactly
(`idempotency_key`/`entry_type`/`raw_text`/`logged_at`). `sync/SyncWorker.kt`
is a `CoroutineWorker` that reads `RawEntryDao.getUnsynced()`, POSTs each,
and calls the new `RawEntryDao.markSynced(id)` on a 2xx response; any
network failure or non-2xx response leaves the row unsynced and the worker
returns `Result.retry()`. `sync/SyncScheduler.kt` enqueues it — once
immediately (unique work, replacing any pending run) after every log and
after Settings is saved, plus a `NetworkType.CONNECTED`-constrained
15-minute periodic job as a fallback net — so WorkManager itself handles
"laptop/network unreachable" by holding the work until connectivity
returns, no polling needed. `ui/SettingsScreen.kt` (wired into the
previously-inert bottom-nav "Settings" tab) is the only way to enter the
server URL/token — there's no seeded config.

```bash
cd android
./gradlew connectedDebugAndroidTest
# ^ expect 2 new passes in tests/sync/SyncWorkerTest.kt, alongside the
#   existing RawEntryDaoTest/StreakCalculatorTest suites, run on a real
#   emulator
```

Coverage: `syncsUnsyncedEntryAndMarksItSynced` runs the worker against a
`MockWebServer` returning 201, asserts `Result.success()`, the row is
marked synced, the `Authorization: Bearer <token>` header is present, and
the posted JSON body matches the server's wire schema field-for-field.
`retriesWhenServerUnreachable` shuts the mock server down before running
the worker (simulating the laptop being off/asleep) and asserts
`Result.retry()` with the row still unsynced — the worker must not crash.

```bash
./gradlew compileDebugKotlin compileDebugUnitTestKotlin compileDebugAndroidTestKotlin assembleDebug assembleDebugAndroidTest
# ^ all succeed — confirms the new security/sync/ui code compiles and links
```

**Cleartext note:** the real sync server (`server/main.py`) runs plain
`uvicorn` with no TLS — transport encryption comes from the
WireGuard/Tailscale tunnel, not the app layer. Android blocks cleartext
HTTP by default for `targetSdk` 28+, which would break every real sync, so
`res/xml/network_security_config.xml` (`cleartextTrafficPermitted="true"`,
referenced from `AndroidManifest.xml`) explicitly allows it. Discovered
because `SyncWorkerTest` initially failed against a plain-HTTP
`MockWebServer` with `Result.retry()` instead of `Result.success()` —
same root cause as a real sync would hit.

Verified 2026-08-20 on a real `Pixel_3a_API_VanillaIceCream` AVD:

- `connectedDebugAndroidTest`: 5/5 passed (3 existing + 2 new
  `SyncWorkerTest` cases), 0 failures.
- Live check against the actual launchd-managed FastAPI server
  (`com.lifesync.server`, listening on `127.0.0.1:8000`, reached from the
  emulator via `10.0.2.2:8000`): entered the server URL + `ENTRIES_TOKEN`
  in the new Settings screen, logged several food/workout entries through
  the real UI. All landed in Postgres via `GET /debug/raw_entries` with
  distinct `idempotency_key`s, `parse_status = 'parsed'`, no duplicates.
- Offline path: stopped the server (`launchctl stop com.lifesync.server`)
  and logged an entry while it was down. `KeepAlive` in the launchd unit
  restarted it within ~10s, and the entry synced shortly after with no
  crash and no duplicate row — the sustained-outage case (server down
  indefinitely) is covered deterministically by
  `retriesWhenServerUnreachable` instead, since launchd's fast auto-restart
  makes it impractical to hold the real server down for a live retry
  observation.

**Bug found and fixed during the live check:** `HomeScreen`'s entry list
was populated once via a plain `RawEntryDao.getAll()` call keyed off a
manual `refreshKey` bumped only at log time — so when `SyncWorker` (running
on a background WorkManager thread, well after the log-time refresh)
called `markSynced()`, the UI never re-read the table and the synced-status
dot stayed stale until app restart. Fixed by adding
`RawEntryDao.observeAll(): Flow<List<RawEntry>>` and switching
`MainActivity` to `collectAsState` on it, so Room's own change
notifications drive the UI — confirmed fixed by reinstalling and watching
the dot fill in live without restarting the app.

## §13 — Android: streaks, widget, reminders, rest-day log

Built across two passes: the streaks + rest-day log + Home/Log UI slice
first, then the Glance widget and AlarmManager reminders (see "Widget and
reminders" below).

`data/StreakCalculator.kt` is a phone-side Kotlin port of
`server/streaks.py`'s `_apply` logic — per the "two independent loops"
invariant, streaks must be computable from on-device `raw_entries` alone,
never gated on the laptop being reachable. It's a full-history recompute
(fold over entries deduped/grouped by calendar day) rather than the
server's incremental single-event update, which is what a phone naturally
does on every screen load. `ui/MainActivity.kt` now hosts three screens
(`ui/HomeScreen.kt`, `ui/LogEntryScreen.kt`, `ui/RestDayScreen.kt`) behind a
local `Screen` sealed-state switch — no navigation library — themed via
`ui/theme/NocturneTheme.kt` (colors ported from the design's
`nocturne-styles.css`).

```bash
cd android
./gradlew test
# ^ expect StreakCalculatorTest: 3 passed
```

Coverage: `StreakCalculatorTest` mirrors `tests/test_streaks.py`'s exact
scenarios — food streak increments on consecutive days and breaks on any
gap; workout streak holds through a rest-day log without incrementing,
tolerates 1 and then 2 gap days, and breaks back to 1 (preserving
`longest`) on the 3rd consecutive gap day; `workoutGraceUsed` tracks
consecutive gap days since the last workout/rest log, capped at the 2-day
allowance.

```bash
./gradlew assembleDebug assembleDebugAndroidTest
# ^ both should succeed; confirms the new screens/theme compile and link
#   cleanly and the existing RawEntryDaoTest instrumentation still builds
```

Verified 2026-08-19: `./gradlew test` — 3/3 `StreakCalculatorTest` cases
pass. `./gradlew assembleDebug` and `assembleDebugAndroidTest` both succeed.
The live on-device check deferred here was carried out in the widget pass
below.

### Widget and reminders

`widget/StreakWidget.kt` is a Glance `GlanceAppWidget` implementing the
Nocturne "Second Brain · Glance widget" design, with five responsive
buckets selected by `SizeMode.Responsive`: 2x1 compact (flame + count),
2x2 tall (the pair stacked, with status lines), 4x1 wide, 4x2 full
(last-7 strip and grace bar), and 4x3 full-tall (adds today's row and the
three log actions, anchored to the bottom edge). Phosphor fill
icons are vendored as vector drawables under `res/drawable/ic_*.xml` and
tinted per state — accent when today is covered, `neutral-700` when not.
`widget/StreakWidgetData.kt` resolves everything the layouts read in one
pass; its pure half, `StreakWidgetData.from(...)`, is what the unit tests
drive. `reminders/` holds the daily nudge: `ReminderScheduler` arms a
single `AlarmManager` alarm at 20:00, `ReminderReceiver` posts the
notification and re-arms for the next day, and `BootReceiver` re-arms
after a reboot (AlarmManager drops every alarm on reboot).

The alarm is deliberately **inexact** (`setAndAllowWhileIdle`, not
`setExactAndAllowWhileIdle`) so the app never needs the
`SCHEDULE_EXACT_ALARM` permission — a nudge that lands a few minutes late
is fine; a permission prompt for it would not be.

```bash
cd android
./gradlew test
# ^ expect 19 passed: StreakCalculatorTest (3), StreakWidgetDataTest (8),
#   ReminderSchedulerTest (3), ReminderCopyTest (5)
./gradlew connectedDebugAndroidTest
# ^ expect 5/5 (RawEntryDaoTest + SyncWorkerTest), unchanged by this pass
```

Coverage: `StreakWidgetDataTest` pins the last-7 strip's ordering
(oldest-first, ending on today) and its window boundary, meal-label
dedup/ordering, the singular/plural and count-fallback forms of the TODAY
row, and that an explicit rest day counts as covering the workout streak.
`ReminderSchedulerTest` covers the next-fire calculation including the
re-arm-at-fire-time case, which would otherwise loop. `ReminderCopyTest`
pins the notification copy across the states that matter — an existing
streak is named, a zero streak invites rather than threatens, and an
exhausted grace budget escalates from "at risk" to "breaks tonight".

**Glance's 10-child container limit.** A Glance container renders only its
first 10 children and silently drops the rest — no error, no log. The
last-7 strip (label + spacer + 7 cells + 6 spacers = 15) rendered exactly
4 dots, and `FullLayout`'s column (11 children) dropped its entire
log-action row. Both now space children with padding instead of
interleaved `Spacer`s. Worth remembering: this fails silently, so a
missing element is the only symptom.

**A bucket is a promise Glance clips against.** `FULL_SIZE` originally
declared 160dp of height for a layout that needs ~256dp, so the two-row
placement (~220dp) drew the TODAY row's background with its text cut off
and dropped the buttons entirely — Glance clips, it does not scroll or
shrink. Splitting it into a two-row bucket (summary only) and a three-row
bucket (everything) fixed it. When a section goes missing or half-draws,
suspect the bucket's declared height before the layout code.

**Sizing must come from the launcher, not the design.** `SizeMode.Responsive`
picks the largest declared bucket that *fits*, so buckets at the design's
nominal 320dp were unreachable on a 393dp-wide phone and the widget was
stuck on the tall layout. Reading the launcher's own debug output settled
it:

```bash
adb logcat -d | grep 267448330
# ^ Launcher3 logs, per provider: "paddedSizes: [...]" and
#   "getMinMaxSizes: Rect(minW, minH - maxW, maxH)" on every resize.
#   Compare against a system widget (YouTube reached 353dp here) to tell
#   "this launcher is small" from "my metadata is capping me".
```

That comparison also exposed `maxResizeWidth`: at 360dp the widget capped
at 3 of 4 columns (280dp) while YouTube's reached 353dp on the same
screen, because the launcher compares `maxResize*` against the *unpadded*
size. It's now set far above any real grid, which the launcher clamps
anyway.

Verified 2026-08-24 on a real `Pixel_3a_API_VanillaIceCream` AVD:

- `./gradlew test` — 19/19 pass. `connectedDebugAndroidTest` — 5/5 pass.
- Widget provider registered (`dumpsys appwidget`), all five layouts
  confirmed on the home screen at 2x1, 2x2, full-width x1, full-width x2
  and full-width x3, with no clipped or wrapped text.
- Reminder alarm armed and inexact, confirmed via
  `adb shell dumpsys alarm | grep -A2 com.lifesync.action.REMIND` —
  `type=RTC_WAKEUP origWhen=2026-08-24 20:00:00.000 window=+1h0m0s0ms`.
- Widget deep links: tapping Food / Workout / Rest opens the matching
  screen directly rather than the home screen.
- Logged 4 meals + a workout through the UI; the widget updated live to
  `1 days` on both streaks with both flames lit, today's last-7 cell
  filled, and "4 meals · Workout done".

**Not verified: the notification actually posting.** Everything up to the
notification is confirmed — the alarm is armed and inexact, the receiver is
reachable, `POST_NOTIFICATIONS` is granted, and the copy and scheduling
maths are unit-tested — but no reminder has been observed firing on a
device. The reason is below; do this before treating the reminder as done.

**The reminder can't be test-fired from adb.** `ReminderReceiver` is
`exported="false"`, so a shell-UID broadcast is correctly dropped —
`am broadcast` reports "Broadcast completed" but the receiver never runs.
The AVD is a Play Store image with no root, so the clock can't be moved
from the command line either. To exercise it end to end, set the time
manually (Settings › System › Date & time, disable automatic time, set to
just before 20:00) and wait for the rollover.

**Bug found and fixed during the live check:** the widget kept painting
counts from before the last two entries. Glance applies updates through a
WorkManager `SessionWorker`, so an update enqueued just before the process
dies — app swiped from recents, low memory, a reinstall — is lost, and
nothing re-renders until the half-hourly `updatePeriodMillis` backstop.
Room held the right data throughout; only delivery failed. `MainActivity`
now calls `updateStreakWidgets()` on every app open, so opening the app is
always a way out of a stale widget.