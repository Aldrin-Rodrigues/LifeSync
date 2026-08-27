# Architecture

A personal health tracker that runs entirely on the phone. Food and workouts
are logged on Android, parsed into structured data by the Gemini API, stored
in Room, and mirrored to Google Sheets — which serves as both the backup and
the analytics surface. No laptop, no server, no monthly bills.

> **Revised 2026-08-27.** This document previously described a two-hop
> architecture: phone → laptop (FastAPI over Tailscale) → Postgres → Ollama →
> Sheets. That design was implemented and worked, but every part of it was
> gated on a laptop being awake and reachable. It has been collapsed to a
> single on-device pipeline. The superseded design is preserved in git
> history and summarised in §8 so the reasoning isn't lost.

---

## 1. System diagram

```
┌───────────────────────────────────────────────────────────┐
│  Android App (Kotlin) — the whole system                   │
│                                                            │
│  ┌──────────────────────────────────────┐                  │
│  │ Room (source of truth)                │                 │
│  │   raw_entries  ← irreplaceable input  │◄── instant local │
│  │   meals        ← LLM output           │    write, never  │
│  │   workouts     ← LLM output           │    blocks        │
│  └───────────────┬──────────────────────┘                  │
│                  │                                         │
│  ┌───────────────▼──────────────────────┐                  │
│  │ Derived on read (never stored)        │                 │
│  │   daily_summary · food/workout streaks│                 │
│  └───────────────┬──────────────────────┘                  │
│                  │                                         │
│  ┌───────────────▼──────────────────────┐                  │
│  │ Glance widget · AlarmManager reminders│◄── FEEDBACK      │
│  └──────────────────────────────────────┘    LOOP: instant, │
│                                              offline, never  │
│  ┌──────────────────────────────────────┐    gated          │
│  │ ReconcileWorker (WorkManager)         │                  │
│  │   hourly tick + on-save               │◄── RELIABILITY   │
│  │   pass 1: export raw   ───────────────┼──┐  LOOP: may lag │
│  │   pass 2: parse pending ──────────────┼┐ │                │
│  │   pass 3: export parsed ──────────────┼┼─┤                │
│  └──────────────────────────────────────┘│ │                │
└──────────────────────────────────────────┼─┼────────────────┘
                                           │ │
                    HTTPS (public internet)│ │HTTPS
                                           ▼ ▼
                        ┌──────────────┐  ┌──────────────────┐
                        │ Gemini API   │  │ Google Sheets API │
                        │ structured   │  │ 5 exporter-owned  │
                        │ JSON output  │  │ tabs = the backup │
                        └──────────────┘  └──────────────────┘
                                                    │
                                          ┌─────────▼──────────┐
                                          │ Your analytics tabs │
                                          │ formulas/pivots/    │
                                          │ charts (hand-made)  │
                                          └─────────────────────┘
```

**Two independent loops, still by design:**
- **Feedback loop** (logging, streak widget, reminders): always instant,
  always local, never touches the network. Unchanged from the original
  design — this is the invariant the whole architecture exists to protect.
- **Reliability loop** (parse → export): may lag or stall. It now depends on
  Google's availability rather than a laptop's, which is strictly better —
  Google is awake at 3am and the laptop is not.

The collapse did not remove the second hop; it **replaced the laptop with
Google as hop two**. That is an honest description of what changed, and the
tradeoff is stated plainly in §5 under *Network and privacy posture*.

---

## 2. Components, and the tech choice behind each

### 2.1 Android client — Kotlin + Jetpack Compose + Room + WorkManager

| | Established choice (in use) | Notes |
|---|---|---|
| UI | Jetpack Compose | Google's current standard. Glance (the widget API) is Compose-based too, so widget and app share idioms. |
| Local DB | Room | Now the **source of truth**, not a sync staging area. Stable, boring, well-documented — exactly right for the role it's been promoted into. |
| Background work | WorkManager | Handles "retry until network returns" natively (`NetworkType.CONNECTED`), survives process death and reboots. Already proven here against the laptop-off scenario; the same machinery now targets Google. |
| Reactive UI | Room `Flow` + Compose | Parsing is asynchronous (§4). DAOs expose `Flow` so a macro row arriving hours later recomposes the UI with no polling and no manual refresh. |

**Worth experimenting with:**
- **Room + KMP / SQLDelight** — still open if an iOS or desktop client is
  ever wanted. More relevant now than under the old design, since the phone
  holds everything and a second client would need to share the DB layer.

