#!/usr/bin/env python3
"""Restarting the Tail Bridge without a job having to risk it.

The bridge cannot take a change to its own code until it restarts, and it
is the process every job runs inside. So an agent that changed bridge code
faced a choice between leaving the change inert and killing itself — and on
2026-12-25 twice wrote a one-off script in /tmp to SIGTERM the bridge once
the job store was quiet. This is that, kept: a request is a file, the
bridge acts on it itself, and nothing depends on the job that asked
still being alive.

    python3 bridge_restart.py restart ["why"]     ask
    python3 bridge_restart.py status              is one pending; is the bridge behind its code

[RestartWatcher], a thread of the bridge, watches the file. Once a request
is there and no job is queued or running — and stays that way for
[QUIET_SEC] — the bridge removes the file and sends itself SIGTERM. The
tail-supervisor starts it again [restart_sec] later, on the new code. A
request made before the bridge's current start was already served (the
bridge was restarted since, by whatever means) and is simply removed.

Why a file and not a signal or an endpoint: an agent in a job can write it
with one command whatever the network is doing; it survives a bridge that
crashes before it gets to it; and `status` can show it.
"""

from __future__ import annotations

import argparse
import json
import logging
import os
import signal
import subprocess
import sys
import threading
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Callable, List, Optional

log = logging.getLogger(__name__)

STATE_DIR = Path(os.environ.get("DEV_JOBS_DIR", str(Path.home() / ".config" / "tail_bridge")))
REQUEST_PATH = STATE_DIR / "restart_requested"

QUIET_SEC = 10               # the store must stay idle this long before the bridge stops itself
GIVE_UP_AFTER_SEC = 24 * 3600   # a request nobody kept waiting for this long is dropped
POLL_SEC = 2


def now() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def _epoch(stamp: Optional[str]) -> Optional[float]:
    try:
        return datetime.fromisoformat(str(stamp).replace("Z", "+00:00")).timestamp()
    except (ValueError, TypeError):
        return None


def request(why: str = "", path: Path = REQUEST_PATH) -> dict:
    """Ask for a restart. Asking again before it happened changes nothing."""
    current = pending(path)
    if current:
        return current
    data = {"requested": now(), "why": str(why), "pid": os.getpid()}
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(data, indent=1), encoding="utf-8")
    tmp.replace(path)
    return data


def pending(path: Path = REQUEST_PATH) -> Optional[dict]:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    return data if isinstance(data, dict) and data.get("requested") else None


def clear(path: Path = REQUEST_PATH) -> None:
    try:
        path.unlink()
    except OSError:
        pass


def process_started_at(pid: int = 0) -> Optional[float]:
    """When a process started, from /proc: its start time in jiffies since boot."""
    try:
        with open(f"/proc/{pid or os.getpid()}/stat", encoding="utf-8", errors="replace") as f:
            stat = f.read()
        started_jiffies = int(stat[stat.rindex(")") + 2:].split()[19])
        with open("/proc/stat", encoding="utf-8") as f:
            boot = next(int(line.split()[1]) for line in f if line.startswith("btime"))
        return boot + started_jiffies / os.sysconf("SC_CLK_TCK")
    except (OSError, ValueError, IndexError, StopIteration):
        return None


def code_changed_since(started: Optional[float], directory: Optional[Path] = None) -> Optional[Path]:
    """The newest .py of the bridge that was written after [started] — the
    reason a restart is needed — or None when the bridge runs its current code."""
    if started is None:
        return None
    newest: Optional[Path] = None
    for path in (directory or Path(__file__).parent).glob("*.py"):
        try:
            if path.stat().st_mtime > started + 1 and (newest is None or path.stat().st_mtime > newest.stat().st_mtime):
                newest = path
        except OSError:
            continue
    return newest


def bridge_pids() -> List[int]:
    try:
        out = subprocess.run(["pgrep", "-f", "uvicorn bridge_server:app"], capture_output=True,
                             text=True, timeout=5).stdout
    except (OSError, subprocess.SubprocessError):
        return []
    mine = {os.getpid(), os.getppid()}
    return [int(p) for p in out.split() if int(p) not in mine]


