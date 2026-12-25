# Tail Bridge — PC↔Phone Communication Protocol

The Tail Bridge is a unified server that tethers desktop data to the Tail Android
app. It generalises the Garmin proxy pattern into a reusable **source-registration
system** so that adding new tethered features (movies, music, books, …) requires
minimal boilerplate.

## Architecture

```
 ┌─────────────────────────── DESKTOP ───────────────────────────┐
 │                                                                │
 │  movie_watcher.py          future_watcher.py                   │
 │  (KDE Activity DB poll)    (other data source)                 │
 │       │                          │                             │
 │       ▼                          ▼                             │
 │  movie_cache.json          future_cache.json                   │
 │       │                          │                             │
 │       └──────────┬───────────────┘                             │
 │                  ▼                                              │
 │         ┌──────────────┐                                       │
 │         │ bridge_server│  FastAPI on :8001                     │
 │         │   .py        │  X-App-Auth header                    │
 │         └──────┬───────┘                                       │
 └────────────────┼───────────────────────────────────────────────┘
                  │ HTTP (local network)
                  ▼
 ┌─────────────────────────── PHONE ─────────────────────────────┐
 │                                                                │
 │  BridgeClient.kt     (generic HTTP client)                     │
 │       │                                                        │
 │       ├── MovieBridgeService.kt  (movie suggestions)           │
 │       └── FutureService.kt       (future features)             │
 │       │                                                        │
 │       ▼                                                        │
 │  HabitViewModel → pre-fills text entries, etc.                 │
 └────────────────────────────────────────────────────────────────┘
```

## Quick Start

```bash
cd tail_bridge
./setup.sh
# Edit .env to set ANDROID_PROXY_KEY

# Start manually (for testing):
venv/bin/python movie_watcher.py --once   # one-shot backfill
venv/bin/uvicorn bridge_server:app --host 0.0.0.0 --port 8001

# Or install as systemd services:
mkdir -p ~/.config/systemd/user
cp tail-bridge.service movie-watcher.service ~/.config/systemd/user/
systemctl --user daemon-reload
systemctl --user enable --now tail-bridge.service movie-watcher.service
```

## Two Bridges: Laptop (`full`) and VPS (`remote`)

The bridge runs in one of two roles, selected by `TAIL_BRIDGE_ROLE`:

| Role | Where | Sources | Purpose |
|------|-------|---------|---------|
| `full` (default) | laptop | movies, garmin, tailcue | Everything, including the ORIGIN of PC-local data (movie watching, PC bubble widget) |
| `remote` | RackNerd VPS (`tailcue-1`, `100.64.91.104`) | movies (replica), garmin, tailcue | Always-on, device-independent work: daily Garmin import, TailCue cue delivery, phone backups, and the replica of the laptop's PC-local data |

Data that originates on the laptop does not exist on the VPS by itself, so
the laptop bridge **replicates** it there (next section) and both roles
register every source. The result is one rule for the Android app, which
stores the VPS as its optional **Remote server URL** (`remoteHostUrl`,
Settings → Bridge): *try the VPS first, fall back to the laptop* for every
read path —

* Garmin 7-day sync (on resume) → VPS garmin proxy (`:8000`) first, then the configured proxy
* Movies (cache sync, suggestion, durations), TailCue (`TailCueSyncWorker` / `TailCueFeedback`), paperclip shares → VPS bridge (`:8001`) first
* PC bubble-widget event queue (`PcEventQueueProcessor`, bubble long-poll) → VPS bridge first
* `BridgeBackupManager` → VPS bridge first, then saved/Garmin-derived/LAN URLs
* Hoot's bridge config (`v2/bridge_config`) → VPS bridge first

The laptop is tried **first** only where it is the better source: the
whole-archive Garmin syncs ("Fetch Entire Backlog", "Test Connection" — its
cache holds years where the VPS keeps a rolling window) and the
`garmin_refresh` signal it queues itself. In both cases the VPS is the
fallback. Commands that are inherently FOR the laptop (PC-widget config
pushes, assist actions, restic) keep using the laptop bridge alone.

### Laptop → server replication (`peer_sync.py`)

```
laptop bridge ──POST /api/v1/peer/replicate──▶  server bridge
               (one full snapshot per store, on every change)

laptop bridge ◀──GET  /api/v1/peer/acks────────  server bridge
               (long-poll: event ids the phone acked ON THE SERVER)
```

| Store on the laptop | Served on the VPS by |
|---------------------|----------------------|
| `~/.config/tail_bridge/pc_habit_events.json` | `GET /api/v1/pc_widget/events[/wait]` |
| `movie_cache.json` | `/api/v1/movies/*` |

* Only a `full`-role bridge with `PEER_BRIDGE_URL` set runs the replicator
  (two daemon threads started from the app lifespan). It fingerprints each
  store (mtime, size) every 2 s and POSTs a snapshot whenever one changed —
  plus an immediate push from the PC-widget write paths. A failed push is
  retried on the next tick until the server acknowledges it.
* Snapshots **replace** the server copy, so in-place edits and deletions of
  still-pending widget events propagate exactly. A `movie_cache` snapshot
  older than the stored one (`metadata.last_updated`) is refused.
* The ingest route answers **403 unless the receiving role is `remote`** —
  replication is strictly laptop → server and can never ping-pong.
* Acks: the phone acks only the bridge it drained from. The server keeps a
  bounded, persisted ack ring (`pc_habit_acks.json`, 2000 ids); it filters
  those ids out of every incoming snapshot (an applied event can never be
  re-served just because the laptop was off when it was acked) and relays
  them to the laptop over the long-poll above, which prunes its own queue
  and history — so both bridges converge without the phone reaching the
  laptop.
* The phone keeps its own applied-id ring (`PcEventDedupStore`), so a
  re-delivered event is re-acked rather than applied twice.