### 2.1a Client-side security — credential storage

| | Established choice | Notes |
|---|---|---|
| Gemini API key | `EncryptedSharedPreferences` (Jetpack Security) | Entered once in Settings. |
| Sheets service-account key | `EncryptedSharedPreferences` | Entered once in Settings, **not bundled into the APK** — keeps the private key out of build artifacts and out of anything checked in. |

`CredentialStore.kt` already implements this pattern for the old bearer
token; both new secrets slot into it. The bearer token and server URL are
removed.

### 2.2 Connectivity — none required

The finished design has no VPN, no mesh, no tunnel, no reverse proxy. The app
makes ordinary outbound HTTPS calls to two Google endpoints and accepts no
inbound connections whatsoever.

This retires an entire class of risk the previous design had accepted: §8
records that a public `ts.net` hostname was discoverable via Certificate
Transparency logs, with a bearer token as the only access control and mutual
TLS unavailable as a fix.

> **⚠ Not yet true in practice.** Tailscale Funnel is *still running* and the
> laptop server is *still publicly reachable*, because the old stack is being
> left in place during the transition (§7). Unlike the retained Postgres data,
> which is inert, an exposed endpoint carries ongoing risk while idle — and it
> will be idle and unwatched once the phone stops posting to it. **Turn it off
> the moment the current app stops syncing:**
> ```
> tailscale funnel --bg off
> launchctl bootout gui/$(id -u)/com.lifesync.server
> ```
> This is the one piece of decommissioning that should not wait for step 9.

### 2.3 Sync server — removed

`server/` (FastAPI, auth, rate limiting, pipeline, migrations),
`docker-compose.yml`, and `ops/*.plist` leave the design. The finished system
has no process to keep alive, no launchd unit, and no wake-from-sleep
resilience problem.

The code and the running service are **retained but unused** during the
transition (§7 step 9) — a working fallback while the on-device pipeline is
unproven. Don't extend them; don't build against them. See the warning in
§2.2 about the one part of the old stack that must not be left running.

### 2.4 AI parsing — Gemini API

| | Established choice | Notes |
|---|---|---|
| Model | `gemini-flash-lite-latest` — **an alias, deliberately not a pinned version** | Replaces Ollama + `llama3.2`. Multimodal, so optional meal photos come free. Structured-output enforcement means `parsing/schema.py`'s JSON schemas become a wire contract rather than a validation backstop. |
| Cost ceiling | **Never enable billing on the GCP project** | This is the actual mechanism that guarantees zero cost: with no billing account attached, exceeding free-tier quota returns HTTP 429 rather than generating a charge. |

**Why an alias and not a pinned version (verified 2026-08-27).** Both
`gemini-2.0-flash` and `gemini-2.5-flash-lite` return 404 against a fresh key —
*"no longer available to new users"* — and `gemini-2.5-flash-lite` does so while
still being listed by the models endpoint. Pinning is therefore the larger risk
here, not the smaller one: a retired model name doesn't degrade extraction, it
stops it outright, and it would fail silently in a background worker. The alias
tracks whatever the current lite model is.

The cost is drift — estimates may shift when Google rotates the alias. That is
acceptable *because* parsed rows are stored and exported (§2.5, §5): past
numbers never move, only future entries see the new model. Swap the model in
one constant, `DEFAULT_GEMINI_MODEL`, the way `parsing/extract.py:16` treated
`MODEL`.

**Free-tier limits, measured (2026-08-27).** The binding limit is
**per-minute, not per-day**: a burst of rapid A/B calls tripped 429 and quota
recovered within a minute. At a few entries a day on an hourly reconcile this
is never approached. 429 was confirmed as the real failure mode on an
unbilled project — an error, not a charge.

**Measured latency:** ~1.0s median per extraction, real device, real API.

**Why not an on-device model.** A bundled 3B was seriously considered and
rejected. The device (Nothing Phone 3a Pro, Snapdragon 7s Gen 3, 8/12GB) can
run a Q4-quantized 3B, but it would cost a ~2GB download, seconds of CPU
latency per extraction, battery, and — on the 8GB variant — frequent
low-memory eviction and cold reloads. Gemini Nano via ML Kit is not an
option: AICore is allowlisted to Pixel 8+/Galaxy S24+ and this device is not
on it.

Crucially, the task is **world-knowledge recall, not parsing**. Estimating
that two eggs and toast is ~320 kcal is factual recall, and factual recall is
the first capability to degrade under quantization and distillation — far
more than formatting ability does. A frontier model beats a local 3B at this
decisively, and the privacy argument for local inference was already spent
the moment Sheets became the backup (§2.6).

