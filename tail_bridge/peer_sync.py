#!/usr/bin/env python3
"""
Bridge ↔ bridge replication — laptop ("full" role) → always-on server
("remote" role).

The laptop is the ORIGIN of PC-local data (the movie watch history and the
PC bubble widget's habit events) but it is not always on, while the phone
needs that data at any time. So the laptop bridge mirrors it to the server:

    laptop bridge ──POST /api/v1/peer/replicate──▶  server bridge
                   (one full snapshot per store, on every change)

    laptop bridge ◀──GET  /api/v1/peer/acks────────  server bridge
                   (long-poll: event ids the phone acked ON THE SERVER)

Only a `full`-role bridge ever pushes and only a `remote`-role bridge
accepts a replica, so a snapshot can never ping-pong between the two.

## Why snapshots + an ack ring

Each store is pushed as a whole-file snapshot (they are small and rewritten
atomically), which makes in-place edits and deletions of still-pending
widget events propagate exactly. The server keeps a bounded ring of the
event ids the phone acked *there*: every incoming snapshot is filtered
through it, so an event the phone already applied can never be re-served
just because the laptop was off when it was acked and still lists it. The
laptop pulls that ring (long-poll) and prunes its own queue, so the laptop
dashboard's "pending" state stays accurate without the phone ever having to
reach the laptop.

    ══════════ laptop ══════════          ══════════ server ══════════
    queue L ── snapshot (L − acks) ──▶  replica V ──▶ phone applies, acks V
      ▲                                                       │
      └──────────── ack ids (long-poll) ◀──────── ack ring ◀──┘
"""

from __future__ import annotations

import asyncio
import contextlib
import gzip
import json
import logging
import os
import threading
import urllib.error
import urllib.request
from datetime import datetime
from pathlib import Path
from typing import Any, Callable, Dict, List, NamedTuple, Optional

# Module-level (not inside install()): with `from __future__ import
# annotations` FastAPI resolves the string annotations of the routes below
# against this module's globals — a function-local `Request` import would
# make it fall back to treating the request as a query parameter (HTTP 422).
from fastapi import HTTPException, Request, Security

logger = logging.getLogger("tail_bridge.peer")

STATE_DIR = Path.home() / ".config" / "tail_bridge"
ACKS_PATH = STATE_DIR / "pc_habit_acks.json"
ACK_RING_MAX = 2000          # ≥ 4× the bridge's 500-event queue cap

KIND_EVENTS = "pc_widget_events"
KIND_MOVIES = "movie_cache"

# All replication traffic carries this UA family so the receiving dashboard's
# activity middleware files it as "peer_bridge" rather than "phone".
PEER_UA_PREFIX = "tail-bridge-peer-"
REPLICATE_UA = PEER_UA_PREFIX + "replicate"
ACKS_UA = PEER_UA_PREFIX + "acks"


def _ts(value: Any) -> str:
    return value if isinstance(value, str) else ""


def read_json(path: Path) -> Dict[str, Any]:
    try:
        with open(path, "r", encoding="utf-8") as f:
            doc = json.load(f)
        return doc if isinstance(doc, dict) else {}
    except (OSError, ValueError):
        return {}


