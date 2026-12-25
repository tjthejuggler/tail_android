#!/usr/bin/env python3
"""Approving a job from the phone: what would be committed, and whether it landed.

A finished job leaves its work uncommitted in the checkout, on top of whatever
else the user has not committed there. Approving it must commit the job's work
and nothing else, so the bridge — not the agent — draws the line:

- What changed is the difference between the working tree now and the
  snapshot taken before the job started (dev_snapshot.py): tracked files,
  untracked files, deletions. Everything else that is dirty in the checkout
  was already dirty when that snapshot was taken, and is left alone.
- The bridge stages exactly those paths. The agent that then writes the
  commit message and pushes cannot stage a thing: its rules allow reading
  and four git commands, nothing else (dev_job_runner.COMMIT_RULES).
- Afterwards the bridge reads git's own answer — which commit was made, what
  it touched, whether the branch's upstream now points at it — rather than
  trusting the agent's summary.

Every call is bounded, and nothing here can wait for a prompt. Git runs from
the repository's top level, whoever calls with a sub-directory of it, because
the paths it names are relative to that.
"""

from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
from pathlib import Path
from typing import Dict, List, Optional, Sequence

GIT_TIMEOUT_SEC = 90
FETCH_TIMEOUT_SEC = 12          # reaching the remote is best-effort, never a long wait
MAX_FILES = 300                 # the preview names this many paths to the phone, then counts the rest
MAX_PENDING = 2000              # more changed files than this is not something to approve from a phone
STAGE_CHUNK = 40                # paths per `git add`, so no command line grows unbounded

ADDED, MODIFIED, DELETED = "A", "M", "D"
EMPTY_TREE = "4b825dc642cb6eb9a060e54bf8d69288fbee4904"   # what a repository without commits diffs against
NO_BASELINE = ("the snapshot taken before this job is gone: nothing new will be "
               "committed, only commits already made can be pushed")


class GitError(RuntimeError):
    """git could not answer — with what it said."""


def _env(**extra: str) -> dict:
    """The bridge's environment for git, never prompting and never tied to
    another index or repository (a ``GIT_INDEX_FILE`` of the bridge's own
    would be fatal here)."""
    env = {k: v for k, v in os.environ.items()
           if k not in ("GIT_INDEX_FILE", "GIT_DIR", "GIT_WORK_TREE")}
    env["GIT_TERMINAL_PROMPT"] = "0"
    env["GIT_OPTIONAL_LOCKS"] = "0"          # reading must not take the index lock
    env.update(extra)
    return env


def _git(repo: Path, *args: str, env: Optional[dict] = None, check: bool = True,
         timeout: float = GIT_TIMEOUT_SEC) -> Optional[str]:
    """git's stdout; None when git said no and [check] is False."""
    cmd = ["git", "-C", str(repo), *args]
    try:
        proc = subprocess.run(cmd, stdin=subprocess.DEVNULL, capture_output=True, text=True,
                              errors="replace", env=env if env is not None else _env(), timeout=timeout)
    except FileNotFoundError:
        raise GitError("git is not installed on this machine") from None
    except subprocess.TimeoutExpired:
        raise GitError(f"git {' '.join(args[:2])} did not finish in {int(timeout)}s") from None
    if proc.returncode != 0:
        if not check:
            return None
        detail = " ".join((proc.stderr or proc.stdout).split())[-300:]
        raise GitError(f"git {' '.join(args[:2])} failed: {detail or f'exit code {proc.returncode}'}")
    return proc.stdout


def _root(repo: Path) -> Path:
    """The repository's top-level directory, or GitError when there is none."""
    top = (_git(repo, "rev-parse", "--show-toplevel", check=False) or "").strip()
    if not top:
        raise GitError(f"{repo} is not a git repository, so there is nothing to commit to")
    return Path(top)


def _paths(raw: Optional[str]) -> List[str]:
    return [p for p in (raw or "").split("\0") if p]


def _count(repo: Path, revision_range: str) -> int:
    out = (_git(repo, "rev-list", "--count", revision_range, check=False) or "").strip()
    return int(out) if out.isdigit() else 0


def _lines(field: str) -> int:
    """A numstat column: a count, or 0 for a binary file's ``-``."""
    return int(field) if field.isdigit() else 0


def _file_lines(path: Path) -> int:
    try:
        with open(path, "rb") as f:
            head = f.read(8192)
        if b"\0" in head:
            return 0                       # binary: line counts would mean nothing
        with open(path, "rb") as f:
            return sum(buf.count(b"\n") for buf in iter(lambda: f.read(1 << 16), b""))
    except OSError:
        return 0


