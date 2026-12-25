#!/usr/bin/env python3
"""Which projects this bridge can run dev jobs for, and which Android app
leads to each of them.

The dev bubble used to belong to Tail alone. It now belongs to the side
button: long-pressed in any of the user's own apps, it opens the dev popup
for *that* app — with its own history, drafts and waiting items — and a bug
filed there is worked on in that app's checkout. No app carries code for
this; Tail does it all for every app, and this registry is how a package
name on the phone becomes a directory on the laptop::

    {"tail": {"dir": "/home/twain/AndroidStudioProjects/tail",
              "done": "…definition of done…",
              "packages": ["com.example.tail"]},
     "pack": {"dir": "/home/twain/AndroidStudioProjects/pack", …}}

Each job names its project, so history and queue are per project too.

The file is ``~/.config/tail_bridge/dev_projects.json`` and is written only
when a link changes. Until then the registry is the ``DEV_PROJECTS_JSON``
environment variable, or — unset — Tail alone. The same JSON shape serves
all three places.

Linking is always an explicit act. [discover] lists the Gradle projects
under the project roots and reads each one's ``applicationId``, but only so
the phone can put the matching project first on its "which project is
this?" screen. Nothing is registered by a guess: an unattended agent must
never land in a checkout nobody chose.

Environment (all optional): ``DEV_PROJECTS_JSON``, ``DEV_JOBS_DIR``,
``DEV_PROJECT_ROOTS`` (path-list; default ``~/AndroidStudioProjects`` and
``~/Projects``).
"""

from __future__ import annotations

import json
import logging
import os
import re
import threading
import time
from dataclasses import replace
from pathlib import Path
from typing import Dict, List, Optional, Sequence

from dev_job_prompt import Project, default_done, load_projects

log = logging.getLogger(__name__)

STATE_DIR = Path(os.environ.get("DEV_JOBS_DIR", str(Path.home() / ".config" / "tail_bridge")))
REGISTRY_PATH = STATE_DIR / "dev_projects.json"
ROOTS = tuple(Path(p).expanduser() for p in os.environ.get(
    "DEV_PROJECT_ROOTS",
    os.pathsep.join(str(Path.home() / d) for d in ("AndroidStudioProjects", "Projects")),
).split(os.pathsep) if p)

SCAN_DEPTH = 2                 # a project sits directly under a root, or one folder deeper
SKIP_DIRS = {"build", ".git", ".gradle", ".idea", "node_modules"}
CANDIDATE_TTL_SEC = 60         # discovery scans the disk; the phone asks rarely
GRADLE_FILE_MAX_BYTES = 200_000

PACKAGE_RE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$")
# Matched wherever they stand on the line (Kotlin `applicationId = "x"`, Groovy
# `applicationId "x"`, `android.defaultConfig.applicationId "x"`), since this is
# only a hint and must not depend on how a file is formatted.
APPLICATION_ID_RE = re.compile(r"""applicationId\s*=?\s*["']([\w.]+)["']""")
SUFFIX_RE = re.compile(r"""applicationIdSuffix\s*=?\s*["']([\w.]*)["']""")


class LinkError(ValueError):
    """The link request cannot be taken (bad package, unknown project) → HTTP 400."""


def is_package(value: str) -> bool:
    return bool(PACKAGE_RE.match(value))


def _is_gradle_project(directory: Path) -> bool:
    return (directory / "settings.gradle").is_file() or (directory / "settings.gradle.kts").is_file()


def application_ids(directory: Path) -> List[str]:
    """The Android application ids a project declares — the root module's
    Gradle files and its modules' one level down. Only a hint for the phone:
    a project that builds its id in code simply has none."""
    found: set = set()
    for path in [directory / "build.gradle", directory / "build.gradle.kts",
                 *sorted(directory.glob("*/build.gradle")), *sorted(directory.glob("*/build.gradle.kts"))]:
        try:
            if path.stat().st_size > GRADLE_FILE_MAX_BYTES:
                continue
            text = path.read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        suffix = "".join(SUFFIX_RE.findall(text)[:1])
        found.update(app_id + suffix for app_id in APPLICATION_ID_RE.findall(text))
    return sorted(found)


