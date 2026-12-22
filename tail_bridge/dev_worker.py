#!/usr/bin/env python3
"""The single thread that runs queued dev jobs, oldest first.

One worker for every project: two agents in one checkout — or two Gradle
installs onto the same phone — would collide, and the machine is the
bottleneck anyway. Lives apart from dev_jobs.py only for size; the job
states are defined here because both modules and the notification need them.
"""

from __future__ import annotations

import subprocess
import threading
from datetime import datetime, timezone
from typing import Any, Callable, Optional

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
    """Runs queued jobs one at a time, oldest first."""

    def __init__(self, store, run_job: Callable[..., dict],
                 on_finish: Optional[Callable[[dict], None]] = None) -> None:
        super().__init__(name="dev-jobs-worker", daemon=True)
        self._store = store
        self._run_job = run_job
        self._on_finish = on_finish
        self.idle = threading.Condition()   # submit() creates under it → no lost wake-up
        self._child: Optional[subprocess.Popen] = None
        self._stopped = False
        self._launched = False

    def start_once(self) -> None:
        """Idempotent and race-free: a Thread can only be started once."""
        with self.idle:
            if not self._launched and not self._stopped:
                self._launched = True
                super().start()

    def stop(self) -> None:
        """Interrupt the current run and stop. Returns once the worker has
        recorded that run's outcome, so nothing is written after this."""
        with self.idle:
            self._stopped = True
            child = self._child
            self.idle.notify_all()
        terminate(child)
        if self.is_alive() and threading.current_thread() is not self:
            self.join(timeout=STOP_JOIN_SEC)

    def interrupt(self, job_id: str) -> None:
        """Cancel a running job: flag it, then stop its process tree. The
        worker records the outcome once the run has stopped."""
        with self.idle:
            job = self._store.record(job_id)
            if job is None or job.get("state") != RUNNING:
                return
            self._store.update(job_id, cancel_requested=True)
            child = self._child
        terminate(child)

    def _set_child(self, proc: Optional[subprocess.Popen]) -> None:
        with self.idle:
            self._child = proc
            stopped = self._stopped
        if proc is not None and stopped:
            terminate(proc)   # stop() came while the run was starting: it must not outlive it

    def run(self) -> None:
        while True:
            with self.idle:
                if self._stopped:          # never start another job after stop()
                    return
                job = self._store.next_queued()
                if job is None:
                    self.idle.wait(5)
                    continue
                if not self._store.begin(job["id"]):   # cancelled while it waited
                    continue
            self._execute(job["id"])

    def _execute(self, job_id: str) -> None:
        try:
            outcome = self._run_job(self._store.record(job_id), set_child=self._set_child,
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
