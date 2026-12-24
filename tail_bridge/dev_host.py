#!/usr/bin/env python3
"""What a job needs from the machine it runs on — done by the bridge, around
the agent's work.

The laptop is where the user works. Its checkout is wherever the user left
it, and the phone is attached to its adb already, so nothing is done there.

An always-on server is neither. Its checkout is a clone nobody edits that
follows a branch of its remote (the project's ``track`` entry in the
registry, e.g. ``origin/main``), and this module does what that takes:

- Before a job ([prepare]) the clone is brought up to the branch it follows
  — only forward, and only when nothing is uncommitted there. A job's work
  waits for its approval on top of the checkout exactly as it does on a
  laptop, a later job is made on top of it, and a commit that could not be
  pushed is never thrown away. Then the phone, which reaches the server over
  Tailscale, is attached to the server's adb — so to the agent it is the
  same phone on the same adb as on a laptop, and the definition of done
  needs no word about where it runs.
- When an approval is landed ([land]) the agent only commits, and the bridge
  pushes: by then the remote may have moved (the laptop pushes too), so the
  commit is first put on top of the newer commits. Where that does not go
  cleanly, it is pushed to a branch of its own rather than left behind —
  but only once the clone is back where the commit was made, and never
  while the checkout is not clean after the commit.
- Which is why a job whose changes would be put back onto a clone that has
  moved on since cannot be reverted from the phone ([base_moved]): the
  newer commits would be undone with them.

Nothing in [prepare] may keep a job from starting: whatever fails is
logged, and the job runs on what there is.

Environment (all optional): ``DEV_ADB_TARGET`` — ``host:port`` of the
phone's adb; unset, no phone is attached. Git and adb run with a ``HOME``
even where the service has none, so git finds its credentials and adb its
key.
"""

from __future__ import annotations

import logging
import os
import shutil
import subprocess
from pathlib import Path
from typing import List, Optional, Tuple

from dev_job_prompt import Project

log = logging.getLogger(__name__)

ADB_TARGET = os.environ.get("DEV_ADB_TARGET", "").strip()
GIT_TIMEOUT_SEC = 120         # a fetch on a slow line
REBASE_TIMEOUT_SEC = 300
ADB_TIMEOUT_SEC = 20
SIDE_BRANCH = "tail-dev"      # where a commit that conflicts with newer work goes


class HostError(RuntimeError):
    """Git or adb did not answer as expected."""


def _env() -> dict:
    """The bridge's environment for git and adb: never a prompt, never tied
    to another index — and with a HOME (a systemd unit without ``User=``
    has none; git looks for its credentials and adb for its key by it)."""
    env = {k: v for k, v in os.environ.items()
           if k not in ("GIT_INDEX_FILE", "GIT_DIR", "GIT_WORK_TREE")}
    env["HOME"] = str(Path.home())
    env["GIT_TERMINAL_PROMPT"] = "0"
    env["GIT_EDITOR"] = ":"           # nothing here may open an editor
    return env


def _exec(cmd: List[str], timeout: float) -> Tuple[int, str]:
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, errors="replace", timeout=timeout,
                              stdin=subprocess.DEVNULL, env=_env())
    except FileNotFoundError:
        return 127, f"{cmd[0]} is not installed on this machine"
    except subprocess.TimeoutExpired:
        return 124, f"{' '.join(cmd[:3])} did not finish in {int(timeout)}s"
    return proc.returncode, (proc.stderr or "") + (proc.stdout or "")    # as it was said, lines and all


def _try(repo: Path, *args: str, timeout: float = GIT_TIMEOUT_SEC) -> Tuple[bool, str]:
    """Whether git took [args] in [repo], and the end of what it said."""
    code, said = _exec(["git", "-C", str(repo), *args], timeout)
    return code == 0, " ".join(said.split())[-300:]


def _git(repo: Path, *args: str, timeout: float = GIT_TIMEOUT_SEC) -> str:
    """git's stdout in [repo]; [HostError] with what it said otherwise."""
    try:
        proc = subprocess.run(["git", "-C", str(repo), *args], capture_output=True, text=True,
                              errors="replace", timeout=timeout, stdin=subprocess.DEVNULL, env=_env())
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise HostError(f"git {' '.join(args[:2])} did not finish: {exc}") from None
    if proc.returncode != 0:
        raise HostError(" ".join((proc.stderr or proc.stdout).split())[-300:]
                        or f"git {' '.join(args[:2])}: exit code {proc.returncode}")
    return proc.stdout