* On the server, `/api/v1/movies/health` reports `replicated_at` /
  `replicated_from`; before the first snapshot it reports `no_data`.

### VPS deployment (systemd)

| Unit | Command |
|------|---------|
| `tail-bridge-vps.service` | `uvicorn bridge_server:app --host 100.64.91.104 --port 8001` |
| `garmin-proxy-vps.service` | `uvicorn app:app --host 100.64.91.104 --port 8000` |
| `garmin-fetch-vps.timer` | `fetch_data.py` every 30 min (OnBootSec=5min) |

Bind uvicorn **directly to the Tailscale IP** — `tailscale serve` routes by
`Host` header, so raw-IP requests to a served port return `404 page not found`.
Garmin OAuth tokens live in `~/.garminconnect/garmin_tokens.json` on the VPS
(copied from the laptop); `fetch_data.py` is token-based and never logs in.

Set `TZ=Asia/Kuala_Lumpur` in both `.env` files (`/srv/tail_bridge/.env`,
`/srv/garmin_proxy/.env`): `fetch_data.py` works with `date.today()` in local
time, and the VPS clock is UTC — without it "today" lags 8 h behind the
laptop and the newest day is missing every morning.

Deploy = copy the changed files next to `venv/`, then
`systemctl restart tail-bridge-vps garmin-proxy-vps`. Keep the two bridges on
the same code: the laptop and the VPS run the same `bridge_server.py`.

#### Dev jobs on the VPS (2026-12-24)

The VPS bridge runs dev jobs with the same modules as the laptop's — `dev_*.py`
next to `bridge_server.py`, the same `OPENCODE_BIN` default — and its own
registry: one clone per project, in `/srv/tail_dev/`, that follows a branch.

1. **A clone nobody edits**: `git clone https://github.com/tjthejuggler/tail_android.git /srv/tail_dev/tail`
   (the repository is public, so cloning needs no token; pushes use root's
   `~/.git-credentials`). An identity for the clone alone (`git config
   user.name` / `user.email`, `commit.gpgsign false`), since root has none.
2. **The registry**, `/root/.config/tail_bridge/dev_projects.json`:
   `{"tail": {"dir": "/srv/tail_dev/tail", "track": "origin/main", "done": "…", "packages": ["com.example.tail"]}}`
   — `done` is `DEFAULT_DONE` (`dev_job_prompt.py`) verbatim; `track` is what
   makes the bridge move the clone forward before a job and land approvals
   itself. Without `track` the server is just another laptop.
3. **A Gradle home of its own**, `/srv/tail_dev/gradle-home`, whose
   `gradle.properties` says `org.gradle.java.home=/usr/lib/jvm/java-21-openjdk-amd64`:
   Tail's own `gradle.properties` pins a JDK 17 path that does not exist on the
   VPS, and the user-home file takes precedence over the project's. The same
   file sets `systemProp.org.gradle.daemon.idletimeout=1200000`: a daemon that
   has finished a build keeps some 2 GB resident on a 6 GB machine for three
   hours by default; here it leaves after 20 idle minutes.