def _tracking(place: dict) -> Optional[str]:
    """What "not on the remote yet" is measured against: the branch's
    upstream, or — for a branch that has none yet — where it would go."""
    if place.get("upstream"):
        return place["upstream"]
    if place.get("remote") and place.get("branch"):
        return f"{place['remote']}/{place['branch']}"
    return None


def where(repo: Path) -> dict:
    """Where the checkout stands: its branch, its upstream, a remote and the tip."""
    repo = Path(repo)
    if _git(repo, "rev-parse", "--show-toplevel", check=False) is None:
        return {"repo": False, "root": None, "branch": None, "upstream": None, "remote": None, "head": None}
    repo = _root(repo)
    branch = (_git(repo, "rev-parse", "--abbrev-ref", "HEAD", check=False) or "").strip()
    upstream = (_git(repo, "rev-parse", "--abbrev-ref", "--symbolic-full-name", "@{u}",
                     check=False) or "").strip()
    remotes = (_git(repo, "remote", check=False) or "").split()
    head = (_git(repo, "rev-parse", "--verify", "--quiet", "HEAD", check=False) or "").strip()
    return {"repo": True, "root": str(repo),
            "branch": None if branch in ("", "HEAD") else branch,       # "HEAD": on no branch
            "upstream": upstream or None,
            "remote": upstream.split("/", 1)[0] if upstream else (remotes[0] if remotes else None),
            "head": head or None}


def fetch(repo: Path, remote: Optional[str]) -> Optional[str]:
    """`git fetch`, so "not on the remote yet" is what the remote says now and
    not a stale memory of it. None when it went through or there is nothing
    to fetch from; otherwise why it did not. Best-effort: an unreachable
    remote is a warning, never a failure."""
    if not remote:
        return None
    try:
        if _git(repo, "fetch", "--quiet", "--no-tags", remote, check=False, timeout=FETCH_TIMEOUT_SEC) is not None:
            return None
    except GitError:
        pass
    return "the remote could not be reached — the push may fail"


def pending(repo: Path, baseline: str) -> List[dict]:
    """What changed in the working tree since the [baseline] snapshot commit,
    by path. Each entry: ``path``; ``status`` against HEAD — [ADDED],
    [MODIFIED] or [DELETED]; and the ``add`` / ``del`` line counts.

    The snapshot is read into a throwaway index, so the user's index is not
    touched: `git diff` from there names what was modified or deleted, and
    `ls-files --others` what is new since. Of those, only what still differs
    from HEAD counts: a path committed since — by hand, or by an approval
    whose answer never reached the phone — is not pending a second time. A
    file that was untracked before the job and is gone now was never anything
    to commit, and is dropped.
    """
    repo = _root(repo)
    tracked = set(_paths(_git(repo, "ls-tree", "-r", "--name-only", "-z", "HEAD", check=False)))
    dirty = set(_paths(_git(repo, "diff", "--name-only", "-z", "--no-renames", "HEAD", check=False)))
    dirty |= set(_paths(_git(repo, "ls-files", "--others", "--exclude-standard", "-z")))
    tmp = tempfile.mkdtemp(prefix="tail-dev-pending-")
    try:
        env = _env(GIT_INDEX_FILE=os.path.join(tmp, "index"))
        if _git(repo, "read-tree", baseline, env=env, check=False) is None:
            raise GitError(f"the pre-job snapshot {baseline[:10]} could not be read")
        changed = _paths(_git(repo, "diff", "--numstat", "-z", "--no-renames", "--no-ext-diff",
                              "--no-textconv", env=env))
        created = _paths(_git(repo, "ls-files", "--others", "--exclude-standard", "-z", env=env))
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    out: Dict[str, dict] = {}
    for record in changed:                         # with -z: one NUL-terminated "<added>\t<deleted>\t<path>" per file
        add, delete, path = record.split("\t", 2)  # (three fields it is not: that parsed nothing — caught by test)
        here = (repo / path).exists()
        if path not in tracked and not here:
            continue                     # untracked before the job, gone now: a scratch file
        if path not in dirty:
            continue                     # equal to HEAD again: committed since, not pending twice
        status = MODIFIED if here and path in tracked else ADDED if here else DELETED
        out[path] = {"path": path, "status": status, "add": _lines(add), "del": _lines(delete)}
    for path in created:
        if path in tracked:
            continue                     # committed by hand since the snapshot
        out[path] = {"path": path, "status": ADDED, "add": _file_lines(repo / path), "del": 0}
    return sorted(out.values(), key=lambda entry: entry["path"])