**Prompts and schemas port verbatim.** `parsing/prompts.py` and
`parsing/schema.py` are tuned artifacts, not boilerplate — the "estimate
rather than refuse or leave blank" instruction, the `weight_kg`
zero-if-bodyweight rule, the `duration_min` zero-for-pure-strength rule all
encode observed model failure modes. They move into Kotlin constants
unchanged, comments included, rather than being rewritten from scratch.

**Worth experimenting with:**
- **A food database (USDA FoodData Central, Open Food Facts)** as a SQLite
  asset, with the model demoted to span extraction and the DB supplying
  macros. More accurate and fully deterministic. Deliberately **not** done
  now: it is a product change, not an infrastructure change, and bundling the
  two would make a numbers shift unattributable. This is the designated
  fallback if the Gemini free tier or its terms become unacceptable.

### 2.5 Database — Room (SQLite), on-device

| | Established choice | Notes |
|---|---|---|
| Store of record | Room | Postgres leaves the design; the phone holds everything. The existing Postgres data (15 test rows, 2026-08-24 → 08-27) is **retained, not migrated and not deleted** — it is inert, costs nothing to keep, and is not worth a migration path. |
| Durability | Google Sheets export (§2.6) | Replaces "no backups, accepted risk." The old risk was priced against a laptop on a desk; a phone is lost, stolen, dropped, and factory-reset far more often, and an uninstall wipes the app sandbox with no undo. Collapsing to the phone **required** solving backup, and did. |

**Materialization rule: store what cannot be recomputed, derive the rest.**

- `raw_entries` — irreplaceable human input. Stored.
- `meals` / `workouts` — **LLM output, non-reproducible.** A re-parse of the
  same text yields different numbers, because the model samples. Stored.
- `daily_summary`, `streaks` — pure deterministic functions of the above.
  **Derived on read, never stored.**

This deletes a real bug class: the old design had two independent
implementations of the grace-period streak rule (`server/streaks.py` and
`StreakCalculator.kt`) which had to agree forever or the widget and the Sheet
would disagree. There is now one. It also makes the edit/delete path (§6)
cheap — materialized counters are exactly what makes deletion hard, since an
incremental `consecutive_gap_days` cannot be un-incremented without replaying
history anyway.

Cost: recompute is O(n) over full history on every read. At ~5 entries/day,
ten years is ~18k rows — microseconds in SQLite. If it is ever felt,
`daily_summary` can be added back as a cache with a rebuild-from-scratch
function, which is a far easier thing to add later than to remove.

### 2.6 Google Sheets — backup first, analytics second

| | Established choice | Notes |
|---|---|---|
| Client | Sheets API v4 over OkHttp | `gspread` is Python and dies with the laptop. OkHttp is already a dependency. |
| Auth | **Service-account key**, scoped to exactly one spreadsheet | Already provisioned (`credentials.json`). The app signs a JWT and exchanges it for an access token — self-contained, no consent screen, no refresh-token lifecycle, nothing that quietly ages out. |

**Why not user OAuth.** A Google Cloud OAuth consent screen left in *Testing*
publishing status issues refresh tokens that expire after 7 days. The
exporter is a background job with nobody watching it: it would work for a
week, then fail silently, and the failure would be discovered at exactly the
moment the backup was needed. Escaping that means moving the consent screen
to production and dealing with verification status for a Sheets scope — a
bureaucratic dependency underneath the durability layer. *(Google policy here
shifts; re-check before reversing this.)*

**Why not an Apps Script web app.** It removes credentials from the device
entirely, which is genuinely appealing, but it puts a semi-public endpoint in
front of the only backup, authenticated by a hand-rolled secret in a request
body. Worse security story than a narrowly scoped service account, not better.

**Key scope is the mitigation, not key storage.** Share only the LifeSync
spreadsheet with the service account. The key then grants access to precisely
that one document — no Drive, no other sheets, no user account. Combined with
`EncryptedSharedPreferences`, this is the same posture `CredentialStore.kt`
already implements, guarding a credential of *narrower* reach than the bearer
token it replaces.

#### Exporter-owned tabs vs. your analytics tabs

Five tabs are written by the exporter and **must never be hand-edited**:
**Raw Entries**, **Meals**, **Workouts**, **Daily Totals**, **Streak State**.

