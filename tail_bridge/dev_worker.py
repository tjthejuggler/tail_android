#!/usr/bin/env python3
"""The thread that runs queued dev jobs: one at a time per project.

Two agents in one checkout would collide, so a project runs one job at a
time, oldest first — and only that project waits: a job on another app's
checkout starts at once, whatever is running elsewhere. Each run has a
thread of its own. Lives apart from dev_jobs.py only for size; the job
states are defined here because both modules and the notification need them.
"""

from __future__ import annotations

import subprocess
import threading
from datetime import datetime, timezone
from contextlib import contextmanager
from typing import Any, Callable, Dict, Iterator, Optional

from dev_job_runner import terminate

QUEUED, RUNNING, DONE, FAILED, CANCELLED = "queued", "running", "done", "failed", "cancelled"
FINISHED = (DONE, FAILED, CANCELLED)
STOP_JOIN_SEC = 30           # stop() waits this long for the interrupted run to be recorded


def now() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def report(on_finish: Optional[Callable[[dict], None]], job: Optional[dict]) -> None:
    """Tell the user a job ended. Reporting must never break a job."""
    if on_finish and job:
        try:
            on_finish(job)
        except Exception:
            pass


class Worker(threading.Thread):
    """Runs queued jobs oldest first, one at a time per project."""

    def __init__(self, store, run_job: Callable[..., dict],
                 on_finish: Optional[Callable[[dict], None]] = None) -> None:
        super().__init__(name="dev-jobs-worker", daemon=True)
        self._store = store
        self._run_job = run_job
        self._on_finish = on_finish
        self.idle = threading.Condition()   # submit() creates under it → no lost wake-up
        self._children: Dict[str, subprocess.Popen] = {}   # by job id: each run's process
        self._running: Dict[str, str] = {}                  # project → the job it is running
        self._held: set = set()                             # projects no job may start on (see hold)
        self._runs: list = []                               # the threads of the runs, stopped with the worker
        self._stopped = False
        self._launched = False

    def start_once(self) -> None:
        """Idempotent and race-free: a Thread can only be started once."""
        with self.idle:
            if not self._launched and not self._stopped:
                self._launched = True
                super().start()

    def stop(self) -> None:
        """Interrupt every run and stop. Returns once each run has recorded
        its outcome, so nothing is written after this."""
        with self.idle:
            self._stopped = True
            children = list(self._children.values())
            runs = [t for t in self._runs if t.is_alive()]
            self.idle.notify_all()
        for child in children:
            terminate(child)
        if threading.current_thread() is not self:
            if self.is_alive():
                self.join(timeout=STOP_JOIN_SEC)
            for run in runs:
                run.join(timeout=STOP_JOIN_SEC)

    def interrupt(self, job_id: str) -> None:
        """Cancel a running job: flag it, then stop its process tree. The
        worker records the outcome once the run has stopped."""
        with self.idle:
            job = self._store.record(job_id)
            if job is None or job.get("state") != RUNNING:
                return
            self._store.update(job_id, cancel_requested=True)
            child = self._children.get(job_id)
        terminate(child)

    @contextmanager
    def hold(self, project: str) -> Iterator[None]:
        """No job starts on [project] until the block ends. Enter with
        [idle] held, having found nothing of [project] running."""
        self._held.add(project)
        try:
            yield
        finally:
            with self.idle:
                self._held.discard(project)
                self.idle.notify_all()

    def _set_child(self, job_id: str, proc: Optional[subprocess.Popen]) -> None:
        with self.idle:
            if proc is None:
                self._children.pop(job_id, None)
            else:
                self._children[job_id] = proc
            stopped = self._stopped
        if proc is not None and stopped:
            terminate(proc)   # stop() came while the run was starting: it must not outlive it

    def run(self) -> None:
        while True:
            with self.idle:
                if self._stopped:          # never start another job after stop()
                    return
                busy = set(self._running) | self._held
                job = self._store.next_queued(busy)   # oldest whose project is free
                if job is None:
                    self.idle.wait(5)
                    continue
                if not self._store.begin(job["id"]):   # cancelled while it waited
                    continue
                self._running[job["project"]] = job["id"]
                run = threading.Thread(target=self._finish, args=(job,), daemon=True,
                                       name=f"dev-job-{job['id']}")
                run.start()
                self._runs = [t for t in self._runs if t.is_alive()] + [run]

    def _finish(self, job: dict) -> None:
        project = job["project"]
        try:
            self._execute(job["id"])
        finally:                            # a bug in _execute must not leave the project blocked
            with self.idle:
                if self._running.get(project) == job["id"]:
                    del self._running[project]
                self.idle.notify_all()

    def _execute(self, job_id: str) -> None:
        try:
            outcome = self._run_job(self._store.record(job_id),
                                    set_child=lambda p: self._set_child(job_id, p),
                                    on_event=lambda p: self._store.touch(job_id, p),
                                    on_session=lambda s: self._store.update(job_id, session=s)) or {}
        except Exception as exc:  # a bug in the runner must not kill the worker
            outcome = {"error": f"{type(exc).__name__}: {exc}"}
        record = self._store.record(job_id) or {}
        state: Any = DONE
        error = outcome.get("error")
        if error:
            state = FAILED
            if record.get("cancel_requested"):
                state, error = CANCELLED, "cancelled"
            elif self._stopped:
                error = "interrupted: the bridge restarted while this job was running"
        final = self._store.update(job_id, finished=now(),
                                   session=outcome.get("session") or record.get("session"),
                                   reply=outcome.get("reply"), error=error, state=state)
        report(self._on_finish, final)