def staged(repo: Path) -> List[str]:
    """What the checkout's own index has staged: its "Changes to be committed"."""
    return _paths(_git(_root(repo), "diff", "--cached", "--name-only", "-z", "--no-renames", check=False))


def stage(repo: Path, paths: Sequence[str]) -> None:
    """Stage exactly [paths] — new, changed and deleted alike — and nothing else."""
    repo = _root(repo)
    env = _env(GIT_LITERAL_PATHSPECS="1")       # a path is a path, never a glob
    for start in range(0, len(paths), STAGE_CHUNK):
        _git(repo, "add", "--all", "--", *paths[start:start + STAGE_CHUNK], env=env)


def on_remote(repo: Path, sha: str) -> Optional[bool]:
    """Whether [sha] is on some remote-tracking branch of this checkout: it
    was pushed, by whoever. None when git could not say."""
    out = _git(_root(repo), "branch", "-r", "--contains", sha, check=False)
    return bool(out.strip()) if out is not None else None


def preview(repo: Path, baseline: Optional[str], place: Optional[dict] = None,
            track: str = "", pushing: bool = True) -> dict:
    """Everything the phone shows before approving — the files, the branch,
    what is not on the remote yet — and ``blocked``: why nothing may be
    committed (None when it may). Warnings are things to know, not stoppers.

    ``files`` is the whole list: what is staged later is exactly this. A
    caller showing it trims it (see [MAX_FILES]) and counts the rest.
    ``track`` is set for a checkout that follows a branch of its remote
    (dev_host.land): there a remote that has moved is no reason to stop —
    the commit is put on top of the newer commits when it is landed.
    With [pushing] off (a commit that stays on this machine — dev_autocommit.py)
    the remote is neither asked nor a reason to stop.
    """
    repo = Path(repo)
    place = place or where(repo)
    out = {"repo": place["repo"], "branch": place["branch"], "upstream": place["upstream"],
           "remote": place["remote"], "head": place["head"],
           "files": [], "pending": 0, "unpushed": None, "remote_ahead": None,
           "warnings": [], "blocked": None}

    def block(reason: str) -> None:
        if out["blocked"] is None:            # the first reason is the one to show
            out["blocked"] = reason

    if not place["repo"]:
        block(f"{repo.name} is not a git repository, so there is nothing to commit to")
        return out
    repo = Path(place["root"])
    if place["branch"] is None:
        # git answers "HEAD" to both: a checkout on no branch, and a branch that has no commit yet
        block("the checkout is on no branch (detached HEAD), so there is nothing to push" if place["head"]
              else "this repository has no commits yet, so there is nothing to add an approval to — "
                   "make its first commit on the laptop")
        return out
    if not pushing:
        pass          # nothing will be pushed: the remote is not the run's to consult
    elif not place["remote"]:
        out["warnings"].append("the repository has no remote: the commit stays on this machine")
    else:
        unreachable = fetch(repo, place["remote"])
        if unreachable:
            out["warnings"].append(unreachable)
    tracking = _tracking(place)
    if pushing and tracking and place["head"]:
        if _git(repo, "rev-parse", "--verify", "--quiet", f"{tracking}^{{commit}}", check=False) is not None:
            out["unpushed"] = _count(repo, f"{tracking}..HEAD")
            out["remote_ahead"] = _count(repo, f"HEAD..{tracking}")
        else:
            out["unpushed"] = max(1, _count(repo, "HEAD"))    # the branch is not on the remote at all
            out["remote_ahead"] = 0
    if baseline:
        files = pending(repo, baseline)
        out["pending"], out["files"] = len(files), files
        wanted = {entry["path"] for entry in files}
        outside = [p for p in staged(repo) if p not in wanted]
        if outside:
            more = f" and {len(outside) - 5} more" if len(outside) > 5 else ""
            block("changes of your own are staged in git outside this work ("
                  + ", ".join(outside[:5]) + more + ") — commit or unstage them on the laptop first")
        if len(files) > MAX_PENDING:
            block(f"{len(files)} files have changed since the snapshot — too many to approve from the "
                  "phone; commit them on the laptop")
        # A file is committed whole. One that already held edits of the user's
        # own when the job started takes them along — said here, before it happens.
        base = (_git(repo, "rev-parse", "--verify", "--quiet", f"{baseline}^", check=False)
                or EMPTY_TREE).strip()
        was_open = set(_paths(_git(repo, "diff", "--name-only", "-z", "--no-renames", base, baseline,
                                   check=False)))
        carried = sorted(wanted & was_open)
        if carried:
            names = ", ".join(carried[:3]) + (", …" if len(carried) > 3 else "")
            out["warnings"].append(f"{len(carried)} of these files already held edits of your own, "
                                   f"uncommitted before the job ({names}) — each is committed whole, "
                                   "those edits with it")
    else:
        out["warnings"].append(NO_BASELINE)
    if out["remote_ahead"] and (out["unpushed"] or out["pending"]):
        moved = f"the remote has {out['remote_ahead']} commit(s) this checkout does not"
        if track:
            out["warnings"].append(f"{moved}: the commit is put on top of them when it is pushed — "
                                   "or, where the two touch the same lines, on a branch of its own")
        else:
            block(f"{moved}, so the push would be refused — pull on the laptop first")
    return out