def atomic_write_json(path: Path, doc: Dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(doc, f, indent=2, ensure_ascii=False)
    os.replace(tmp, path)


# ── ack ring (kept by the bridge the PHONE acked on) ─────────────────────────

class AckRing:
    """Bounded, persisted log of PC-event ids the phone acked on this bridge.

    Entries are ``(seq, id)`` with a monotonically increasing ``seq`` so a
    peer can ask "what is new since N" (the long-poll route below).
    """

    def __init__(self, path: Path = ACKS_PATH, capacity: int = ACK_RING_MAX):
        self._path = path
        self._capacity = capacity
        self._lock = threading.Lock()
        self._seq = 0
        self._entries: List[List[Any]] = []     # [[seq, id], …] oldest-first
        self._ids: set = set()
        self._load()

    def _load(self) -> None:
        try:
            with open(self._path, "r", encoding="utf-8") as f:
                doc = json.load(f)
        except (OSError, ValueError):
            return
        entries = doc.get("acks") if isinstance(doc, dict) else None
        if not isinstance(entries, list):
            return
        self._entries = [e for e in entries
                         if isinstance(e, list) and len(e) == 2
                         and isinstance(e[0], int) and isinstance(e[1], str)]
        self._entries = self._entries[-self._capacity:]
        self._ids = {e[1] for e in self._entries}
        self._seq = self._entries[-1][0] if self._entries else 0

    def _persist_locked(self) -> None:
        try:
            atomic_write_json(self._path,
                              {"version": 1, "seq": self._seq, "acks": self._entries})
        except OSError as exc:
            logger.warning("ack ring persist failed: %s", exc)

    def record(self, ids) -> int:
        """Append the ids not already ringed; returns how many were new."""
        fresh = {i for i in ids if isinstance(i, str) and i} - self._ids
        if not fresh:
            return 0
        with self._lock:
            for i in fresh:
                if i in self._ids:
                    continue
                self._seq += 1
                self._entries.append([self._seq, i])
                self._ids.add(i)
            drop = len(self._entries) - self._capacity
            if drop > 0:
                for _seq, gone in self._entries[:drop]:
                    self._ids.discard(gone)
                del self._entries[:drop]
            self._persist_locked()
        return len(fresh)

    def ids(self) -> set:
        with self._lock:
            return set(self._ids)

    def after(self, seq: int) -> List[str]:
        with self._lock:
            return [i for s, i in self._entries if s > seq]

    @property
    def seq(self) -> int:
        return self._seq


# ── snapshot application (server side, pure) ─────────────────────────────────

def filter_events_snapshot(snapshot: Dict[str, Any], acked: set) -> List[Dict[str, Any]]:
    """Valid events from a replicated queue snapshot, minus already-acked ids."""
    raw = snapshot.get("events")
    if not isinstance(raw, list):
        return []
    return [e for e in raw if isinstance(e, dict) and e.get("id") not in acked]


def snapshot_is_stale(kind: str, incoming: Dict[str, Any],
                      stored: Optional[Dict[str, Any]]) -> bool:
    """True when [stored] is newer than [incoming] (per-store clock).

    `movie_cache` → ``metadata.last_updated`` (set by the watcher, ISO text,
    so plain string comparison orders correctly) — guards against an old
    periodic push landing after a fresh one. The event queue is always
    applied: it is the laptop's authoritative pending list and its pushes
    are serialised, so they can never arrive out of order.
    """
    if stored is None or kind != KIND_MOVIES:
        return False
    inc = _ts((incoming.get("metadata") or {}).get("last_updated"))
    have = _ts((stored.get("metadata") or {}).get("last_updated"))
    return bool(inc and have and inc < have)


# ── replicator (laptop side) ──────────────────────────────────────────────────

class ReplicatedStore(NamedTuple):
    kind: str
    path: Path


class PeerReplicator:
    """Pushes local stores to the peer whenever they change and drains the
    peer's ack ring into [on_acks].

    Two daemon threads. The *push* thread fingerprints (mtime_ns, size) each
    store every [POLL_SEC] and POSTs whatever differs from the last
    acknowledged version, so a failed push is retried on the next tick until
    the peer confirms it; [kick] wakes it at once. The *ack* thread keeps one
    long-poll request open to the peer at a time.
    """

    POLL_SEC = 2.0
    PUSH_TIMEOUT = 30.0          # the movie cache is ~1 MB JSON (~100 KB gz)
    ACK_WAIT_SEC = 50
    ACK_ERROR_SLEEP_SEC = 15.0

    def __init__(self,
                 peer_url: str,
                 token: str,
                 source_name: str,
                 stores: List[ReplicatedStore],
                 on_acks: Callable[[List[str]], None]):
        self._peer = peer_url.rstrip("/")
        self._token = token
        self._source = source_name
        self._stores = stores
        self._on_acks = on_acks
        self._wake = threading.Event()
        self._stop = threading.Event()
        self._pushed: Dict[str, Optional[tuple]] = {}   # kind → last acked fingerprint
        self._errors: Dict[str, str] = {}       # kind → last push error ("" = ok)
        self._ack_seq = 0
        self._acks_supported = True
        self._threads: List[threading.Thread] = []

    # ── public API ────────────────────────────────────────────────────────

    def start(self) -> None:
        if self._threads:
            return
        for target, name in ((self._push_loop, "peer-push"),
                             (self._ack_loop, "peer-acks")):
            t = threading.Thread(target=target, daemon=True, name=name)
            t.start()
            self._threads.append(t)
        logger.info("peer replication started → %s (%d store(s))",
                    self._peer, len(self._stores))

    def stop(self) -> None:
        self._stop.set()
        self._wake.set()

    def kick(self) -> None:
        """A local store just changed — push it now rather than on the next tick."""
        self._wake.set()

    @property
    def last_errors(self) -> Dict[str, str]:
        """Per-store last push error ("" = healthy) — for the dashboard."""
        return dict(self._errors)

    @property
    def ack_seq(self) -> int:
        return self._ack_seq

    # ── push side ─────────────────────────────────────────────────────────

    @staticmethod
    def _fingerprint(path: Path) -> Optional[tuple]:
        try:
            st = path.stat()
        except OSError:
            return None
        return (st.st_mtime_ns, st.st_size)

    def _push_loop(self) -> None:
        while not self._stop.is_set():
            try:
                for store in self._stores:
                    fp = self._fingerprint(store.path)
                    if fp is not None and fp != self._pushed.get(store.kind):
                        if self._push(store, fp):
                            self._pushed[store.kind] = fp
            except Exception as exc:  # noqa: BLE001 — the loop must never die
                logger.warning("peer push loop error: %s", exc)
            self._wake.wait(self.POLL_SEC)
            self._wake.clear()

    def _set_error(self, kind: str, msg: str) -> None:
        if self._errors.get(kind) != msg:
            self._errors[kind] = msg
            (logger.warning if msg else logger.info)(
                "peer replication %s: %s", kind, msg or "ok")

    def _push(self, store: ReplicatedStore, fp: tuple) -> bool:
        """POST one snapshot. True when the peer holds this version — or can
        never take it (403/404) — so it must not be retried."""
        try:
            payload = json.loads(store.path.read_bytes())
            if not isinstance(payload, dict):
                raise ValueError("snapshot is not a JSON object")
        except (OSError, ValueError) as exc:
            # Logged once per distinct message (via _set_error) and retried
            # on the next tick — the watcher rewrites its cache atomically,
            # so this only sticks around for a genuinely broken file.
            self._set_error(store.kind, f"cannot read snapshot ({exc})")
            return False
        updated_at = ""
        if store.kind == KIND_EVENTS:
            updated_at = _ts(payload.get("updated_at"))
        elif store.kind == KIND_MOVIES:
            updated_at = _ts((payload.get("metadata") or {}).get("last_updated"))
        body = gzip.compress(json.dumps({
            "kind": store.kind, "updated_at": updated_at,
            "source": self._source, "payload": payload,
        }).encode("utf-8"))
        req = urllib.request.Request(
            self._peer + "/api/v1/peer/replicate", data=body, method="POST",
            headers={"X-App-Auth": self._token,
                     "Content-Type": "application/json",
                     "Content-Encoding": "gzip",
                     "User-Agent": REPLICATE_UA})
        try:
            with urllib.request.urlopen(req, timeout=self.PUSH_TIMEOUT) as resp:
                json.loads(resp.read().decode("utf-8", "replace"))
            self._set_error(store.kind, "")
            return True
        except urllib.error.HTTPError as exc:
            if exc.code in (403, 404):
                # Peer is not a remote-role bridge (or predates the
                # endpoint): retrying can never succeed — stand down for
                # this version and say so once.
                self._set_error(store.kind, f"peer refused replica (HTTP {exc.code})")
                return True
            self._set_error(store.kind, f"HTTP {exc.code}")
            return False
        except (urllib.error.URLError, OSError, ValueError) as exc:
            self._set_error(store.kind, f"peer unreachable ({exc})")
            return False

    # ── ack side ──────────────────────────────────────────────────────────

    def _ack_loop(self) -> None:
        while not self._stop.is_set() and self._acks_supported:
            try:
                ids, seq, ok = self._pull_acks()
                if ok:
                    self._ack_seq = seq
                    if ids:
                        try:
                            self._on_acks(ids)
                        except Exception as exc:  # noqa: BLE001
                            logger.warning("relayed acks failed to apply: %s", exc)
                    continue
            except Exception as exc:  # noqa: BLE001 — the loop must never die
                # e.g. http.client.IncompleteRead when the long-poll's
                # connection is cut mid-body: not an OSError, so _pull_acks
                # does not swallow it — back off and pull again.
                logger.warning("peer ack loop error: %s", exc)
            self._stop.wait(self.ACK_ERROR_SLEEP_SEC)

    def _pull_acks(self):
        url = (f"{self._peer}/api/v1/peer/acks"
               f"?after={self._ack_seq}&wait={self.ACK_WAIT_SEC}")
        req = urllib.request.Request(
            url, headers={"X-App-Auth": self._token, "User-Agent": ACKS_UA})
        try:
            with urllib.request.urlopen(
                    req, timeout=self.ACK_WAIT_SEC + 15.0) as resp:
                doc = json.loads(resp.read().decode("utf-8", "replace"))
            return (list(doc.get("acks") or []), int(doc.get("seq") or 0), True)
        except urllib.error.HTTPError as exc:
            if exc.code == 404:          # peer predates the endpoint
                logger.warning("peer has no /api/v1/peer/acks — ack relay disabled")
                self._acks_supported = False
            return [], self._ack_seq, False
        except (urllib.error.URLError, OSError, ValueError):
            return [], self._ack_seq, False


def make_replicator(role: str, peer_url: str, token: str, source_name: str,
                    events_path: Path, movie_cache_path: Path,
                    on_acks: Callable[[List[str]], None]) -> Optional[PeerReplicator]:
    """The replicator exists only on a pushing bridge: role `full`, a peer
    URL configured and the shared token available. None anywhere else."""
    if role != "full" or not peer_url or not token:
        return None
    stores = [ReplicatedStore(KIND_EVENTS, events_path),
              ReplicatedStore(KIND_MOVIES, movie_cache_path)]
    return PeerReplicator(peer_url, token, source_name, stores, on_acks)


# ── long-poll wake-up ────────────────────────────────────────────────────────

# Set from the app lifespan. The ack-recording caller runs on a FastAPI
# worker thread, hence the thread-safe call_soon_threadsafe.
_loop: Optional[asyncio.AbstractEventLoop] = None
_acks_signal: Optional[asyncio.Event] = None


def attach_loop(loop: asyncio.AbstractEventLoop) -> None:
    """Called from the app lifespan with the loop long-polls wait on."""
    global _loop, _acks_signal
    _loop = loop
    _acks_signal = asyncio.Event()


def wake_ack_readers() -> None:
    if _loop is None or _acks_signal is None:
        return
    with contextlib.suppress(RuntimeError):      # loop already closed at shutdown
        _loop.call_soon_threadsafe(_acks_signal.set)


def record_acks(ring: AckRing, ids) -> int:
    """Record ids on [ring] and wake any long-polling peer. Returns new count."""
    n = ring.record(ids)
    if n:
        wake_ack_readers()
    return n


# ── routes ───────────────────────────────────────────────────────────────────

def install(app, *, verify_key, role: str,
            events_path: Path,
            write_events: Callable[[List[Dict[str, Any]], str], None],
            movie_cache_path: Path, on_new_events: Callable[[], None],
            note: Callable[[str, str, str], None]) -> AckRing:
    """Attach the replication ingest + ack-relay routes to the bridge app.

    Returns the bridge's ack ring — the caller's ``/pc_widget/acks`` handler
    records into it (via [record_acks]) so the relaying long-poll has
    something to serve.
    """
    ring = AckRing()

    @app.post("/api/v1/peer/replicate", tags=["peer"])
    async def peer_replicate(request: Request, api_key: str = Security(verify_key)):
        """Ingest one replicated store snapshot from the peer bridge.

        Body (may be gzip): ``{"kind": "pc_widget_events" | "movie_cache",
        "updated_at": "…", "source": "laptop", "payload": {…}}``. Only a
        `remote`-role bridge accepts replicas (403 otherwise) — replication
        is strictly laptop → server, never back.
        """
        if role != "remote":
            raise HTTPException(
                status_code=403, detail="this bridge does not accept replicas (role=full)")
        raw = await request.body()
        if "gzip" in (request.headers.get("content-encoding") or "").lower():
            try:
                raw = gzip.decompress(raw)
            except (OSError, ValueError) as e:
                raise HTTPException(status_code=400, detail=f"bad gzip body: {e}")
        try:
            doc = json.loads(raw)
        except (ValueError, UnicodeDecodeError) as e:
            raise HTTPException(status_code=400, detail=f"Payload is not valid JSON: {e}")
        if not isinstance(doc, dict) or not isinstance(doc.get("payload"), dict):
            raise HTTPException(status_code=400,
                                detail="'kind' and an object 'payload' are required")
        kind, payload = doc.get("kind"), doc["payload"]
        source = str(doc.get("source") or "peer")

        if kind == KIND_EVENTS:
            # Replace (not merge): the snapshot is the laptop's exact pending
            # list, so in-place edits and deletions propagate. Events the
            # phone already acked HERE stay pruned even while the laptop
            # still lists them (it was off when they were acked).
            before = {e.get("id") for e in read_json(events_path).get("events", [])
                      if isinstance(e, dict)}
            events = filter_events_snapshot(payload, ring.ids())
            write_events(events, _ts(doc.get("updated_at"))
                         or datetime.now().isoformat(timespec="seconds"))
            fresh = [e for e in events if e.get("id") not in before]
            if fresh:
                on_new_events()          # wake the phone's long-poll on this bridge
            note("peer_bridge", "replicated",
                 f"Replicated PC-widget queue from {source}: "
                 f"{len(events)} pending, {len(fresh)} new")
            return {"ok": True, "applied": True, "kind": kind,
                    "events": len(events), "new": len(fresh)}

        if kind == KIND_MOVIES:
            movies = payload.get("movies")
            if not isinstance(movies, list):
                raise HTTPException(status_code=400, detail="'movies' list required")
            stored = read_json(movie_cache_path)
            if snapshot_is_stale(kind, payload, stored):
                return {"ok": True, "applied": False, "kind": kind, "reason": "stale"}
            stored_movies = stored.get("movies")
            had = len(stored_movies) if isinstance(stored_movies, list) else 0
            meta = payload.setdefault("metadata", {})
            meta["replicated_at"] = datetime.now().isoformat(timespec="seconds")
            meta["replicated_from"] = source
            atomic_write_json(movie_cache_path, payload)
            if len(movies) != had:
                # The watcher rewrites its cache every poll while something is
                # playing (same entry, more minutes): only a replica that adds
                # or drops an entry is worth a dashboard history line.
                note("peer_bridge", "replicated",
                     f"Replicated movie cache from {source}: {len(movies)} entries")
            return {"ok": True, "applied": True, "kind": kind, "movies": len(movies)}

        raise HTTPException(status_code=400, detail=f"unknown replication kind: {kind!r}")

    @app.get("/api/v1/peer/acks", tags=["peer"])
    async def peer_acks(after: int = 0, wait: int = 0,
                        api_key: str = Security(verify_key)):
        """Event ids the phone acked on THIS bridge with seq > [after].

        Long-polls for up to [wait] seconds (capped 120) when there is
        nothing new — the laptop keeps one such request open instead of
        polling.
        """
        if _acks_signal is not None:
            # clear() BEFORE reading: an ack recorded between the two still
            # wakes the wait below — no lost wakeups.
            _acks_signal.clear()
        ids = ring.after(after)
        if not ids and wait > 0 and _acks_signal is not None:
            try:
                await asyncio.wait_for(_acks_signal.wait(),
                                       timeout=max(1, min(int(wait), 120)))
            except asyncio.TimeoutError:
                pass
            ids = ring.after(after)
        return {"seq": ring.seq, "acks": ids}

    return ring
