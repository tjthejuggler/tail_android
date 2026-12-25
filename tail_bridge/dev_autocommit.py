#!/usr/bin/env python3
"""A finished job commits its own work; a follow-up amends that commit.

Until 2026-12-25 a job's work stayed uncommitted until the user approved it
on the phone, and the approval committed *and pushed*. The user asked for
the committing to be automatic, and for nothing to be pushed by it:

- **Once a job run ends** (state ``done``), the bridge files a commit job
  for it — the same job an approval filed, so the staging is the proven
  part: exactly the difference between the working tree and the pre-job
  snapshot goes in, and the user's own uncommitted work is left alone
  (dev_approve.py). An agent run writes the message, in the repository's
  own style, and commits. Nothing is pushed.
- **A follow-up amends.** When the follow-up's run ends, its changes are
  folded into the commit of the round before it — as if the follow-up had
  been part of the job from the start. Only while that is safe: the commit
  is still the branch's tip, and it is on no remote. Otherwise the
  follow-up gets a commit of its own; a commit that reached a remote is
  never rewritten.
- **Nothing to commit** (the job answered a question, changed no file): no
  run is started. A reason the commit could not be filed is kept on the job
  as ``auto_commit`` for the phone to show.

The commit job is short and goes ahead of other waiting jobs of its
project, so the next job starts on a clean tree. It is switched off with
``DEV_AUTO_COMMIT=0``.
"""

from __future__ import annotations

import logging
from typing import Any, Optional

import dev_approve
from dev_approve import GitError
from dev_job_prompt import APPROVAL_TYPE, amend_prompt, commit_prompt, commit_title
from dev_job_runner import AMEND_RULES, COMMIT_ONLY_RULES
from dev_jobs import Unavailable
from dev_store import COMMIT_KIND
from dev_worker import DONE, now

log = logging.getLogger(__name__)

NOTE_TEXT = "committed when the job finished — nothing is pushed"
NOTHING_LEFT = "Nothing to commit: this work was already committed, on the laptop."


def wanted(job: dict) -> bool:
    """Whether [job]'s work is the bridge's to commit: a run that ended
    well, not a commit job's, not committed yet, and with a pre-job snapshot
    to tell its changes from the user's own."""
    return (job.get("state") == DONE and job.get("kind") != COMMIT_KIND
            and not job.get("approved") and bool((job.get("snapshot") or {}).get("sha")))


def amend_target(store, job: dict, directory) -> Optional[str]:
    """The commit a follow-up's work amends: the one its thread's last
    committed round made — when it is still the tip and on no remote. None
    when the job is not a follow-up, or when that commit was pushed, or
    something else was committed since: then the work gets its own commit."""
    parent = store.get(job["parent_id"]) if job.get("parent_id") else None
    while parent is not None and not (parent.get("approved") or {}).get("sha"):
        parent = store.get(parent["parent_id"]) if parent.get("parent_id") else None
    sha = ((parent or {}).get("approved") or {}).get("sha")
    if not sha:
        return None
    try:
        if (dev_approve.tip(directory) or {}).get("sha") != sha:
            return None                      # the tip is some other commit now
        if dev_approve.on_remote(directory, sha):
            return None                      # pushed: never rewritten
    except GitError:
        return None
    return sha


def _keep(jobs, job: dict, state: str, reason: Optional[str] = None) -> None:
    """Why no commit job was filed, on the job itself — the phone shows it."""
    kept = {"state": state, "at": now()}
    if reason:
        kept["reason"] = reason
    jobs.store.update(job["id"], auto_commit=kept)


def file(jobs, job: dict) -> Optional[dict]:
    """Queue the commit job for a job that has just ended. None when there
    is nothing to commit or something stops it — said on the job then."""
    job_id = job["id"]
    running = jobs.store.approving(job_id)
    if running is not None:
        return jobs.store.get(running["id"])
    reason, _, plan = jobs._why_not(job, automatic=True)
    if reason:
        log.warning("the work of %s is not committed by the bridge: %s", job_id, reason)
        _keep(jobs, job, "blocked", reason)
        return None
    if not plan["pending"]:
        _keep(jobs, job, "nothing")
        return None
    note = {"noteType": APPROVAL_TYPE, "added": now(), "noteText": NOTE_TEXT}
    with jobs.worker.idle:                   # filed once, however often this is reached
        running = jobs.store.approving(job_id)
        if running is not None:
            return jobs.store.get(running["id"])
        created = jobs.store.create(job["project"], commit_title(job["title"]), [note],
                                    job.get("meta") or {}, "", kind=COMMIT_KIND,
                                    parent_id=job_id, auto=True)
        jobs._wake()
    log.info("filed the commit of %s", job_id)
    return created