def _split(ref: str) -> Tuple[str, str]:
    """``remote/branch`` as its two parts; a branch may hold a slash itself."""
    remote, _, branch = ref.partition("/")
    if not remote or not branch:
        raise HostError(f"{ref!r} is not remote/branch")
    return remote, branch


def _count(repo: Path, revision_range: str) -> int:
    out = _git(repo, "rev-list", "--count", revision_range).strip()
    return int(out) if out.isdigit() else 0


def _clean(repo: Path) -> bool:
    return not _git(repo, "status", "--porcelain").strip()


def follow(repo: Path, ref: str) -> Optional[str]:
    """Bring [repo] up to [ref] (``remote/branch``) of its remote, when it is
    clean and only ever forward.

    None when nothing was done: it was current, something is uncommitted
    there (a job's work waiting for its approval), or the histories have
    parted — a commit that was never pushed stays where it is. Raises
    [HostError] only when git itself could not be asked.
    """
    remote, branch = _split(ref)
    if not _clean(repo):
        # said once per job: a clone that is not brought forward looks like one
        # that is current, and only this line tells the two apart
        log.info("%s keeps its uncommitted work: the checkout is not moved forward to %s", repo.name, ref)
        return None
    before = _git(repo, "rev-parse", "--short", "HEAD").strip()
    _git(repo, "fetch", "--quiet", remote, branch)
    after = _git(repo, "rev-parse", "--short", "--verify", "--quiet", ref).strip()
    if after == before:
        return None
    try:
        _git(repo, "merge", "--ff-only", "--quiet", ref)
    except HostError as exc:
        log.info("%s keeps %s: it could not be moved forward to %s (%s)", repo.name, before, after, exc)
        return None
    return f"the checkout was moved forward from {before} to {after} ({ref})"


def base_moved(repo: Path, snapshot: str) -> Optional[str]:
    """Why a job's changes cannot be put back onto [repo]: its checkout has
    moved forward since the snapshot was taken (it follows a branch), so
    writing the snapshot's files back would undo the newer commits too.
    None when the checkout is where it was, or git could not say."""
    try:
        parent = _git(repo, "rev-parse", "--verify", "--quiet", f"{snapshot}^").strip()
        head = _git(repo, "rev-parse", "--verify", "--quiet", "HEAD").strip()
    except HostError:
        return None                       # nothing to compare: a repository without commits
    if parent and head and parent != head:
        return ("the checkout has moved forward since this job ran — it follows its branch — so "
                "putting its files back would undo the newer commits too. Delete it without "
                "reverting, or revert the files by hand")
    return None


def attach(target: str) -> Optional[str]:
    """`adb connect` the phone at [target], so it is there for the job's
    install. What adb said, in a line; None when there is no adb to ask.
    Never raises: a phone that cannot be reached is the agent's to report
    ("`adb devices` lists nothing" is in the definition of done)."""
    adb = shutil.which("adb")
    if adb is None:
        log.info("no adb on the PATH, so the phone at %s is not attached", target)
        return None
    try:
        code, said = _exec([adb, "connect", target], ADB_TIMEOUT_SEC)
    except OSError as exc:
        log.info("adb could not attach the phone at %s: %s", target, exc)
        return None
    return " ".join(said.split())[:200] or f"adb connect {target}"


def prepare(project: Project, target: str = ADB_TARGET) -> List[str]:
    """Before a job starts on [project]: its checkout forward, the phone
    attached. A line for each thing that was done, for the log. A laptop
    project has no ``track`` and no target, so this is empty there."""
    notes: List[Optional[str]] = []
    if project.track:
        notes.append(_step(project, f"moving the checkout forward to {project.track}", follow,
                           project.directory, project.track))
    if target:
        notes.append(_step(project, f"attaching the phone at {target}", attach, target))
    return [line for line in notes if line]