The last two are deliberately *not* named "Daily Summary" and "Streaks":
those already exist in the spreadsheet, written by the laptop exporter, and
the app's streak schema differs (no `consecutive_gap_days` — it's derived
now). Distinct names leave the old export intact rather than overwriting it.

The export performs clear-and-rewrite or row-level rewrite; a chart, pivot,
or computed column added *inside* one of these tabs will be silently
destroyed on the next reconcile.

Analytics live in **separate tabs that reference the exported ranges by
formula** (`=QUERY('Daily Totals'!A:G, …)`, pivots sourced from the export
range, charts bound to those). Formula references survive the exporter
rewriting the underlying rows; anything living inside an exported tab does
not.

Two consequences:
- Exported **column order and headers are a stable interface.** Your formulas
  depend on them. Changing them is a breaking change, not a cosmetic one.
- The export stays **schema-complete and normalized, not chart-shaped.**
  Export the rows; let analytics tabs do the shaping. Pre-aggregating for the
  chart you want today forecloses the one you want next year.

Volume is not a constraint: Sheets caps at 10M cells; ~5 entries/day across
five tabs is decades of headroom.

**Port with care.** `_sync_daily_summary` in the old `reporting/sheets.py` is
not trivial code — it upserts by date to keep write volume flat, and carries
two hard-won fixes in its comments (the `[[]]`-vs-`[]` empty-tab check, and
header restoration that prevents a date row being appended twice). Port that
logic to Kotlin deliberately, comments included.

---

## 3. Data model (Room entities)

```kotlin
// STORED — irreplaceable human input.
@Entity(tableName = "raw_entries")
data class RawEntry(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val idempotencyKey: String,      // UUID, unique. Still load-bearing: see §5.
  val entryType: EntryType,        // FOOD | WORKOUT | REST
  val rawText: String?,            // NULL only for REST
  val loggedAt: Instant,
  val mealType: MealType? = null,  // local display categorization for FOOD
  val photoUri: String? = null,    // optional, transient, NOT backed up (§5)
  val parseStatus: ParseStatus = PENDING,  // PENDING | PARSED | FAILED
  val parseError: String? = null,  // populated only when FAILED
  val rawExportedAt: Instant? = null,   // reconcile pass 1 watermark
)

// STORED — LLM output, non-reproducible.
@Entity(tableName = "meals")
data class Meal(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val rawEntryId: Long,
  val description: String,
  val calories: Int,
  val proteinG: Double,
  val carbsG: Double,
  val fatG: Double,
  val loggedAt: Instant,
  val exportedAt: Instant? = null,  // reconcile pass 3 watermark
)

@Entity(tableName = "workouts")
data class Workout(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val rawEntryId: Long,
  val exercise: String,
  val sets: Int,
  val reps: Int,
  val weightKg: Double,
  val durationMin: Double,
  val loggedAt: Instant,
  val exportedAt: Instant? = null,
)
```

**Not tables — derived on read:**

- `dailySummary(date)` — `SUM(calories)`, `SUM(protein_g)`,
  `COUNT(workouts)`, `rest_day`, `food_streak_day`, `workout_streak_day`.
  Streak-day flags derive from `raw_entries` (an entry was *logged*), not
  from `meals`/`workouts` (which exist only on a successful parse) — a day
  whose parse failed is still a streak day.
- `streaks` — `StreakCalculator.kt`, already written, computing both counters
  from full `raw_entries` history.

The Sheets export materializes both at export time; they are never persisted
on-device.

---

## 4. Data flow

**Logging (feedback loop — synchronous, offline, never blocks):**

Type entry (photo optional) → Room insert with client-generated
`idempotencyKey` and `parseStatus = PENDING` → UI returns immediately →
streak/widget recompute from history → `ReconcileWorker` enqueued.

The user never waits on Gemini. An unparsed entry is a first-class citizen,
not an error state.

**Reconcile (reliability loop — asynchronous, may lag):**

One idempotent `ReconcileWorker`, enqueued on every save and on an **hourly**
periodic tick, running three convergent passes **in this order**:

1. **Export raw.** Push any `raw_entries` with `rawExportedAt IS NULL` to the
   `raw_entries` tab.
2. **Parse.** For each row still `PENDING`, call Gemini with the ported
   prompt + JSON schema. On success write `meals`/`workouts` and set
   `PARSED`, clearing `parseError`. On failure set `FAILED` + `parseError`;
   the row stays queryable and retriable and is picked up by the next run.
3. **Export parsed.** Push any `meals`/`workouts` with `exportedAt IS NULL`,
   plus recomputed `daily_summary` and `streaks` rows.