def tip(repo: Path) -> dict:
    """The commit HEAD is on: its short sha and subject."""
    line = _git(_root(repo), "log", "-1", "--format=%h%x00%s", check=False)
    sha, _, subject = (line or "").strip().partition("\0")
    return {"sha": sha or None, "subject": subject or None}


def relation(repo: Path, before: Optional[str], after: Optional[str]) -> str:
    """How the tip [after] stands to the tip [before] it — git's own answer,
    where a count of commits cannot tell: an amended commit and a new one
    are both "one commit different". One of:

    - ``"same"``: nothing moved (or there was and is nothing to compare);
    - ``"amended"``: a different commit on the same parent — the one before
      it was rewritten (the first commit of a repository: rewritten too);
    - ``"added"``: [before] is an ancestor of [after] — commits on top;
    - ``"rewritten"``: none of these — history was replaced.
    """
    repo = _root(repo)
    if not before or not after:
        return "same"
    after_sha = (_git(repo, "rev-parse", "--verify", "--quiet", f"{after}^{{commit}}", check=False) or "").strip()
    if not after_sha or after_sha == before:
        return "same"
    if (_git(repo, "merge-base", "--is-ancestor", before, after_sha, check=False)) is not None:
        return "added"
    old_parent = (_git(repo, "rev-parse", "--verify", "--quiet", f"{before}^", check=False) or "").strip()
    new_parent = (_git(repo, "rev-parse", "--verify", "--quiet", f"{after_sha}^", check=False) or "").strip()
    return "amended" if old_parent == new_parent else "rewritten"


def verify(repo: Path, before: dict, paths: Sequence[str]) -> dict:
    """What a commit job did, as git tells it afterwards.

    ``new_commits`` and ``sha`` / ``subject``: the tip now against the tip
    before. ``extra``: paths those commits touched that were not the approved
    work (empty unless the agent found a way around its rules). ``pushed``:
    whether the remote-tracking ref now points at the tip — None when there
    is no remote to push to. ``staged``: approved paths still waiting in the
    index, which is what is left when no commit was made.
    """
    repo = _root(repo)
    now, wanted = where(repo), set(paths)
    out = {"head_before": before.get("head"), "sha": None, "subject": None, "new_commits": 0,
           "branch": now["branch"], "upstream": now["upstream"], "pushed": None,
           "extra": [], "staged": [p for p in staged(repo) if p in wanted]}
    tip = _git(repo, "log", "-1", "--format=%h%x00%s", check=False)
    if tip is not None and now["head"]:
        sha, _, subject = tip.strip().partition("\0")
        out.update(sha=sha, subject=subject or None)
        if not before.get("head"):                     # the repository's first commit
            out["new_commits"] = 1
            touched = _paths(_git(repo, "ls-tree", "-r", "--name-only", "-z", "HEAD", check=False))
        elif before["head"] != now["head"]:
            out["new_commits"] = _count(repo, f"{before['head']}..{now['head']}")
            touched = _paths(_git(repo, "diff", "--name-only", "-z", "--no-renames",
                                  before["head"], now["head"], check=False))
        else:
            touched = []
        out["extra"] = [p for p in touched if p not in wanted]
    tracking = _tracking(now)
    if tracking and now["head"]:
        at = (_git(repo, "rev-parse", "--verify", "--quiet", f"{tracking}^{{commit}}", check=False) or "").strip()
        out["pushed"] = at == now["head"]          # a branch that never reached the remote: False
    return out