def land(repo: Path, ref: str, job_id: str) -> dict:
    """Put the commits of an approval on [ref] (``remote/branch``): the last
    thing a commit job does on a clone that follows a branch.

    The commit is made already; whether the remote took it since is what
    was not known. So: the remote is read, and when it has moved the local
    commits are put on top of its newer ones — a rebase, on a clean tree.
    A rebase that stops on a conflict is undone, and the commits go to a
    branch of their own (``tail-dev/<job>``) instead, where nothing is lost
    and a person can merge them; the clone is then put back on its branch.

    Two things are not taken on trust. The undo: the commit goes to the
    branch of its own only once the clone is found back on it, with no
    rebase stopped in it — a rebase killed on the way (a lock left behind,
    the bridge restarted) leaves HEAD elsewhere, and pushing that would
    push the wrong thing. And the checkout: nothing is pushed while tracked
    files are still changed or staged, which is what a partial commit leaves
    (``git commit <path>`` is on the agent's list); a rebase would refuse
    the index, and half the approved work would count as approved.

    Returns ``{"rebased", "side", "behind", "error"}``: ``side`` is the
    branch when the work went to one, and ``error`` is why nothing reached
    the remote — either way, in git's words. With an error, ``stuck`` says
    the clone was left mid-rebase and needs a person; without one,
    ``left_behind`` is git's word when the clone could not be put back after
    the push to the branch of its own. Raises [HostError] only when git
    itself could not be asked before anything was pushed.
    """
    remote, branch = _split(ref)
    out = {"rebased": False, "side": None, "behind": 0, "error": None}
    made = _git(repo, "rev-parse", "HEAD").strip()          # the commit as the agent made it
    _git(repo, "fetch", "--quiet", remote, branch)
    out["behind"] = _count(repo, f"HEAD..{ref}")
    open_ = _git(repo, "status", "--porcelain", "--untracked-files=no").strip()
    if open_:
        out["error"] = (f"the checkout is not clean after the commit ({_named(open_)}), so part of the approved "
                        "work may still be waiting there; nothing was pushed")
        return out
    if out["behind"]:
        ok, said = _try(repo, "rebase", ref, timeout=REBASE_TIMEOUT_SEC)
        if ok:
            out["rebased"] = True
        else:
            _, undo = _try(repo, "rebase", "--abort")      # back to where it was: conflict markers and all gone
            if _git(repo, "rev-parse", "HEAD").strip() != made or _stopped_rebase(repo):
                out["stuck"] = True
                out["error"] = (f"the remote has moved and the commit does not go on top of it ({said}); the "
                                f"rebase was stopped and the checkout could not be put back "
                                f"({undo or 'git said nothing'}). Nothing was pushed: the commit {made[:7]} is "
                                f"still on the clone's branch. On this machine, in {repo}: `git rebase --abort`")
                return out
            out["side"] = f"{SIDE_BRANCH}/{job_id}"
            return _aside(repo, remote, branch, out, said)
    ok, said = _try(repo, "push", remote, f"HEAD:refs/heads/{branch}")
    if not ok:
        out["error"] = f"the push to {ref} was refused: {said}"
    return out


def _named(status: str) -> str:
    """The paths of a `git status --porcelain`, the first few."""
    paths = [line[3:] for line in status.splitlines()]
    more = f" and {len(paths) - 3} more" if len(paths) > 3 else ""
    return ", ".join(paths[:3]) + more


def _stopped_rebase(repo: Path) -> bool:
    """Whether a rebase was stopped in [repo] and never finished nor undone."""
    for name in ("rebase-merge", "rebase-apply"):
        path = Path(_git(repo, "rev-parse", "--git-path", name).strip())
        if (path if path.is_absolute() else repo / path).exists():
            return True
    return False


def _aside(repo: Path, remote: str, branch: str, out: dict, conflict: str) -> dict:
    """The commits did not go on top of the remote's: onto their own branch,
    and the clone back on its branch. Raises only before the push — after it
    the commit is on the remote, and whatever git then says is kept in
    ``left_behind`` rather than thrown."""
    side = out["side"]
    ok, said = _try(repo, "push", remote, f"HEAD:refs/heads/{side}")
    if not ok:
        out.update(side=None, error=f"the remote has moved and the commit does not go on top of it "
                                    f"({conflict}); the push to the branch {side} was refused too: {said}")
        return out
    clean, said = _try(repo, "status", "--porcelain", "--untracked-files=no")
    if clean and not said.strip():
        code, said = _exec(["git", "-C", str(repo), "reset", "--hard", "--quiet", f"{remote}/{branch}"],
                           GIT_TIMEOUT_SEC)
        if code == 0:
            return out
        why = " ".join(said.split("\n\n")[0].split())     # git's complaint, whole — not the advice printed after it
        log.warning("%s could not be put back on %s/%s after its approval went to %s: %s",
                    repo, remote, branch, side, why)
    else:
        why = f"it still has uncommitted changes ({said.strip()[-160:]})"
        log.warning("%s still holds uncommitted changes after the approval: left on the commit", repo)
    out["left_behind"] = why[-200:]
    return out


def _step(project: Project, what: str, action, *args: object) -> Optional[str]:
    try:
        note = action(*args)
    except Exception as exc:  # git or adb unusable: the job still runs, on what there is
        log.warning("a job on %s starts without %s — %s", project.name, what, exc)
        return None
    if note:
        log.info("before a job on %s: %s", project.name, note)
    return note