**Why a reconciler and not a chain.** A chain fails as a unit and needs
orchestration; a reconciler converges. Network loss mid-run, a reboot, a
Gemini 429 on free-tier quota — under a chain each is a distinct broken state
to reason about. Under a reconciler they are all just "some passes haven't
completed yet," and the next run resumes wherever it stopped. This is the
same property `ON CONFLICT DO NOTHING` bought server-side, relocated.

**Why raw is exported before parsing.** It makes the data-loss window
independent of the slowest, least reliable dependency. Log a meal on airplane
mode, land, and the irreplaceable text is off the phone the moment the
network returns — Gemini can be down, rate-limited, or refusing the photo,
and the record is already safe. Coupling the two would let a Gemini outage
silently extend the window in which a dropped phone costs real data.

**UI update on parse completion:** DAOs expose `Flow`; when pass 2 writes a
`meals` row, Compose recomposes and macros appear. This is a **new surface** —
under the old architecture the phone never learned the macros at all
(`RawEntry` had no macro fields; results lived only in Postgres and Sheets).
Entries need visible `PENDING` / `PARSED` / `FAILED` states and a place to
display calories and protein. `FAILED` becomes something the user can see and
retap, rather than a row discoverable only by querying Postgres by hand.

**Streak logic (unchanged):**
- *Food streak:* any food entry logged that calendar day.
- *Workout streak:* a workout log OR an explicit rest-day log both count and
  reset `consecutiveGapDays` to 0 without breaking the streak. A day with
  neither increments it; the 3rd consecutive gap day breaks the streak.
  Rest-day logs are unlimited and don't consume grace-period budget.

---

## 5. Decisions locked (grilled 2026-08-27)

- **Topology.** The laptop is removed entirely — no Postgres, no FastAPI, no
  Tailscale, no Funnel, no launchd. The phone is the source of truth. This
  permanently resolves the former open question "is Sheets the permanent
  reporting layer": as the backup, it can no longer be swapped for
  Grafana/Metabase, though those may read from it.

- **Durability.** Sheets is a **backup first and an analytics surface
  second** — not a report. Five exporter-owned tabs. `raw_entries` is
  restore-authoritative because `raw_text` is the only irreplaceable artifact
  and every other table is derived from it by code we still own. Parsed rows
  are exported *as well*, because LLM re-parse is non-reproducible and a
  restore that re-parsed would silently rewrite history already charted.

- **Extraction.** Gemini API from the app. The local-LLM branch is closed.
  Zero cost is guaranteed structurally by never enabling billing (429, not an
  invoice). Prompts and JSON schemas port verbatim from the Python.

- **Gemini free-tier data terms — reviewed and accepted (2026-08-27).** The
  free tier permits Google to use submitted content to improve their products;
  the paid tier does not. This means logged meals, workouts, and any meal
  photos may be used as training input, and that is accepted knowingly rather
  than overlooked. It is a strictly stronger concession than the Sheets backup
  (passive custody), and was weighed as such. Escape hatches if this is ever
  revisited: enable billing (breaks the zero-cost constraint) or fall back to
  the food-database approach in §2.4.

- **Old stack retained, not deleted.** Postgres data, `server/`, `parsing/`,
  and `reporting/` stay in the tree and on disk during the transition — a
  working fallback while the on-device pipeline is unproven. The exception is
  Tailscale Funnel, which is exposure rather than inert code and must be shut
  off as soon as the current app stops syncing (§2.2).

- **Input.** Text is **always required**; a photo is optional and explicitly
  **not backed up**. Two reasons a mandatory photo was rejected: it would
  introduce the first hard blocker into a logging path whose entire premise
  is that nothing may block it (dark restaurants, already-eaten meals, other
  people's tables → gap days → streak damage, in an app built around
  streaks); and it would reopen the backup hole, since a Sheet has no column
  for a JPEG and a photo carrying information the text doesn't would be
  irreplaceable and unbacked. Resolution: the photo is **transient input**,
  its entire contribution absorbed into the exported `meals` row.

- **Sheets auth.** Service-account key in `EncryptedSharedPreferences`,
  scoped to one spreadsheet, entered in Settings rather than bundled in the
  APK. OAuth rejected over the 7-day refresh-token expiry in Testing status
  (§2.6).

- **Materialization.** Store what cannot be recomputed; derive the rest
  (§2.5). **This supersedes the previous invariant "`daily_summary`
  recomputes synchronously on each insert, not on a timer."** That rule was
  aimed at avoiding a timer; deriving on read satisfies its intent — never
  stale — more strongly than the rule as written.

