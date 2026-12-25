#!/usr/bin/env python3
"""Builds that did not reach the phone, installed once the phone is back.

A job's last step is ``./gradlew installDebug``, and it needs the phone on
adb. When the phone left the network part-way through a job (2026-12-25: a
job ended with "APK built but not installed", and nothing ever came back to
install it), the work was finished on the laptop and missing on the phone,
with nobody keeping a list. Two things fix that:

- **The queue.** A job leaves the install to the bridge
  (``dev_deploy.py queue <project>``) instead of retrying in a loop; the
  [Deployer] installs it by itself whenever the phone answers.
- **The check.** Whether or not a job asked: for every Android project the
  bridge knows, the newest source file is compared with the time the app
  was last installed *on the phone*. Source newer than the installed build
  is a change the phone never got, and it is queued. This is what finds the
  jobs that failed to deploy without saying so.

Nothing is installed while a job is queued or running on that project (the
tree is being edited), and nothing is spent while the phone is away: an
attempt counts only when the install was actually tried.

From the command line (the bridge need not be running; it picks the queue
up on its next round)::

    python3 dev_deploy.py queue wags --why "the phone left during the install"
    python3 dev_deploy.py status
    python3 dev_deploy.py forget wags
"""

from __future__ import annotations

import argparse
import json
import logging
import os
import re
import subprocess
import sys
import threading
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Tuple

log = logging.getLogger(__name__)

STATE_DIR = Path(os.environ.get("DEV_JOBS_DIR", str(Path.home() / ".config" / "tail_bridge")))
QUEUE_PATH = STATE_DIR / "dev_deploys.json"

PENDING, INSTALLING, DONE, FAILED = "pending", "installing", "done", "failed"

POLL_SEC = 15                   # how often the phone, the queue and the sources are looked at
GRADLE_TIMEOUT_SEC = 10 * 60    # one cold build and an 80 MB push over a weak link
ADB_TIMEOUT_SEC = 20
MAX_ATTEMPTS = 3                # installs tried for one queued build before it is given up
KEEP_DONE = 30                  # finished records kept, for `status`
CLOCK_TOLERANCE_SEC = 120       # the phone's clock and this machine's are not the same clock
DRIFT_ENABLED = os.environ.get("DEV_DEPLOY_DRIFT", "1") != "0"

# What counts as "the source": anything a build compiles or is configured by.
# A README or a screenshot in the checkout does not ask for an install.
SOURCE_FILES = re.compile(r"(^|/)(src/|build\.gradle|settings\.gradle|gradle\.properties$|libs\.versions\.toml$)")
SKIP_DIRS = {"build", ".git", ".gradle", ".idea", ".kotlin", "node_modules"}

SetProc = Callable[[Optional[subprocess.Popen]], None]
Install = Callable[[Path, SetProc], Tuple[bool, str]]


def now() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


# ── the facts the decision rests on ─────────────────────────────────────────

def source_mtime(directory: Path) -> float:
    """When the newest source file under [directory] was written; 0.0 when
    there is no such file (or no checkout)."""
    newest = 0.0
    for root, dirs, files in os.walk(directory):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
        rel = os.path.relpath(root, directory).replace(os.sep, "/")
        rel = "" if rel == "." else rel + "/"
        for name in files:
            if not SOURCE_FILES.search(rel + name):
                continue
            try:
                newest = max(newest, os.lstat(os.path.join(root, name)).st_mtime)
            except OSError:
                continue       # removed between listing and reading
    return newest


def phone_epoch(stamp: str, zone: str) -> Optional[float]:
    """A time as the phone prints it (``2026-12-25 12:56:12``, the phone's
    own zone) as an epoch second, so it can be compared with this machine's."""
    try:
        local = datetime.strptime(stamp.strip(), "%Y-%m-%d %H:%M:%S")
        from zoneinfo import ZoneInfo
        return local.replace(tzinfo=ZoneInfo(zone)).timestamp()
    except (ValueError, KeyError, ImportError):
        return None


def parse_devices(text: str) -> Optional[str]:
    """The first phone `adb devices` lists as ready; None when there is none
    (absent, `offline` or `unauthorized` all mean "not now")."""
    for line in text.splitlines()[1:]:
        parts = line.split()
        if len(parts) >= 2 and parts[1] == "device":
            return parts[0]
    return None


def parse_installed(text: str) -> Optional[str]:
    match = re.search(r"lastUpdateTime=(.+)", text)
    return match.group(1).strip() if match else None


def _adb(serial: Optional[str], *args: str) -> str:
    cmd = ["adb"] + (["-s", serial] if serial else []) + list(args)
    try:
        return subprocess.run(cmd, capture_output=True, text=True, timeout=ADB_TIMEOUT_SEC,
                              stdin=subprocess.DEVNULL).stdout
    except (OSError, subprocess.SubprocessError):
        return ""


