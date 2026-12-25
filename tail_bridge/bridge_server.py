#!/usr/bin/env python3
"""
Tail Bridge Server — Unified PC↔Phone communication protocol.

This FastAPI server is the single entry point for all "tethered" features that
share data between the desktop and the Tail Android app. It generalises the
proven Garmin proxy pattern into a reusable source-registration system.

═══════════════════════════════════════════════════════════════════════════════
PROTOCOL
═══════════════════════════════════════════════════════════════════════════════

Every data source implements the BridgeSource interface (see sources/base.py).
The server auto-generates three endpoints per source:

    GET /api/v1/{source}/latest        → most recent item
    GET /api/v1/{source}/recent?limit=N → N most recent items
    GET /api/v1/{source}/health         → source-specific health

Global endpoints:

    GET /health                → server alive + list of registered sources
    GET /api/v1/sources        → list of source names and descriptions

All endpoints require the X-App-Auth header (shared secret token).

═══════════════════════════════════════════════════════════════════════════════
ADDING A NEW SOURCE (future feature)
═══════════════════════════════════════════════════════════════════════════════

1. Create sources/my_thing.py with a class extending BridgeSource.
2. Register it in sources/__init__.py (one line).
3. Done — the server auto-generates the routes.

On the Android side:
1. Add a data class for the response.
2. Call BridgeClient.fetch("{source}/latest", ...).
3. Hook into the UI.
"""

from __future__ import annotations

import asyncio
import gzip
import hashlib
import json
import logging
import os
import sys
import subprocess
import time
import urllib.error
import urllib.request
import uuid
from contextlib import asynccontextmanager
from datetime import datetime, timedelta
from pathlib import Path
from typing import Dict, List, Optional, Any

from fastapi import FastAPI, HTTPException, Request, Security
from fastapi.responses import FileResponse, JSONResponse
from fastapi.security import APIKeyHeader
from fastapi.middleware.cors import CORSMiddleware

# Resolve script directory for imports
SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))

from sources import get_all_sources, BridgeSource
from sources import movies as _movies_module

import dashboard  # read-only PC status UI (routes + activity + history log)
import peer_sync  # laptop → server replication + ack relay (see peer_sync.py)
import dev_jobs   # phone dev bubble → OpenCode jobs (see dev_jobs.py)
import dev_projects  # which Android app leads to which project (dev_projects.py)
import dev_store    # the dev jobs' persisted list (dev_store.py)

logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] bridge: %(message)s")
logger = logging.getLogger(__name__)

# ── App setup ────────────────────────────────────────────────────────────────

_replicator: Optional["peer_sync.PeerReplicator"] = None
_ack_ring: Optional[peer_sync.AckRing] = None


@asynccontextmanager
async def _lifespan(_app: FastAPI):
    """Starts bridge → peer replication on a `full`-role bridge (the names
    it hands to peer_sync are defined further down this module)."""
    global _replicator
    peer_sync.attach_loop(asyncio.get_running_loop())
    _replicator = peer_sync.make_replicator(
        role=dashboard.ROLE, peer_url=dashboard.PEER_BRIDGE_URL, token=API_KEY,
        source_name=dashboard.DEVICE_NAME,
        events_path=PC_WIDGET_EVENTS_PATH,
        movie_cache_path=Path(_movies_module.CACHE_FILE),
        on_acks=_apply_relayed_acks,
    )
    if _replicator is not None:
        _replicator.start()
    if dev_jobs.JOBS.unavailable_reason() is None:   # only where OpenCode is installed
        dev_jobs.JOBS.start()
        dev_jobs.DEPLOYER.start_once()      # installs what the phone missed, once it is back
    dev_jobs.RESTARTS.start_once()          # restarts the bridge when asked and idle (bridge_restart.py)
    try:
        yield
    finally:
        dev_jobs.DEPLOYER.stop()            # an install under way is ended and recorded
        dev_jobs.JOBS.shutdown()
        if _replicator is not None:
            _replicator.stop()


app = FastAPI(title="Tail Bridge", version="1.0.0", lifespan=_lifespan)

# Allow CORS for local network access
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

# ── Auth ─────────────────────────────────────────────────────────────────────

API_KEY = os.getenv("ANDROID_PROXY_KEY", "")
api_key_header = APIKeyHeader(name="X-App-Auth")


def verify_key(api_key: str = Security(api_key_header)):
    """Dependency: validates the X-App-Auth header against the shared secret."""
    if not API_KEY:
        raise HTTPException(status_code=503, detail="Server not configured (ANDROID_PROXY_KEY not set)")
    if api_key != API_KEY:
        raise HTTPException(status_code=403, detail="Forbidden: Invalid App Token")
    return api_key


# ── Source registry ──────────────────────────────────────────────────────────

_sources: Dict[str, BridgeSource] = {}


def register_sources():
    """Discover and register all sources."""
    global _sources
    for source in get_all_sources():
        _sources[source.name] = source
        logger.info(f"Registered source: {source.name} ({source.description})")


register_sources()


# ── Global endpoints ─────────────────────────────────────────────────────────

@app.get("/health")
def health():
    """Server health check. Does NOT require auth."""
    return {
        "status": "running",
        "sources": {name: s.description for name, s in _sources.items()},
        "version": "1.0.0",
        "role": dashboard.ROLE,
        "device_name": dashboard.DEVICE_NAME,
    }


@app.get("/api/v1/sources")
def list_sources(api_key: str = Security(verify_key)):
    """List all registered data sources."""
    return {
        "sources": [
            {"name": s.name, "description": s.description}
            for s in _sources.values()
        ]
    }


# ── Dynamic source endpoints ─────────────────────────────────────────────────
# These are generated once at startup for each registered source.

def _make_source_endpoints(source: BridgeSource):
    """Create the /latest, /recent, /health endpoints for a source."""

    source_name = source.name

    @app.get(f"/api/v1/{source_name}/latest", tags=[source_name])
    def get_latest(api_key: str = Security(verify_key)):
        """Return the most recent item from this source."""
        item = source.get_latest()
        if item is None:
            raise HTTPException(
                status_code=404,
                detail=f"No data available from {source_name}"
            )
        return item

    @app.get(f"/api/v1/{source_name}/recent", tags=[source_name])
    def get_recent(limit: int = 10, api_key: str = Security(verify_key)):
        """Return the N most recent items from this source."""
        limit = max(1, min(limit, 100))  # clamp
        items = source.get_recent(limit)
        return {
            "source": source_name,
            "items": items,
            "count": len(items),
            "limit": limit,
        }

    @app.get(f"/api/v1/{source_name}/health", tags=[source_name])
    def get_source_health(api_key: str = Security(verify_key)):
        """Return health status for this source."""
        return source.health()


for _source in _sources.values():
    _make_source_endpoints(_source)


# ── Habits DB backup endpoints ───────────────────────────────────────────────
# Push-based off-device backup of the phone's habits database. Replaces the
# old Syncthing folder-share for backup purposes: Syncthing is BIDIRECTIONAL
# (it propagated corrupt/truncated writes to the "backup" and could sync a
# stale desktop file back over the phone), while this is PUSH-ONLY with
# immutable timestamped snapshots — a corrupt upload can never overwrite an
# earlier good backup.
#
#   POST /api/v1/backup/habits          → phone pushes the exact DB bytes
#   GET  /api/v1/backup/habits/latest   → most recent backup (restore path)
#   GET  /api/v1/backup/habits/list     → inventory of retained snapshots
#
# Storage: backups/habits/latest.json (always the newest accepted payload,
# atomically replaced) plus snap_<millis>_<hash8>.json timestamped copies,
# deduped against the latest by content hash and pruned by count/age.

BACKUP_DIR = SCRIPT_DIR / "backups" / "habits"
BACKUP_LATEST = BACKUP_DIR / "latest.json"
BACKUP_MAX_FILES = 200          # hard cap on retained timestamped copies
BACKUP_MAX_AGE_DAYS = 90        # hard cap on retention age


def _prune_habit_backups():
    """Thin the timestamped backup store: newest BACKUP_MAX_FILES kept."""
    try:
        snaps = sorted(
            (p for p in BACKUP_DIR.glob("snap_*.json")),
            key=lambda p: p.stat().st_mtime,
            reverse=True,
        )
        cutoff = time.time() - BACKUP_MAX_AGE_DAYS * 86400
        for i, p in enumerate(snaps):
            if i >= BACKUP_MAX_FILES or p.stat().st_mtime < cutoff:
                try:
                    p.unlink()
                except OSError:
                    pass
    except OSError:
        pass


def _decoded_body(raw: bytes, content_encoding: Optional[str]) -> bytes:
    """Decode a request body honouring `Content-Encoding: gzip` (or none).

    The phone's backup pushes are gzipped since 2026-11-19 (the multi-MB
    habit JSON compresses ~10x — a direct radio-time win). Uncompressed
    bodies keep working for older phone builds and manual curl restores.
    Malformed gzip raises so the endpoint's JSON validation reports a
    clean 400 instead of writing garbage.
    """
    if content_encoding and "gzip" in content_encoding.lower():
        return gzip.decompress(raw)
    return raw