def _unreadable(before: dict, exc: GitError) -> dict:
    return {"sha": None, "subject": None, "new_commits": 0, "extra": [], "staged": [],
            "pushed": None, "branch": before.get("branch"), "upstream": before.get("upstream"),
            "unreadable": str(exc)}


def run(jobs, job: dict, **kw: Any) -> dict:
    """The commit job of a finished job, start to finish: the bridge stages
    the work, an agent names the commit — new, or amended with a
    follow-up's work — and what is recorded is git's answer afterwards, not
    the agent's word. Nothing is pushed."""
    nothing = {"session": None, "reply": None}
    try:
        project = jobs._project_for(job)
    except Unavailable as exc:
        return {**nothing, "error": f"nothing was committed: {exc}"}
    covered = jobs.store.unapproved(job["project"])
    ids = [j["id"] for j in covered]
    try:
        before = dev_approve.where(project.directory)
        plan = dev_approve.preview(project.directory, jobs._baseline(covered), place=before,
                                   track=project.track, pushing=False)
        if plan["blocked"]:
            return {**nothing, "error": f"nothing was committed: {plan['blocked']}"}
        paths = [entry["path"] for entry in plan["files"]]
        if not plan["pending"]:
            # committed by hand on the laptop in the meantime
            after = dev_approve.verify(project.directory, before, paths)
            jobs.store.update(job["id"], commit=after, approves=ids)
            jobs.store.mark_approved(ids, {"job": job["id"], "at": now(), "sha": after["sha"]})
            return {"session": None, "reply": NOTHING_LEFT, "error": None}
        target = amend_target(jobs.store, job, project.directory)
        subject = None
        if target:
            subject = (dev_approve.tip(project.directory) or {}).get("subject")
        dev_approve.stage(project.directory, paths)
    except (GitError, Unavailable) as exc:
        return {**nothing, "error": f"nothing was committed: {exc}"}
    if target:
        prompt_ = amend_prompt(project, covered, plan, target, subject)
        rules = AMEND_RULES
    else:
        note = str((job.get("notes") or [{}])[0].get("noteText") or "")
        prompt_ = commit_prompt(project, covered, plan, note, local_only=True)
        rules = COMMIT_ONLY_RULES
    jobs.store.update(job["id"], prompt=prompt_, approves=ids)
    outcome = jobs._runner(project=project, agent=jobs.agent, title=job["title"], prompt=prompt_,
                           session=None, model=jobs.model, timeout=jobs.commit_timeout,
                           binary=jobs.opencode, auto=False, rules=rules, **kw)
    try:
        after = dev_approve.verify(project.directory, before, paths)
    except GitError as exc:                  # the run is over; say what could still be read
        after = _unreadable(before, exc)
    after.update(amended=target, pushed=None)   # nothing was to be pushed
    jobs.store.update(job["id"], commit=after)
    failed = outcome.get("error") or None
    if after.get("unreadable"):
        return {**outcome, "error": f"it is not known whether the commit landed: {after['unreadable']}"}
    sha, made = after["sha"], after["new_commits"]
    try:
        how = dev_approve.relation(project.directory, before.get("head"), sha)
    except GitError as exc:
        return {**outcome, "error": f"it is not known whether the commit landed: {exc}"}
    after["relation"] = how
    jobs.store.update(job["id"], commit=after)
    left = (f"its {len(after['staged'])} staged file(s) are left staged" if after["staged"]
            else "nothing is staged")
    if target:
        if how == "same":
            return {**outcome, "error": f"the commit {target} was not amended "
                                        f"({failed or 'the agent stopped without doing it'}) — {left}"}
        if how == "added":
            return {**outcome, "error": (f"the commit {target} was left as it was and a new commit {sha} "
                                          "was made on top — check it on the laptop")}
        if how == "rewritten":
            return {**outcome, "error": (f"the tip is now {sha}, neither {target} amended nor on top of it — "
                                          "history was replaced; check it on the laptop")}
    else:
        if how == "same":
            return {**outcome, "error": f"no commit was made ({failed or 'the agent stopped without one'}) — {left}"}
        if how in ("amended", "rewritten"):
            return {**outcome, "error": (f"the commit before this run was replaced by {sha} instead of a new "
                                          "commit being made — check it on the laptop")}
        if made != 1:
            return {**outcome, "error": f"{made} commits were made where one was asked for — check them on the laptop"}
    if after["extra"]:
        return {**outcome, "error": (f"committed {sha}, but with files outside the job's work "
                                      f"({', '.join(after['extra'][:5])}) — check it on the laptop")}
    # git says it landed: that is the whole job, whatever else the run did
    jobs.store.mark_approved(ids, {"job": job["id"], "at": now(), "sha": sha, "amended": target})
    reply = outcome.get("reply") or f"{sha} {after['subject'] or ''}".strip()
    if failed:
        reply += f" (The run itself ended early: {failed[:160]})"
    return {"session": outcome.get("session"), "reply": reply, "error": None}
