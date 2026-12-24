#!/usr/bin/env python3
"""A private git snapshot of the working tree before each unattended job.

An unattended agent works straight in the user's checkout, on top of whatever
is uncommitted there. Permission rules stop the obvious accidents, but they
are patterns, not a sandbox — so before the agent starts, everything that is
not ignored is captured as one commit on a private ref::

    refs/tail-bridge/dev-jobs/<job id>  →  commit (parent = HEAD) holding the working tree

It is taken with a throwaway index file (``GIT_INDEX_FILE``), so the user's
index, stash list, branches and working tree are not touched; the only trace
in the repository is the ref and its (content-addressed, hence shared) objects.
Untracked files are included — ``git stash create`` would miss them, and new
files are most of a work in progress. Ignored files (build output, ``.env``)
are not.

After a bad job, from the project's directory::

    git diff <sha>                  # what the job changed
    git checkout <sha> -- .         # every file back to how it was (this stages them)

…or from the phone: deleting the job's record offers to revert it, which
is [revert] here — every file that differs from the snapshot is written
back or removed, and the user's index is left as it is.

Only the newest jobs keep their snapshot (``DEV_SNAPSHOT_KEEP``, default 30);
older refs are deleted when the job store prunes, and git's own gc reclaims
what they alone referenced.
"""

from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
from pathlib import Path
from typing import Iterable, List, Optional, Tuple

NAMESPACE = "refs/tail-bridge/dev-jobs"
GIT_TIMEOUT_SEC = 120
IDENTITY = ("Tail Bridge", "tail-bridge@localhost")   # never depends on git config


class SnapshotError(RuntimeError):
    """The tree could not be captured — the job must not start without it."""


def ref_for(job_id: str) -> str:
    return f"{NAMESPACE}/{job_id}"


def take(repo: Path, job_id: str) -> dict:
    """Capture [repo]'s working tree on the job's private ref.

    Returns ``{"ref": …, "sha": …}``; raises [SnapshotError] with git's
    complaint. Never raises for a missing git or a non-repository: the message
    says so and the caller fails the job before any agent runs.
    """
    repo = Path(repo).resolve()
    if not repo.is_dir():
        raise SnapshotError(f"{repo} does not exist")
    tmp = tempfile.mkdtemp(prefix="tail-dev-snapshot-")
    try:
        env = dict(os.environ, GIT_INDEX_FILE=os.path.join(tmp, "index"),
                   GIT_AUTHOR_NAME=IDENTITY[0], GIT_AUTHOR_EMAIL=IDENTITY[1],
                   GIT_COMMITTER_NAME=IDENTITY[0], GIT_COMMITTER_EMAIL=IDENTITY[1])
        head = _git(repo, env, "rev-parse", "--verify", "--quiet", "HEAD", check=False)
        if head is not None:                       # None: a repo without commits
            _git(repo, env, "read-tree", "HEAD")   # so deletions are captured too
        _git(repo, env, "add", "--all", "--", ".")
        tree = _git(repo, env, "write-tree") or ""
        parents: list = ["-p", head] if head is not None else []
        sha = _git(repo, env, "commit-tree", tree, "-m",
                   f"Tail Bridge: working tree before dev job {job_id}", *parents) or ""
        _git(repo, None, "update-ref", ref_for(job_id), sha)
        return {"ref": ref_for(job_id), "sha": sha}
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def is_repo(repo: Path) -> bool:
    """Whether [repo] is inside a git repository at all."""
    return _git(repo, None, "rev-parse", "--git-dir", check=False) is not None


def take_if_repo(repo: Path, job_id: str) -> Optional[dict]:
    """[take] where there is a repository to snapshot; None where there is
    not. A project that has no git yet still gets its jobs — the agent is
    simply told so, and the job runs without this safety net."""
    return take(repo, job_id) if is_repo(repo) else None


CHUNK = 40                      # paths per command, so no command line grows unbounded


