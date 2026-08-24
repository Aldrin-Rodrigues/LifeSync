# Architecture

A self-hosted personal app that logs food/workouts on Android, syncs to a
home laptop over a private mesh VPN, gets parsed into structured data by a
local LLM, stores it in Postgres, and mirrors summaries to Google Sheets
for charting. Local-first, no cloud broker, no monthly bills.

---

## 1. System diagram

```
┌─────────────────────────┐
│   Android App (Kotlin)  │
│  ┌────────────────────┐ │
│  │ Room DB (unsynced)  │◄├── instant local write, never blocks on network
│  └─────────┬───────────┘ │
│  ┌─────────▼───────────┐ │
│  │ WorkManager          │◄├── periodic + network-change retry
│  └─────────┬───────────┘ │
│  ┌─────────────────────┐ │
│  │ DataStore (streak)   │◄├── optimistic, local-only, independent of sync
│  └─────────────────────┘ │
│  ┌─────────────────────┐ │
│  │ Glance widget +      │ │
│  │ AlarmManager reminder│ │
│  └─────────────────────┘ │
└────────────┬─────────────┘
             │  HTTPS over Tailscale (private mesh VPN, no public exposure)
             ▼
┌─────────────────────────┐
│  Laptop: FastAPI server  │◄── binds ONLY to Tailscale interface
│  POST /entries           │◄── requires bearer token (env-var secret)
└────────────┬─────────────┘
             ▼
┌─────────────────────────┐
│  Postgres                │
│  raw_entries              │◄── idempotency_key (UUID, unique) +
│                           │    parse_status / parse_error
└────────────┬─────────────┘
             ▼
┌─────────────────────────┐
│  Ollama (local LLM)      │
│  llama3.2 (starting model)│◄── structured extraction, JSON mode
└────────────┬─────────────┘
             ▼
┌─────────────────────────┐
│  Postgres                │
│  meals / workouts /      │
│  daily_summary / streaks │
└────────────┬─────────────┘
             ▼  APScheduler cron job
┌─────────────────────────┐
│  Google Sheets (gspread) │◄── charts auto-update off data range
└─────────────────────────┘
```

**Two independent loops, by design:**
- **Reliability loop** (phone → laptop → Postgres → Ollama → Sheets): can
  lag or stall without the user noticing.
- **Feedback loop** (streak widget, reminder notification): always
  instant, always local, never gated on the laptop being awake.

---

## 2. Components, and the tech choice behind each

For every piece I've noted what we're using, why, and the newer/older
alternatives worth knowing about — pick this up if you want to swap
something later.

### 2.1 Android client — Kotlin + Jetpack Compose + Room + WorkManager

| | Established choice (in use) | Notes |
|---|---|---|
| UI | Jetpack Compose | Google's current standard, replaced the older XML/View system. No reason to use XML Views for a new app in 2026 — Compose is mature, and Glance (the widget API) is Compose-based too, so your widget and app share idioms. |
| Local DB | Room | Google's standard SQLite wrapper. Stable, boring, well-documented — exactly what you want for the source-of-truth-until-synced table. |
| Background work | WorkManager | Handles the "retry until network returns" pattern natively (`NetworkType.CONNECTED` constraints), survives process death and reboots. This is the correct tool, not a newer one waiting to replace it. |

**Worth experimenting with:**
- **Room + KMP (Kotlin Multiplatform) / Room 2.7+'s KMP support** — if you
  ever want an iOS or desktop client sharing the same DB layer, Room now
  compiles for non-Android targets. Not needed for v1, but worth knowing
  the door is open without a rewrite.
- **SQLDelight** (Cash App/Block) — an alternative to Room that generates
  Kotlin from raw SQL instead of annotations, and has had multiplatform
  support for longer than Room. Slightly steeper learning curve, more
  control. If you're optimizing for "eventually multiplatform," this is
  the more battle-tested option today; if you're optimizing for "Google's
  paved road," stick with Room.
