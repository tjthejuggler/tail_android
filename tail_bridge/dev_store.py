#!/usr/bin/env python3
"""The dev jobs and what the phone is told about them (the store of
dev_jobs.py, split out only for size).

One JSON file, rewritten whole on every change through a temp file and a
rename, so a crash mid-write can never leave it half-written. The file is
best-effort: a job is never failed over it. What it holds beyond the job
records is the pruning — a bounded history, and a shorter memory for the
pre-job snapshots, whose git refs are dropped through a callback so that
this module needs no git.
"""

from __future__ import annotations

import json
import logging
import threading
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Sequence

from dev_worker import CANCELLED, FAILED, FINISHED, QUEUED, RUNNING, now

log = logging.getLogger(__name__)

HISTORY_MAX = 200            # finished jobs kept in the store
SNAPSHOT_KEEP = 30           # newest jobs that keep their pre-job snapshot
REPLY_BRIEF_CHARS = 280      # the history list sends this much of a reply; the detail all
COMMIT_KIND = "commit"       # the job that commits and pushes an approved job's work


def _since(iso: Optional[str]) -> float:
    if not iso:
        return 0.0
    try:
        return max(0.0, time.time() - datetime.fromisoformat(iso).timestamp())
    except ValueError:
        return 0.0


def _between(start: Optional[str], end: Optional[str]) -> int:
    if not (start and end):
        return 0
    try:
        delta = datetime.fromisoformat(end) - datetime.fromisoformat(start)
    except ValueError:
        return 0
    return max(0, int(delta.total_seconds()))


def _brief(text: Optional[str]) -> Optional[str]:
    if text and len(text) > REPLY_BRIEF_CHARS:
        return text[:REPLY_BRIEF_CHARS].rstrip() + "…"
    return text