def changed(repo: Path, sha: str) -> List[Tuple[str, str]]:
    """What differs between the snapshot [sha] and the working tree now —
    the job's work, and anything else changed since, untracked files
    included: ``(status, path)`` with path relative to the repository root.
    An `A` is a file that did not exist when the snapshot was taken.

    The tree of "now" is built on the snapshot's own, as [take] builds on
    HEAD. From an empty index, ``git add --all`` skips a file that is
    tracked yet matches an ignore rule — to that index it is untracked and
    ignored — so the file was missing from the tree and came out as
    changed (`D`) on every look, though nothing had touched it. A file
    that was never tracked and is ignored (build output) is left out
    either way."""
    repo = Path(repo).resolve()
    tmp = tempfile.mkdtemp(prefix="tail-dev-snapshot-")
    try:
        env = dict(os.environ, GIT_INDEX_FILE=os.path.join(tmp, "index"))
        _git(repo, env, "read-tree", sha)
        _git(repo, env, "add", "--all", "--", ".")
        tree = _git(repo, env, "write-tree") or ""
        out = _git(repo, None, "diff-tree", "-r", "--name-status", "--no-renames", "-z",
                   sha, tree) or ""
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    fields = out.split("\0")
    return [(fields[i], fields[i + 1]) for i in range(0, len(fields) - 1, 2)]


def revert(repo: Path, sha: str) -> List[str]:
    """Put the working tree back to the snapshot [sha], for every file that
    differs from it: files changed or deleted since are written back as
    they were, files created since are removed. Ignored files (build
    output) are left. The user's index is not touched, so what was
    uncommitted before the job is uncommitted again. Returns the paths."""
    repo = Path(repo).resolve()
    back, gone = [], []
    for status, path in changed(repo, sha):
        (gone if status == "A" else back).append(path)
    tmp = tempfile.mkdtemp(prefix="tail-dev-snapshot-")
    try:
        env = dict(os.environ, GIT_INDEX_FILE=os.path.join(tmp, "index"))
        _git(repo, env, "read-tree", sha)
        for start in range(0, len(back), CHUNK):
            _git(repo, env, "checkout-index", "-f", "--", *back[start:start + CHUNK])
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    for path in gone:
        target = repo / path
        if target.is_file() or target.is_symlink():
            target.unlink()
        # a directory in its place (a submodule): left alone
        folder = target.parent
        while folder != repo and not any(folder.iterdir()):   # a folder that held only new files
            folder.rmdir()
            folder = folder.parent
    return sorted(back + gone)


def forget(repo: Path, job_id: str) -> bool:
    """Delete the job's snapshot ref; False when there was none."""
    ref = ref_for(job_id)
    if _git(repo, None, "rev-parse", "--verify", "--quiet", ref, check=False) is None:
        return False
    _git(repo, None, "update-ref", "-d", ref)
    return True


def existing(repo: Path) -> Iterable[str]:
    """Job ids that have a snapshot ref in [repo]."""
    out = _git(repo, None, "for-each-ref", "--format=%(refname)", NAMESPACE, check=False)
    prefix = NAMESPACE + "/"
    return [line[len(prefix):] for line in (out or "").splitlines() if line.startswith(prefix)]


def _git(repo: Path, env: Optional[dict], *args: str, check: bool = True) -> Optional[str]:
    cmd = ["git", "-C", str(repo), *args]
    try:
        proc = subprocess.run(cmd, stdin=subprocess.DEVNULL, capture_output=True, text=True,
                              env=env, timeout=GIT_TIMEOUT_SEC)
    except FileNotFoundError:
        raise SnapshotError("git is not installed on this machine") from None
    except subprocess.TimeoutExpired:
        raise SnapshotError(f"git {' '.join(args[:2])} did not finish in {GIT_TIMEOUT_SEC}s") from None
    if proc.returncode != 0:
        if not check:
            return None
        detail = " ".join((proc.stderr or proc.stdout).split())[-300:] or f"exit code {proc.returncode}"
        raise SnapshotError(f"git {' '.join(args[:2])} failed: {detail}")
    return proc.stdout.strip() or None