def discover(roots: Sequence[Path] = ROOTS) -> List[dict]:
    """Gradle projects under [roots], as candidates for registration.

    A project nested inside another one is skipped: with two ``settings``
    files on one path there is no telling which the user means.
    """
    found: List[dict] = []
    seen_dirs: set = set()
    for root in roots:
        if not root.is_dir():
            continue
        for depth in range(1, SCAN_DEPTH + 1):
            for directory in sorted(root.glob("*/" * depth)):
                if (directory.name in SKIP_DIRS or directory.name.startswith(".")
                        or directory.is_symlink() or not directory.is_dir()
                        or not _is_gradle_project(directory)):
                    continue
                if any(parent in seen_dirs for parent in directory.parents):
                    continue  # inside a project already listed
                seen_dirs.add(directory)
                found.append({"directory": str(directory), "name": directory.name,
                              "application_ids": application_ids(directory),
                              "git": (directory / ".git").exists()})
    return found


class Registry:
    """The projects, kept in one dict that lives as long as the process —
    the job service reads it, linking changes it in place — plus the
    candidate list the phone chooses a new project from."""

    def __init__(self, path: Optional[Path] = REGISTRY_PATH, seed: Optional[str] = None,
                 roots: Sequence[Path] = ROOTS) -> None:
        self.path = path
        self.roots = tuple(roots)
        self._seed = seed
        self._lock = threading.RLock()
        self.projects: Dict[str, Project] = {}
        self._candidates: Optional[List[dict]] = None
        self._candidates_at = 0.0
        self._mtime: Optional[int] = None
        self.load()

    @classmethod
    def in_memory(cls, projects: Dict[str, Project]) -> "Registry":
        """A registry with no file — for tests and embedded use."""
        registry = cls(path=None)
        with registry._lock:
            registry.projects.clear()
            registry.projects.update(projects)
        return registry

    def load(self) -> None:
        """The file when there is one, else the seed (``DEV_PROJECTS_JSON``)
        or the built-in default. A damaged file is moved aside, never
        overwritten with an empty registry."""
        with self._lock:
            raw = self._read()
            projects = load_projects(raw) if raw else load_projects(self._seed)
            self.projects.clear()
            self.projects.update(projects)

    def _read(self) -> Optional[str]:
        if self.path is None:
            return None
        try:
            raw = self.path.read_text(encoding="utf-8")
        except OSError:
            return None
        self._stamp()
        try:
            json.loads(raw)
        except ValueError:
            aside = self.path.with_suffix(".json.damaged")
            log.error("%s is not valid JSON — moved to %s; using the defaults", self.path, aside)
            try:
                self.path.replace(aside)
            except OSError:
                pass
            self._stamp()
            return None
        return raw

    def _stamp(self) -> None:
        try:
            self._mtime = self.path.stat().st_mtime_ns if self.path else None
        except OSError:
            self._mtime = None

    def _reload_if_changed(self) -> None:
        """The file can be edited by hand (a definition of done, say); a
        change is picked up here, without restarting the bridge."""
        if self.path is None:
            return
        try:
            mtime = self.path.stat().st_mtime_ns
        except OSError:
            return
        if mtime != self._mtime:
            self._mtime = mtime
            self.load()

    def _save(self) -> None:
        if self.path is None:
            return
        # A project on the default definition of done is stored without one,
        # so an edit to the default reaches it too; only a text of its own is kept.
        data = {name: {"dir": str(p.directory), "packages": list(p.packages),
                       **({"done": p.done} if p.done != default_done(name) else {}),
                       **({"track": p.track} if p.track else {})}
                for name, p in self.projects.items()}
        try:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            tmp = self.path.with_suffix(".json.tmp")
            tmp.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
            tmp.replace(self.path)
            self._stamp()
        except OSError as exc:
            log.error("could not write %s: %s", self.path, exc)

    # ── reads ────────────────────────────────────────────────────────────

    def get(self, name: Optional[str]) -> Optional[Project]:
        with self._lock:
            self._reload_if_changed()
            return self.projects.get(name or "")

    def names(self) -> List[str]:
        with self._lock:
            self._reload_if_changed()
            return sorted(self.projects)

    def project_for_package(self, package: str) -> Optional[Project]:
        with self._lock:
            return next((p for p in self.projects.values() if package in p.packages), None)

    def candidates(self, refresh: bool = False) -> List[dict]:
        """Discovered projects that are not registered yet, in path order;
        cached, since this walks the disk."""
        with self._lock:
            self._reload_if_changed()
            if not refresh and self._candidates is not None \
                    and time.monotonic() - self._candidates_at < CANDIDATE_TTL_SEC:
                return self._candidates
            registered = {os.path.realpath(p.directory) for p in self.projects.values()}
            found = [c for c in discover(self.roots) if os.path.realpath(c["directory"]) not in registered]
            self._candidates, self._candidates_at = found, time.monotonic()
            return found

    def view(self) -> dict:
        """What the phone's setup screen lists: every project with the
        packages leading to it, and the candidates for a new one."""
        with self._lock:
            self._reload_if_changed()
            projects = []
            for name, p in sorted(self.projects.items()):
                reason = None
                if not p.directory.is_dir():
                    reason = f"the checkout is missing on this machine: {p.directory}"
                # no git is not a reason to refuse: the job runs without a
                # snapshot, and the agent is told (dev_jobs.NO_GIT)
                projects.append({"name": name, "directory": str(p.directory),
                                 "packages": list(p.packages),
                                 "track": p.track,
                                 "application_ids": application_ids(p.directory)
                                 if p.directory.is_dir() else [],
                                 "git": (p.directory / ".git").exists() if p.directory.is_dir() else False,
                                 "available": reason is None, "reason": reason})
            return {"projects": projects, "candidates": list(self.candidates())}

    # ── changes ──────────────────────────────────────────────────────────

    def link(self, package: str, project: Optional[str] = None,
             directory: Optional[str] = None) -> Project:
        """Make [package] lead to a project: an existing one by [project]
        name, or — by [directory] — one that is discovered but not
        registered yet, which gets registered here. A package leads to one
        project, so it is taken away from whichever had it."""
        if not is_package(package):
            raise LinkError(f"{package!r} is not an Android package name")
        with self._lock:
            self._reload_if_changed()
            target = self._target(project, directory)
            for name, p in self.projects.items():
                if package in p.packages:
                    self.projects[name] = replace(p, packages=tuple(x for x in p.packages if x != package))
            target = replace(target, packages=tuple(sorted(set(target.packages) | {package})))
            self.projects[target.name] = target
            self._candidates = None          # a project just registered is no longer a candidate
            self._save()
            return target

    def unlink(self, package: str) -> bool:
        """The app opens Quick Capture again; False when it was not linked."""
        if not is_package(package):
            raise LinkError(f"{package!r} is not an Android package name")
        with self._lock:
            self._reload_if_changed()
            owner = self.project_for_package(package)
            if owner is None:
                return False
            self.projects[owner.name] = replace(
                owner, packages=tuple(x for x in owner.packages if x != package))
            self._save()
            return True

    def _target(self, project: Optional[str], directory: Optional[str]) -> Project:
        if project:
            found = self.projects.get(project)
            if found is None:
                raise LinkError(f"unknown project {project!r}; known: " + ", ".join(sorted(self.projects)))
            return found
        if not directory:
            raise LinkError("name a project, or a directory to register as one")
        wanted = str(Path(directory).resolve())
        existing = next((p for p in self.projects.values()
                         if str(p.directory) == wanted or str(p.directory.resolve()) == wanted), None)
        if existing is not None:
            return existing
        candidate = next((c for c in self.candidates(refresh=True) if c["directory"] == wanted), None)
        if candidate is None:
            raise LinkError("that directory is not a Gradle project found under this machine's project roots")
        return self._register(candidate)

    def _register(self, candidate: dict) -> Project:
        """A discovered project becomes a registered one, under its folder's
        name — numbered if that name is taken by another directory — with
        the Android definition of done, which the user can edit in the file."""
        base, name, n = candidate["name"], candidate["name"], 2
        while name in self.projects and str(self.projects[name].directory) != candidate["directory"]:
            name, n = f"{base}-{n}", n + 1
        project = Project(name, Path(candidate["directory"]), default_done(name))
        self.projects[name] = project
        log.info("registered dev project %s at %s", name, candidate["directory"])
        return project