class RestartWatcher(threading.Thread):
    """Acts on a restart request once nothing is running. [is_idle] answers
    whether no job is queued or running; [read] and [remove] are the file,
    [exit_] is what stops the bridge — SIGTERM to its own process, which
    the supervisor answers by starting it again."""

    def __init__(self, is_idle: Callable[[], bool], read: Callable[[], Optional[dict]] = pending,
                 remove: Callable[[], None] = clear, on_restart: Optional[Callable[[dict], None]] = None,
                 exit_: Callable[[], None] = None, clock: Callable[[], float] = time.time,
                 quiet_sec: float = QUIET_SEC, give_up_sec: float = GIVE_UP_AFTER_SEC) -> None:
        super().__init__(name="bridge-restart-watcher", daemon=True)
        self._is_idle = is_idle
        self._read = read
        self._remove = remove
        self._on_restart = on_restart
        self._exit = exit_ or (lambda: os.kill(os.getpid(), signal.SIGTERM))
        self._clock = clock
        self._quiet_sec = quiet_sec
        self._give_up_sec = give_up_sec
        self._process_started = process_started_at()
        self._idle_since: Optional[float] = None
        self._launched = False

    def start_once(self) -> None:
        if not self._launched:
            self._launched = True
            super().start()

    def run(self) -> None:
        while True:
            try:
                self.tick()
            except Exception:  # noqa: BLE001 — this thread must outlive its own bugs
                log.exception("the restart watcher failed on a round")
            time.sleep(POLL_SEC)

    def tick(self) -> bool:
        """One look. True when the bridge is about to stop for the request."""
        req = self._read()
        if req is None:
            self._idle_since = None
            return False
        at, now_ = _epoch(req.get("requested")), self._clock()
        if at is not None and self._process_started is not None and at < self._process_started:
            log.info("restart requested at %s, but this bridge started later: already served",
                     req.get("requested"))
            self._remove()
            return False
        if at is not None and now_ - at > self._give_up_sec:
            log.error("restart requested at %s was never reached: jobs did not stop for %d h — dropped",
                      req.get("requested"), int(self._give_up_sec // 3600))
            self._remove()
            return False
        if not self._is_idle():
            self._idle_since = None            # something is running: the request keeps waiting
            return False
        if self._idle_since is None:
            self._idle_since = now_
            return False
        if now_ - self._idle_since < self._quiet_sec:
            return False
        self._remove()
        log.warning("restarting the Tail Bridge as asked (%s)", req.get("why") or "no reason given")
        if self._on_restart:
            self._on_restart(req)
        self._exit()
        return True


def note_restart(req: dict) -> None:
    """One line in the dashboard history: the bridge is about to restart."""
    try:
        import dashboard
        dashboard.note("bridge", "restart", "Tail Bridge restarting as asked", {"why": req.get("why")})
    except Exception:  # noqa: BLE001
        pass


def dev_jobs_store_path() -> Path:
    """The job store of the bridge this machine runs (dev_jobs.STORE_PATH, without importing dev_jobs)."""
    return STATE_DIR / "dev_jobs.json"


# ── the command line ─────────────────────────────────────────────────────────

def main(argv: Optional[List[str]] = None, say: Callable[[str], None] = print,
         path: Path = REQUEST_PATH) -> int:
    parser = argparse.ArgumentParser(description="Restart the Tail Bridge once no job is running.")
    sub = parser.add_subparsers(dest="command", required=True)
    r = sub.add_parser("restart", help="ask the bridge to restart when it is idle")
    r.add_argument("why", nargs="?", default="")
    sub.add_parser("status", help="whether a restart is pending, and whether one is needed")
    args = parser.parse_args(argv)

    if args.command == "restart":
        before = pending(path)
        req = request(args.why, path)
        say(f"restart {'already pending since' if before else 'asked for'} {req['requested']}"
            f"{'' if not req.get('why') else ' (' + str(req['why']) + ')'}: the bridge restarts itself "
            "once no dev job is queued or running; the supervisor starts it again about 10 s later")
        return 0

    req = pending(path)
    say(f"restart pending: {'yes, since ' + str(req.get('requested')) if req else 'no'}")
    try:
        import dev_store
        active = dev_store.JobStore(path.with_name("dev_jobs.json")).active_counts()
        running = {p: c for p, c in active.items() if c.get("running") or c.get("queued")}
    except Exception:  # noqa: BLE001 — status must answer whatever the store is doing
        running = None
    say("dev jobs: " + ("unknown" if running is None else
                        ", ".join(f"{p} {c}" for p, c in running.items()) or "none queued or running"))
    pids = bridge_pids()
    if not pids:
        say("bridge: not running")
        return 0
    for pid in pids:
        started = process_started_at(pid)
        changed = code_changed_since(started)
        when = datetime.fromtimestamp(started).strftime("%Y-%m-%d %H:%M:%S") if started else "?"
        say(f"bridge pid {pid}, started {when} — "
            + (f"behind its code: {changed.name} changed "
               f"{datetime.fromtimestamp(changed.stat().st_mtime).strftime('%H:%M:%S')}" if changed
               else "on its current code"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
