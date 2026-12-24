#!/usr/bin/env python3
"""Telling the user a job has finished, on the PC it ran on.

The phone shows the result in the dev bubble, but only when it is opened —
nothing there pings — and until now a finished job was silent on the laptop
too. So when a job ends: a desktop notification with the outcome, and an
entry in the dashboard's history next to the one that said it was queued.

Both are fire-and-forget. Any failure (no notify-send, no notification
daemon, a headless session) is ignored — the result itself is already stored.
"""

from __future__ import annotations

import os
import subprocess
from typing import Any

NOTIFY_ENABLED = os.environ.get("DEV_JOB_NOTIFY", "1") != "0"
NOTIFY_TIMEOUT_SEC = 5
BODY_CHARS = 240

LABELS = {"done": "done", "failed": "FAILED", "cancelled": "cancelled"}


def _title(job: dict) -> str:
    state = str(job.get("state") or "")
    return f"Dev job {LABELS.get(state, state)}: {(job.get('title') or '')[:70]}"


def _body(job: dict) -> str:
    text = " ".join(str(job.get("reply") or job.get("error") or "no final message").split())
    body = text[:BODY_CHARS] + ("…" if len(text) > BODY_CHARS else "")
    minutes, seconds = divmod(int(job.get("elapsed_sec") or 0), 60)
    body += f"\n\n{minutes}m {seconds:02d}s"
    sha = (job.get("snapshot") or {}).get("sha")
    if sha:
        body += f" · pre-job snapshot {sha[:10]}"
    commit = job.get("commit")
    if commit:                               # an approval: what git said afterwards
        body += "\n\n" + (f"committed {commit.get('sha')}" if commit.get("new_commits")
                          else "nothing new committed")
        if commit.get("pushed"):
            body += f", pushed to {commit.get('upstream')}"
        elif commit.get("pushed") is False:
            body += ", not on the remote"
    return body


def notify(job: dict) -> bool:
    """Desktop notification; urgent (kept by the daemon) when the job failed."""
    if not NOTIFY_ENABLED:
        return False
    cmd = ["notify-send", "-a", "Tail Bridge", "-i", "utilities-terminal"]
    if job.get("state") != "done":
        cmd += ["-u", "critical"]
    try:
        subprocess.run(cmd + [_title(job), _body(job)], timeout=NOTIFY_TIMEOUT_SEC,
                       stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except (OSError, subprocess.SubprocessError):
        return False
    return True


def note(job: dict, dashboard: Any = None) -> None:
    """One line in the dashboard history, next to the "Queued …" entry."""
    if dashboard is None:                   # imported lazily: the bridge imports this module
        import dashboard
    state = job.get("state")
    dashboard.note("bridge", "dev_job_done",
                   f"Dev job {state}: {(job.get('title') or '')[:60]}",
                   {"job": job.get("id"), "state": state, "elapsed_sec": job.get("elapsed_sec"),
                    "session": job.get("session"), "commit": job.get("commit")})


def report_finished(job: dict) -> None:
    """The worker's on_finish hook. Reporting must never break a job."""
    try:
        note(job)
    except Exception:
        pass
    try:
        notify(job)
    except Exception:
        pass