@app.post("/api/v1/backup/habits", tags=["backup"])
async def backup_habits_push(request: Request, api_key: str = Security(verify_key)):
    """
    Accept the phone's habits DB (raw JSON document body) as a backup.

    The payload may be gzip-compressed (`Content-Encoding: gzip`) — the
    multi-MB habit JSON compresses ~10x, and the phone pushes it after
    every change (2026-11-19 battery round: mobile radio was active ~53%
    of the test window partly on these uploads' account).

    The payload is validated as parseable JSON before anything is written;
    writes are atomic (tmp + rename) so a dropped connection can never leave
    a half-written backup that a restore might pick up.
    """
    body = _decoded_body(await request.body(), request.headers.get("content-encoding"))
    if not body:
        raise HTTPException(status_code=400, detail="Empty backup payload")
    try:
        doc = json.loads(body)
    except (ValueError, UnicodeDecodeError) as e:
        raise HTTPException(status_code=400, detail=f"Payload is not valid JSON: {e}")
    if not isinstance(doc, dict):
        raise HTTPException(status_code=400, detail="Payload must be a JSON object")
    entry_count = 0
    for v in doc.values():
        if isinstance(v, dict):
            entry_count += len(v)

    digest = hashlib.sha256(body).hexdigest()[:8]
    BACKUP_DIR.mkdir(parents=True, exist_ok=True)

    # Content dedup: identical to the latest accepted backup → skip the
    # timestamped copy entirely (a quiet day must not flood the store).
    deduped = False
    try:
        if BACKUP_LATEST.exists() and \
                hashlib.sha256(BACKUP_LATEST.read_bytes()).hexdigest()[:8] == digest:
            deduped = True
    except OSError:
        pass

    if not deduped:
        stamp_name = f"snap_{int(time.time() * 1000)}_{digest}.json"
        tmp = BACKUP_DIR / (stamp_name + ".tmp")
        tmp.write_bytes(body)
        os.replace(tmp, BACKUP_DIR / stamp_name)
        # latest.json atomically replaced too.
        tmp_latest = BACKUP_DIR / "latest.json.tmp"
        tmp_latest.write_bytes(body)
        os.replace(tmp_latest, BACKUP_LATEST)
        _prune_habit_backups()

    logger.info(
        "backup/habits: %s (%d habits, %d entries, %d bytes)",
        "deduped" if deduped else "stored", len(doc), entry_count, len(body),
    )
    return {
        "status": "ok",
        "deduped": deduped,
        "hash": digest,
        "habits": len(doc),
        "entries": entry_count,
        "bytes": len(body),
    }


@app.get("/api/v1/backup/habits/latest", tags=["backup"])
def backup_habits_latest(api_key: str = Security(verify_key)):
    """Return the most recent accepted habits DB backup (restore path)."""
    if not BACKUP_LATEST.exists():
        raise HTTPException(status_code=404, detail="No backup available yet")
    return FileResponse(
        BACKUP_LATEST,
        media_type="application/json",
        headers={"Cache-Control": "no-store"},
    )


@app.get("/api/v1/backup/habits/list", tags=["backup"])
def backup_habits_list(api_key: str = Security(verify_key)):
    """Inventory of retained timestamped backups, newest first."""
    if not BACKUP_DIR.exists():
        return {"backups": [], "count": 0}
    items = []
    for p in sorted(BACKUP_DIR.glob("snap_*.json"),
                    key=lambda p: p.stat().st_mtime, reverse=True):
        st = p.stat()
        items.append({
            "name": p.name,
            "bytes": st.st_size,
            "modified": datetime.fromtimestamp(st.st_mtime).isoformat(timespec="seconds"),
        })
    return {"backups": items, "count": len(items)}


# ── restic archive snapshots (2026-10-19) ────────────────────────────────────
# The habitsdb syncthing folder is additionally archived by restic with GFS
# retention (scripts/backup/restic_habitsdb.sh, run by tail-supervisor every
# 2 h). Unlike the JSON snapshot store above, restic keeps MONTHS of history
# (daily/weekly/monthly/yearly) with content dedup, so it is the restore path
# for "the phone AND the desktop copies are both bad".
#
#   GET /api/v1/backup/habitsdb/snapshots           → restic snapshot list
#   GET /api/v1/backup/habitsdb/restore?snapshot=ID → that snapshot's
#                                                    habitsdb.txt (restore path)
#
# Both shell out to the restic binary with the env from
# scripts/backup/restic_habitsdb.env; no repo path or password lives here.

RESTIC_ENV_FILE = SCRIPT_DIR.parent / "scripts" / "backup" / "restic_habitsdb.env"
RESTIC_DUMP_TIMEOUT = 120  # cold-cache chunk fetch can take a while


def _restic_env() -> Optional[Dict[str, str]]:
    """Environment for restic invocations: base env + repo/password vars."""
    if not RESTIC_ENV_FILE.exists():
        return None
    env = dict(os.environ)
    env["PATH"] = os.path.expanduser("~/.local/bin") + os.pathsep + env.get("PATH", "")
    try:
        for line in RESTIC_ENV_FILE.read_text().splitlines():
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, _, v = line.partition("=")
            env[k.strip()] = v.strip()
    except OSError:
        return None
    return env


def _run_restic(*args: str, timeout: int = 60):
    """Run a restic command; returns (returncode, stdout, stderr)."""
    env = _restic_env()
    if env is None:
        return None, None, "restic env file missing"
    try:
        proc = subprocess.run(
            ["restic", *args],
            capture_output=True, text=True, timeout=timeout, env=env,
        )
        return proc.returncode, proc.stdout, proc.stderr
    except FileNotFoundError:
        return None, None, "restic binary not found"
    except subprocess.TimeoutExpired:
        return None, None, f"restic timed out after {timeout}s"


@app.get("/api/v1/backup/habitsdb/snapshots", tags=["backup"])
def backup_habitsdb_snapshots(api_key: str = Security(verify_key)):
    """List restic archive snapshots of the habitsdb folder, newest first."""
    code, out, err = _run_restic("snapshots", "--json", "--tag", "habitsdb")
    if code is None or code != 0:
        raise HTTPException(status_code=502, detail=err or "restic snapshots failed")
    items = []
    try:
        for snap in json.loads(out or "[]"):
            items.append({
                "id": snap.get("short_id") or snap.get("id", "")[:8],
                "time": snap.get("time", ""),
            })
    except ValueError:
        raise HTTPException(status_code=502, detail="restic returned malformed JSON")
    items.sort(key=lambda s: s["time"], reverse=True)
    return {"snapshots": items, "count": len(items)}


@app.get("/api/v1/backup/habitsdb/restore", tags=["backup"])
def backup_habitsdb_restore(snapshot: str, api_key: str = Security(verify_key)):
    """
    Restore path for the restic archive: stream one snapshot's
    habitsdb.txt out of the repo (restic dump) and return it as JSON —
    the same document shape the app pushes via POST /backup/habits, so the
    app applies it through its normal in-app restore confirmation flow.
    """
    import re
    if not re.fullmatch(r"[0-9a-f]{8,64}", snapshot):
        raise HTTPException(status_code=400, detail="Invalid snapshot id")
    code, out, err = _run_restic(
        "dump", snapshot, "/home/twain/habitsdb/habitsdb.txt",
        timeout=RESTIC_DUMP_TIMEOUT,
    )
    if code is None or code != 0:
        raise HTTPException(status_code=502, detail=err or "restic dump failed")
    try:
        doc = json.loads(out)
    except ValueError:
        raise HTTPException(status_code=502, detail="Snapshot file is not valid JSON")
    if not isinstance(doc, dict):
        raise HTTPException(status_code=502, detail="Snapshot is not a habits DB object")
    return JSONResponse(content=doc)


# ─────────────────────────────────────────────────────────────────────────────
# Timestamp-store backups (2026-10-05): the phone's habit_timestamps.json +
# habit_timestamp_minutes.json ride the same debounced push as the habits DB.
# Same storage scheme: snap_<ms>_<digest>.json + latest.json, atomic writes,
# content dedup, pruned retention.
# ─────────────────────────────────────────────────────────────────────────────

TS_BACKUP_DIR = SCRIPT_DIR / "backups" / "timestamps"
TS_BACKUP_LATEST = TS_BACKUP_DIR / "latest.json"


def _prune_ts_backups():
    try:
        snaps = sorted(
            (p for p in TS_BACKUP_DIR.glob("snap_*.json")),
            key=lambda p: p.stat().st_mtime,
            reverse=True,
        )
        cutoff = time.time() - BACKUP_MAX_AGE_DAYS * 86400
        for i, p in enumerate(snaps):
            if i >= BACKUP_MAX_FILES or p.stat().st_mtime < cutoff:
                try:
                    p.unlink()
                except OSError:
                    pass
    except OSError:
        pass