4. **A drop-in**, `/etc/systemd/system/tail-bridge-vps.service.d/dev-jobs.conf`:
   `HOME=/root` (the unit has no `User=`, so no home: git would find neither
   its credentials nor its config, adb neither its key), `ANDROID_HOME`,
   `JAVA_HOME`, a `PATH` with the JDK's `bin` and the SDK's `platform-tools`
   (the unit's default has neither), `GRADLE_USER_HOME`, and
   `DEV_ADB_TARGET=<phone>:5555` — the phone's Tailscale address, also set as
   `ANDROID_SERIAL`, since packd uses the same adb server and a job's install
   is to go to that one phone. `systemctl daemon-reload`, then restart.
5. **Warm the Gradle home once by hand** — `./gradlew assembleDebug` in the
   clone, as root with that environment — so the first job does not spend its
   first minutes downloading Gradle and the dependencies. The first build
   (2026-12-24) took 20 minutes and swapped heavily: the project's own
   `-Xmx4g` heap on a machine with 6 GB. Build output and `.gradle/` are
   gitignored there, so the clone stays clean.

On the phone: the VPS as **Remote server URL** with the app token in Settings.
**Use the server as a backup** (Settings → Dev side key card; on by default)
keeps new work on the laptop, and offers it to the server when the laptop does
not answer or refuses it — so a job still runs while the laptop is closed. The
laptop is all there is where no server is set up. Until 2026-12-24 the switch
was called "Run new dev jobs on the server" and sent new work to the server
first; one left on from then now means the backup. A server's build takes
about three and a half times the laptop's, which is why the laptop leads.

A bridge restart takes up to ~50 s rather than ~1 s: uvicorn's graceful
shutdown waits for in-flight long-polls (the phone's 45 s
`pc_widget/events/wait`, the laptop's 50 s `peer/acks`) before the old
process exits, and the new one starts only then. Clients fail over meanwhile
(the phone to the laptop, the replicator retries). `--timeout-graceful-shutdown
5` on the uvicorn command line bounds it (both venvs' uvicorn support it); not
enabled.

### Laptop: only `tail-supervisor.service` may own port 8001

The laptop has **two** user units that can start the bridge:

| Unit | Enabled at boot? | Owner |
|------|------------------|-------|
| `tail-supervisor.service` | **yes** | supervises all six services (bridge, garmin proxy, movie watcher, …) |
| `tail-bridge.service` | no (legacy) | starts uvicorn alone |

`tail-bridge.service` is a leftover from before the supervisor existed. It is
`disabled`, so it does not start at boot — but if it is ever started by hand it
grabs `127.0.0.1:8001` and every supervisor child then dies with
`[Errno 98] address already in use` (visible as a rising `crash #N` counter in
`journalctl --user -u tail-supervisor.service`). Worse, the surviving process
serves **stale code**, so `.env` edits appear to have no effect.

When a config change seems ignored, check for a stray listener first:

```bash
ss -ltnp | grep ':8001'          # who owns the port?
systemctl --user is-active tail-bridge.service   # should be: inactive
```

If `tail-bridge.service` is active, `systemctl --user stop tail-bridge.service`
and restart the supervisor. To remove the footgun permanently:

```bash
systemctl --user disable --now tail-bridge.service
rm ~/.config/systemd/user/tail-bridge.service
systemctl --user daemon-reload
```

Note that `systemctl --user stop tail-supervisor.service` does **not** kill an
already-orphaned uvicorn — the supervisor only stops children it spawned. Kill
the stray pid explicitly when simulating a laptop-off state.

## PC Dashboard

The bridge serves a status dashboard on the PC — open
`http://localhost:8001/` in any browser. It shows:

* **Connections** — bridge server status/uptime, when the Android app was
  last seen (and what it last requested), when the PC bubble widget last
  polled.
* **Devices** — every device that has contacted this bridge recently, with a
  connected/offline dot, the last request, and how long ago: 📱 phone,
  🫧 PC widget, 🧠 TailCue server, ☁️ peer bridge. Online thresholds are
  per-device (`DEVICE_ONLINE_SEC`: phone 45 min, pc 5 min, tailcue 8 h) because
  their natural polling cadences differ. The peer-bridge row comes from a
  cached (30 s TTL) `/health` probe of `PEER_BRIDGE_URL`, so each dashboard
  shows the other bridge's status too.
* **Role pill + cross-link** — the header shows `💻 laptop` or
  `☁️ remote server` and, when `TAILCUE_APP_URL` is set, an
  **Open TailCue ↗** link. The TailCue webapp has the mirror-image
  **Open TailBridge ↗** link (from `TAILCUE_BRIDGE_APP_URL`).
* **Android app → PC widget** — which habits are currently toggled ON in the
  app for the PC widget (with `minutes_primary` / divider / inverted /
  no-points badges) and when the phone last pushed the config.
* **Pending event queue** — widget events waiting for the phone to ack,
  each with an ✎ edit button (pending events are fixed in place before
  the phone ever sees them).
* **PC widget history** — every widget event the bridge has ever queued
  (`~/.config/tail_bridge/pc_widget_history.json`), separate from the
  other histories, with synced/pending state and edited/deleted badges.
  Every session/tap row has ✎ edit and delete buttons.
* **Cline agent · live feed** — what the headless Cline CLI agent (packd,
  the Pack app's build backend on the VPS) is doing right now: the active
  job's project/instruction, its streaming agent-output log (tail, updates
  live while Cline runs), the live `cline --json` process (pid + uptime),
  and the 5 most recent pack jobs with status/summary. Hidden when neither
  this bridge nor its peer can see a packd jobs DB (`PACKD_JOBS_DB`,
  default `/srv/packd/jobs.db`, read-only).
* **Live activity** — every API request since server start (who, what, how
  long). Requests are classified by origin: loopback → PC, LAN → phone.
* **History** — a persistent, restart-surviving "what did what when" log
  (`~/.config/tail_bridge/bridge_history.json`): config pushes, queued
  widget sessions/taps, phone acks, live Stockfish analyses, server starts.
* **Sources** — recent movie watches, the latest Garmin metrics, and chess
  analysis history from the SQLite registry. The Garmin card also shows the
  current connection status (last fetch, last cache sync, rate-limit
  cooldown, OAuth token health, whether today's data is present, live fetch
  state) and has a **⟳ Sync today now** button that force-runs
  `garmin_proxy/fetch_data.py` in the background (token-based — it never
  logs in) to refresh the cache the bridge serves.

The page polls one aggregated endpoint, `GET /api/v1/dashboard`, every 5 s —
no token needed: the backend authorizes the dashboard itself and serves it
only to private-network clients (loopback / RFC1918 LAN / Tailscale CGNAT),
never to arbitrary public addresses. Long sections scroll in place so the
page stays compact.

The dashboard controls are PC-widget events (via the popup
editor — the replacement for the bubble widget's old right-click "Today's
history" dialog, which has been removed):

* **pending event** → edited/deleted **in place** (the phone never applied
  it, so no correction is needed);
* **already-acked event** → a `session_edit` / `session_delete`
  **correction** is queued carrying `ref_id` + `orig` (the values the phone
  did apply), which the phone inverts before applying the fix — the exact
  same contract as `pc_widget_sync.append_correction_event`.

* **Garmin sync** — the ⟳ button POSTs to `/api/v1/dashboard/garmin_fetch`,
  which spawns `fetch_data.py --days 1 --force` in a background thread using
  the garmin_proxy venv; the outcome (ok/error + message tail) is recorded
  in `garmin_proxy/fetch_status.json` and shown in the Garmin status rows on
  the next 5 s poll.

Everything else on the page is informational only.

## API Endpoints

All endpoints require the `X-App-Auth` header (except `/health`).

| Method | Path | Description |
|--------|------|-------------|
| GET | `/health` | Server health incl. `role` + `device_name` (no auth) |
| GET | `/` | PC dashboard UI (no auth) |
| POST | `/api/v1/heartbeat` | Device presence ping — body `{"device": "phone"\|"tailcue"\|…}` (auth required) |
| GET | `/api/v1/dashboard` | Aggregated snapshot incl. `pc_widget_history` (private-network clients only, no token) |
| POST | `/api/v1/dashboard/widget_edit` | Edit a widget event — in place if pending, else queue a `session_edit` correction (no token, private network only) |
| POST | `/api/v1/dashboard/widget_delete` | Delete a widget event — drop if pending, else queue a `session_delete` correction (no token, private network only) |
| POST | `/api/v1/dashboard/garmin_fetch` | Force a Garmin fetch/sync — runs `garmin_proxy/fetch_data.py` in the background and refreshes the cache (no token, private network only) |
| GET | `/api/v1/sources` | List registered sources |
| GET | `/api/v1/movies/latest` | Most recently watched movie/series |
| GET | `/api/v1/movies/recent?limit=10` | N most recent movies |
| GET | `/api/v1/movies/suggest?exclude=Title1,Title2` | Latest movie not in exclude list |
| GET | `/api/v1/movies/health` | Movie source health |
| GET | `/api/v1/garmin/latest` | Most recent day's Garmin health metrics |
| GET | `/api/v1/garmin/recent?limit=10` | N most recent days of Garmin metrics |
| GET | `/api/v1/garmin/health` | Garmin source health (cache status) |
| GET | `/api/v1/spo2/night?date=YYYY-MM-DD` | Overnight Garmin SpO₂ curve (per-minute epochs + summary) for one night, keyed by **wake-up date**; defaults to yesterday; 404 if no series (auth required) |
| GET | `/api/v1/spo2/nights?start_date=&end_date=` | Discovery: which nights have a SpO₂ series (`date`, `samples`, `avg`, `lowest`); defaults to the last 14 days ending today (auth required) |
| GET/POST | `/api/v1/pc_widget/config` | PC bubble widget habit squares (phone pushes) |
| POST | `/api/v1/pc_widget/event` | Queue one PC habit event (bridge assigns ID) |
| GET | `/api/v1/pc_widget/events` | PC habit events not yet acked by the phone |
| GET | `/api/v1/pc_widget/events/wait?timeout=50` | Long-poll variant: returns at once, or holds the request until an event is queued |
| POST | `/api/v1/pc_widget/acks` | Phone acks; the bridge prunes acked events (and, on `remote`, records them for the laptop) |
| POST | `/api/v1/peer/replicate` | Bridge → bridge: ingest one replicated store snapshot (`remote` role only, else 403). Gzip body accepted |
| GET | `/api/v1/peer/acks?after=0&wait=50` | Bridge → bridge: event ids acked on this bridge since `after` (long-poll) |
| GET | `/api/v1/chess_analysis/status` | Tail-owned Stockfish analysis status |
| POST | `/api/v1/chess_analysis/analyze` | Analyse a PGN → per-side blunder/ACPL stats |
| POST | `/api/v1/dev/opencode` | Phone dev popup → one unattended OpenCode job. Body `{project?, app_package?, app_version?, request_id?, notes: [...]}` → `202` with the job view; a repeated `request_id` answers with the first job; `400` unknown project / no note text; `503` where OpenCode is not installed (the VPS) or the checkout is missing |
| GET | `/api/v1/dev/jobs/latest?project=tail` | Newest job's state (404 when there is none) |
| GET | `/api/v1/dev/jobs?project=tail&limit=50` | A project's jobs as a JSON array, newest first; replies are brief (280 chars) here, whole on the job page |
| GET | `/api/v1/dev/jobs/{job_id}` | One job whole: `queued` (with `position`), `running` (with `progress`), `done` / `failed` / `cancelled` (with `reply` / `error`), plus its `notes[]` and the exact `prompt` |
| POST | `/api/v1/dev/jobs/{job_id}/followup` | `{text, request_id, app_package?, app_version?, images?}` → `202`. To a queued job: merged as a note before it starts. To a running or finished job: a **new job** with `parent_id` that continues the session |
| POST | `/api/v1/dev/jobs/{job_id}/cancel` | Asks the running agent to stop; work already written stays as it left it |
| GET | `/api/v1/dev/projects` | `{bridge_reason?, projects[{name, directory, packages, application_ids, available, reason, active}], candidates[{name, directory, application_ids, git}]}` — the registry, and the Gradle projects nothing is linked to yet |
| POST | `/api/v1/dev/projects/link` | `{package, project}` or `{package, directory}` → links a phone app to a registered project, or registers a candidate and links it |
| DELETE | `/api/v1/dev/projects/link/{package}` | Forgets which project an app builds from |

### Example Response (`/api/v1/movies/latest`)

```json
{
  "datetime": "2026-02-11 17:07:51",
  "date": "2026-02-11",
  "title": "All Her Fault S01E02",
  "season": 1,
  "episode": 2,
  "raw": "All.Her.Fault.S01E02.1080p.WEB-DL.mkv"
}
```

## Chess Analysis (Tail-owned Stockfish)

The bridge runs its **own** Stockfish analysis for the Tail app's chess
readiness verdicts — the Tail bundle (phone app + bridge) is fully standalone
and does **not** require the chess-coach program. Dependencies:

```bash
pip install -r requirements.txt   # includes python-chess
sudo apt install stockfish        # default path /usr/games/stockfish
```

- **`POST /api/v1/chess_analysis/analyze`** — body
  `{pgn, game_id?, username?, depth?}` (default depth 12, max 18). Runs a
  single-pass Stockfish analysis (~1–2 s/game) and returns per-side
  `acpl / blunders / mistakes / inaccuracies / unforced_blunders / moves`
  plus the resolved `user_side`.
- **Dedup**: results are cached in `data/chess_analysis.db` (SQLite) keyed by
  the canonical game id (PGN `Link` header). A repeat request returns
  instantly with `cached: true` — a game is never analysed twice.
- **Chess-coach handoff (optional courtesy)**: every fresh analysis is pushed
  best-effort (fire-and-forget, 3 s timeout) to chess-coach's `/ingest`
  endpoint when it happens to be running, so chess-coach never re-analyses
  those games. If chess-coach isn't running, the push is silently skipped —
  the Tail system doesn't care.

Env knobs: `STOCKFISH_PATH`, `CHESS_ANALYSIS_DB`, `CHESS_ANALYSIS_THREADS`
(default `min(4, cpus)` — modest, the PC may run other engines),
`CHESS_ANALYSIS_HASH_MB` (default 128), `CHESS_COACH_INGEST_URL`
(set empty to disable the handoff).

## Dev Popup → OpenCode Jobs (`dev_jobs.py`)

*Updated 2026-12-25 (evening) — jobs commit themselves when they end and a
follow-up amends that commit (`dev_autocommit.py`); installs the phone
missed are made once it is back (`dev_deploy.py`); the bridge restarts
itself when asked and idle (`bridge_restart.py`). Earlier the same day — pictures on a note or follow-up (`images` in a note
and in a follow-up's body: `[{name, data: base64 JPEG/PNG/GIF/WebP}]`, at
most 6; saved under `job-images/<id>/` beside the job store and named in
the prompt, `dev_job_prompt.image_block`). 2026-12-22T12:35Z — projects, follow-ups, the Build agent, deny
rules, snapshots; 2026-12-23 — delete with revert, jobs in a project without
git, and approving a job (commit + push through OpenCode); 2026-12-24 — the
phone's deny rules, and dev jobs on the server. See the phone-side entries
at the top of the repo README.*

The phone's dev popup (bugs / features typed on the phone, each with the
screen it was typed on) used to write `debug_tail.json` into a Syncthing
folder, where a PC watcher (`autoshare_roocode`) waited for a VS Code window
and pasted the notes into Roo Code through the command palette — which
needed the screen unlocked, VS Code running and nobody at the keyboard.
Since 2026-12-22 the phone POSTs to the **laptop** bridge and the bridge
hands them to OpenCode headlessly — for Tail and for any of the developer's
other apps:

    phone ──POST /api/v1/dev/opencode────────▶ JobStore ──▶ snapshot ──▶ opencode run --standalone --agent build --model zai-coding-plan/glm-5.4-low --auto --format json
    phone ◀──GET  /api/v1/dev/jobs/{id}─────── queued | running | done | failed | cancelled
    phone ──POST /api/v1/dev/jobs/{id}/followup ▶ a note on a queued job, or a new job continuing the session
    phone ──GET  /api/v1/dev/jobs/{id}/approve─── what approving would do: the files, the branch — or why it cannot
    phone ──POST /api/v1/dev/jobs/{id}/approve──▶ a commit job under it: staged by the bridge, `git commit` + `git push` by the agent
    phone ──GET  /api/v1/dev/jobs/{id}/delete──── what deleting would do;  DELETE removes the job (and reverts it, asked to)

- **One job = one OpenCode session**, run in the project checkout, one at a
  time (two agents in one checkout — or two Gradle installs onto one phone —
  would collide). Each run is `--standalone`: a private server for that one
  run, so a bridge started from inside an OpenCode session cannot confuse it.
- **Projects** (`dev_projects.py`). Which laptop project builds which phone
  app lives in `~/.config/tail_bridge/dev_projects.json`
  (`{"name": {"dir": "…", "packages": ["com.example.x"]}}`, with an
  optional `done` of the project's own — one on the default is stored
  without it, so an edit to the default reaches it too;
  hand edits are picked up live, a damaged file is moved to `.json.damaged`;
  an optional `track`, `"origin/main"`, marks a clone that follows a branch
  of its remote — a server's project, see **Dev jobs on the server** below).
  Unregistered Gradle projects (searched two levels deep under
  `~/AndroidStudioProjects` and `~/Projects`, `applicationId` read as a hint)
  are offered as candidates for an app with no project yet, and linked from
  the phone. A project's "definition of done" travels in the prompt;
  the default is Android-generic with `./gradlew installDebug` last — and,
  when the phone is not on adb or the install drops, `assembleDebug` and the
  hand-off to `dev_deploy.py` instead of a retry loop — and the prompt names
  the app and build on the phone (`Context: App on the phone: …`).
- **The agent is `build` on `zai-coding-plan/glm-5.4-low`** (`DEV_AGENT`,
  `DEV_MODEL`) — the interactive agents are untouched, because the rules
  ride in the job's own `OPENCODE_CONFIG_CONTENT` (top level and under
  `agents.build.permissions`). **Deny rules, probe-verified under `--auto`**:
  the `question` tool (a job can never stall on a prompt nobody sees); `git
  push`; `git stash`, `git clean`, `git reset --hard`, `git checkout -- …`
  and `git restore` (nothing that destroys uncommitted work); `sudo`;
  recursive `rm -r`-style deletes (a single-file `rm` stays allowed); `.env`
  reads and writes (`.env.example` allowed); and the phone (2026-12-24):
  `adb uninstall` in every form it can be written in (a `-s` serial, a path
  to adb, an `ANDROID_SERIAL=` prefix, `adb shell pm uninstall`, `cmd
  package uninstall`, and Gradle's own uninstall tasks, which run the same
  command), `pm clear`, a recursive `rm` on the far side of `adb shell` (the
  `rm -r` rule does not reach it), and a reboot, shutdown, wipe or factory
  reset — a phone that restarts runs nothing until somebody unlocks it.
  Those patterns start with `*`, so they match anywhere in a sub-command,
  and each needs an `adb` (or Gradle) in it: `adb install -r`, `adb devices`,
  `./gradlew installDebug` and `npm uninstall` still run (measured with a
  shim `adb` on the PATH, in `execute` as well). Known false positive:
  `cp .env.example .env` is refused, since shell rules match every
  sub-command.
- **A snapshot before every job** (`dev_snapshot.py`): the whole working
  tree, uncommitted work included, is committed with a throwaway index
  (`GIT_INDEX_FILE`) to `refs/tail-bridge/dev-jobs/<job id>` — neither files
  nor index are touched. Newest `DEV_SNAPSHOT_KEEP` (30) are kept. A
  project without `.git` is no refusal: the job runs without a snapshot
  (`snapshot: null`), is told so in its prompt, and cannot be approved
  from the phone.
- **A finished job commits its own work; nothing is pushed**
  (`dev_autocommit.py`, 2026-12-25). When a job ends `done`, the bridge
  files a commit job for it — nobody taps Approve. It is the approval's
  machinery with the staging that is already proven: exactly the paths that
  differ from the pre-job snapshot *and* from `HEAD` are staged, the user's
  own uncommitted work is left alone, and an agent run (`build`, without
  `--auto`) writes the message in the repository's own style and commits
  (`COMMIT_ONLY_RULES`: reading and `git commit`; a push is refused).
  **Nothing is pushed** — the commit stays on the machine until the user
  pushes it. A commit job is short and goes ahead of the other jobs waiting
  on its project, so the next one starts on a committed tree. A job that
  changed no file files nothing (`auto_commit: {state: "nothing"}` on the
  job); a reason it could not be filed is kept there too, for the phone to
  show.
- **A follow-up amends that commit.** When the follow-up's run ends, its
  changes are folded into the commit of the round before it — as if the
  follow-up had been part of the job from the start (`AMEND_RULES`:
  reading and `git commit --amend` with a message; `--no-edit`, an editor,
  `-a` and a push are refused). Only while that is safe: the commit is
  still the branch's tip *and* on no remote (`dev_approve.on_remote`).
  Otherwise the follow-up gets a commit of its own — a commit that reached
  a remote, or that something else was made on top of, is never rewritten.
  Whether a commit was made, amended, added to or replaced is git's answer
  (`dev_approve.relation`: the tips' parents and ancestry — a count of
  commits cannot tell an amend from a new commit, both are "one
  different"). The jobs covered carry `approved = {job, at, sha, amended}`.
  Off with `DEV_AUTO_COMMIT=0`; Approve on the phone then commits and
  pushes as before.
- **Installs the phone missed, made once it is back** (`dev_deploy.py`,
  2026-12-25). A job's last step is `./gradlew installDebug`, and it needs
  the phone on adb. A phone that left the network mid-job left the work
  finished on the laptop and missing on the phone, with nothing keeping
  track. Now: (1) the job hands the install over —
  `python3 tail_bridge/dev_deploy.py queue <project>` — instead of
  retrying in a loop (the definition of done tells it to); (2) whether or
  not a job asked, every registered Android project is compared with the
  phone itself: the newest source file (`src/`, the Gradle files) against
  the app's `lastUpdateTime` from `dumpsys package`, in the phone's time
  zone, with a 2-minute tolerance for the two clocks. Source newer than the
  installed build is a change the phone never got, and it is queued. The
  deployer thread (started from the app's lifespan) looks every 15 s, runs
  one `installDebug` at a time, never on a project with a job queued or
  running, spends no attempt while the phone is away, and gives up on a
  build after 3 failed tries (the reason kept; a new edit to the source
  tries again). An app that is not installed on the phone at all is never
  added by it. The queue is `~/.config/tail_bridge/dev_deploys.json`;
  `dev_deploy.py status` shows it and which apps are behind their source;
  `forget <project>` takes one out. `DEV_DEPLOY_DRIFT=0` switches the check
  off, leaving the queue. Failures are a desktop notification; everything
  is a `dev_deploy` line in the dashboard.
- **Restarting the bridge** (`bridge_restart.py`, 2026-12-25). Bridge code
  a job changed is not live until the bridge restarts, and a restart kills
  the job doing the restarting — so an agent twice wrote a throwaway
  watcher into `/tmp`. Now `python3 tail_bridge/bridge_restart.py restart
  "why"` writes `~/.config/tail_bridge/restart_requested`, and the bridge
  acts on it itself: once no job is queued or running, and no install is
  under way, and it stays that way for 10 s, it removes the file and sends
  itself SIGTERM; the tail-supervisor starts it again 10 s later on the new
  code. A request older than the bridge's current start was already served
  and is removed; one that never became due in 24 h is dropped. `status`
  says whether one is pending and whether the running bridge is behind its
  code. The job prompt tells the agent to use this rather than a script of
  its own.
- **Approve → commit + push, through OpenCode** (`dev_approve.py`, and
  `COMMIT_RULES` in `dev_job_runner.py`) — still what a tap on Approve
  does; with a job committing itself as it ends, it is reached only for
  work whose own commit job failed. Approving a finished job on the
  phone files a job of kind `commit` under it (`parent_id`). It speaks for
  every not-yet-approved job of the project that has a snapshot: the
  bridge stages exactly the paths that differ from the oldest of their
  snapshots *and* from `HEAD`, and the agent — `build`, **without
  `--auto`** — writes the message and runs `git commit` and `git push`.
  That run's rules are a strict allow-list: reading, `git commit`, `git
  push`; everything else is refused (`--amend`, `-a`, `--all`,
  `--allow-empty`, a forced push, a `$` in the message, `git add`, and
  every deny rule of a normal job). Normal jobs are denied `git commit`
  outright. A job is marked approved only once git says the commit is on
  the remote; otherwise it stays unapproved with git's reason, and
  approving again only pushes. Timeout `DEV_COMMIT_TIMEOUT_SEC` (10 min).
  A commit job's record carries `commit` (sha, subject, new_commits,
  branch, upstream, pushed) and `approves`; the jobs it covered carry
  `approved = {job, at, sha}`. On a clone that follows a branch (`track`)
  the run only commits and the bridge pushes — below.
- **Delete, with a revert**: `GET dev/jobs/{id}/delete` says what it would
  do; `DELETE dev/jobs/{id}` (`?revert=true`) removes the record and
  everything filed on it (details in the repo README). What differs from
  the snapshot is found by building the tree of *now* on the snapshot's
  own, as the snapshot itself is built on `HEAD`. Until 2026-12-24 it was
  built from an empty index, and `git add --all` skips a file that is
  tracked yet matches an ignore rule — `.lsp_mcp.port` in this repo, tracked
  since March 2026 and gitignored since September — so that file was
  missing from the tree, came out as changed (`D`) in every preview, and
  was rewritten by every revert, though nothing had touched it.
- **Exactly once.** Every submit and follow-up carries the phone's
  `request_id`; a retry is answered with the job already filed, and a note
  the job already holds is not added twice.
- **State**: `~/.config/tail_bridge/dev_jobs.json` (tmp + rename). A job
  left `running` by a bridge restart is marked `failed` on the next start.
- **Timeout**: `DEV_JOB_TIMEOUT_SEC` (default 45 min) → the session is
  stopped and the job reports `timed out …; continue it in the TUI`.
- **Laptop and server.** The worker starts only where the OpenCode binary
  exists; elsewhere `POST /api/v1/dev/opencode` answers `503`. The same
  modules run on the laptop and on the VPS, each with its own registry and
  its own job history, and the phone asks the machine a job is on for
  everything about it. New work goes to the laptop first; while the phone's
  switch "Use the server as a backup" is on, the server takes what the
  laptop cannot — it does not answer, or it refuses the request. The laptop
  is all there is, as before, where no server is set up.
- **Dev jobs on the server** (`dev_host.py`). The laptop is where the user
  works: its checkout is left exactly where it is, and nothing is done
  there. An always-on server has, per project, a clone nobody edits that
  follows a branch of its remote (the registry's `track`):
  - *Before a job* the clone is moved forward to that branch — `fetch` and
    `merge --ff-only`, and only when nothing is uncommitted there: a job's
    work waiting for its approval stays, and a commit that was never pushed
    stays — the log says which, once per job. Then the phone is attached to
    the server's adb
    (`DEV_ADB_TARGET`), over Tailscale — so to the agent it is the same
    phone on the same adb as on a laptop, and a definition of done needs
    no word about where the job runs. Nothing in this step can keep a job
    from starting: whatever fails is logged and the job runs on what there
    is.
  - *Approving on such a clone*: the agent only commits (`COMMIT_ONLY_RULES`
    — `git push` is refused there like anything else not on the list) and
    the bridge lands the commit: `fetch`, a rebase onto the tracked branch
    when the remote has moved since (the laptop pushes too), then
    `push HEAD:refs/heads/<branch>`. "The remote has moved" is a warning
    there, not a block. A rebase that does not go through cleanly is
    aborted and the commit is pushed to a branch of its own,
    `tail-dev/<job id>` — nothing is lost, a person merges it by hand — and
    the clone is put back on its branch. Two things are checked there rather
    than trusted. Nothing is pushed while tracked files are still changed or
    staged after the commit — a partial commit, `git commit <path>` being on
    the agent's list; Approve again commits the rest. And the commit goes to
    the branch of its own only once the clone is found back on it, with no
    rebase stopped inside: otherwise nothing is pushed, and the reply says
    the clone needs a person. Either way the job's reply is
    git's wording, never the agent's, and a push that did not land leaves
    the job unapproved with git's reason; Approve again then only pushes.
  - *Delete with a revert* is refused on such a clone when it has moved
    forward since the job ran: writing the snapshot's files back would undo
    the newer commits with the job's work.
  - What it takes on the VPS: under [VPS deployment](#vps-deployment-systemd).
- **Reply vs error**: `reply` is the agent's closing message (the text after
  its last tool call); `error` is set only when the job did not end cleanly,
  so the phone never has to infer failure from the reply. Lists carry the
  first 280 characters; the job page has it whole.
- **When a job finishes** (`dev_job_notify.py`): `notify-send` on the
  laptop, and a `dev_job_done` line in the dashboard's history next to the
  one that said it was queued. `DEV_JOB_NOTIFY=0` disables both.
- Code: `dev_job_prompt.py` (project registry + prompt), `dev_projects.py`
  (registry, discovery, links), `dev_job_runner.py` (spawns `opencode run`,
  folds its NDJSON events), `dev_snapshot.py`, `dev_store.py` + `dev_jobs.py`
  (store, worker, validation), `dev_job_notify.py`, `dev_approve.py` (the
  git side of a commit: staging, and git's answer afterwards),
  `dev_autocommit.py` (a job's own commit job, and a follow-up's amend),
  `dev_deploy.py` (the installs the phone missed), `bridge_restart.py` (the
  bridge restarting itself), `dev_host.py` (what a server's clone needs:
  forward before a job, the phone attached, a commit landed); thirteen thin
  routes in `bridge_server.py`.
  Tests:
  `venv/bin/python3 -m unittest discover -p "test_dev*.py"`.

## Adding a New Source (Future Feature)

### Desktop side

1. Create `sources/my_thing.py`:

```python
from .base import BridgeSource

class MyThingSource(BridgeSource):
    @property
    def name(self): return "my_thing"

    @property
    def description(self): return "My cool data"

    def get_latest(self):
        # Return a dict or None
        ...

    def get_recent(self, limit=10):
        # Return a list of dicts
        ...

    def health(self):
        return {"status": "ok"}
```

2. Register in `sources/__init__.py`:

```python
from .my_thing import MyThingSource
sources.append(MyThingSource())
```

Done. The server auto-generates `/api/v1/my_thing/latest`, `/recent`, `/health`.

### Android side

1. Add a data class for the response.
2. Call `bridgeClient.fetch("my_thing/latest", parser)`.
3. Hook into the UI.

## Components

| File | Purpose |
|------|---------|
| `movie_name_cleaner.py` | Reusable filename → clean title parser |
| `movie_watcher.py` | KDE Activity DB poller daemon |
| `bridge_server.py` | Unified FastAPI server |
| `peer_sync.py` | Laptop → server replication (snapshot push, ingest route) + ack ring / ack relay long-poll |
| `dashboard.py` | Read-only dashboard: snapshot endpoint, activity middleware, history log |
| `static/dashboard.html` | Single-file dashboard UI (dark theme, vanilla JS) |
| `sources/base.py` | BridgeSource abstract interface |
| `sources/movies.py` | Movie data source implementation |
| `sources/garmin.py` | Garmin health-metrics source (reads `garmin_cache.json`) |
| `sources/__init__.py` | Source registry |

## Auto-Connection (No Manual Setup)

The bridge runs on the **same PC** as the Garmin proxy and shares the same
`ANDROID_PROXY_KEY`. The Android app auto-derives the bridge URL from the
Garmin proxy URL (same host, port 8001 instead of 8000) and reuses the same
auth token. **No separate bridge URL or token configuration is needed** — just
enable the bridge toggle in Settings and it connects automatically.

## Environment Variables

| Variable | Default | Description |
|----------|---------|-------------|
| `ANDROID_PROXY_KEY` | (required) | Shared secret for X-App-Auth (same as Garmin proxy) |
| `TAIL_BRIDGE_PORT` | `8001` | Server port |
| `TAIL_BRIDGE_ROLE` | `full` | `full` = laptop (all sources, pushes replicas to `PEER_BRIDGE_URL`); `remote` = VPS (serves the replicated movies/PC-widget queue, accepts replicas) |
| `TAIL_BRIDGE_DEVICE_NAME` | `laptop` / `server` | Shown in `/health` and the dashboard header |
| `TAILCUE_APP_URL` | (empty) | TailCue webapp URL → renders the **Open TailCue ↗** header link |
| `PEER_BRIDGE_URL` | (empty) | Other bridge's base URL → adds a peer-bridge row to the devices panel; on the `full` role it is also the replication target |
| `KDE_ACTIVITY_DB` | `~/.local/share/.../database` | KDE Activity SQLite path |
| `MOVIE_POLL_INTERVAL` | `60` | Watcher poll interval (seconds) |
| `MOVIE_CACHE_FILE` | `./movie_cache.json` | Cache output path |
| `GARMIN_CACHE_FILE` | `../garmin_proxy/garmin_cache.json` | Garmin metrics cache path |
| `STOCKFISH_PATH` | `/usr/games/stockfish` | Stockfish binary for chess analysis |
| `CHESS_ANALYSIS_NOTIFY` | `1` | Desktop notification (notify-send) after each live Stockfish analysis; `0` disables |
| `OPENCODE_BIN` | `~/.opencode/bin/opencode` | OpenCode binary for dev jobs; where it is not executable, `/api/v1/dev/*` answers `503` |
| `DEV_AGENT` | `build` | OpenCode agent for dev jobs (its permission rules are overridden per job, in the job's own config) |
| `DEV_MODEL` | `zai-coding-plan/glm-5.4-low` | Model for dev jobs |
| `DEV_JOB_TIMEOUT_SEC` | `2700` | Stop a dev job after this long (45 min) |
| `DEV_PROJECTS_JSON` | `~/.config/tail_bridge/dev_projects.json` | The project registry: `{"name": {"dir": "…", "done": "…", "packages": ["…"], "track": "origin/main"}}` (`track` optional: a clone that follows a branch of its remote); falls back to the built-in `tail` entry |
| `DEV_PROJECT_ROOTS` | `~/AndroidStudioProjects:~/Projects` | Where unregistered Gradle projects are looked for (two levels deep) as candidates for a new app |
| `DEV_SNAPSHOT_KEEP` | `30` | Pre-job snapshots (`refs/tail-bridge/dev-jobs/<job id>`) kept |
| `DEV_JOB_NOTIFY` | `1` | `notify-send` + a dashboard history line when a job finishes; `0` disables |
| `DEV_JOBS_DIR` | `~/.config/tail_bridge` | Directory holding `dev_jobs.json` |
| `DEV_ADB_TARGET` | (unset) | `host:port` of the phone's adb; before a job the bridge runs `adb connect` on it. For a server, where the phone is not attached to the machine's adb; unset, nothing is attached |

## 2026-09-26 — Garmin sync outage: root cause & fix

Symptom: everything synced except Garmin. Root cause was **phone-side**: the
app only fetched Garmin metrics while the main UI was open (foreground hook +
a viewModelScope polling loop that was only started when settings were saved
and died with the Activity). Movies / PC-widget sync used WorkManager workers
that run regardless — hence the split behaviour. The PC bridge and Garmin
proxy were healthy throughout.

Fix: new `GarminSyncWorker` (2 h periodic, network-constrained) keeps the
phone-local Garmin cache fresh even when the app is closed; scheduled from
`MainActivity` next to `MovieSyncWorker`. Guardrails: skip-reasons in the app
are now logged (never silent), and the bridge's `/api/v1/garmin/health` now
reports `status: "stale"` + `stale_days` when the cache's newest day is >1 day
old, so the dashboard flags a dead fetch pipeline in red instead of "ok".

## 2026-12-22 — Data only arrived with the laptop on: root cause & fix

Symptom: Garmin data, movies and PC bubble-widget sessions reached the phone
only while the laptop was on, although the VPS runs the whole stack.

Root causes (all phone-side or deployment, the pipelines were healthy):

1. The on-resume Garmin sync dialled **only** the laptop proxy. It had
   replaced the 2 h `GarminSyncWorker` (retired 2026-11-25 for battery), which
   was the one remote-first Garmin path — so no Garmin request reached the
   VPS proxy at all. `fetchCurrentMonthData` also swallows errors and returns
   an empty map, so the status still said "Last sync".
2. The VPS bridge ran **stale code** (Oct 20) without gzip body decoding, so
   every phone backup POST since the 2026-11-19 gzip build returned 400.
3. The VPS ran in **UTC** while `fetch_data.py` uses local dates: no "today"
   row between 00:00 and 08:00 local.
4. Movies and the PC-widget queue were **laptop-only by design** — no replica
   existed on the VPS.

Fix: `peer_sync.py` (laptop → server replication + ack relay, see above),
movies registered on the `remote` role, `TZ=Asia/Kuala_Lumpur` in the VPS
`.env` files, and every phone read path made remote-first
(`core-data/.../data/bridge/BridgeEndpoints.kt` holds the candidate lists).