def adb_serial() -> Optional[str]:
    return parse_devices(_adb(None, "devices"))


def installed_at(serial: str, package: str) -> Optional[float]:
    """When [package] was last installed on the phone; None when it is not
    there, or the phone did not say."""
    stamp = parse_installed(_adb(serial, "shell", f"dumpsys package {package} | grep lastUpdateTime"))
    if stamp is None:
        return None
    return phone_epoch(stamp, _adb(serial, "shell", "getprop persist.sys.timezone").strip())


def gradle_install(directory: Path, set_proc: Callable[[Optional[subprocess.Popen]], None]) -> Tuple[bool, str]:
    """`./gradlew installDebug` in [directory]: whether it landed, and the
    end of what it said (the reason, when it did not). The process is handed
    to [set_proc] while it lives, so a bridge shutting down can end it."""
    try:
        proc = subprocess.Popen(["./gradlew", "installDebug"], cwd=str(directory),
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                                stdin=subprocess.DEVNULL)
    except OSError as exc:
        return False, f"could not run gradlew: {exc}"
    set_proc(proc)
    try:
        out, _ = proc.communicate(timeout=GRADLE_TIMEOUT_SEC)
    except subprocess.TimeoutExpired:
        from dev_job_runner import terminate
        terminate(proc)
        return False, f"installDebug did not finish in {GRADLE_TIMEOUT_SEC // 60} min"
    finally:
        set_proc(None)
    tail = " | ".join(line.strip() for line in (out or "").strip().splitlines()[-6:] if line.strip())
    return proc.returncode == 0, tail[-600:]


def is_stale(newest: float, installed: Optional[float], tolerance: float = CLOCK_TOLERANCE_SEC) -> bool:
    """Whether the source is newer than the build on the phone."""
    return installed is not None and newest > installed + tolerance


# ── the queue ────────────────────────────────────────────────────────────────