- **Sync.** One idempotent `ReconcileWorker`, hourly tick plus on-save,
  passes ordered raw-export → parse → parsed-export (§4).

- **Idempotency — still load-bearing.** `idempotencyKey` survives the
  collapse. WorkManager still retries, exports still need to be safe no-ops,
  and the Sheets upsert is keyed on it. Never assume a write is
  first-attempt-only.

- **No silent parse failures — unchanged.** `parseStatus` / `parseError` are
  set on every extraction attempt. A failed parse stays queryable and
  retriable. It is now also *visible*, which is strictly better.

- **Network and privacy posture.** Stated honestly: this design sends every
  logged meal and workout — and any photo taken — to Google, and stores the
  complete history on Google's servers. "Local-first, no cloud broker" is no
  longer an accurate description of this project and has been removed rather
  than quietly retained. What is genuinely gained: nothing listens for
  inbound connections, so the Certificate-Transparency exposure and
  bearer-token-only access control described in §8 are gone entirely.

---

## 6. Open questions

- **Turning off Funnel and the launchd service** once the current app stops
  syncing. Not a design question — a dated action item that carries real
  exposure until it's done (§2.2).
- Edit/delete path for logged entries. Now cheap thanks to derived state
  (§2.5), but still undefined — in particular what a delete means for rows
  already exported to Sheets.
- Restore procedure. The backup exists; the *restore* has never been
  exercised. An untested restore is a hypothesis, not a backup.
- Photo handling: retention on-device, and whether an unparsed photo entry
  should keep the image until parsing succeeds.

---

## 7. Build order

1. Room schema migration — add `meals`/`workouts` entities, `parseStatus` /
   `parseError` / export watermarks to `raw_entries`; drop server-sync fields.
2. Credential entry — Gemini API key + service-account key in Settings via
   `CredentialStore`; remove bearer token and server URL.
3. Gemini extraction client — ported prompts/schemas, structured output,
   `ExtractionError` equivalent.
4. `ReconcileWorker` — three passes, hourly + on-save, replacing `SyncWorker`.
5. Sheets client — service-account JWT exchange, five-tab export, ported
   `_sync_daily_summary` upsert logic.
6. Derived `daily_summary`; delete the stored `streaks` path in favour of
   `StreakCalculator`.
7. UI — pending/parsed/failed states, macro display, failed-parse retap.
8. Optional meal photos (multimodal request path).
9. *(Deferred, not scheduled.)* Retire the old stack. The Python tree and the
   Postgres data are **kept** until the on-device pipeline has been running
   long enough to trust — deletion buys nothing and forecloses a fallback.

   The one part that should **not** wait: turn off Tailscale Funnel and the
   launchd service as soon as the current app stops posting (§2.2). Inert code
   is free to keep; an unattended public endpoint is not.

---

## 8. Superseded design (pre-2026-08-27), for the record

The original architecture was: Android → Tailscale Funnel → FastAPI on a
laptop (loopback-bound, bearer token, token-keyed rate limiting) → Postgres
`raw_entries` → Ollama `llama3.2` structured extraction → `meals` /
`workouts` / `daily_summary` / `streaks` → APScheduler cron → Google Sheets.

It worked. It was abandoned because every part of the reliability loop was
gated on a laptop being awake, and because two accepted risks aged badly:

- **No backups.** Postgres on a single laptop was the sole copy of all data —
  an explicitly accepted risk, not an oversight. Collapsing to the phone
  forced the issue, since a phone is lost, stolen, dropped, and reset far
  more often than a laptop, and an uninstall wipes the sandbox with no undo.
  The Sheets backup exists because that risk could not survive the move.
- **Public exposure via Funnel.** Because Tailscale was not installed on the
  phone, `tailscale funnel` was used instead of `tailscale serve`, putting
  the server on the public internet with a bearer token as the only access
  control. The `ts.net` hostname was not secret — Funnel provisions a TLS
  certificate, and every issued certificate is published to Certificate
  Transparency logs, which are continuously scraped. Mutual TLS was not
  available as a fix: Funnel terminates TLS at Tailscale's edge and proxies
  plain HTTP to loopback, so the origin never saw the handshake. Token-keyed
  rate limiting capped the damage without restoring the isolation property.

Both are moot now. Nothing listens; the data has a second copy.

Recoverable from git: `git log --all -- server/` and
`git show <sha>:server/pipeline.py`.