class JobStore:
    """The job list, persisted as one JSON file (tmp + rename, so a crash
    mid-write can never leave it half-written)."""

    def __init__(self, path: Path, on_snapshot_drop: Optional[Callable[[dict], None]] = None) -> None:
        self.path = path
        self._on_snapshot_drop = on_snapshot_drop
        self._lock = threading.RLock()
        self._jobs: List[dict] = []
        self._loaded = False
        self._progress_saved = 0.0

    def load(self) -> None:
        with self._lock:
            self._ensure()

    def _ensure(self) -> None:
        """Read the file once; a job left `running` by a dead bridge has failed."""
        if self._loaded:
            return
        self._loaded = True
        try:
            data = json.loads(self.path.read_text(encoding="utf-8"))
            self._jobs = [j for j in data.get("jobs", []) if isinstance(j, dict) and j.get("id")]
        except (OSError, ValueError, AttributeError):
            self._jobs = []
        for job in self._jobs:
            if job.get("state") == RUNNING:
                job.update(state=FAILED, finished=now(),
                           error="interrupted: the bridge restarted while this job was running")
        self._save()

    def _save(self) -> None:
        finished = [j for j in self._jobs if j.get("state") in FINISHED]
        for stale in finished[:max(0, len(finished) - HISTORY_MAX)]:
            self._drop_snapshot(stale)
            self._jobs.remove(stale)
        with_snapshot = [j for j in self._jobs if j.get("snapshot")]
        for stale in with_snapshot[:max(0, len(with_snapshot) - SNAPSHOT_KEEP)]:
            self._drop_snapshot(stale)
        try:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            tmp = self.path.with_suffix(".json.tmp")
            tmp.write_text(json.dumps({"version": 1, "jobs": self._jobs},
                                      indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
            tmp.replace(self.path)
        except OSError:
            pass  # the store is best-effort; never fail a job over it

    def _drop_snapshot(self, job: dict) -> None:
        """The job is leaving, or is too old to keep its safety net."""
        snap = job.get("snapshot")
        if not snap:
            return
        job["snapshot"] = None
        if self._on_snapshot_drop:
            try:
                self._on_snapshot_drop({**job, "snapshot": snap})
            except Exception as exc:  # a leftover ref is harmless; note it and move on
                log.warning("could not delete snapshot ref %s: %s", snap.get("ref"), exc)

    def create(self, project: str, title: str, notes: List[dict], meta: dict, prompt: str,
               kind: str = "job", parent_id: Optional[str] = None, auto: bool = False) -> dict:
        with self._lock:
            self._ensure()
            stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
            job = {"id": f"{stamp}-{uuid.uuid4().hex[:6]}", "project": project,
                   "title": title, "kind": kind, "parent_id": parent_id,
                   "state": QUEUED, "created": now(), "started": None,
                   "finished": None, "session": None, "reply": None, "error": None,
                   "progress": None, "snapshot": None, "meta": meta, "notes": notes,
                   "prompt": prompt}
            if auto:
                job["auto"] = True        # the bridge filed it: nobody asked from the phone
            self._jobs.append(job)
            self._save()
            return self._view(job)

    def append_note(self, job_id: str, note: dict, prompt: str) -> Optional[dict]:
        """A follow-up for a job that has not started: it simply becomes one
        more note. None when the job is gone or no longer queued.

        A note whose ``id`` is already there is left out: the phone retries a
        follow-up when the 202 never reached it, and must not add it twice."""
        with self._lock:
            job = self.record(job_id)
            if job is None or job.get("state") != QUEUED:
                return None
            notes = job.get("notes") or []
            if note.get("id") and any(n.get("id") == note["id"] for n in notes):
                log.info("follow-up %s is already on job %s", note["id"], job_id)
                return self._view(job)
            job["notes"] = notes + [note]
            job["prompt"] = prompt
            self._save()
            return self._view(job)

    def begin(self, job_id: str) -> bool:
        """Queued → running. False when the job was cancelled while waiting."""
        with self._lock:
            job = self.record(job_id)
            if job is None or job.get("state") != QUEUED:
                return False
            job.update(state=RUNNING, started=now(), progress={"tools": 0, "last": None})
            self._save()
            return True

    def cancel_if_queued(self, job_id: str) -> Optional[dict]:
        """Cancelled at once — but only if it has not begun. Checking and
        changing happen under one lock, so a job the worker is beginning at
        this very moment is left `running` (and returns None) for the caller
        to interrupt instead; a cancel must never be overwritten by the run."""
        with self._lock:
            job = self.record(job_id)
            if job is None or job.get("state") != QUEUED:
                return None
            job.update(state=CANCELLED, finished=now(), error="cancelled before it started")
            self._save()
            return self._view(job)

    def remove(self, job_id: str) -> List[str]:
        """Delete a job and everything filed on it, follow-ups and approvals
        alike, with their snapshots. Returns the ids that went, oldest first."""
        with self._lock:
            gone = [job_id, *self.children(job_id)]
            for job in self._jobs:
                if job.get("id") in gone:
                    self._drop_snapshot(job)      # nothing refers to the ref any more
            self._jobs = [j for j in self._jobs if j.get("id") not in gone]
            self._save()
            return gone

    def children(self, job_id: str) -> List[str]:
        """The ids of the follow-ups and approvals on [job_id], under those too."""
        with self._lock:
            self._ensure()
            found: List[str] = []
            for job in self._jobs:                 # oldest first, so a child of a child is met after it
                if job.get("parent_id") in (job_id, *found):
                    found.append(job["id"])
            return found

    def ran_after(self, job: dict) -> List[dict]:
        """The jobs of the same project, recorded after [job], that have
        started: their work lies on top of its."""
        with self._lock:
            self._ensure()
            later = False
            found: List[dict] = []
            for other in self._jobs:
                if other is job:
                    later = True
                elif later and other.get("project") == job.get("project") and other.get("started"):
                    found.append(other)
            return found

    def record(self, job_id: str) -> Optional[dict]:
        """The stored job itself (notes and prompt included)."""
        with self._lock:
            self._ensure()
            return next((j for j in self._jobs if j.get("id") == job_id), None)

    def get(self, job_id: str) -> Optional[dict]:
        with self._lock:
            job = self.record(job_id)
            return self._view(job) if job else None

    def find_by_request_id(self, request_id: str) -> Optional[dict]:
        """The job a phone request already created. The phone gives every
        submit and follow-up an id and retries when the answer never reaches
        it; this is what makes the retry return the first job instead of
        filing a second one."""
        with self._lock:
            self._ensure()
            job = next((j for j in self._jobs
                        if (j.get("meta") or {}).get("request_id") == request_id), None)
            return self._view(job) if job else None

    def latest(self, project: str = "") -> Optional[dict]:
        with self._lock:
            self._ensure()
            jobs = [j for j in self._jobs if not project or j.get("project") == project]
            return self._view(jobs[-1]) if jobs else None

    def list(self, project: str = "", limit: int = 50) -> List[dict]:
        """The history, newest first, with brief replies."""
        with self._lock:
            self._ensure()
            jobs = [j for j in self._jobs if not project or j.get("project") == project]
            return [self._view(j, brief=True) for j in reversed(jobs[-max(0, limit):])]

    def detail(self, job_id: str) -> Optional[dict]:
        """One job with everything the phone shows on its own page: the full
        reply, the notes it was filed with and the exact prompt."""
        with self._lock:
            job = self.record(job_id)
            if job is None:
                return None
            return {**self._view(job), "notes": job.get("notes") or [],
                    "prompt": job.get("prompt") or ""}

    def next_queued(self, busy_projects: Optional[set] = None) -> Optional[dict]:
        """The oldest queued job whose project is not in [busy_projects]:
        one job at a time per project, and no project holds up another."""
        busy_projects = busy_projects or set()
        with self._lock:
            self._ensure()
            waiting = [j for j in self._jobs if j.get("state") == QUEUED
                       and j.get("project") not in busy_projects]
            # A commit job goes first: it is short, and it must land before
            # the next job of its project starts on top of uncommitted work.
            return min(waiting, key=lambda j: j.get("kind") != COMMIT_KIND, default=None)

    def active_counts(self) -> Dict[str, Dict[str, int]]:
        """Per project, how many jobs are running and how many are queued."""
        with self._lock:
            self._ensure()
            counts: Dict[str, Dict[str, int]] = {}
            for job in self._jobs:
                state = job.get("state")
                if state == QUEUED or state == RUNNING:
                    slot = counts.setdefault(str(job.get("project")), {"running": 0, "queued": 0})
                    slot[str(state)] += 1
            return counts

    def update(self, job_id: str, **fields: Any) -> Optional[dict]:
        with self._lock:
            job = self.record(job_id)
            if job is None:
                return None
            job.update(fields)
            self._save()
            return self._view(job)

    # ── approving ───────────────────────────────────────────────────────────
    # An approval of a finished job is a job of its own (kind COMMIT_KIND,
    # parent = the job approved). It commits the work of every job of that
    # project not yet approved and pushes; those jobs then carry `approved`.

    def unapproved(self, project: str) -> List[dict]:
        """The finished jobs of [project] an approval speaks for — not commit
        jobs, none with an approval on it, and only those that still have
        their pre-job snapshot: a job without one cannot be told apart from
        the user's own uncommitted work, so an approval must neither commit
        in its name nor mark it approved. Oldest first."""
        with self._lock:
            self._ensure()
            return [j for j in self._jobs if j.get("project") == project
                    and j.get("state") in FINISHED and j.get("kind") != COMMIT_KIND
                    and not j.get("approved") and (j.get("snapshot") or {}).get("sha")]

    def approving(self, job_id: str) -> Optional[dict]:
        """The commit job for [job_id] that is still queued or running."""
        with self._lock:
            self._ensure()
            return next((j for j in self._jobs if j.get("parent_id") == job_id
                         and j.get("kind") == COMMIT_KIND
                         and j.get("state") in (QUEUED, RUNNING)), None)

    def active_in(self, project: str) -> Optional[dict]:
        """The job of [project] that is queued or running, oldest first."""
        with self._lock:
            self._ensure()
            return next((j for j in self._jobs if j.get("project") == project
                         and j.get("state") in (QUEUED, RUNNING)), None)

    def mark_approved(self, job_ids: Sequence[str], approval: dict) -> None:
        """Put on each of [job_ids] the commit job that committed its work."""
        with self._lock:
            wanted = set(job_ids)
            for job in self._jobs:
                if job.get("id") in wanted:
                    job["approved"] = approval
            self._save()

    def touch(self, job_id: str, progress: dict) -> None:
        """Progress for a running job — persisted at most every few seconds."""
        with self._lock:
            job = self.record(job_id)
            if job is None:
                return
            job["progress"] = progress
            if time.monotonic() - self._progress_saved > 5:
                self._progress_saved = time.monotonic()
                self._save()

    def _view(self, job: dict, brief: bool = False) -> dict:
        """What the phone sees: the record without the notes and the prompt,
        plus its place in the queue and the follow-ups filed against it."""
        state = job.get("state")
        ahead = 0
        if state == QUEUED:
            # Only this project's jobs are ahead of it: another project's
            # running job holds nothing up.
            project = job.get("project")
            ahead = sum(1 for j in self._jobs
                        if j is not job and j.get("project") == project and j.get("state") == RUNNING)
            for other in self._jobs:
                if other is job:
                    break
                if other.get("state") == QUEUED and other.get("project") == project:
                    ahead += 1
        notes = job.get("notes") or []
        view = {
            **{k: v for k, v in job.items() if k not in ("notes", "prompt", "cancel_requested")},
            "cancel_requested": bool(job.get("cancel_requested")),   # still `running`: stopping
            "note_type": str(notes[0].get("noteType") or "NOTE").lower() if notes else None,
            "position": ahead,
            "elapsed_sec": _since(job.get("started")) if state == RUNNING
            else _between(job.get("started"), job.get("finished")),
            "finished_age_sec": _since(job.get("finished")) if state in FINISHED else 0,
            "children": [{"id": c["id"], "title": c["title"], "state": c["state"],
                          "kind": c.get("kind") or "job", "created": c.get("created"),
                          "approved": c.get("approved")}
                         for c in self._jobs if c.get("parent_id") == job.get("id")],
        }
        if brief:
            view["reply"], view["error"] = _brief(view.get("reply")), _brief(view.get("error"))
        return view
