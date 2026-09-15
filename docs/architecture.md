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

> **Revised 2026-08-31 (§2.7, §3, §4, §5, §6).** Workouts no longer go
> through the Gemini extraction path. They are logged as structured routines
> and sets — a Hevy-style tracker — and the free-text workout parse path is
> deleted, not retained. Food is unaffected. See §2.7.

> **Revised 2026-09-15 (§2.6, §2.8, §3, §5).** Adds skippable post-workout
> body-weight logging — a sixth exporter-owned tab, not a streak input. See
> §2.8.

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
│  │   exercises · routines · routine_ex   │    blocks        │
│  │   workout_sessions · session_ex · sets│                 │
│  │                ← direct entry, no LLM │                 │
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
│  │   pass 0: close stale sessions        │  │  LOOP: may lag │
│  │   pass 1: export raw   ───────────────┼──┐                │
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

**The build that goes on the phone must be a signed release build**, not the
debug APK (decided 2026-08-31). `EncryptedSharedPreferences` protects the
keys at rest, not against a debugger running as the app's own uid: a
`debuggable` build lets anyone with the unlocked phone and USB debugging
`run-as com.lifesync`, pull `lifesync.db`, and read the *decrypted* Gemini key
and Sheets service-account private key. Release signing is configured from a
gitignored `android/keystore.properties`; with no such file the release build
assembles unsigned and therefore refuses to install, rather than silently
falling back to the debug key.

Two consequences of sideloading, both accepted:

- **Losing the keystore costs a fresh install**, because Android will not
  upgrade an app in place across a signature change. Uninstalling wipes Room,
  and `allowBackup="false"` means there is no restore. Raw entries, meals and
  sets survive in Sheets; **routines are lost** (they are exported nowhere) and
  **both streaks reset to zero**, since `StreakCalculator` reads `raw_entries`
  from Room and nothing imports Sheets back. Accepted 2026-08-31 — see §6,
  where routine backup remains open.
- **Entry text and macros are logged only in debug builds.** logcat is
  readable over adb by anyone holding the phone, so `GeminiExtractor` logs
  sizes and outcomes in release and the content itself only under
  `BuildConfig.DEBUG`.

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

Six tabs are written by the exporter and **must never be hand-edited**:
**Raw Entries**, **Meals**, **Workout Sets**, **Body Weight**,
**Daily Totals**, **Streak State**.

**Body Weight** (2026-09-15) is append-only like Meals and Workout Sets, but
keyed on its own idempotency key rather than a parent `raw_entries` row's — a
weight reading has no parent entry, since it never touches the parse path or
the streak counters. See §2.8.

**Workout Sets** replaces the old **Workouts** tab (2026-08-31). The old tab
held one row per Gemini-parsed workout (`exercise, sets, reps, weight_kg,
duration_min`); the structured tracker records weight and reps *per set*,
which that shape cannot express without losing data or silently redefining
`weight_kg` under an unchanged header. Both the `workouts` table and the
`Workouts` tab are deleted — see §2.7.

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
six tabs is decades of headroom.

**Port with care.** `_sync_daily_summary` in the old `reporting/sheets.py` is
not trivial code — it upserts by date to keep write volume flat, and carries
two hard-won fixes in its comments (the `[[]]`-vs-`[]` empty-tab check, and
header restoration that prevents a date row being appended twice). Port that
logic to Kotlin deliberately, comments included.

---

### 2.7 Workouts — structured tracker, not extraction (2026-08-31)

Workouts were the weakest fit for the parse pipeline. A food log is genuinely
unstructured ("two eggs and toast") and needs a model to turn it into macros.
A workout is not: it is a routine, an ordered list of exercises, and a grid of
weight × reps. Sending "bench 5x5 at 80" to Gemini to recover a structure the
user could have entered directly spends a network round-trip, a free-tier
quota unit, and a failure mode to reconstruct data that was never lost.

So the Workout surface becomes a direct-entry tracker modelled on Hevy:
a library of exercises, saved routines, and an active session that records a
row per completed set. **Nothing about this path touches the network**, which
makes it a pure member of the feedback loop (§4) rather than a straddler.

