#!/usr/bin/env python3
"""Dev bubble → OpenCode: phone → PC coding-agent jobs.

Replaces Tail's Syncthing / Roo Code path for the dev bubble. The phone used
to write ``debug_tail.json`` into a synced folder, and a watcher on the PC
looked for a VS Code window, ran "Roo Code: New Task" through the command
palette and pasted the notes into it — which needed the screen unlocked, VS
Code running and nobody else at the keyboard.

Now the phone POSTs a note to ``POST /api/v1/dev/opencode`` and it is handed
to OpenCode headlessly, one job at a time, on the stock ``build`` agent::

    phone ── note ──▶ JobStore (queued) ──▶ worker ── snapshot ──▶ opencode run --standalone
    phone ◀─ state ── JobStore (running | done | failed | cancelled)       --agent build --auto

Nothing here touches a GUI, so a job filed while the laptop is locked or
headless still runs. Each job is an ordinary OpenCode session: it shows up in
the TUI's session list and can be continued by id — by the user there, or by
a follow-up from the phone, which starts the next job on the same session.

Before any agent runs, the checkout is captured on a private git ref
(dev_snapshot.py): the agent works on top of the user's uncommitted work, and
a bad job must be one command away from undone. No snapshot, no job.

State lives in ``~/.config/tail_bridge/dev_jobs.json`` next to the dashboard
history (dev_store.py), so a job's outcome survives a bridge restart. A job
that was running when the bridge stopped is marked ``failed`` on the next
start.

Every job belongs to a project (dev_projects.py) — Tail, or one of the
user's other apps — and the same rules run for all of them.

Environment (all optional): ``DEV_PROJECTS_JSON``, ``DEV_PROJECT_ROOTS``,
``DEV_JOBS_DIR`` and the runner's ``OPENCODE_BIN`` / ``DEV_AGENT`` /
``DEV_MODEL`` / ``DEV_JOB_TIMEOUT_SEC``.
"""

from __future__ import annotations

import logging
import os
import re
import shutil
from pathlib import Path
from typing import Any, Callable, List, Optional

import dev_job_notify
import dev_snapshot
import dev_projects
from dev_job_prompt import (Project, build_prompt, clean_followup, clean_notes, followup_prompt,
                            followup_title, job_title, restart_prompt)
from dev_store import HISTORY_MAX, JobStore   # HISTORY_MAX: the /jobs route bounds its limit with it
from dev_job_runner import AGENT, MODEL, OPENCODE_BIN, TIMEOUT_SEC, Runner, run_opencode
from dev_worker import CANCELLED, QUEUED, RUNNING, Worker, now, report

log = logging.getLogger(__name__)

STORE_PATH = Path(os.environ.get(
    "DEV_JOBS_DIR", str(Path.home() / ".config" / "tail_bridge"))) / "dev_jobs.json"
FOLLOWUP_TYPE = "FOLLOWUP"   # noteType of a merged or follow-up message
# The phone's id for one request (its item's id, or a follow-up's). A retry
# sent after the first answer was lost on the way is recognised by it.
REQUEST_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.:-]{0,79}$")


class Rejected(ValueError):
    """The request itself is wrong (unknown project, no usable text, a job that
    cannot take this) → HTTP 400."""


class Unavailable(RuntimeError):
    """This host cannot run the job (no OpenCode, no git, no checkout) → HTTP 503."""