@app.post("/api/v1/backup/timestamps", tags=["backup"])
async def backup_timestamps_push(request: Request, api_key: str = Security(verify_key)):
    """
    Accept the phone's timestamp stores as a backup.

    Expected body: `{"timestamps": {...}, "minutes": {...}, "pushedAt": ms}`.
    May be gzip-compressed (`Content-Encoding: gzip`).
    Validated as JSON before writing; atomic tmp+rename writes.
    """
    body = _decoded_body(await request.body(), request.headers.get("content-encoding"))
    if not body:
        raise HTTPException(status_code=400, detail="Empty backup payload")
    try:
        doc = json.loads(body)
    except (ValueError, UnicodeDecodeError) as e:
        raise HTTPException(status_code=400, detail=f"Payload is not valid JSON: {e}")
    if not isinstance(doc, dict) or "timestamps" not in doc:
        raise HTTPException(
            status_code=400, detail="Payload must be an object with a 'timestamps' key")

    ts_count = sum(len(v) for v in doc.get("timestamps", {}).values()
                   if isinstance(v, dict))

    digest = hashlib.sha256(body).hexdigest()[:8]
    TS_BACKUP_DIR.mkdir(parents=True, exist_ok=True)

    deduped = False
    try:
        if TS_BACKUP_LATEST.exists() and \
                hashlib.sha256(TS_BACKUP_LATEST.read_bytes()).hexdigest()[:8] == digest:
            deduped = True
    except OSError:
        pass

    if not deduped:
        stamp_name = f"snap_{int(time.time() * 1000)}_{digest}.json"
        tmp = TS_BACKUP_DIR / (stamp_name + ".tmp")
        tmp.write_bytes(body)
        os.replace(tmp, TS_BACKUP_DIR / stamp_name)
        tmp_latest = TS_BACKUP_DIR / "latest.json.tmp"
        tmp_latest.write_bytes(body)
        os.replace(tmp_latest, TS_BACKUP_LATEST)
        _prune_ts_backups()

    logger.info(
        "backup/timestamps: %s (%d habits, %d habit-days, %d bytes)",
        "deduped" if deduped else "stored",
        len(doc.get("timestamps", {})), ts_count, len(body),
    )
    return {
        "status": "ok",
        "deduped": deduped,
        "hash": digest,
        "habits": len(doc.get("timestamps", {})),
        "days": ts_count,
        "bytes": len(body),
    }


@app.get("/api/v1/backup/timestamps/latest", tags=["backup"])
def backup_timestamps_latest(api_key: str = Security(verify_key)):
    """Return the most recent accepted timestamp-store backup (restore path)."""
    if not TS_BACKUP_LATEST.exists():
        raise HTTPException(status_code=404, detail="No timestamp backup available yet")
    return FileResponse(
        TS_BACKUP_LATEST,
        media_type="application/json",
        headers={"Cache-Control": "no-store"},
    )


@app.get("/api/v1/backup/timestamps/list", tags=["backup"])
def backup_timestamps_list(api_key: str = Security(verify_key)):
    """Inventory of retained timestamp backups, newest first."""
    if not TS_BACKUP_DIR.exists():
        return {"backups": [], "count": 0}
    items = []
    for p in sorted(TS_BACKUP_DIR.glob("snap_*.json"),
                    key=lambda p: p.stat().st_mtime, reverse=True):
        st = p.stat()
        items.append({
            "name": p.name,
            "bytes": st.st_size,
            "modified": datetime.fromtimestamp(st.st_mtime).isoformat(timespec="seconds"),
        })
    return {"backups": items, "count": len(items)}

# ── Movie-specific convenience endpoints ─────────────────────────────────────
# These provide richer queries specific to the movie use-case while still
# going through the source abstraction.

@app.get("/api/v1/movies/suggest", tags=["movies"])
def suggest_movie(
    exclude: str = "",
    api_key: str = Security(verify_key)
):
    """
    Returns the most recent movie not in the exclude list.
    `exclude` is a comma-separated list of titles to skip.
    """
    source = _sources.get("movies")
    if source is None:
        raise HTTPException(status_code=404, detail="Movie source not registered")

    excluded = {t.strip() for t in exclude.split(",") if t.strip()}
    recent = source.get_recent(20)

    for item in recent:
        title = item.get("title", "")
        if title and title not in excluded:
            return item

    if recent:
        return recent[0]
    raise HTTPException(status_code=404, detail="No movies available")


# ── PC bubble widget endpoints ────────────────────────────────────────────────
# The PC floating bubble widget (py_habits_widget/pc_bubble_widget.py) times
# habits on the desktop; the phone app toggles which habits appear on it.
# The bridge is the single meeting point (and the single writer of both state
# files, so there are never sync conflicts):
#
#   phone  → POST /pc_widget/config   (which habits the widget should show)
#   widget → GET  /pc_widget/config   (localhost poll, same auth token)
#   widget → POST /pc_widget/event    (timer session / tap, server assigns id)
#   widget → POST /pc_widget/event    kind="toggle_pc_widget_habit"
#                                      (settings-screen habit picker: flip a
#                                      "PC widget" toggle ON/OFF in the app)
#   phone  → GET  /pc_widget/events   (pull everything not yet acked)
#   phone  → POST /pc_widget/acks     (applied event ids; bridge prunes them)
#
# Delivery is at-least-once + acks = effectively-once: if the ack POST fails
# the phone re-pulls and re-applies on the next poll.

PC_WIDGET_STATE_DIR = Path.home() / ".config" / "tail_bridge"
PC_WIDGET_CONFIG_PATH = PC_WIDGET_STATE_DIR / "pc_widget_config.json"
PC_WIDGET_EVENTS_PATH = PC_WIDGET_STATE_DIR / "pc_habit_events.json"
# Today's raw slot values for the widget's habits, pushed by the phone
# after it applies events (and periodically) — the bridge-only replacement
# for reading the Syncthing-synced habitsdb for the squares' colours.
PC_WIDGET_TODAY_PATH = PC_WIDGET_STATE_DIR / "pc_widget_today.json"
PC_WIDGET_MAX_EVENTS = 500  # safety valve if the phone never acks

# Set whenever an event is queued, so long-polling phones (the bubble
# service's pc_widget/events/wait loop) wake up instantly.
PC_WIDGET_EVENT_SIGNAL = asyncio.Event()


def _pc_widget_pending_events() -> list:
    """Un-acked events right now (acks prune, so this is the queue)."""
    events = _pc_widget_read(PC_WIDGET_EVENTS_PATH).get("events")
    return [e for e in events if isinstance(e, dict)] if isinstance(events, list) else []