class DeployQueue:
    """The pending installs, kept in one JSON file so the command line and
    the bridge share it: by project, oldest first."""

    def __init__(self, path: Path = QUEUE_PATH) -> None:
        self.path = path
        self._lock = threading.RLock()
        self._records: List[dict] = []
        self._mtime: Optional[int] = None

    def load(self) -> None:
        with self._lock:
            self._records = self._read()
            self._stamp()

    def _read(self) -> List[dict]:
        try:
            data = json.loads(self.path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return []
        return [r for r in (data.get("records") or []) if isinstance(r, dict) and r.get("project")]

    def _stamp(self) -> None:
        try:
            self._mtime = self.path.stat().st_mtime_ns
        except OSError:
            self._mtime = None

    def reload_if_changed(self) -> None:
        """The command line may have written the file since the bridge read it."""
        with self._lock:
            try:
                mtime = self.path.stat().st_mtime_ns
            except OSError:
                return
            if mtime != self._mtime:
                self._records = self._read()
                self._stamp()

    def _save(self) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.path.with_suffix(".json.tmp")
        tmp.write_text(json.dumps({"version": 1, "records": self._records}, indent=1), encoding="utf-8")
        tmp.replace(self.path)
        self._stamp()

    def get(self, project: str) -> Optional[dict]:
        with self._lock:
            return next((r for r in self._records if r["project"] == project
                         and r.get("state") in (PENDING, INSTALLING)), None)

    def latest(self, project: str) -> Optional[dict]:
        """The newest record of [project], whatever its state."""
        with self._lock:
            return next((r for r in reversed(self._records) if r["project"] == project), None)

    def active(self) -> List[dict]:
        """What waits, oldest first. A record left `installing` by a bridge
        that died mid-install is pending again."""
        with self._lock:
            for r in self._records:
                if r.get("state") == INSTALLING:
                    r["state"] = PENDING
            return [r for r in self._records if r.get("state") == PENDING]

    def queue(self, project: str, package: str, directory: str, why: str = "") -> dict:
        with self._lock:
            existing = next((r for r in self._records
                             if r["project"] == project and r.get("state") in (PENDING, INSTALLING)), None)
            if existing:
                return existing                       # already waiting: nothing to add
            record = {"project": project, "package": package, "directory": directory,
                      "why": why, "requested": now(), "source": source_mtime(Path(directory)),
                      "state": PENDING, "attempts": 0, "error": None, "finished": None}
            self._records.append(record)
            self._prune()
            self._save()
            return record

    def update(self, record: dict, **fields: Any) -> dict:
        with self._lock:
            for r in self._records:
                if r is record or (r.get("requested") == record.get("requested")
                                   and r.get("project") == record.get("project")):
                    r.update(fields)
                    record = r
                    break
            self._prune()
            self._save()
            return record

    def forget(self, project: str) -> bool:
        with self._lock:
            before = len(self._records)
            self._records = [r for r in self._records
                             if not (r["project"] == project and r.get("state") in (PENDING, INSTALLING))]
            if len(self._records) != before:
                self._save()
            return len(self._records) != before

    def _prune(self) -> None:
        finished = [r for r in self._records if r.get("state") in (DONE, FAILED)]
        for r in finished[:max(0, len(finished) - KEEP_DONE)]:
            self._records.remove(r)

    def view(self) -> List[dict]:
        with self._lock:
            return [dict(r) for r in self._records]


# ── the thread ───────────────────────────────────────────────────────────────

def android_projects(registry) -> List[Any]:
    """The registered projects that are Android apps: a gradlew to build with
    and a package to look for on the phone."""
    return [p for p in registry.projects.values()
            if p.packages and (p.directory / "gradlew").is_file()]


class Deployer(threading.Thread):
    """Looks at the phone, the queue and the sources every [POLL_SEC], and
    installs what the phone is missing — one at a time, never on a project
    a job is working on."""

    def __init__(self, registry, queue: DeployQueue, is_busy: Callable[[str], bool],
                 install: Install = gradle_install, serial_of: Callable[[], Optional[str]] = adb_serial,
                 installed: Callable[[str, str], Optional[float]] = installed_at,
                 newest_source: Callable[[Path], float] = source_mtime,
                 report: Optional[Callable[[dict], None]] = None,
                 drift: bool = DRIFT_ENABLED, max_attempts: int = MAX_ATTEMPTS,
                 poll_sec: float = POLL_SEC) -> None:
        super().__init__(name="dev-deployer", daemon=True)
        self._registry = registry
        self._queue = queue
        self._is_busy = is_busy
        self._install = install
        self._serial_of = serial_of
        self._installed = installed
        self._newest_source = newest_source
        self._report = report
        self._drift = drift
        self._max_attempts = max_attempts
        self._poll_sec = poll_sec
        self._proc: Optional[subprocess.Popen] = None
        self._wake = threading.Event()
        self._stopped = False
        self._launched = False

    def _set_proc(self, proc: Optional[subprocess.Popen]) -> None:
        """Told the gradle process while it lives, so stop() can end it."""
        self._proc = proc
        if proc is not None and self._stopped:
            from dev_job_runner import terminate
            terminate(proc)

    @property
    def installing(self) -> bool:
        """Whether a build is being pushed to the phone right now."""
        return self._proc is not None

    def start_once(self) -> None:
        if not self._launched and not self._stopped:   # a Thread starts once
            self._launched = True
            self._queue.load()
            super().start()

    def stop(self) -> None:
        """Stop, ending an install that is under way (the bridge is closing)."""
        self._stopped = True
        self._wake.set()
        from dev_job_runner import terminate
        terminate(self._proc)
        if threading.current_thread() is not self and self.is_alive():
            self.join(timeout=15)

    def run(self) -> None:
        while not self._stopped:
            try:
                self.tick()
            except Exception:  # noqa: BLE001 — a bug here must not end the watcher
                log.exception("deploy round failed")
            self._wake.wait(self._poll_sec)
            self._wake.clear()

    # One round. Returns the record installed, when one was.
    def tick(self) -> Optional[dict]:
        self._queue.reload_if_changed()
        serial = self._serial_of()
        if serial is None:
            return None                      # the phone is away: wait, spend nothing
        busy = {p.name for p in self._registry.projects.values() if self._is_busy(p.name)}
        for record in self._queue.active():            # what a job asked for, first
            if record["project"] not in busy:
                return self._deploy(record, serial)
        if self._drift:
            return self._catch_up(serial, busy)
        return None

    def _catch_up(self, serial: str, busy: set) -> Optional[dict]:
        """Queue every Android project whose source is newer than the build
        on the phone, and install the first of them."""
        for project in android_projects(self._registry):
            if project.name in busy or self._queue.get(project.name):
                continue
            newest = self._newest_source(project.directory)
            last = self._queue.latest(project.name)
            if last and last.get("source") == newest and last.get("state") in (DONE, FAILED):
                continue                            # this exact source was installed, or given up on
            installed = self._installed(serial, project.packages[0])
            if not is_stale(newest, installed):
                continue
            record = self._queue.queue(project.name, project.packages[0], str(project.directory),
                                       "the source changed after the last install")
            log.info("queued a deploy of %s: %s", project.name, record["why"])
            return self._deploy(record, serial)
        return None

    def _deploy(self, record: dict, serial: str) -> dict:
        project = self._registry.get(record["project"])
        if project is None or not project.directory.is_dir():
            return self._queue.update(record, state=FAILED, error="the project is no longer on this machine",
                                      finished=now())
        record = self._queue.update(record, state=INSTALLING, source=self._newest_source(project.directory),
                                    serial=serial)
        log.info("installing %s on the phone (%s)", record["project"], record.get("why") or "queued")
        ok, detail = self._install(project.directory, self._set_proc)
        attempts = int(record.get("attempts") or 0) + 1
        if ok:
            final = self._queue.update(record, state=DONE, attempts=attempts, error=None, finished=now())
            log.info("installed %s on the phone", record["project"])
        elif attempts >= self._max_attempts:
            final = self._queue.update(record, state=FAILED, attempts=attempts, error=detail, finished=now())
            log.error("gave up on %s after %d tries: %s", record["project"], attempts, detail)
        else:
            final = self._queue.update(record, state=PENDING, attempts=attempts, error=detail)
            log.warning("install of %s failed (try %d): %s", record["project"], attempts, detail)
        if self._report:
            try:
                self._report(final)
            except Exception:  # noqa: BLE001 — reporting must never break a deploy
                pass
        return final


def report(record: dict) -> None:
    """A finished attempt: one line in the dashboard, and a desktop
    notification when it failed (a success is what was expected)."""
    try:
        import dashboard
        state = record.get("state")
        dashboard.note("bridge", "dev_deploy",
                       f"Deploy {state}: {record.get('project')}",
                       {"project": record.get("project"), "state": state,
                        "why": record.get("why"), "error": record.get("error")})
    except Exception:  # noqa: BLE001
        pass
    if record.get("state") != FAILED:
        return
    try:
        subprocess.run(["notify-send", "-a", "Tail Bridge", "-u", "critical",
                        f"Deploy FAILED: {record.get('project')}",
                        (record.get("error") or "")[:240]], timeout=5,
                       stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except (OSError, subprocess.SubprocessError):
        pass


# ── the command line ─────────────────────────────────────────────────────────

def _drift_view(registry, serial: Optional[str]) -> List[dict]:
    rows = []
    for project in android_projects(registry):
        newest = source_mtime(project.directory)
        installed = installed_at(serial, project.packages[0]) if serial else None
        rows.append({"project": project.name, "package": project.packages[0],
                     "source": newest, "installed": installed,
                     "stale": is_stale(newest, installed)})
    return rows


def _fmt(epoch: Optional[float]) -> str:
    return datetime.fromtimestamp(epoch).strftime("%Y-%m-%d %H:%M") if epoch else "-"


def main(argv: Optional[List[str]] = None, say: Callable[[str], None] = print,
         serial_of: Callable[[], Optional[str]] = adb_serial,
         registry: Optional[object] = None) -> int:
    parser = argparse.ArgumentParser(description="Installs waiting builds on the phone (see dev_deploy.py).")
    sub = parser.add_subparsers(dest="command", required=True)
    q = sub.add_parser("queue", help="install a project's current build when the phone is there")
    q.add_argument("project")
    q.add_argument("--why", default="", help="what it is for, shown by status")
    sub.add_parser("status", help="the queue, and which apps are behind their source")
    f = sub.add_parser("forget", help="take a project out of the queue")
    f.add_argument("project")
    args = parser.parse_args(argv)

    import dev_projects
    registry = registry or dev_projects.Registry()
    queue = DeployQueue(QUEUE_PATH)
    queue.load()
    if args.command == "queue":
        project = registry.get(args.project)
        if project is None or not (project.directory / "gradlew").is_file():
            say(f"not an Android project this bridge knows: {args.project!r}; known: "
                + ", ".join(sorted(p.name for p in android_projects(registry))))
            return 2
        record = queue.queue(project.name, project.packages[0] or "", str(project.directory), args.why)
        say(f"queued {record['project']} ({record['state']}); the bridge installs it when the phone is on adb")
        return 0
    if args.command == "forget":
        say("forgotten" if queue.forget(args.project) else f"nothing was queued for {args.project}")
        return 0
    serial = serial_of()
    say(f"phone: {serial or 'not on adb'}")
    records = queue.view()
    if not records:
        say("queue: empty")
    for r in reversed(records):
        line = f"{r['state']:10} {r['package'] or r['project']:26} tries {r.get('attempts', 0)}"
        if r.get("error"):
            line += f"  last: {str(r['error'])[:100]}"
        if r.get("why"):
            line += f"  ({r['why']})"
        say(line)
    say("-- apps against their source" + ("" if DRIFT_ENABLED else " (the check is off)"))
    for row in _drift_view(registry, serial):
        mark = "BEHIND" if row["stale"] else "ok"
        say(f"{mark:7} {row['project']:12} source {_fmt(row['source'])}  installed {_fmt(row['installed'])}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