class DevJobs:
    """What the bridge endpoints talk to: validation, the store, the registry
    and the worker."""

    def __init__(self, store: JobStore, registry: dev_projects.Registry,
                 runner: Runner = run_opencode, opencode: Path = OPENCODE_BIN,
                 agent: str = AGENT, model: str = MODEL, timeout: float = TIMEOUT_SEC,
                 on_finish: Optional[Callable[[dict], None]] = None,
                 snapshotter: Callable[[Path, str], dict] = dev_snapshot.take) -> None:
        self.store = store
        self.registry = registry
        self.agent = agent
        self.model = model
        self.timeout = timeout
        self.opencode = opencode
        self._runner = runner
        self._snapshotter = snapshotter
        self._on_finish = on_finish
        self.worker = Worker(store, self._run, on_finish)

    def start(self) -> None:
        self.store.load()
        self.worker.start_once()

    def shutdown(self) -> None:
        self.worker.stop()

    def _run(self, job: dict, **kw: Any) -> dict:
        """One job, start to finish: snapshot first — always — then the run."""
        project = self._project_for(job)     # Unavailable → a clear failure, no traceback
        try:
            snap = self._snapshotter(project.directory, job["id"])
        except Exception as exc:  # SnapshotError, or a bug in it: either way, no agent
            return {"session": None, "reply": None,
                    "error": f"the pre-job snapshot failed, so the job was not started: {exc}"}
        self.store.update(job["id"], snapshot=snap)
        parent, prompt_, session = None, job["prompt"], None
        if job.get("parent_id"):
            parent = self.store.record(job["parent_id"]) or {}
            session = parent.get("session")
            text = job["notes"][0]["noteText"]
            # Decided here, not when the follow-up was filed: the parent may
            # still have been running then, and only now has a session to
            # continue (or not).
            prompt_ = (followup_prompt(project, text, job["meta"]) if session
                       else restart_prompt(project, parent, text, job["meta"]))
            self.store.update(job["id"], prompt=prompt_)
        return self._runner(project=project, agent=self.agent, title=job["title"], prompt=prompt_,
                            session=session, model=self.model, timeout=self.timeout,
                            binary=self.opencode, **kw)

    def unavailable_reason(self) -> Optional[str]:
        if not os.access(self.opencode, os.X_OK):
            return f"OpenCode is not installed on this machine ({self.opencode})"
        if shutil.which("git") is None:
            return "git is not installed on this machine (it takes the pre-job snapshot)"
        return None if self.registry.names() else "no dev projects are configured on this machine"

    def _project_for(self, job: dict) -> Project:
        project = self.registry.get(job.get("project"))
        if project is None:
            raise Unavailable(f"the {job.get('project')!r} project is not configured on this machine")
        if not project.directory.is_dir():
            raise Unavailable(f"the {job['project']!r} checkout is missing on this "
                              f"machine: {project.directory}")
        return project

    def projects_view(self) -> dict:
        """For the phone's setup screen: whether this bridge can run jobs at
        all, every project with what is running or waiting on it, and the
        candidates for an app that has no project yet."""
        view = self.registry.view()
        counts = self.store.active_counts()
        for project in view["projects"]:
            project["active"] = counts.get(project["name"], {"running": 0, "queued": 0})
        return {"bridge_reason": self.unavailable_reason(), **view}

    def _meta(self, meta: Optional[dict]) -> dict:
        """What the prompt's Context says about the phone: which app, which
        build. The package matters for a project that builds several apps —
        it tells the agent which one to install."""
        meta = meta or {}
        package = " ".join(str(meta.get("app_package") or "").split())[:200]
        request_id = " ".join(str(meta.get("request_id") or "").split())[:80]
        return {"app_version": str(meta.get("app_version") or "").strip()[:200] or None,
                "app_package": dev_projects.is_package(package) and package or None,
                "request_id": request_id if REQUEST_ID_RE.match(request_id) else None,
                "filed": now()}

    def _already_filed(self, meta: dict) -> Optional[dict]:
        """The job this very request created earlier, if it did. Checked
        before anything else, so a retry gets the same answer whatever has
        changed on this machine since."""
        request_id = meta.get("request_id")
        if not request_id:
            return None
        again = self.store.find_by_request_id(request_id)
        if again is not None:
            log.info("request %s was already filed as job %s — answering with that one",
                     request_id, again["id"])
        return again

    def submit(self, project_name: str, raw_notes: Any, meta: Optional[dict]) -> dict:
        """A new job for [raw_notes]. With the phone's ``request_id`` in
        [meta], a request that was filed before is answered with that job."""
        meta = self._meta(meta)
        again = self._already_filed(meta)
        if again is not None:
            return again
        reason = self.unavailable_reason()
        if reason:
            raise Unavailable(reason)
        project = self.registry.get(project_name)
        if project is None:
            raise Rejected(f"unknown project {project_name!r}; known: "
                           + ", ".join(self.registry.names()))
        if not project.directory.is_dir():
            raise Unavailable(f"the {project_name!r} checkout is missing on this "
                              f"machine: {project.directory}")
        notes = clean_notes(raw_notes)
        if not notes:
            raise Rejected("no usable notes — each needs a noteText")
        with self.worker.idle:               # created under the lock the worker waits on
            again = self._already_filed(meta)   # one id racing itself makes one job
            if again is not None:
                return again
            job = self.store.create(project.name, job_title(notes), notes, meta,
                                    build_prompt(project, notes, meta))
            self._wake()
        return job

    def followup(self, job_id: str, raw_text: Any, meta: Optional[dict] = None) -> dict:
        """A message about an existing job.

        While the job is still queued it becomes one more note for the same
        run. Afterwards it is filed as a new job that continues the job's
        session — so it waits for a running job to finish its current turn,
        which is also what keeps two agents out of one conversation.

        With the phone's ``request_id`` in [meta] the call is idempotent: a
        retry is answered with the job it made before, and a queued job
        never gets the same note twice.
        """
        meta = self._meta(meta)
        again = self._already_filed(meta)
        if again is not None:
            return again
        try:
            text = clean_followup(raw_text)
        except ValueError as exc:
            raise Rejected(str(exc)) from None
        parent = self.store.record(job_id)
        if parent is None:
            raise Rejected(f"unknown job {job_id!r}")
        if parent.get("state") == CANCELLED:
            raise Rejected("that job was cancelled — start a new one instead")
        project = self._project_for(parent)
        note = {"noteType": FOLLOWUP_TYPE, "noteText": text, "added": meta["filed"]}
        if meta.get("request_id"):
            note["id"] = meta["request_id"]
        if parent.get("state") == QUEUED:
            notes = (parent.get("notes") or []) + [note]
            merged = self.store.append_note(parent["id"], note,
                                            build_prompt(project, notes, parent.get("meta") or {}))
            if merged is not None:
                return merged
            # it began between the two lines above: it can be continued instead
        with self.worker.idle:
            job = self.store.create(parent["project"], followup_title(text), [note], meta, "",
                                    kind="followup", parent_id=parent["id"])
            self._wake()
        return job

    def cancel(self, job_id: str) -> dict:
        """Stop a job. Queued: cancelled at once. Running: its process tree is
        stopped and the worker records `cancelled` a moment later — the view
        returned here still says `running`, with `cancel_requested` set.
        Finished: Rejected, there is nothing to stop."""
        final = self.store.cancel_if_queued(job_id)
        if final is not None:
            report(self._on_finish, final)   # the worker will never see this job
            return final
        job = self.store.record(job_id)
        if job is None:
            raise Rejected(f"unknown job {job_id!r}")
        if job.get("state") == RUNNING:
            self.worker.interrupt(job_id)
            view = self.store.get(job_id)
            if view is not None:
                return view
        raise Rejected(f"that job already finished ({job.get('state')})")

    def status(self, job_id: str) -> Optional[dict]:
        return self.store.get(job_id)

    def latest(self, project: str = "") -> Optional[dict]:
        return self.store.latest(project)

    def list(self, project: str = "", limit: int = 50) -> List[dict]:
        return self.store.list(project, limit)

    def detail(self, job_id: str) -> Optional[dict]:
        return self.store.detail(job_id)

    def _wake(self) -> None:
        """Caller holds worker.idle: start the worker and let it look again."""
        self.worker.start_once()
        self.worker.idle.notify_all()


def _forget_snapshot(job: dict) -> None:
    project = REGISTRY.get(job.get("project"))
    if project is not None:
        dev_snapshot.forget(project.directory, job["id"])


# The bridge's instances. Nothing runs until start() is called from the app's
# lifespan, so importing this module has no side effects. The registry is
# the file in ~/.config/tail_bridge, DEV_PROJECTS_JSON, or Tail alone.
REGISTRY = dev_projects.Registry(seed=os.environ.get("DEV_PROJECTS_JSON"))
JOBS = DevJobs(JobStore(STORE_PATH, on_snapshot_drop=_forget_snapshot), REGISTRY,
               on_finish=dev_job_notify.report_finished)