def _pc_widget_read(path: Path) -> dict:
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
            return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _pc_widget_write(path: Path, payload: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(payload, f, indent=2)
        f.write("\n")
    tmp.replace(path)
    _replication_kick()


def _replication_kick() -> None:
    """A store the peer mirrors just changed — push it now (full role only;
    on the remote role there is no replicator and this is a no-op)."""
    if _replicator is not None:
        _replicator.kick()


def _pc_widget_apply_acks(acked: set, via: str) -> int:
    """Drop acked ids from the queue file. Returns how many were removed.

    Shared by the phone's own ack POST and the relayed acks the replicator
    pulls from the remote bridge — one pruning path, one history update.
    Ids that are not queued (a re-ack, or the whole ack ring re-pulled after
    a restart) change nothing and are not logged.
    """
    events = _pc_widget_read(PC_WIDGET_EVENTS_PATH).get("events")
    events = [e for e in events if isinstance(e, dict)] if isinstance(events, list) else []
    remaining = [e for e in events if e.get("id") not in acked]
    removed_ids = {e.get("id") for e in events if e.get("id") in acked}
    if not removed_ids:
        return 0
    _pc_widget_write(PC_WIDGET_EVENTS_PATH, {
        "version": 1,
        "updated_at": datetime.now().isoformat(timespec="seconds"),
        "events": remaining,
    })
    dashboard.widget_history_mark_acked(removed_ids)
    dashboard.note("phone", "events_acked",
                   f"Phone applied {len(removed_ids)} event(s){via}; "
                   f"{len(remaining)} still queued")
    return len(removed_ids)


def _apply_relayed_acks(ids) -> None:
    """Acks the phone left on the remote bridge (peer_sync ack long-poll):
    prune them here too, so the queue and the dashboard's pending state
    converge without the phone having to reach this laptop."""
    removed = _pc_widget_apply_acks({i for i in ids if isinstance(i, str)},
                                    " (via remote bridge)")
    if removed:
        logger.info(f"pc_widget relayed acks: pruned {removed} event(s) from the local queue")


@app.get("/api/v1/pc_widget/config", tags=["pc_widget"])
def pc_widget_get_config(api_key: str = Security(verify_key)):
    """Current PC-widget habit squares (empty list until the phone pushes one)."""
    return _pc_widget_read(PC_WIDGET_CONFIG_PATH) or {"version": 1, "habits": []}


@app.post("/api/v1/pc_widget/config", tags=["pc_widget"])
def pc_widget_set_config(payload: Dict[str, Any], api_key: str = Security(verify_key)):
    """Phone pushes the habit squares the PC widget should show."""
    habits = payload.get("habits")
    if not isinstance(habits, list):
        raise HTTPException(status_code=400, detail="body must contain a 'habits' list")
    clean = []
    for h in habits:
        if not isinstance(h, dict):
            continue
        name = h.get("name")
        if isinstance(name, str) and name.strip():
            div = h.get("divider")
            inv = h.get("inverted_binary")
            nop = h.get("no_points")
            clean.append({
                "name": name,
                "icon": h.get("icon") if isinstance(h.get("icon"), str) else None,
                "minutes_primary": bool(h.get("minutes_primary", False)),
                # effective-points inputs (phone: habitDividers /
                # invertedBinaryHabits / noPointsHabits); None = phone
                # hasn't sent the field yet → widget falls back to its
                # overrides/backup layers
                "divider": div if isinstance(div, int) and not isinstance(div, bool) and div >= 1 else None,
                "inverted_binary": inv if isinstance(inv, bool) else None,
                "no_points": nop if isinstance(nop, bool) else None,
            })
    # Remaining effective-points inputs the PC used to dig out of Syncthing
    # backups; None/absent → older app, the widget keeps its fallbacks.
    def _opt_str(h, key, allowed):
        v = h.get(key)
        return v if isinstance(v, str) and v in allowed else None
    for h, src in zip(clean, habits):
        h["minutes_fallback"] = _opt_str(src, "minutes_fallback",
                                        ("sessions", "value2", "none"))
        sf = src.get("secondary_fallback")
        h["secondary_fallback"] = sf if isinstance(sf, bool) else None
        dis = src.get("disabled")
        h["disabled"] = dis if isinstance(dis, bool) else None
    all_raw = payload.get("all_habits")
    all_habits = ([n.strip() for n in all_raw
                   if isinstance(n, str) and n.strip()]
                  if isinstance(all_raw, list) else [])
    body = {
        "version": 1,
        "updated_at": datetime.now().isoformat(timespec="seconds"),
        "habits": clean,
        # the phone's FULL habit catalog — the PC settings screen's
        # habit-picker source (empty on older app versions)
        "all_habits": all_habits,
    }
    # Capability handshake: which event kinds this phone understands.
    # The garmin_refresh gate below reads this — a phone that never
    # advertises the kind (older app) keeps the old pull-only Garmin sync.
    kinds_raw = payload.get("event_kinds")
    event_kinds = ([k for k in kinds_raw if isinstance(k, str) and k.strip()]
                   if isinstance(kinds_raw, list) else [])
    if event_kinds:
        body["event_kinds"] = event_kinds
    _pc_widget_write(PC_WIDGET_CONFIG_PATH, body)
    logger.info(f"pc_widget config updated: {len(clean)} habits")
    dashboard.note("phone", "config_push",
                   f"Phone pushed PC-widget config: {len(clean)} habit(s) enabled")
    return {"ok": True, "count": len(clean)}


def _pc_widget_queue_event(payload: Dict[str, Any], actor: str = "pc") -> Dict[str, Any]:
    """Queue one PC-widget event and assign its id.

    Shared by the authed widget endpoint and the dashboard's editor
    (actor labels who queued it). Returns the stored event dict.
    """
    habit = payload.get("habit")
    if not isinstance(habit, str) or not habit.strip():
        raise HTTPException(status_code=400, detail="'habit' is required")
    kind = payload.get("kind")
    event = {
        "id": "pc-{}-{}".format(int(time.time() * 1000), uuid.uuid4().hex[:6]),
        "habit": habit,
        "kind": kind if kind in ("session", "tap", "toggle_pc_widget_habit",
                                 "session_edit", "session_delete") else "tap",
        "date": payload.get("date") or datetime.now().strftime("%Y-%m-%d"),
        "start": payload.get("start") or datetime.now().strftime("%H:%M:%S"),
        "end": payload.get("end") or datetime.now().strftime("%H:%M:%S"),
        "minutes": max(0, int(payload.get("minutes") or 0)),
    }
    if kind == "toggle_pc_widget_habit":
        # settings-screen habit picker: the ABSOLUTE desired state, so
        # at-least-once redelivery stays idempotent on the phone
        event["enabled"] = bool(payload.get("enabled", True))
    if kind in ("session_edit", "session_delete"):
        # history corrections: the phone undoes `orig` (exactly what it
        # originally applied) and, for session_edit, applies this event's
        # corrected times; ref_id ties the correction to the original
        # bridge event id
        event["ref_id"] = str(payload.get("ref_id") or "")
        orig = payload.get("orig")
        event["orig"] = orig if isinstance(orig, dict) else {}
    events = _pc_widget_read(PC_WIDGET_EVENTS_PATH).get("events")
    events = [e for e in events if isinstance(e, dict)] if isinstance(events, list) else []
    events.append(event)
    if len(events) > PC_WIDGET_MAX_EVENTS:
        events = events[-PC_WIDGET_MAX_EVENTS:]
    _pc_widget_write(PC_WIDGET_EVENTS_PATH, {
        "version": 1,
        "updated_at": datetime.now().isoformat(timespec="seconds"),
        "events": events,
    })
    logger.info(f"pc_widget event queued: {event['habit']} ({event['kind']}, {event['minutes']}m)")
    dashboard.note(actor, "event_queued",
                   f"{event['habit']}: {event['kind']} · {event['minutes']} min "
                   f"({event['start']}–{event['end']})",
                   data={"id": event["id"], "kind": event["kind"],
                         "minutes": event["minutes"]})
    dashboard.widget_history_add(event)
    if event["kind"] in ("session_edit", "session_delete"):
        dashboard.widget_history_mark_corrected(
            event["ref_id"],
            "edited" if event["kind"] == "session_edit" else "deleted")
    PC_WIDGET_EVENT_SIGNAL.set()
    return event


def _pc_widget_edit_pending(event_id: str, date: str, start: str,
                            end: str, minutes: int) -> bool:
    """Rewrite a STILL-PENDING event in place — the phone never applied
    it, so no correction event is needed. False when the id isn't queued
    (already acked → caller falls back to a session_edit correction)."""
    events = _pc_widget_pending_events()
    changed = False
    for e in events:
        if e.get("id") == event_id:
            e["date"] = date
            e["start"] = start
            e["end"] = end
            e["minutes"] = max(0, int(minutes or 0))
            changed = True
    if changed:
        _pc_widget_write(PC_WIDGET_EVENTS_PATH, {
            "version": 1,
            "updated_at": datetime.now().isoformat(timespec="seconds"),
            "events": events,
        })
        PC_WIDGET_EVENT_SIGNAL.set()
    return changed


def _pc_widget_delete_pending(event_id: str) -> bool:
    """Drop a STILL-PENDING event from the queue (phone never sees it)."""
    events = _pc_widget_pending_events()
    remaining = [e for e in events if e.get("id") != event_id]
    if len(remaining) == len(events):
        return False
    _pc_widget_write(PC_WIDGET_EVENTS_PATH, {
        "version": 1,
        "updated_at": datetime.now().isoformat(timespec="seconds"),
        "events": remaining,
    })
    return True


def _phone_supports_event_kind(kind: str) -> bool:
    """True when the phone's last config push advertised [kind].

    The capability list arrives in POST /pc_widget/config ("event_kinds")
    and is persisted alongside the widget config. An older phone that
    never sent it keeps pull-only Garmin sync (it would otherwise
    misinterpret the control event as a tap on a bogus habit).
    """
    cfg = _pc_widget_read(PC_WIDGET_CONFIG_PATH)
    kinds = cfg.get("event_kinds") if isinstance(cfg, dict) else None
    return isinstance(kinds, list) and kind in kinds


def _queue_garmin_refresh_event() -> None:
    """Queue a garmin_refresh PC event after a successful dashboard fetch.

    2026-10-02 fix for "sync button doesn't update the phone": the fetch
    only refreshed the PC-side garmin_cache.json — the phone re-pulled on
    its own 2-hourly worker (or next app foreground), so a run recorded
    after the phone's last sync could take hours to appear in the app.
    This event rides the existing pc_widget event channel (long-polled by
    the phone's bubble service), so the phone re-pulls within seconds.

    Not routed through _pc_widget_queue_event: garmin_refresh is a control
    signal, not a habit increment, so it must NOT land in the PC widget
    history dialog. Gated on the phone advertising the kind via the
    event_kinds capability handshake. Deduped: an un-acked garmin_refresh
    already in the queue is left alone (the phone will apply it soon).
    """
    if not _phone_supports_event_kind("garmin_refresh"):
        return
    events = _pc_widget_pending_events()
    if any(e.get("kind") == "garmin_refresh" for e in events):
        return
    now = datetime.now()
    events.append({
        "id": "pc-{}-{}".format(int(time.time() * 1000), uuid.uuid4().hex[:6]),
        "habit": "__garmin__",
        "kind": "garmin_refresh",
        "date": now.strftime("%Y-%m-%d"),
        "start": now.strftime("%H:%M:%S"),
        "end": now.strftime("%H:%M:%S"),
        "minutes": 0,
    })
    if len(events) > PC_WIDGET_MAX_EVENTS:
        events = events[-PC_WIDGET_MAX_EVENTS:]
    _pc_widget_write(PC_WIDGET_EVENTS_PATH, {
        "version": 1,
        "updated_at": now.isoformat(timespec="seconds"),
        "events": events,
    })
    PC_WIDGET_EVENT_SIGNAL.set()
    dashboard.note("dashboard", "garmin_refresh_queued",
                   "Queued garmin_refresh event — phone will re-pull Garmin data now")


# Wire the Garmin source's fetch-completed hook to the refresh event so a
# dashboard-triggered fetch notifies the phone immediately.
_garmin_source = _sources.get("garmin")
if _garmin_source is not None:
    _garmin_source.on_fetch_complete = _queue_garmin_refresh_event


# ── Overnight SpO2 (pulse ox) series for Sploot ─────────────────────────────
# The auto-generated /api/v1/garmin/* endpoints only expose a day's summary
# scalars. Sploot plots the whole-night curve, so these two routes read the
# richer "spo2_night" object fetch_data.py stores per day (same shape as the
# Garmin proxy's /api/v1/spo2/night, so a client can talk to either server).

SPO2_KEYS_EXPORT = ("start_epoch_ms", "end_epoch_ms", "epoch_s", "avg", "lowest",
                    "highest", "hr_avg", "sleep_start_epoch_ms", "sleep_end_epoch_ms")


def _spo2_night_payload(date_str: str, night: Dict[str, Any]) -> Dict[str, Any]:
    """Rename the cache's *_gmt epoch-ms keys to the public *_epoch_ms names."""
    out: Dict[str, Any] = {"date": night.get("date", date_str), "samples": night.get("samples", [])}
    for public, internal in (
        ("start_epoch_ms", "start_gmt"), ("end_epoch_ms", "end_gmt"),
        ("sleep_start_epoch_ms", "sleep_start_gmt"), ("sleep_end_epoch_ms", "sleep_end_gmt"),
    ):
        out[public] = night.get(internal)
    for k in ("epoch_s", "avg", "lowest", "highest", "hr_avg"):
        out[k] = night.get(k)
    return out


@app.get("/api/v1/spo2/night")
def spo2_night(date: str = None, api_key: str = Security(verify_key)):
    """
    Overnight SpO2 curve for one night.

    `date` is the WAKE-UP morning (YYYY-MM-DD), same attribution as the
    garmin source's sleep_score / spo2_sleep. Defaults to yesterday.
    404 when that night carries no pulse-ox series.
    """
    if _garmin_source is None:
        raise HTTPException(status_code=503, detail="garmin source not registered")
    if date is None:
        date = (datetime.now().date() - timedelta(days=1)).isoformat()
    cache = _garmin_source._load_cache()
    day = cache.get("data", {}).get(date)
    night = day.get("spo2_night") if isinstance(day, dict) else None
    if not isinstance(night, dict) or not night.get("samples"):
        raise HTTPException(status_code=404, detail=f"No overnight SpO2 series for {date}")
    return _spo2_night_payload(date, night)


@app.get("/api/v1/spo2/nights")
def spo2_nights(start_date: str = None, end_date: str = None, api_key: str = Security(verify_key)):
    """
    Dates in [start_date, end_date] that carry an overnight SpO2 series
    (summaries only, no samples) — cheap discovery for a client backfilling
    missed nights. Defaults to the last 14 days ending TODAY (a night is
    attributed to its wake-up morning, so the night that just ended is
    already "today").
    """
    if _garmin_source is None:
        raise HTTPException(status_code=503, detail="garmin source not registered")
    end = (datetime.fromisoformat(end_date).date() if end_date
           else datetime.now().date())
    start = (datetime.fromisoformat(start_date).date() if start_date
             else end - timedelta(days=13))
    cache = _garmin_source._load_cache()
    nights: List[Dict[str, Any]] = []
    for date_str, day in cache.get("data", {}).items():
        try:
            d = datetime.fromisoformat(date_str).date()
        except ValueError:
            continue
        if not (start <= d <= end) or not isinstance(day, dict):
            continue
        night = day.get("spo2_night")
        if isinstance(night, dict) and night.get("samples"):
            nights.append({"date": date_str, "samples": len(night["samples"]),
                           "avg": night.get("avg"), "lowest": night.get("lowest")})
    nights.sort(key=lambda n: n["date"])
    return {"start_date": start.isoformat(), "end_date": end.isoformat(), "nights": nights}


# ── Quick Capture Assist (phone → PC fast-path actions) ─────────────────────

ASSIST_ACTION_QUEUE = Path(os.environ.get(
    "ASSIST_ACTION_QUEUE",
    "/home/twain/Projects/quick_capture_assist/queue/actions.jsonl"))


@app.post("/api/v1/assist/action", tags=["assist"])
async def assist_submit_action(payload: Dict[str, Any], api_key: str = Security(verify_key)):
    """Phone submits one voice-command ACTION for the PC.

    Appends {"id","timestamp","text","source"} as a JSONL line to the
    quick_capture_assist dispatcher queue. The dispatcher (inotify on the
    queue dir) picks it up within milliseconds, matches the fast-path
    lookup table, runs the mapped script instantly, and annotates the task
    for Roo Code. Response is returned BEFORE any of that happens, so the
    phone gets a snappy ack.

    Body: {"text": "...", "id": "optional-client-id",
           "image_b64": "optional base64 image bytes",
           "image_ext": "jpg|png|..."}
    When image_b64 is present the decoded file is saved to
    <queue-dir>/images/<id>.<ext> and the JSONL line carries an "image"
    field with that relative path — the Roo Code quick_capture_assist task
    reads it from there (e.g. movies shared via the Quick Capture share
    target with an action-type instruction).
    """
    import base64 as _b64

    text = str(payload.get("text") or "").strip()
    if not text:
        raise HTTPException(status_code=400, detail="text is required")
    action_id = str(payload.get("id") or uuid.uuid4().hex[:12])
    image_rel = None
    image_b64 = str(payload.get("image_b64") or "")
    if image_b64:
        ext = str(payload.get("image_ext") or "jpg").strip(".").lower() or "jpg"
        images_dir = ASSIST_ACTION_QUEUE.parent / "images"
        try:
            images_dir.mkdir(parents=True, exist_ok=True)
            image_path = images_dir / f"{action_id}.{ext}"
            image_path.write_bytes(_b64.b64decode(image_b64))
            image_rel = str(image_path.relative_to(ASSIST_ACTION_QUEUE.parent))
            logger.info("assist image saved: %s (%d bytes)", image_path, image_path.stat().st_size)
        except Exception as exc:  # noqa: BLE001 — degrade to text-only action
            logger.error("assist image decode/save failed: %s", exc)
            image_rel = None
    entry = {
        "id": action_id,
        "timestamp": datetime.now().isoformat(timespec="seconds"),
        "source": "phone",
        "text": text,
    }
    if image_rel:
        entry["image"] = image_rel
    line = json.dumps(entry, ensure_ascii=False)
    try:
        ASSIST_ACTION_QUEUE.parent.mkdir(parents=True, exist_ok=True)
        with open(ASSIST_ACTION_QUEUE, "a", encoding="utf-8") as f:
            f.write(line + "\n")
    except OSError as exc:
        logger.error("assist queue append failed: %s", exc)
        raise HTTPException(status_code=500, detail="queue append failed")
    dashboard.note("phone", "assist_action", f"Queued PC action: {text[:60]}")
    return {"ok": True, "queued": True, "image": image_rel}


# ── Dev bubble → OpenCode (phone → PC coding-agent jobs) ──────────────────────

@app.post("/api/v1/dev/opencode", status_code=202, tags=["dev"])
async def dev_submit_opencode(payload: Dict[str, Any], api_key: str = Security(verify_key)):
    """Phone files a dev-bubble note as one unattended OpenCode job.

    Replaces the Syncthing → `debug_tail.json` → Roo Code path. The job runs
    on this host, in the project checkout, on the `build` agent; the 202 comes
    back at once and the phone follows `/api/v1/dev/jobs/{id}`.

    Body: {"project": "tail", "app_version": "2026.12.22",
           "app_package": "com.example.tail", "request_id": "<the phone item's id>",
           "notes": [{noteType, noteText, sourceFile, sourceFunctions,
                      screenLabel, screenRoute, timestamp, id}, …]}
    Each note keeps the fields the app has always written. `app_package`
    names the app on the phone, which for a project that builds several
    tells the agent which one to install. `request_id` makes a retry after
    a lost answer return the job already filed instead of filing another. 400 when the
    project is unknown or no note has text; 503 where OpenCode is not
    installed (the VPS bridge) or the checkout is missing.
    """
    try:
        job = dev_jobs.JOBS.submit(
            str(payload.get("project") or "tail"), payload.get("notes"),
            {"app_version": payload.get("app_version") or payload.get("appVersion"),
             "app_package": payload.get("app_package") or payload.get("appPackage"),
             "request_id": payload.get("request_id") or payload.get("requestId")})
    except dev_jobs.Rejected as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    except dev_jobs.Unavailable as exc:
        raise HTTPException(status_code=503, detail=str(exc))
    dashboard.note("phone", "dev_job", f"Queued OpenCode job: {job['title'][:60]}",
                   {"job": job["id"]})
    return job


@app.get("/api/v1/dev/jobs/latest", tags=["dev"])
async def dev_latest_job(project: str = "", api_key: str = Security(verify_key)):
    """The most recent job, optionally for one project (404 when there is none)."""
    job = dev_jobs.JOBS.latest(project)
    if job is None:
        raise HTTPException(status_code=404, detail="no jobs yet")
    return job


@app.get("/api/v1/dev/jobs", tags=["dev"])
async def dev_list_jobs(project: str = "", limit: int = 50,
                        api_key: str = Security(verify_key)):
    """The job history, newest first — brief replies, since the phone polls
    this while something is running. `/jobs/{id}` has each one whole."""
    return dev_jobs.JOBS.list(project, max(1, min(limit, dev_store.HISTORY_MAX)))


@app.get("/api/v1/dev/jobs/{job_id}", tags=["dev"])
async def dev_job_status(job_id: str, api_key: str = Security(verify_key)):
    """One job on its own: state (queued → position, running → progress,
    finished → the full reply or the error), the notes it was filed with,
    the exact prompt the agent received, and the follow-ups filed on it."""
    job = dev_jobs.JOBS.detail(job_id)
    if job is None:
        raise HTTPException(status_code=404, detail="unknown job")
    return job


@app.post("/api/v1/dev/jobs/{job_id}/followup", status_code=202, tags=["dev"])
async def dev_job_followup(job_id: str, payload: Dict[str, Any],
                           api_key: str = Security(verify_key)):
    """A message about a job. While it is still queued this becomes one more
    note for the same run; afterwards it is a new job that continues the
    job's session — so it waits for a running job to finish its current turn.

    Body: {"text": "…", "app_version": "2026.12.22", "app_package": "com.example.tail",
           "request_id": "<the phone item's id>",
           "images": [{name, data: base64}, …]} — a retried request_id is
    answered with the job it already made, and no queued job gets a note twice.
    """
    if dev_jobs.JOBS.status(job_id) is None:
        raise HTTPException(status_code=404, detail="unknown job")
    try:
        job = dev_jobs.JOBS.followup(
            job_id, payload.get("text"),
            {"app_version": payload.get("app_version") or payload.get("appVersion"),
             "app_package": payload.get("app_package") or payload.get("appPackage"),
             "request_id": payload.get("request_id") or payload.get("requestId")},
            payload.get("images"))
    except dev_jobs.Rejected as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    except dev_jobs.Unavailable as exc:
        raise HTTPException(status_code=503, detail=str(exc))
    dashboard.note("phone", "dev_job",
                   f"Follow-up on OpenCode job {job_id}: {job['title'][:60]}",
                   {"job": job["id"], "parent": job_id})
    return job


@app.post("/api/v1/dev/jobs/{job_id}/cancel", tags=["dev"])
async def dev_job_cancel(job_id: str, api_key: str = Security(verify_key)):
    """Stop a queued or running job. A running one is stopped and reported
    `cancelled` a moment later; a finished one is left alone (400)."""
    if dev_jobs.JOBS.status(job_id) is None:
        raise HTTPException(status_code=404, detail="unknown job")
    try:
        return dev_jobs.JOBS.cancel(job_id)
    except dev_jobs.Rejected as exc:
        raise HTTPException(status_code=400, detail=str(exc))


@app.get("/api/v1/dev/jobs/{job_id}/delete", tags=["dev"])
def dev_job_delete_preview(job_id: str, api_key: str = Security(verify_key)):
    """What deleting a finished job's record would do, for the phone to show
    before it asks: `can_delete` with a `reason` when it cannot (it is still
    running); `can_revert` with a `revert_reason` when its changes cannot be
    put back (no snapshot, committed, later jobs lie on top of it); and the
    `files` that would go back to the pre-job snapshot — the first 40, with
    `more` counting the rest — which is the job's work and anything changed
    since. 404 for an unknown job."""
    view = dev_jobs.JOBS.delete_preview(job_id)
    if view is None:
        raise HTTPException(status_code=404, detail="unknown job")
    return view


@app.delete("/api/v1/dev/jobs/{job_id}", tags=["dev"])
def dev_job_delete(job_id: str, revert: bool = False, api_key: str = Security(verify_key)):
    """Delete a finished job's record, and those of the follow-ups and
    approvals filed on it. With `?revert=true` the working tree is first put
    back to the job's pre-job snapshot — every file that differs from it,
    the job's work and anything changed since — and nothing is deleted when
    that fails. 400 when it cannot be done, with the preview's reason; 404
    for an unknown job."""
    try:
        answer = dev_jobs.JOBS.delete(job_id, revert)
    except dev_jobs.Rejected as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    dashboard.note("phone", "dev_job",
                   f"Deleted OpenCode job {job_id}" + (" and reverted its changes" if revert else ""),
                   {"job": job_id, "reverted": answer["reverted"]})
    return answer


@app.get("/api/v1/dev/jobs/{job_id}/approve", tags=["dev"])
def dev_job_approve_preview(job_id: str, api_key: str = Security(verify_key)):
    """What approving a finished job would commit and push, for the phone to
    show before it asks.

    `files` are the changes since the snapshot taken before the job started
    — the first 300, with `more` counting the rest — and `jobs` the finished
    jobs the approval covers (every unapproved one of that project). With
    them the branch, its upstream, how many commits are not on the remote
    yet (`unpushed`), and `pushed only` being all that is left when nothing
    is pending. `can_approve` is false with a `reason` when it cannot be
    done: the checkout is not a git repository, changes of the user's own
    are staged, the remote has moved ahead, another job is still running.
    `warnings` are things to know that do not stop it. 404 for an unknown
    job. Asks the remote, so it can take a few seconds.
    """
    view = dev_jobs.JOBS.approve_preview(job_id)
    if view is None:
        raise HTTPException(status_code=404, detail="unknown job")
    return view


@app.post("/api/v1/dev/jobs/{job_id}/approve", status_code=202, tags=["dev"])
def dev_job_approve(job_id: str, payload: Dict[str, Any], api_key: str = Security(verify_key)):
    """Approve a finished job: its work is committed and pushed, by OpenCode.

    Queues a job of a new kind, `commit`, whose parent is the job approved.
    The bridge stages exactly the changes since that job's pre-job snapshot
    — never anything else the user has not committed — and an OpenCode run
    that can do nothing but read and run `git commit` and `git push` writes
    the message, commits, and pushes to the branch's upstream. The covered
    jobs then carry `approved` (the commit job's id and the sha); the commit
    job's own page shows what git reported afterwards (`commit`).

    Body: {"request_id": "<the phone item's id>", "note": "optional,
    goes to the agent writing the message", "app_version": …,
    "app_package": …}. A retried request_id is answered with the job it
    already made, and a second approval while that job waits is answered
    with it too, so one approval is one commit job. 400 when it cannot be
    done, with the preview's reason; 404 for an unknown job.
    """
    if dev_jobs.JOBS.status(job_id) is None:
        raise HTTPException(status_code=404, detail="unknown job")
    try:
        job = dev_jobs.JOBS.approve(
            job_id, payload.get("note") if payload.get("note") is not None else payload.get("text"),
            {"app_version": payload.get("app_version") or payload.get("appVersion"),
             "app_package": payload.get("app_package") or payload.get("appPackage"),
             "request_id": payload.get("request_id") or payload.get("requestId")})
    except dev_jobs.Rejected as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    dashboard.note("phone", "dev_job",
                   f"Approved OpenCode job {job_id}: {job['title'][:60]}",
                   {"job": job["id"], "parent": job_id})
    return job


@app.post("/api/v1/dev/jobs/{job_id}/commit", status_code=202, tags=["dev"])
def dev_job_commit(job_id: str, api_key: str = Security(verify_key)):
    """Commit a finished job's work again, on this machine — nothing pushed.

    A job commits itself when it ends, through a commit job of its own
    (dev_autocommit.py). When that run failed — an agent that is refused a
    command stops, and the work stayed staged — this files it again, by the
    job's id or the failed commit job's. The commit job goes ahead of the
    jobs waiting on the project. 400 with the job's reason when there is
    nothing to commit or it cannot be; 404 for an unknown job.
    """
    try:
        job = dev_jobs.JOBS.recommit(job_id)
    except dev_jobs.Rejected as exc:
        code = 404 if str(exc).startswith("unknown job") else 400
        raise HTTPException(status_code=code, detail=str(exc))
    dashboard.note("laptop", "dev_job",
                   f"Filed the commit of a finished job again: {job['title'][:60]}", {"job": job["id"]})
    return job


@app.get("/api/v1/dev/projects", tags=["dev"])
async def dev_projects_view(api_key: str = Security(verify_key)):
    """The projects this bridge runs jobs for — each with the Android apps
    that lead to it, and what is running or waiting on it — plus the Gradle
    projects found on this machine that have no registry entry yet. The
    phone's dev popup shows the latter when a new app is long-pressed."""
    return dev_jobs.JOBS.projects_view()


@app.post("/api/v1/dev/projects/link", tags=["dev"])
async def dev_projects_link(payload: Dict[str, Any], api_key: str = Security(verify_key)):
    """Make an Android app lead to a project.

    Body: {"package": "com.example.pack", "project": "pack"}
    or    {"package": "com.example.pack", "directory": "/home/me/Projects/pack"}
    A directory is accepted only if it is one of the discovered candidates;
    it is registered under its folder name with the default definition of
    done, which can then be edited in dev_projects.json. Returns the whole
    registry view, so one call is enough for the phone.
    """
    try:
        project = dev_jobs.REGISTRY.link(
            str(payload.get("package") or ""), payload.get("project"), payload.get("directory"))
    except dev_projects.LinkError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    dashboard.note("phone", "dev_project",
                   f"Linked an Android app to project {project.name}: "
                   f"{', '.join(project.packages)}", {"project": project.name})
    return dev_jobs.JOBS.projects_view()


@app.delete("/api/v1/dev/projects/link/{package}", tags=["dev"])
async def dev_projects_unlink(package: str, api_key: str = Security(verify_key)):
    """The app opens Quick Capture again. 404 when it was not linked."""
    try:
        if not dev_jobs.REGISTRY.unlink(package):
            raise HTTPException(status_code=404, detail="that app is not linked")
    except dev_projects.LinkError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    dashboard.note("phone", "dev_project", f"Unlinked an Android app: {package}")
    return dev_jobs.JOBS.projects_view()


@app.get("/api/v1/pc_widget/today", tags=["pc_widget"])
def pc_widget_get_today(api_key: str = Security(verify_key)):
    """Today's raw slot values the phone last pushed (empty until it does)."""
    return _pc_widget_read(PC_WIDGET_TODAY_PATH) or {
        "version": 1, "date": None, "updated_at": None, "values": {}}


@app.post("/api/v1/pc_widget/today", tags=["pc_widget"])
def pc_widget_set_today(payload: Dict[str, Any], api_key: str = Security(verify_key)):
    """Phone pushes today's raw values for the widget's habits (and their
    minutes:/secondary_value* slots), so the PC widget colours its squares
    from the bridge instead of the Syncthing-synced habitsdb."""
    date = payload.get("date")
    if not isinstance(date, str) or len(date) != 10:
        raise HTTPException(status_code=400, detail="body needs a 'date' (YYYY-MM-DD)")
    raw = payload.get("values")
    if not isinstance(raw, dict):
        raise HTTPException(status_code=400, detail="body must contain a 'values' object")
    values = {}
    for slot, v in raw.items():
        if (isinstance(slot, str) and slot and not isinstance(v, bool)
                and isinstance(v, (int, float))):
            values[slot] = v
    body = {
        "version": 1,
        "date": date,
        "updated_at": datetime.now().isoformat(timespec="seconds"),
        "values": values,
    }
    _pc_widget_write(PC_WIDGET_TODAY_PATH, body)
    return {"ok": True, "count": len(values)}


@app.post("/api/v1/pc_widget/event", tags=["pc_widget"])
async def pc_widget_add_event(payload: Dict[str, Any], api_key: str = Security(verify_key)):
    """PC widget appends one habit event; the bridge assigns its id.

    (async so it can wake the pc_widget/events/wait long-pollers on the
    event loop — the file writes it does are tiny and local.)
    """
    event = _pc_widget_queue_event(payload, actor="pc")
    return {"ok": True, "id": event["id"]}


@app.get("/api/v1/pc_widget/events", tags=["pc_widget"])
def pc_widget_get_events(api_key: str = Security(verify_key)):
    """Phone pulls every event not yet acked (acks prune, so this is the queue)."""
    # One read for both fields: a second read could race an ack/relay prune
    # and report a count that disagrees with the list.
    events = _pc_widget_pending_events()
    return {"version": 1, "events": events, "count": len(events)}


@app.get("/api/v1/pc_widget/events/wait", tags=["pc_widget"])
async def pc_widget_wait_events(timeout: int = 50, api_key: str = Security(verify_key)):
    """
    Long-poll variant of GET /pc_widget/events for the phone's bubble
    service: returns pending events at once, or holds the request open
    until one is queued (or `timeout` s pass, capped at 120). The phone
    re-issues the call immediately, so a PC-side timer stop is picked up
    ~instantly instead of on the next fixed poll.
    """
    # clear() BEFORE reading: an event queued between the two still wakes
    # the wait below — no lost wakeups.
    PC_WIDGET_EVENT_SIGNAL.clear()
    events = _pc_widget_pending_events()
    if not events:
        try:
            await asyncio.wait_for(
                PC_WIDGET_EVENT_SIGNAL.wait(),
                timeout=max(1, min(int(timeout), 120)))
        except asyncio.TimeoutError:
            pass
        events = _pc_widget_pending_events()
    return {"version": 1, "events": events, "count": len(events)}


@app.post("/api/v1/pc_widget/acks", tags=["pc_widget"])
def pc_widget_acks(payload: Dict[str, Any], api_key: str = Security(verify_key)):
    """Phone confirms applied events; the bridge removes them from the queue.

    On the remote bridge the ids also enter the ack ring, which the laptop
    drains (peer_sync) so its own queue prunes even though the phone acked
    the server — and so a later replicated snapshot never re-serves them."""
    processed = payload.get("processed")
    if not isinstance(processed, list):
        raise HTTPException(status_code=400, detail="body must contain a 'processed' list")
    acked = {p for p in processed if isinstance(p, str)}
    _pc_widget_apply_acks(acked, "")
    remaining = len(_pc_widget_pending_events())
    logger.info(f"pc_widget acks: {len(acked)} ids, {remaining} still queued")
    if _ack_ring is not None:
        peer_sync.record_acks(_ack_ring, acked)
    return {"ok": True, "remaining": remaining}


# ── Bridge → bridge replication (laptop → remote server) ─────────────────────
# On the remote role this mounts the ingest route (replicated movie cache +
# PC-widget queue) and the ack-relay long-poll the laptop drains. On the
# full role the routes exist too but the ingest refuses (403) — replication
# is strictly laptop → server. See peer_sync.py for the protocol.

_ack_ring = peer_sync.install(
    app,
    verify_key=verify_key,
    role=dashboard.ROLE,
    events_path=PC_WIDGET_EVENTS_PATH,
    write_events=lambda events, updated_at: _pc_widget_write(PC_WIDGET_EVENTS_PATH, {
        "version": 1, "updated_at": updated_at, "events": events,
    }),
    movie_cache_path=Path(_movies_module.CACHE_FILE),
    on_new_events=lambda: PC_WIDGET_EVENT_SIGNAL.set(),
    note=dashboard.note,
)


# ── Paperclip timeline (paperclip_journals share ingest) ──────────────────────
#
# The phone shares articles/text via PaperclipShareActivity → POST submit.
# Items accumulate here until the paperclip_journals backend drains them via
# /pending + /acks (same queue discipline as pc_widget events).

PAPERCLIP_PENDING_PATH = PC_WIDGET_STATE_DIR / "paperclip_pending.jsonl"
PAPERCLIP_MAX_QUEUE = int(os.environ.get("PAPERCLIP_MAX_QUEUE", "500"))
PAPERCLIP_MAX_TEXT = 64 * 1024  # 64 KB clamp on shared text


def _paperclip_read() -> list:
    try:
        with open(PAPERCLIP_PENDING_PATH, "r", encoding="utf-8") as f:
            items = [json.loads(line) for line in f if line.strip()]
        return [i for i in items if isinstance(i, dict)]
    except (OSError, ValueError):
        return []


def _paperclip_write(items: list) -> None:
    PAPERCLIP_PENDING_PATH.parent.mkdir(parents=True, exist_ok=True)
    tmp = PAPERCLIP_PENDING_PATH.with_suffix(".jsonl.tmp")
    with open(tmp, "w", encoding="utf-8") as f:
        for item in items:
            f.write(json.dumps(item, ensure_ascii=False) + "\n")
    tmp.replace(PAPERCLIP_PENDING_PATH)


@app.post("/api/v1/paperclip/submit", tags=["paperclip"])
async def paperclip_submit(request: Request, api_key: str = Security(verify_key)):
    """Phone (or PC) pushes a shared article/text for the AI-takeover timeline."""
    try:
        payload = await request.json()
    except Exception:  # noqa: BLE001
        raise HTTPException(status_code=400, detail="invalid JSON body")
    if not isinstance(payload, dict):
        raise HTTPException(status_code=400, detail="body must be a JSON object")

    url = str(payload.get("url") or "").strip()
    text = str(payload.get("text") or "")[:PAPERCLIP_MAX_TEXT]
    title = str(payload.get("title") or "").strip()[:500]
    shared_at = str(payload.get("shared_at") or "")

    if not url and not text.strip():
        raise HTTPException(status_code=400, detail="'url' or 'text' is required")

    item = {
        "id": f"pc_{datetime.now().strftime('%Y%m%d%H%M%S')}_{uuid.uuid4().hex[:8]}",
        "url": url or None,
        "title": title or None,
        "text": text or None,
        "shared_at": shared_at or datetime.now().isoformat(timespec="seconds"),
        "received_at": datetime.now().isoformat(timespec="seconds"),
        "source": str(payload.get("source") or "tail_android"),
    }

    items = _paperclip_read()
    items.append(item)  # append at the end → oldest-first file order
    _paperclip_write(items[-PAPERCLIP_MAX_QUEUE:])

    logger.info(f"paperclip submit: {item['id']} url={bool(url)} text={len(text)}ch "
                f"queue={len(items)}")
    dashboard.note("phone", "paperclip_submit",
                   f"Paperclip share queued ({'url' if url else 'text'}, "
                   f"{len(items)} pending)")
    return {"id": item["id"], "queued": True, "queue_depth": min(len(items), PAPERCLIP_MAX_QUEUE)}


@app.get("/api/v1/paperclip/pending", tags=["paperclip"])
def paperclip_pending(limit: int = 100, api_key: str = Security(verify_key)):
    """paperclip_journals backend: un-acked items, oldest first (does NOT ack)."""
    items = _paperclip_read()[:max(1, min(limit, PAPERCLIP_MAX_QUEUE))]
    return {"items": items, "remaining": len(_paperclip_read())}


@app.post("/api/v1/paperclip/acks", tags=["paperclip"])
def paperclip_acks(payload: Dict[str, Any], api_key: str = Security(verify_key)):
    """paperclip_journals backend: processed item ids; removes them from the queue."""
    processed = payload.get("ids")
    if not isinstance(processed, list):
        raise HTTPException(status_code=400, detail="body must contain an 'ids' list")
    acked = {i for i in processed if isinstance(i, str)}
    items = _paperclip_read()
    remaining = [i for i in items if i.get("id") not in acked]
    if len(remaining) != len(items):
        _paperclip_write(remaining)
    logger.info(f"paperclip acks: {len(acked)} ids, {len(remaining)} still queued")
    return {"ok": True, "remaining": len(remaining)}


@app.get("/api/v1/paperclip/health", tags=["paperclip"])
def paperclip_health(api_key: str = Security(verify_key)):
    depth = len(_paperclip_read())
    return {"status": "ok", "queue_depth": depth, "max_queue": PAPERCLIP_MAX_QUEUE}


# ── Chess analysis (Tail-owned Stockfish service) ─────────────────────────────
#
# Fully standalone: the bridge runs its own Stockfish analysis (python-chess),
# cached in a local SQLite registry keyed by canonical game_id. The Tail
# bundle needs no chess-coach installation. As a courtesy, every fresh
# analysis is pushed best-effort to chess-coach's /ingest endpoint (when it
# happens to be running) so chess-coach never re-analyses those games.

try:
    from chess_analysis import get_service as _chess_analysis_service
except Exception as _exc:  # python-chess or stockfish missing → phone falls back
    _chess_analysis_import_error = str(_exc)

    def _chess_analysis_service():
        raise HTTPException(
            status_code=503,
            detail=f"chess analysis unavailable: {_chess_analysis_import_error}",
        )


@app.get("/api/v1/chess_analysis/status", tags=["chess_analysis"])
def chess_analysis_status(api_key: str = Security(verify_key)):
    """Tail-owned analysis service status (cache size, engine, busy flag)."""
    return _chess_analysis_service().status()


_V4_PROFILE_PATH = os.path.join(
    os.path.dirname(os.path.abspath(__file__)), "data", "chess_readiness_v4_profile.json"
)


@app.get("/api/v1/chess_analysis/v4_profile", tags=["chess_analysis"])
def chess_v4_profile(api_key: str = Security(verify_key)):
    """Serves the Phase 2 v4 readiness profile built by chess-coach's
    build_v4_profile.py (personal, data-derived audit thresholds). 404 until
    the desktop has produced one — the phone then falls back to v3 constants."""
    if not os.path.isfile(_V4_PROFILE_PATH):
        raise HTTPException(status_code=404, detail="v4 profile not built yet")
    with open(_V4_PROFILE_PATH) as f:
        return json.load(f)


# POST alias — the phone's BridgeClient only implements POST.
@app.post("/api/v1/chess_analysis/v4_profile", tags=["chess_analysis"])
def chess_v4_profile_post(api_key: str = Security(verify_key)):
    return chess_v4_profile(api_key)


_V4_RECS_PATH = os.path.join(
    os.path.dirname(os.path.abspath(__file__)), "data", "v4_recommendations.jsonl"
)


@app.post("/api/v1/chess_analysis/v4_report", tags=["chess_analysis"])
def chess_v4_report(payload: Dict[str, Any], api_key: str = Security(verify_key)):
    """Appends one v4 post-game recommendation record (the phone's full
    decision telemetry) to the JSONL log the chess-coach tray's V4
    Recommendation History viewer reads. Fire-and-forget from the phone."""
    if not isinstance(payload, dict) or not payload:
        raise HTTPException(status_code=400, detail="body must be a JSON object")
    line = json.dumps(payload, ensure_ascii=False) + "\n"
    os.makedirs(os.path.dirname(_V4_RECS_PATH), exist_ok=True)
    with open(_V4_RECS_PATH, "a") as f:
        f.write(line)
    dashboard.note("phone", "chess_v4_report",
                   "v4 audit recorded: " + str(payload.get("verdict", "?")) +
                   " (" + str(payload.get("reason", "?")) + ")")
    return {"ok": True}


@app.post("/api/v1/chess_analysis/analyze", tags=["chess_analysis"])
def chess_analysis_analyze(payload: Dict[str, Any], api_key: str = Security(verify_key)):
    """Analyse a PGN with local Stockfish. Returns per-side blunder/ACPL stats.

    Body: {pgn: str, game_id?: str, username?: str, depth?: int}
    Dedup via the SQLite registry — a cached game returns instantly, a new
    one runs live analysis (seconds). Blocking call; FastAPI runs it in the
    threadpool.
    """
    pgn = payload.get("pgn")
    if not isinstance(pgn, str) or not pgn.strip():
        raise HTTPException(status_code=400, detail="body must contain a 'pgn' string")
    service = _chess_analysis_service()
    try:
        result = service.analyze(
            pgn_text=pgn,
            game_id=str(payload.get("game_id") or ""),
            username=str(payload.get("username") or ""),
            depth=payload.get("depth"),
        )
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    except FileNotFoundError:
        service.note_failure("stockfish binary not found")
        raise HTTPException(status_code=503, detail="stockfish binary not found")
    except Exception as exc:
        service.note_failure(f"analysis failed: {exc}")
        raise HTTPException(status_code=500, detail=f"analysis failed: {exc}")
    if not result.get("cached"):
        dashboard.note("phone", "chess_analyzed",
                       f"Stockfish analysed {result.get('game_id') or 'game'} "
                       f"(depth {result.get('depth')}, "
                       f"{result.get('engine_ms')} ms)")
    return result


# ── Dashboard (read-only PC status UI) ────────────────────────────────────────
# Serves static/dashboard.html at "/" and exposes GET /api/v1/dashboard —
# one aggregated snapshot (clients, sources, widget config/queue, chess,
# history, live activity). Informational only; no controls.

dashboard.install(
    app,
    version=app.version,
    get_sources=lambda: _sources,
    get_pending_events=_pc_widget_pending_events,
    config_path=PC_WIDGET_CONFIG_PATH,
    chess_service=lambda: _chess_analysis_service(),
    queue_event=lambda payload: _pc_widget_queue_event(payload, actor="dashboard"),
    edit_pending=_pc_widget_edit_pending,
    delete_pending=_pc_widget_delete_pending,
    verify_key=verify_key,
)


if __name__ == "__main__":
    import uvicorn
    port = int(os.environ.get("TAIL_BRIDGE_PORT", "8001"))
    # Loopback only: tailscale serve owns the tailscale-IP sockets for this
    # port and forwards tailnet traffic to 127.0.0.1. Binding 0.0.0.0 dies
    # with EADDRINUSE against the root tailscaled process.
    uvicorn.run(app, host="127.0.0.1", port=port)


# ── TailCue cues (predictive warnings) ───────────────────────────────────────

from sources import tailcue as _tailcue  # noqa: E402


@app.post("/api/v1/tailcue/cues", tags=["tailcue"])
def tailcue_enqueue(payload: Dict[str, Any], api_key: str = Security(verify_key)):
    """TailCue (PC) enqueues cues for the phone. Deduped by cue id."""
    cues = payload.get("cues")
    if not isinstance(cues, list):
        raise HTTPException(status_code=400, detail="'cues' list required")
    added = _tailcue.enqueue_cues(cues)
    return {"ok": True, "added": added}


@app.get("/api/v1/tailcue/cues/pending", tags=["tailcue"])
def tailcue_pending(limit: int = 20, api_key: str = Security(verify_key)):
    """Phone: cues not yet acknowledged, oldest first."""
    return {"cues": _tailcue.pending_cues(limit)}


@app.post("/api/v1/tailcue/cues/{cid}/ack", tags=["tailcue"])
def tailcue_ack(cid: str, api_key: str = Security(verify_key)):
    ok = _tailcue.ack_cue(cid)
    if not ok:
        raise HTTPException(status_code=404, detail="unknown or already-acked cue")
    return {"ok": True}


@app.post("/api/v1/tailcue/cues/{cid}/feedback", tags=["tailcue"])
async def tailcue_feedback(cid: str, request: Request, api_key: str = Security(verify_key)):
    """Phone: 👍/👎 (rating ±1) with optional note for a cue."""
    try:
        body = await request.json()
    except Exception:  # noqa: BLE001
        body = {}
    rating = int(body.get("rating", 0))
    comment = str(body.get("comment", "") or "")
    ok = _tailcue.add_feedback(cid, rating, comment)
    if not ok:
        raise HTTPException(status_code=404, detail="unknown cue")
    return {"ok": True}


@app.get("/api/v1/tailcue/cues/feedback", tags=["tailcue"])
def tailcue_take_feedback(take: int = 50, api_key: str = Security(verify_key)):
    """TailCue: consume unconsumed feedback items (marks them consumed)."""
    return {"feedback": _tailcue.take_feedback(take)}


# ── Hoot nutrition export (Tail Bridge relay into TailCue) ──────────────────

# Where the relay writes the export so TailCue's ingest_hoot() finds it —
# the same Syncthing folder Hoot's own SAF export used (HOOT_EXPORT_DIR in
# TailCue's config; identical default).
HOOT_RELAY_DIR = os.environ.get("HOOT_EXPORT_DIR", "/home/twain/habitsdb")


@app.post("/api/v1/hoot/export", tags=["hoot"])
async def hoot_export_push(request: Request, api_key: str = Security(verify_key)):
    """Hoot pushes its daily TailCue export JSON through the bridge.

    The body is stored verbatim as hoot_auto_export_YYYY-MM-DD.json (date
    taken from the payload's generated_at, else today) in HOOT_RELAY_DIR,
    exactly where TailCue's ingest_hoot() looks. The phone-side toggle
    needs no folder configuration — the bridge owns the destination.
    """
    raw = await request.body()
    if not raw:
        raise HTTPException(status_code=400, detail="empty body")
    try:
        payload = json.loads(raw)
        if not isinstance(payload, dict):
            raise ValueError("not an object")
    except ValueError as e:
        raise HTTPException(status_code=400, detail=f"invalid JSON: {e}")

    day = str(payload.get("generated_at") or "")[:10]
    try:
        datetime.strptime(day, "%Y-%m-%d")
    except ValueError:
        day = datetime.now().strftime("%Y-%m-%d")

    out_dir = Path(HOOT_RELAY_DIR)
    out_dir.mkdir(parents=True, exist_ok=True)
    target = out_dir / f"hoot_auto_export_{day}.json"
    tmp = target.with_suffix(".json.tmp")
    tmp.write_bytes(raw)
    tmp.replace(target)
    logging.getLogger("tail_bridge.hoot").info(
        "Hoot export relayed: %s (%d bytes)", target.name, len(raw))
    return {"ok": True, "file": target.name}