- **Compose Multiplatform** — same logic as above, for the UI layer, if a
  future desktop companion app is ever in scope.

### 2.1a Client-side security — token storage

| | Established choice | Notes |
|---|---|---|
| Bearer token storage | `EncryptedSharedPreferences` (Jetpack Security) | Near-drop-in replacement for plain `SharedPreferences`, encrypts the auth token at rest via Android Keystore. No meaningful extra implementation cost, and avoids a cleartext secret on a lost/compromised phone. |

### 2.2 Connectivity — Tailscale

| | Established choice | Notes |
|---|---|---|
| Mesh VPN | Tailscale | Built on WireGuard (modern, minimal, fast VPN protocol — itself the "new" replacement for OpenVPN/IPsec from a few years back). Free tier covers personal use. NAT traversal "just works" without you configuring port forwarding. |

**Worth experimenting with:**
- **Headscale** — an open-source, self-hosted reimplementation of the
  Tailscale *coordination server*. You'd still use WireGuard/Tailscale's
  client, but you would run the control plane yourself instead of trusting
  Tailscale's cloud service. This is the more "self-hosted-purist" option
  and fits your stated preference for free/self-hosted over cloud
  dependencies — worth a look if "no third party sees my device graph"
  matters to you. Tradeoff: you now maintain another service.