**The Gemini workout path is deleted, not retained.** This is a deliberate
departure from the §5 posture of keeping unused fallbacks (the Python tree,
the Postgres data). Those were kept because the on-device pipeline was
unproven and reverting was plausible. This is different: the structured
tracker is strictly more capable than free-text extraction for this data
type, so there is no scenario in which the extraction path is the thing we
want back. Deleted with it: `GeminiExtractor.extractWorkout`, the workout
prompt and JSON schema, `ExtractedWorkout`, the `workouts` table and its
`Workout`/`WorkoutDao` types, and the workout branch of `ReconcileWorker`.

**What is lost, knowingly.** Dropping the `workouts` table *and* the
`Workouts` tab destroys the only structured record of every workout logged
during the Gemini era. That was weighed and accepted: the data is a few weeks
of low-value extraction output, the free-text originals survive in
`raw_entries` (both on-device and in the backup), and carrying a dead table
plus a dead tab forward complicates every future migration and restore. The
tab is removed by hand, once — the exporter never deletes sheets.

**`EntryType.WORKOUT` survives.** It is the streak's carrier and has nothing
to do with extraction.

#### Why sessions still write a `raw_entries` row

The workout streak, the Glance widget, `workout_streak_day`, and the
`Streak State` tab all derive from `raw_entries` filtered on
`EntryType.WORKOUT`/`REST`. A tracker that wrote only to its own tables would
leave every one of those reading zero on days the user actually trained.

Two options were weighed: teach `StreakCalculator` a second input source, or
have a session also write a `raw_entries` row. The row wins — the streak
logic, the widget, and both derived tabs stay untouched, and `raw_entries`
remains the single restore-authoritative table for streaks.

The row is written **at session start**, so streak credit is earned by
starting a workout, not by finishing one. It carries:

- `entryType = WORKOUT`
- `parseStatus = PARSED` at insert — *not* `PENDING`. `getPending()` selects
  `WHERE parseStatus = 'pending'`, so an already-`PARSED` row is invisible to
  the parse pass with no change to `ReconcileWorker` and no new `EntryType`.
  `PARSED` here means "nothing outstanding", exactly as it already does for
  `REST`. Without this the row would reach `parse()`, find no text, and be
  marked `FAILED` — a permanent red entry on the Home screen for every
  workout.
- `rawText` = a placeholder at start, rewritten to a real summary
  ("Push Day — 5 exercises, 18 sets") when the session ends.

**Export is gated on `endedAt IS NOT NULL`.** `getUnexportedRaw()` excludes
rows owned by an open session, so the row is mutated strictly *before* its
first export, never after. The `Raw Entries` tab stays honestly append-only:
it only ever sees the final summary. This is the one place the export path is
coupled to the workout tables — the parse path stays entirely ignorant of
them.

#### Abandoned sessions

A session left open holds streak credit for a workout that may not have
happened, and blocks its own `raw_entries` row from ever exporting. Open
sessions therefore **auto-close at local midnight**, keeping whatever sets
were logged.

`endedAt` is set to **local midnight at the end of `startedAt`'s calendar
day**, never to `Instant.now()` when the closer happens to run. A session
started Monday and closed by a worker firing Tuesday morning must not land
its summary row on Tuesday in `Daily Totals`. Deriving the value from
`startedAt` makes the close deterministic and re-runnable — the same property
that makes the rest of the reconciler safe.

Two closers, both cheap:
- A pass in `ReconcileWorker`, running **before** the export pass, so an open
  session can never be observed mid-close by the gate it feeds. The worker is
  already hourly and already idempotent; an `AlarmManager` alarm would add a
  second scheduled component and, if missed, would leave the session open
  forever.
- A lazy close on app open, so a day-old session is never *presented* as
  active while waiting for the next hourly tick.

---

### 2.8 Body weight logging (2026-09-15)

Weighing in right after a workout is a habit worth capturing, but it is
purely informational — nothing on the Home screen, the widget, or the
streak counters reads it. It gets its own table and its own export tab
rather than riding on `raw_entries` or the workout tables.

**Shown once, after Finish, never after Discard.** There is nothing to weigh
in against a workout that was thrown away. The prompt is skippable — a hard
blocker here would break the invariant that nothing in the feedback loop may
block (§5) — and a hardware-back press is treated as Skip, not as "go back
and finish again."

**No streak or raw_entries coupling, by design.** The alternative — folding
it into the same `raw_entries` row a session already writes — was rejected:
it would make the workout-streak carrier also carry an unrelated metric,
complicating `StreakCalculator` and the `Daily Totals` derivation for a
value neither of them needs. A standalone `BodyWeightEntry` keeps the
workout tables' meaning unchanged.

**Its own idempotency key**, not a join to the session's. Meals and
Workout Sets both key on their parent `raw_entries` row because they cannot
exist without one; a body-weight entry can — a future non-workout weigh-in
is not precluded by this shape. `sessionId` is retained as context only, and
goes `NULL` on discard rather than cascading the reading away (§3).

**Kilograms only, v1.** Matches `SetEntry.weightKg`'s existing convention and
needs no unit-preference UI. A units toggle is deferred, not designed around.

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

// ── Workout tracker (2026-08-31). Direct entry, no LLM. ──────────────

// STORED — seeded starter library, user-extensible.
@Entity(tableName = "exercises")
data class Exercise(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val name: String,
  val muscleGroup: MuscleGroup,  // enum: chest|back|legs|shoulders|arms
  val isSeeded: Boolean,     // seeded rows are not user-deletable
)

// STORED — user-authored templates.
@Entity(tableName = "routines")
data class Routine(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val name: String,
  val sortOrder: Int,
  val createdAt: Instant,
)

@Entity(tableName = "routine_exercises")
data class RoutineExercise(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val routineId: Long,
  val exerciseId: Long,
  val orderInRoutine: Int,
  val targetSets: Int,
)

// STORED — one per workout performed.
@Entity(tableName = "workout_sessions")
data class WorkoutSession(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val routineId: Long?,      // NULL for an empty workout
  val rawEntryId: Long,      // the streak-carrying raw_entries row (§2.7)
  val startedAt: Instant,
  val endedAt: Instant? = null,   // NULL = active; gates export
  val exportedAt: Instant? = null, // session-level watermark
)

// STORED — the session's own snapshot of what it contains.
@Entity(tableName = "session_exercises")
data class SessionExercise(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val sessionId: Long,
  val exerciseId: Long,
  val orderInSession: Int,
  val targetSets: Int,
)

// STORED — one row per COMPLETED set. Deleted on uncheck.
@Entity(
  tableName = "set_entries",
  indices = [Index(value = ["sessionExerciseId", "setNumber"], unique = true)],
)
data class SetEntry(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val sessionExerciseId: Long,
  val setNumber: Int,
  val weightKg: Double?,     // NULL = bodyweight, distinct from 0.0
  val reps: Int,
  val completedAt: Instant,
)