- **Tailscale Funnel/Serve** — if you ever want to hit the FastAPI server
  from *outside* your tailnet (e.g., a friend's phone, a public demo)
  without opening a port, this is Tailscale's newer built-in reverse-proxy
  feature. **Now in use** — see the Funnel entry in §5.

### 2.3 Sync server — FastAPI

| | Established choice | Notes |
|---|---|---|
| Web framework | FastAPI | Async-native, automatic OpenAPI docs, Pydantic validation built in. This has been the default modern choice over Flask for a few years now — Flask is older/more minimal and still fine, but FastAPI gives you request validation for free, which matters here since you're accepting structured entries from the phone. |
| Auth | Static bearer token (FastAPI dependency, env-var secret) | Network isolation via Tailscale alone was judged insufficient — a misconfigured ACL or a future shared/added tailnet device could otherwise write arbitrary entries. A single header-check dependency closes this for negligible cost, even at single-device v1. |

**Worth experimenting with:**
- **Litestar** — a newer FastAPI alternative with a similar async/Pydantic
  feel but a more opinionated dependency-injection system and (benchmarks
  vary, but generally) faster request handling. Small community compared
  to FastAPI, so more DIY if you hit an edge case. Reasonable to try on a
  personal project where the blast radius of "it has fewer Stack Overflow
  answers" is low.
- **Robyn** — a Rust-backed Python web framework, much newer and less
  proven, but interesting if you want to squeeze latency on the laptop
  server. Not something I'd recommend for v1 — FastAPI's ecosystem
  maturity outweighs the speed gain at your scale (one phone posting a
  few times a day).

### 2.4 Local AI parsing — Ollama

| | Established choice | Notes |
|---|---|---|
| Local LLM runtime | Ollama + `llama3.2:latest` (in use) | Ollama has become the de facto easy path to running local models — it wraps llama.cpp, handles model pulling/quantization, and exposes an OpenAI-compatible-ish REST API. `llama3.2` was already pulled locally, so it's the starting model for Task 5; not a benchmarked choice over Llama 3.1 8B / Phi-3-mini, just what's on hand. |

**Worth experimenting with:**
- **llama.cpp directly** — Ollama's underlying engine. More control over
  quantization level and context settings, more setup friction. Only
  worth dropping to this layer if you hit a specific limitation in Ollama
  (e.g., a very new model format it hasn't packaged yet).
- **LM Studio** — GUI-first alternative to Ollama, nice for
  experimenting/eyeballing model output, but Ollama's CLI/REST-first
  design fits your "FastAPI calls it programmatically" use case better as
  the always-on backend.
- **A/B test against other models once real logs exist.** `llama3.2` is
  the starting point purely because it was already pulled — it hasn't
  been benchmarked against alternatives for this specific extraction
  task. Once Task 5/6 produce a stretch of real food/workout logs, worth
  an afternoon comparing accuracy against Llama 3.1 8B, Phi-3-mini/
  Phi-4-mini, and Qwen2.5-7B-Instruct, since "best general model"
  rankings don't always predict "best at turning 'had 2 eggs and toast'
  into `{calories, protein_g, ...}`." Ollama makes swapping the model a
  one-line config change, so this is cheap to test later — not blocking
  for v1.
- **Structured output enforcement:** Ollama supports JSON-mode/schema
  constraints natively now, and there's also the option of a
  grammar-constrained approach (e.g., via `outlines` or `guidance`) layered
  on top if you find the model occasionally emits malformed JSON. Worth
  keeping in your back pocket if Stage 4 extraction accuracy is shaky.

### 2.5 Database — Postgres

| | Established choice | Notes |
|---|---|---|
| Store of record | Postgres | The right default for structured relational data with a fixed-ish schema (meals, workouts, summaries). Nothing about this workload needs a newer alternative. |
| Backups | **None (v1, accepted risk)** | Single laptop is the sole copy of all data. No `pg_dump` cron, no replication, no offsite export. Revisit if/when this stops being an experiment. |

**Worth experimenting with:**
- **DuckDB** — not a replacement for Postgres here (it's not a server
  process, no concurrent writers), but genuinely excellent for the
  *analytics* side: if you ever want ad-hoc "show me my protein trend over
  90 days" queries or local exploratory analysis outside of the Sheets
  export, `duckdb.sql("SELECT * FROM read_postgres(...)")`-style querying
  against your Postgres tables is fast and needs zero extra
  infrastructure.
- **pgvector extension** — if "Second Brain" ever grows into letting you
  ask free-text questions like "when did I last do legs," embedding your
  `raw_entries.raw_text` and querying by similarity is a natural extension
  of a Postgres instance you already run, rather than standing up a
  separate vector DB.

### 2.6 Reporting — Google Sheets via gspread

| | Established choice | Notes |
|---|---|---|
| Charting/reporting | gspread + Sheets API, APScheduler cron | Free, familiar UI, charts you can view from your phone without building a dashboard. This is a reasonable place to *not* over-engineer. |

**Worth experimenting with:**
- **Evidence.dev or a local Grafana + Postgres data source** — if you
  outgrow Sheets' charting (e.g., want a real dashboard with filters), a
  self-hosted Grafana instance pointed straight at your Postgres box skips
  the Sheets round-trip entirely and is arguably more in the spirit of
  "self-hosted" than pushing data out to Google. Worth revisiting after
  Stage 5 ships, once you know what you actually want to look at daily.
- **Metabase** — similar idea to Grafana, more BI-tool-flavored, free
  self-hosted tier, easy Postgres connection. Lower setup effort than
  Grafana if your main need is "pretty charts + drill-down," not alerting.

---

## 3. Data model (as defined, refine during Stage 1)

```sql
CREATE TABLE raw_entries (
  id SERIAL PRIMARY KEY,
  idempotency_key UUID NOT NULL UNIQUE, -- generated on-device at Room-insert time;
                                         -- server does ON CONFLICT DO NOTHING so a
                                         -- WorkManager retry of an already-accepted
                                         -- POST is a safe no-op, not a duplicate row
  entry_type TEXT CHECK (entry_type IN ('food','workout','rest')),
  raw_text TEXT, -- NULL for entry_type = 'rest'
  logged_at TIMESTAMPTZ NOT NULL,
  synced_at TIMESTAMPTZ DEFAULT now(),
  parse_status TEXT NOT NULL DEFAULT 'pending'
    CHECK (parse_status IN ('pending','parsed','failed')),
  parse_error TEXT -- populated only when parse_status = 'failed'
);

CREATE TABLE meals (
  id SERIAL PRIMARY KEY,
  raw_entry_id INT REFERENCES raw_entries(id),
  description TEXT,
  calories INT,
  protein_g NUMERIC,
  carbs_g NUMERIC,
  fat_g NUMERIC,
  logged_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE workouts (
  id SERIAL PRIMARY KEY,
  raw_entry_id INT REFERENCES raw_entries(id),
  exercise TEXT,
  sets INT,
  reps INT,
  weight_kg NUMERIC,
  duration_min NUMERIC,
  logged_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE daily_summary (
  date DATE PRIMARY KEY,
  total_calories INT,
  total_protein_g NUMERIC,
  workout_count INT,
  rest_day BOOLEAN DEFAULT FALSE,
  food_streak_day BOOLEAN,
  workout_streak_day BOOLEAN -- TRUE for an actual workout OR an explicit rest-day log
);

-- Two independent streaks, not one combined counter (see §5 rationale).
CREATE TABLE streaks (
  id SERIAL PRIMARY KEY,
  streak_type TEXT NOT NULL UNIQUE CHECK (streak_type IN ('food','workout')),
  current_streak INT NOT NULL DEFAULT 0,
  longest_streak INT NOT NULL DEFAULT 0,
  last_logged_date DATE,
  consecutive_gap_days INT NOT NULL DEFAULT 0
    -- workout streak only: counts consecutive days with neither a workout
    -- nor an explicit rest-day log. Tolerated up to 2 (grace period);
    -- the 3rd consecutive gap day breaks current_streak back to 0.
    -- An explicit rest-day log resets this to 0 without incrementing
    -- current_streak, and does NOT itself consume grace-period budget.
);
-- seeded with two rows: ('food', ...), ('workout', ...)
```

---

## 4. Data flow

**Happy path:**
Phone logs entry (with a client-generated `idempotency_key`) → Room DB
(unsynced) → WorkManager fires → POST with bearer token over Tailscale to
FastAPI → Postgres `raw_entries` (`ON CONFLICT (idempotency_key) DO
NOTHING`, `parse_status = 'pending'`) → Ollama parses → on success,
`meals`/`workouts` populated and `parse_status = 'parsed'`; on failure,
`parse_status = 'failed'` + `parse_error` set (row stays queryable/retriable,
never silently dropped) → `daily_summary` recomputed synchronously (on each
insert, not on a timer) → streaks table updated → Sheets job pushes update
→ charts refresh.

**Laptop unreachable / asleep:**
Phone logs entry → Room DB (unsynced) → WorkManager retry fails silently →
streak/notification unaffected (phone-local `DataStore`, never gated on the
laptop) → retry continues on schedule/network change until laptop is
reachable, then flushes queue. Because the idempotency key makes retried
POSTs safe no-ops, this can retry freely without risk of duplicate entries.
Sheets/summary data simply lags until the laptop wakes and the process
(FastAPI/Ollama/APScheduler) is running again — this delay is an accepted
tradeoff, not a bug, since it never touches the phone-side experience.

**Streak update logic (per day, per streak type):**
- *Food streak:* any food entry logged that calendar day → streak day.
- *Workout streak:* a workout log, OR an explicit rest-day log, both count
  and reset `consecutive_gap_days` to 0 without breaking the streak. A day
  with neither increments `consecutive_gap_days`; reaching 3 consecutive
  gap days breaks `current_streak` back to 0. Explicit rest-day logs are
  unlimited and don't consume grace-period budget.

---

## 5. Decisions locked (grilled)

- **Auth:** `POST /entries` requires a bearer token (env-var secret) even
  at single-device v1 — network isolation via Tailscale alone was judged
  insufficient against a misconfigured ACL or a future added tailnet
  device.
- **Idempotency:** `raw_entries.idempotency_key` (client-generated UUID,
  unique) + `ON CONFLICT DO NOTHING` protects against WorkManager retrying
  an already-accepted POST and creating a duplicate entry.
- **Parse failure visibility:** `raw_entries.parse_status` /
  `parse_error` replace "parse and hope" — a failed Ollama extraction is
  queryable and retriable, not silently dropped.
- **Laptop uptime:** normal sleep/wake laptop is fine. The reliability
  loop (sync/parse/Sheets) may lag; the feedback loop (streak widget,
  reminders) is phone-local and unaffected. Process manager (systemd user
  service / `launchd`) needed so FastAPI/Ollama/APScheduler resume
  automatically on wake — added to build order.
- **`daily_summary` recompute:** synchronous, on each `meals`/`workouts`
  insert — not on a timer. Revisit only if bulk historical import is ever
  added.
- **Backups:** none for v1. Explicitly accepted risk — single laptop is
  the sole copy of all data.
- **Streaks:** two independent counters (food, workout), see §4 for exact
  logic. Token storage on-device: `EncryptedSharedPreferences`.
- **Network exposure — revised 2026-08-24, was "Tailscale interface only".**
  The phone reaches the server through **Tailscale Funnel**
  (`tailscale funnel 8000`) rather than by joining the tailnet, because the
  decision was made not to install Tailscale on the phone. Consequences,
  accepted knowingly:
  - The server is on the **public internet**, not just the tailnet. The
    bearer token is the only access control.
  - The `ts.net` hostname is **not secret**: Funnel provisions a TLS
    certificate for it, and every issued certificate is published to public
    Certificate Transparency logs, which are continuously scraped. Assume
    the URL is discoverable.
  - **Mutual TLS is not available** as a fix. Funnel terminates TLS at
    Tailscale's edge and proxies plain HTTP to loopback, so the origin
    never sees the handshake and cannot demand a client certificate.
    Client-side certificate pinning would only harden the app against
    MITM; it cannot restrict who may call the server.
  - Mitigation added: token-keyed rate limiting (`server/ratelimit.py`,
    Testing.md §2). It caps the damage; it does not restore the original
    isolation property.
  - uvicorn still binds `127.0.0.1` — Funnel proxies to loopback, so the
    port is never opened on the LAN. The exposure is entirely Funnel's.
  - To restore the original design: install Tailscale on the phone and use
    `tailscale serve` (tailnet-only) instead of `funnel`. Until then, turn
    Funnel off (`tailscale funnel --bg off`) when off-tailnet sync isn't
    needed.

## 6. Open questions to resolve during build

- Exact Ollama prompt/schema for structured extraction (JSON mode).
- Conflict handling if the same day is edited from two unsynced devices
  (not expected at v1 scope — single phone, single laptop).
- No edit/delete path yet defined for `raw_entries`/`meals`/`workouts` if
  an entry is logged incorrectly.
- Google service-account credential storage/scope for Sheets access.
- Whether to keep Google Sheets as the permanent reporting layer or treat
  it as a Stage 5 placeholder ahead of a Grafana/Metabase swap (see §2.6).

---

## 6a. Future scope (v2, out of scope for this build)

- **On-device processing.** Run extraction directly on the phone (e.g. a
  small on-device model or an on-device-friendly parsing approach) so
  logging works fully standalone, with no dependency on the laptop being
  reachable at all. This would fold the current "reliability loop" into
  the phone itself — laptop/Postgres/Sheets would become optional/
  secondary rather than required for parsing. Not part of v1; the v1
  design (local-first logging + laptop-side parsing) is unaffected by
  this and doesn't need to anticipate it structurally.

---

## 7. Build order

1. Data model (Postgres + Room, no network) — includes idempotency key,
   parse_status, and the two-streak schema from the start.
2. Connectivity (Tailscale + FastAPI, bearer-token auth, tested via curl)
3. Phone sync (WorkManager, tested against laptop-off scenario; token in
   `EncryptedSharedPreferences`)
4. AI parsing (Ollama + extraction prompt, parse_status/parse_error path)
5. Process resilience (systemd/launchd unit so FastAPI/Ollama/APScheduler
   resume on laptop wake)
6. Sheets export (gspread + APScheduler + charts)
7. Notifications + streak widget (AlarmManager + DataStore + Glance;
   food/workout streak logic, rest-day log affordance)