// STORED — one per weigh-in. No raw_entries row; not a streak input (§2.8).
@Entity(tableName = "body_weight_entries")
data class BodyWeightEntry(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val idempotencyKey: String,
  val weightKg: Double,
  val loggedAt: Instant,
  val sessionId: Long?,      // context only; NULL on session discard
  val exportedAt: Instant? = null,
)
```

**Why `session_exercises` exists**, given `routine_exercises` already does:

- An empty workout has no routine, so its exercise list has nowhere else to
  live. Deriving it from `set_entries` would mean an exercise added but not
  yet performed exists only in memory — and Room is the only state (§5).
- It snapshots the routine at start. Editing "Push Day" next week must not
  retroactively change what last Tuesday's session claims you did.
- Routine-backed and empty sessions become one code path, not two.
- `set_entries` keys on `sessionExerciseId`, not `exerciseId`, so the same
  exercise twice in one session is two rows rather than one collapsed set
  list. The unique index on `(sessionExerciseId, setNumber)` makes a
  double-tap or a retry incapable of creating a phantom set.

**Foreign-key posture.** Deleting a routine sets `workout_sessions.routineId`
to NULL rather than cascading — history outlives the template it came from.
Deleting an exercise that a routine or a session references is RESTRICTed;
seeded rows can't be deleted at all, since the seed would simply rewrite them.
`session_exercises` and `set_entries` cascade from their session, which is what
makes discarding an active session a clean single delete.

**`weightKg` is nullable, `reps` is not.** NULL means "bodyweight" — a real
distinction from `0.0`, which means "I forgot to type it". A flag on
`Exercise` was rejected: weighted pull-ups and assisted dips are the same
exercise with a weight, which a per-exercise flag cannot express.

**v1 is rep-based only.** Planks, running, and cycling do not fit
set/weight/reps and are deliberately excluded from the seed library — see §6.

**Not tables — derived on read:**

- `dailySummary(date)` — `SUM(calories)`, `SUM(protein_g)`,
  `COUNT(workout_sessions)`, `rest_day`, `food_streak_day`,
  `workout_streak_day`. `workout_count` counts **completed sessions**, which
  preserves the column's prior meaning (one workout log produced one row),
  so historical values in the tab stay comparable.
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

**Logging a workout (feedback loop — no network at any point):**

Start routine / start empty workout → insert `WorkoutSession` +
`SessionExercise` rows + the `raw_entries` row (`PARSED`, §2.7) → streak and
widget recompute immediately → check a set → `SetEntry` written *at that
instant* → uncheck deletes it → finish → `endedAt` set, `rawText` rewritten
to the summary, session becomes eligible for export.

Sets are persisted on check rather than held in memory and flushed on finish.
That is what makes `recreate()`, rotation, and process death cost at most one
un-checked text field — the same exposure the food log already accepts — and
it is why the workout screens need no ViewModel and no navigation library
(§5).

**Reconcile (reliability loop — asynchronous, may lag):**

One idempotent `ReconcileWorker`, enqueued on every save and on an **hourly**
periodic tick, running four convergent passes **in this order**:

0. **Close stale sessions.** Any `WorkoutSession` with `endedAt IS NULL`
   whose `startedAt` is not today gets `endedAt` = local midnight ending its
   start day (§2.7). Runs before export so the gate below never observes a
   session mid-close.
1. **Export raw.** Push any `raw_entries` with `rawExportedAt IS NULL` to the
   `Raw Entries` tab — **excluding** rows owned by a session that is still
   open, so a summary is never exported before it is written (§2.7).
2. **Parse.** For each row still `PENDING`, call Gemini with the ported
   prompt + JSON schema. On success write `meals`/`workouts` and set
   `PARSED`, clearing `parseError`. On failure set `FAILED` + `parseError`;
   the row stays queryable and retriable and is picked up by the next run.
3. **Export parsed.** Push any `meals` with `exportedAt IS NULL`; push each
   closed `WorkoutSession` with `exportedAt IS NULL` as a batch of its
   `set_entries` rows to `Workout Sets`, then stamp the session. The
   watermark is session-level because the session is guaranteed closed and
   therefore immutable by export time — a partially written batch just
   re-exports whole, which the idempotency key makes a safe no-op. Then push
   recomputed `daily_summary` and `streaks` rows.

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

**Streak logic (unchanged — deliberately):**

Preserving it untouched is the entire reason a session writes a `raw_entries`
row (§2.7). Streak credit lands when a session *starts*.

- *Food streak:* any food entry logged that calendar day.
- *Workout streak:* a workout log OR an explicit rest-day log both count and
  reset `consecutiveGapDays` to 0 without breaking the streak. A day with
  neither increments it; the 3rd consecutive gap day breaks the streak.
  Rest-day logs are unlimited and don't consume grace-period budget.

---

## 5. Decisions locked

### On-device pipeline (grilled 2026-08-27)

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

### Workout tracker (grilled 2026-08-31)

- **Workouts leave the extraction path entirely**, and that path is deleted
  rather than retained as a fallback (§2.7). The `workouts` table and the
  `Workouts` tab go with it — an accepted, irreversible loss of Gemini-era
  workout history, mitigated by the free-text originals surviving in
  `raw_entries`.

- **A session writes a `raw_entries` row at start**, `entryType = WORKOUT`,
  `parseStatus = PARSED`. Streak credit is earned by starting. This keeps
  `StreakCalculator`, the widget, and both derived tabs unchanged.

- **Export is gated on `endedAt`, so the summary is written before first
  export.** `Raw Entries` stays append-only in practice, not just in
  intention. The cost — accepted — is that the *export* path now knows about
  the workout tables. The *parse* path still does not.

- **Open sessions auto-close at local midnight**, `endedAt` derived from
  `startedAt`, in a `ReconcileWorker` pass plus a lazy close on app open.

- **Room is the only state; sets persist on check.** No ViewModel, no
  navigation library, no `Screen` back stack beyond the existing sealed-class
  pattern. The workout screens read like the rest of the app. The accepted
  cost is a hand-written `BackHandler` per screen.

- **Workout is a screen, not a bottom-nav tab.** `Screen.WorkoutHome`,
  reached from a Home button, exactly as `Rest` and `Settings` are. A bottom
  bar would be new chrome for every existing screen.

- **No rest timer** (2026-08-31). Routines carry target sets and nothing
  time-related; the migration was amended in place rather than adding a 4→5,
  since no device had run the column.

- **`session_exercises` is a real table, not a derivation.** Sessions
  snapshot their contents so routine edits are not retroactive, and so empty
  workouts have somewhere to hold an exercise before its first set.

- **The exercise library is seeded from one shared function called by both
  `MIGRATION_3_4` and `Callback.onCreate`.** `onCreate` alone would leave the
  library empty on the one device that already has a v3 database; a
  prepackaged DB cannot be applied to an existing one at all. Seeded rows are
  not user-deletable — a delete would be silently undone by the next
  migration or reinstall. `iconRes` is dropped for v1: `R.drawable` ids are
  not stable across builds and must never be persisted.

- **No delete for exported sessions in v1.** Discarding an *active* session
  is supported and cascades cleanly (nothing is exported yet). Deleting a
  closed one runs straight into the open question in §6 about what a delete
  means for rows already in Sheets, and that question is not resolved here.

- **Network and privacy posture.** Stated honestly: this design sends every
  logged meal and workout — and any photo taken — to Google, and stores the
  complete history on Google's servers. "Local-first, no cloud broker" is no
  longer an accurate description of this project and has been removed rather
  than quietly retained. What is genuinely gained: nothing listens for
  inbound connections, so the Certificate-Transparency exposure and
  bearer-token-only access control described in §8 are gone entirely.

### Post-workout weight logging (2026-09-15)

- **Skippable, shown only after Finish** — never after Discard, and a
  hardware back press counts as Skip (§2.8).
- **No streak or `raw_entries` coupling.** A standalone table and export tab,
  not a rider on the session's existing row.
- **Kilograms only** — matches `SetEntry.weightKg`; a units toggle is
  deferred.

---

## 6. Open questions

- **Turning off Funnel and the launchd service** once the current app stops
  syncing. Not a design question — a dated action item that carries real
  exposure until it's done (§2.2).
- Edit/delete path for logged entries. Now cheap thanks to derived state
  (§2.5), but still undefined — in particular what a delete means for rows
  already exported to Sheets. The workout tracker sharpens this rather than
  answering it: discarding an *active* session is clean, but a closed session
  is unreachable in v1 (§5).
- **Time-based and cardio exercises.** v1 is rep-based only (§3). Planks,
  running, and cycling need a nullable `reps`, a duration column, and a
  per-exercise mode every screen must branch on. Deferred deliberately, not
  overlooked.
- ~~Rest timer behaviour.~~ **Closed 2026-08-31: there is no rest timer.**
  `restSeconds` was dropped from `routine_exercises` and `session_exercises`
  before either shipped. A countdown that survives backgrounding is a
  materially bigger feature than a number in a table, and it isn't wanted.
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
9. **Workout tracker** (2026-08-31, §2.7) — schema v4 + seed, then Workout
   home and routine builder, then the active-session screen. Delete the
   workout extraction path in the same migration. Sequenced last because it
   depends on the reconciler and the exporter already being stable.
10. *(Deferred, not scheduled.)* Retire the old stack. The Python tree and the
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
