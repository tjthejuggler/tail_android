#!/usr/bin/env python3
"""Dev bubble → OpenCode: phone → PC coding-agent jobs.

Replaces Tail's Syncthing / Roo Code path for the dev bubble. The phone used
to write ``debug_tail.json`` into a synced folder, and a watcher on the PC
looked for a VS Code window, ran "Roo Code: New Task" through the command
palette and pasted the notes into it — which needed the screen unlocked, VS
Code running and nobody else at the keyboard.

Now the phone POSTs a note to ``POST /api/v1/dev/opencode`` and it is handed
to OpenCode headlessly, one job at a time, on the stock ``build`` agent::

    phone ── note ──▶ JobStore (queued) ──▶ worker ── snapshot ──▶ opencode run --standalone
    phone ◀─ state ── JobStore (running | done | failed | cancelled)       --agent build --auto

Nothing here touches a GUI, so a job filed while the laptop is locked or
headless still runs. Each job is an ordinary OpenCode session: it shows up in
the TUI's session list and can be continued by id — by the user there, or by
a follow-up from the phone, which starts the next job on the same session.

Before any agent runs, the checkout is captured on a private git ref
(dev_snapshot.py): the agent works on top of the user's uncommitted work, and
a bad job must be one command away from undone. No snapshot, no job —
except in a project that has no git yet: there the job runs without one,
the agent is told so (NO_GIT), and "set up git for this project" is a
feature like any other.

A finished job's record can be deleted from the phone, and with it the
working tree put back to that snapshot (delete / delete_preview below).

That snapshot is also what makes approving safe. A job never commits; when
the user approves it from the phone, the difference between the working tree
and the snapshot taken before it is exactly its work — the bridge stages
that and nothing else, an agent with nothing but ``git commit`` and ``git
push`` names it and pushes it, and the jobs it covered are marked approved
(dev_approve.py; approve_preview / approve / _run_commit below).

State lives in ``~/.config/tail_bridge/dev_jobs.json`` next to the dashboard
history (dev_store.py), so a job's outcome survives a bridge restart. A job
that was running when the bridge stopped is marked ``failed`` on the next
start.

Every job belongs to a project (dev_projects.py) — Tail, or one of the
user's other apps — and the same rules run for all of them, on a laptop and
on an always-on server alike: the same modules, the same routes, another
registry. Before a job starts the bridge does what the machine needs
(dev_host.py): on a server, a clone that follows a branch is brought
forward and the phone is attached to its adb; on a laptop, nothing. An
approval on such a clone is landed by the bridge — the agent commits, and
the commit is put on top of the remote's newer commits and pushed.

Environment (all optional): ``DEV_PROJECTS_JSON``, ``DEV_PROJECT_ROOTS``,
``DEV_JOBS_DIR``, ``DEV_COMMIT_TIMEOUT_SEC``, ``DEV_ADB_TARGET`` (dev_host)
and the runner's ``OPENCODE_BIN`` / ``DEV_AGENT`` / ``DEV_MODEL`` /
``DEV_JOB_TIMEOUT_SEC``.
"""

from __future__ import annotations

import logging
import os
import re
import shutil
import uuid
from pathlib import Path
from typing import Any, Callable, List, Optional

import dev_approve
import dev_host
import dev_job_notify
import dev_snapshot
import dev_projects
from dev_job_prompt import (APPROVAL_TYPE, Project, approve_title, build_prompt, clean_followup, clean_images, clean_notes,
                            commit_prompt, follow_text, followup_prompt, followup_title, job_title, restart_prompt)
from dev_store import COMMIT_KIND, HISTORY_MAX, JobStore   # HISTORY_MAX: the /jobs route bounds its limit with it
from dev_job_runner import (AGENT, COMMIT_ONLY_RULES, COMMIT_RULES, MODEL, OPENCODE_BIN, TIMEOUT_SEC,
                             Runner, run_opencode)
import bridge_restart
import dev_deploy  # what the phone missed, installed once it is back
from dev_worker import CANCELLED, FINISHED, QUEUED, RUNNING, Worker, now, report

log = logging.getLogger(__name__)

STORE_PATH = Path(os.environ.get(
    "DEV_JOBS_DIR", str(Path.home() / ".config" / "tail_bridge"))) / "dev_jobs.json"
FOLLOWUP_TYPE = "FOLLOWUP"   # noteType of a merged or follow-up message
COMMIT_TIMEOUT_SEC = int(os.environ.get("DEV_COMMIT_TIMEOUT_SEC", 10 * 60))
# Appended to the prompt of a job whose project has no git: nothing was
# captured, so the agent is careful — and setting git up is a feature like
# any other when that is what was asked.
NO_GIT = """\

## No git in this project

This checkout is not a git repository. No snapshot was taken before this
job, so nothing here can be undone from the phone: change only what the
notes call for, and edit rather than replace.

Do not use git unless the notes ask for it. Setting the project up with git
is a feature like any other — when that is what was asked, do it (`git
init`, a `.gitignore` that fits the project) and say so. Committing stays
refused for every job: if the notes ask for a commit, do the rest and put
that under "Needs attention".
"""
DELETE_FILES = 40              # reverted paths named in the answer

NOTHING_LEFT = ("Nothing to commit and nothing to push: this work is already committed and on the "
                "remote. It is marked approved.")

# The phone's id for one request (its item's id, or a follow-up's). A retry
# sent after the first answer was lost on the way is recognised by it.
REQUEST_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.:-]{0,79}$")


class Rejected(ValueError):
    """The request itself is wrong (unknown project, no usable text, a job that
    cannot take this) → HTTP 400."""


class Unavailable(RuntimeError):
    """This host cannot run the job (no OpenCode, no git, no checkout) → HTTP 503."""


class DevJobs:
    """What the bridge endpoints talk to: validation, the store, the registry
    and the worker."""

    def __init__(self, store: JobStore, registry: dev_projects.Registry,
                 runner: Runner = run_opencode, opencode: Path = OPENCODE_BIN,
                 agent: str = AGENT, model: str = MODEL, timeout: float = TIMEOUT_SEC,
                 commit_timeout: float = COMMIT_TIMEOUT_SEC,
                 on_finish: Optional[Callable[[dict], None]] = None,
                 auto_commit: bool = False,
                 snapshotter: Callable[[Path, str], Optional[dict]] = dev_snapshot.take_if_repo,
                 reverter: Callable[[Path, str], List[str]] = dev_snapshot.revert,
                 preparer: Callable[[Project], List[str]] = dev_host.prepare,
                 lander: Callable[[Path, str, str], dict] = dev_host.land) -> None:
        self.store = store
        self.registry = registry
        self.agent = agent
        self.model = model
        self.timeout = timeout
        self.commit_timeout = commit_timeout
        self.opencode = opencode
        self._runner = runner
        self._snapshotter = snapshotter
        self._reverter = reverter
        self._preparer = preparer
        self._lander = lander
        self._on_finish = on_finish
        self.auto_commit = auto_commit
        self.worker = Worker(store, self._run,
                             on_finish=self._finished if auto_commit else on_finish)

    def start(self) -> None:
        self.store.load()
        self.worker.start_once()

    def shutdown(self) -> None:
        self.worker.stop()

    def _finished(self, job: dict) -> None:
        """The worker's on_finish hook where jobs commit themselves: the
        user is told first, then the commit job is filed (dev_autocommit.py).
        Filing must never break a job that has already ended."""
        import dev_autocommit  # here, not above: it imports this module's names
        report(self._on_finish, job)
        if not dev_autocommit.wanted(job):
            return
        try:
            dev_autocommit.file(self, job)
        except Exception:  # noqa: BLE001
            log.exception("could not file the commit of %s", job.get("id"))


    def _run(self, job: dict, **kw: Any) -> dict:
        """One job, start to finished. An approval commits and pushes; any
        other job is snapshotted first — unless its project has no git,
        which the agent is then told — and then runs."""
        if job.get("kind") == COMMIT_KIND:
            if job.get("auto"):
                import dev_autocommit   # as in _finished
                return dev_autocommit.run(self, job, **kw)
            return self._run_commit(job, **kw)
        project = self._project_for(job)     # Unavailable → a clear failure, no traceback
        self._prepare(project)               # a clone brought forward, the phone attached
        try:
            snap = self._snapshotter(project.directory, job["id"])
        except Exception as exc:  # SnapshotError, or a bug in it: either way, no agent
            return {"session": None, "reply": None,
                    "error": f"the pre-job snapshot failed, so the job was not started: {exc}"}
        self.store.update(job["id"], snapshot=snap)
        parent, prompt_, session = None, job["prompt"], None
        if job.get("parent_id"):
            parent = self.store.record(job["parent_id"]) or {}
            session = parent.get("session")
            text = follow_text(job["notes"][0])
            # Decided here, not when the follow-up was filed: the parent may
            # still have been running then, and only now has a session to
            # continue (or not).
            prompt_ = (followup_prompt(project, text, job["meta"]) if session
                       else restart_prompt(project, parent, text, job["meta"]))
            self.store.update(job["id"], prompt=prompt_)
        if snap is None:                             # no git: nothing to undo with
            prompt_ = prompt_ + "\n" + NO_GIT
            self.store.update(job["id"], prompt=prompt_)
        return self._runner(project=project, agent=self.agent, title=job["title"], prompt=prompt_,
                            session=session, model=self.model, timeout=self.timeout,
                            binary=self.opencode, **kw)

    def _prepare(self, project: Project) -> None:
        """What the machine needs before the agent starts (dev_host.prepare).
        It reports its own failures; a bug in it must not keep the job from
        running either."""
        try:
            self._preparer(project)
        except Exception as exc:  # noqa: BLE001 — logged, never fatal
            log.warning("before a job on %s: preparing the machine failed: %s", project.name, exc)

    def unavailable_reason(self) -> Optional[str]:
        if not os.access(self.opencode, os.X_OK):
            return f"OpenCode is not installed on this machine ({self.opencode})"
        if shutil.which("git") is None:
            return "git is not installed on this machine (it takes the pre-job snapshot)"
        return None if self.registry.names() else "no dev projects are configured on this machine"

    def _project_for(self, job: dict) -> Project:
        project = self.registry.get(job.get("project"))
        if project is None:
            raise Unavailable(f"the {job.get('project')!r} project is not configured on this machine")
        if not project.directory.is_dir():
            raise Unavailable(f"the {job['project']!r} checkout is missing on this "
                              f"machine: {project.directory}")
        return project

    def projects_view(self) -> dict:
        """For the phone's setup screen: whether this bridge can run jobs at
        all, every project with what is running or waiting on it, and the
        candidates for an app that has no project yet."""
        view = self.registry.view()
        counts = self.store.active_counts()
        for project in view["projects"]:
            project["active"] = counts.get(project["name"], {"running": 0, "queued": 0})
        return {"bridge_reason": self.unavailable_reason(), **view}

    def _meta(self, meta: Optional[dict]) -> dict:
        """What the prompt's Context says about the phone: which app, which
        build. The package matters for a project that builds several apps —
        it tells the agent which one to install."""
        meta = meta or {}
        package = " ".join(str(meta.get("app_package") or "").split())[:200]
        request_id = " ".join(str(meta.get("request_id") or "").split())[:80]
        return {"app_version": str(meta.get("app_version") or "").strip()[:200] or None,
                "app_package": dev_projects.is_package(package) and package or None,
                "request_id": request_id if REQUEST_ID_RE.match(request_id) else None,
                "filed": now()}

    def _already_filed(self, meta: dict) -> Optional[dict]:
        """The job this very request created earlier, if it did. Checked
        before anything else, so a retry gets the same answer whatever has
        changed on this machine since."""
        request_id = meta.get("request_id")
        if not request_id:
            return None
        again = self.store.find_by_request_id(request_id)
        if again is not None:
            log.info("request %s was already filed as job %s — answering with that one",
                     request_id, again["id"])
        return again

    def submit(self, project_name: str, raw_notes: Any, meta: Optional[dict]) -> dict:
        """A new job for [raw_notes]. With the phone's ``request_id`` in
        [meta], a request that was filed before is answered with that job."""
        meta = self._meta(meta)
        again = self._already_filed(meta)
        if again is not None:
            return again
        reason = self.unavailable_reason()
        if reason:
            raise Unavailable(reason)
        project = self.registry.get(project_name)
        if project is None:
            raise Rejected(f"unknown project {project_name!r}; known: "
                           + ", ".join(self.registry.names()))
        if not project.directory.is_dir():
            raise Unavailable(f"the {project_name!r} checkout is missing on this "
                              f"machine: {project.directory}")
        notes = clean_notes(raw_notes)
        if not notes:
            raise Rejected("no usable notes — each needs a noteText")
        for note in notes:                           # the pictures as files beside the job, and their paths in the note
            if note.get("images"):
                note["images"] = self._save_images(note["images"])
        with self.worker.idle:               # created under the lock the worker waits on
            again = self._already_filed(meta)   # one id racing itself makes one job
            if again is not None:
                return again
            job = self.store.create(project.name, job_title(notes), notes, meta,
                                    build_prompt(project, notes, meta))
            self._wake()
        return job

    def _save_images(self, raw_images: Any) -> List[str]:
        """The pictures of one note or follow-up written under the job store, in a
        folder of their own, as their absolute paths — what the prompt names."""
        try:
            images = clean_images(raw_images)
        except ValueError as exc:
            raise Rejected(str(exc)) from None
        folder = self.store.path.parent / "job-images" / uuid.uuid4().hex[:12]
        folder.mkdir(parents=True, exist_ok=True)
        paths: List[str] = []
        for i, (name, data) in enumerate(images, 1):
            path = folder / f"{i}-{name}"
            path.write_bytes(data)
            paths.append(str(path))
        return paths

    def followup(self, job_id: str, raw_text: Any, meta: Optional[dict] = None,
                 raw_images: Any = None) -> dict:
        """A message about an existing job.

        While the job is still queued it becomes one more note for the same
        run. Afterwards it is filed as a new job that continues the job's
        session — so it waits for a running job to finish its current turn,
        which is also what keeps two agents out of one conversation.

        With the phone's ``request_id`` in [meta] the call is idempotent: a
        retry is answered with the job it made before, and a queued job
        never gets the same note twice.
        """
        meta = self._meta(meta)
        again = self._already_filed(meta)
        if again is not None:
            return again
        try:
            text = clean_followup(raw_text)
        except ValueError as exc:
            raise Rejected(str(exc)) from None
        parent = self.store.record(job_id)
        if parent is None:
            raise Rejected(f"unknown job {job_id!r}")
        if parent.get("state") == CANCELLED:
            raise Rejected("that job was cancelled — start a new one instead")
        project = self._project_for(parent)
        note = {"noteType": FOLLOWUP_TYPE, "noteText": text, "added": meta["filed"]}
        if raw_images:
            note["images"] = self._save_images(raw_images)
        if meta.get("request_id"):
            note["id"] = meta["request_id"]
        if parent.get("state") == QUEUED:
            notes = (parent.get("notes") or []) + [note]
            merged = self.store.append_note(parent["id"], note,
                                            build_prompt(project, notes, parent.get("meta") or {}))
            if merged is not None:
                return merged
            # it began between the two lines above: it can be continued instead
        with self.worker.idle:
            job = self.store.create(parent["project"], followup_title(text), [note], meta, "",
                                    kind="followup", parent_id=parent["id"])
            self._wake()
        return job

    def cancel(self, job_id: str) -> dict:
        """Stop a job. Queued: cancelled at once. Running: its process tree is
        stopped and the worker records `cancelled` a moment later — the view
        returned here still says `running`, with `cancel_requested` set.
        Finished: Rejected, there is nothing to stop."""
        final = self.store.cancel_if_queued(job_id)
        if final is not None:
            report(self._on_finish, final)   # the worker will never see this job
            return final
        job = self.store.record(job_id)
        if job is None:
            raise Rejected(f"unknown job {job_id!r}")
        if job.get("state") == RUNNING:
            self.worker.interrupt(job_id)
            view = self.store.get(job_id)
            if view is not None:
                return view
        raise Rejected(f"that job already finished ({job.get('state')})")

    def status(self, job_id: str) -> Optional[dict]:
        return self.store.get(job_id)

    # ── approving ───────────────────────────────────────────────────────────
    # An approval of a finished job is a job of its own: kind COMMIT_KIND,
    # its parent the job approved, so it sits under it in the history. It
    # commits the work of every job of that project not yet approved and
    # pushes; those jobs then carry `approved`, and it carries `commit`.

    def recommit(self, job_id: str) -> dict:
        """Ask again for the commit of a finished job — the one its own commit
        job makes when it ends (dev_autocommit.py), for when that job failed:
        an agent that was refused a command stops, and the work stayed
        staged. [job_id] is the job or its failed commit job. Answered with
        the commit job, queued; Rejected with the job's `auto_commit` reason
        when there is nothing to commit or something stops it."""
        import dev_autocommit   # as in _finished
        job = self.store.record(job_id)
        if job is None:
            raise Rejected(f"unknown job {job_id!r}")
        if job.get("kind") == COMMIT_KIND:
            job_id = job["parent_id"]
            job = self.store.record(job_id)
        if not dev_autocommit.wanted(job):
            if (job or {}).get("approved"):
                raise Rejected("its work is already committed")
            raise Rejected("this is not a finished job with work of its own to commit")
        made = dev_autocommit.file(self, job)
        if made is None:
            why = (self.store.record(job_id).get("auto_commit") or {}).get("reason")
            raise Rejected(why or "nothing is left to commit")
        return self.store.get(made["id"])

    def _approval_blocker(self, job: dict, automatic: bool = False) -> Optional[str]:
        """Why [job] cannot be approved just now; None when it can. With
        [automatic] (the bridge filing the commit as the job ends,
        dev_autocommit.py) another job waiting on the project is no stopper:
        the commit job goes ahead of it in the queue."""
        if job.get("kind") == COMMIT_KIND:
            return "a commit job is not work to approve"
        if job.get("state") not in FINISHED:
            return f"wait until this job has finished — it is {job.get('state')}"
        if job.get("approved"):
            return "this work is already approved"
        if not (job.get("snapshot") or {}).get("sha"):
            return ("this job has no pre-job snapshot — it ran in a project without git, or none "
                    "could be taken or kept — so its changes cannot be told from your own "
                    "uncommitted work: commit them on the laptop")
        running = self.store.approving(job["id"])
        if running is not None:
            return f"its approval is {running['state']}"
        other = None if automatic else self.store.active_in(job["project"])
        if other is not None:
            return (f"“{other['title'][:60]}” is still {other['state']} on {other['project']} — "
                    "approve once it has finished")
        return None

    @staticmethod
    def _baseline(covered: List[dict]) -> Optional[str]:
        """The oldest snapshot among the jobs an approval covers: the tree
        "what changed" is measured against."""
        return next((j["snapshot"]["sha"] for j in covered if (j.get("snapshot") or {}).get("sha")), None)

    def _why_not(self, job: dict, automatic: bool = False) -> tuple:
        """(Why [job] cannot be approved — None when it can —, the jobs an
        approval would commit, and the plan: files, branch, what is unpushed.)
        The same answer for the preview the phone shows and for the request
        that follows it, so what the user saw is what is checked."""
        reason = self._approval_blocker(job, automatic)
        if reason:
            return reason, [], {}
        try:
            project = self._project_for(job)
            covered = self.store.unapproved(job["project"])
            plan = dev_approve.preview(project.directory, self._baseline(covered), track=project.track)
        except (Unavailable, dev_approve.GitError) as exc:
            return str(exc), [], {}
        return plan["blocked"], covered, plan

    def approve_preview(self, job_id: str) -> Optional[dict]:
        """What approving [job_id] would do, for the phone to show before it
        asks: the files, the branch, what is not on the remote yet — and why
        not, when it cannot (None only for a job that does not exist)."""
        job = self.store.record(job_id)
        if job is None:
            return None
        view = {"job": job_id, "project": job["project"], "approved": job.get("approved"),
                "can_approve": False, "reason": None, "jobs": [], "files": [], "more": 0,
                "pending": 0, "unpushed": None, "remote_ahead": None, "branch": None,
                "upstream": None, "remote": None, "repo": True, "warnings": []}
        reason, covered, plan = self._why_not(job)
        if reason:
            return {**view, "reason": reason}
        return {**view, **plan, "files": plan["files"][:dev_approve.MAX_FILES],
                "more": max(0, len(plan["files"]) - dev_approve.MAX_FILES),
                "can_approve": True, "reason": None,
                "jobs": [{"id": j["id"], "title": j["title"], "state": j["state"]} for j in covered]}

    def approve(self, job_id: str, raw_note: Any, meta: Optional[dict] = None) -> dict:
        """Approve a finished job: a commit job is queued that commits its
        work and pushes it. What the preview said would stop it stops it here
        too (Rejected). Asked again while that job is queued or running, it is
        answered with that job — a tap that is not sure it landed makes no
        second commit job."""
        meta = self._meta(meta)
        again = self._already_filed(meta)
        if again is not None:
            return again
        job = self.store.record(job_id)
        if job is None:
            raise Rejected(f"unknown job {job_id!r}")
        running = self.store.approving(job_id)
        if running is not None:
            return self.store.get(running["id"])
        reason, _, _ = self._why_not(job)
        if reason:
            raise Rejected(reason)
        try:
            text = clean_followup(raw_note)
        except ValueError:
            text = ""                                    # a note is optional
        note = {"noteType": APPROVAL_TYPE, "added": meta["filed"],
                "noteText": text or "approved from the phone"}
        with self.worker.idle:
            running = self.store.approving(job_id)       # again, under the lock the first one was made in
            if running is not None:
                return self.store.get(running["id"])
            other = self.store.active_in(job["project"])  # filed since the plan was read
            if other is not None:
                raise Rejected(f"“{other['title'][:60]}” was just queued on {other['project']} — "
                               "approve once it has finished")
            created = self.store.create(job["project"], approve_title(job["title"]), [note], meta, "",
                                        kind=COMMIT_KIND, parent_id=job["id"])
            self._wake()
        return created

    def _run_commit(self, job: dict, **kw: Any) -> dict:
        """An approval, start to finish. The bridge stages the approved work
        — or finds none left to stage — the agent commits it and pushes, and
        what is recorded is git's answer afterwards, not the agent's word.
        The jobs it covered are marked approved only once git says the
        remote has the commit."""
        nothing = {"session": None, "reply": None}
        try:
            project = self._project_for(job)
        except Unavailable as exc:
            return {**nothing, "error": f"nothing was committed: {exc}"}
        covered = self.store.unapproved(job["project"])
        ids = [j["id"] for j in covered]
        try:
            before = dev_approve.where(project.directory)
            plan = dev_approve.preview(project.directory, self._baseline(covered), place=before,
                                       track=project.track)
            if plan["blocked"]:                          # something changed since the preview
                return {**nothing, "error": f"nothing was committed: {plan['blocked']}"}
            paths = [entry["path"] for entry in plan["files"]]
            if not plan["pending"] and not plan["unpushed"]:
                # committed by hand on the laptop, or by an approval whose answer never reached the phone
                after = dev_approve.verify(project.directory, before, paths)
                self.store.update(job["id"], commit=after, approves=ids)
                self.store.mark_approved(ids, {"job": job["id"], "at": now(), "sha": after["sha"]})
                return {"session": None, "reply": NOTHING_LEFT, "error": None}
            if plan["pending"]:
                dev_approve.stage(project.directory, paths)
        except dev_approve.GitError as exc:
            return {**nothing, "error": f"nothing was committed: {exc}"}
        outcome = nothing
        if plan["pending"] or not project.track:
            # The agent names the commit. On a clone that follows a branch it
            # does not push — the bridge does, onto the remote as it is now
            # (below); with nothing to stage there, it has no part at all.
            note = str((job.get("notes") or [{}])[0].get("noteText") or "")
            prompt_ = commit_prompt(project, covered, plan, note, pushed_by_bridge=bool(project.track))
            self.store.update(job["id"], prompt=prompt_, approves=ids)
            outcome = self._runner(project=project, agent=self.agent, title=job["title"], prompt=prompt_,
                                   session=None, model=self.model, timeout=self.commit_timeout,
                                   binary=self.opencode, auto=False,
                                   rules=COMMIT_ONLY_RULES if project.track else COMMIT_RULES, **kw)
        try:
            after = dev_approve.verify(project.directory, before, paths)
        except dev_approve.GitError as exc:              # the run is over; say what could still be read
            after = {"sha": None, "subject": None, "new_commits": 0, "extra": [], "staged": [],
                     "pushed": None, "branch": before.get("branch"), "upstream": before.get("upstream"),
                     "unreadable": str(exc)}
        if project.track and not after.get("unreadable"):
            after = self._land(job, project, after, plan, before)
        self.store.update(job["id"], commit=after)
        failed, sha, made = outcome.get("error") or None, after["sha"], after["new_commits"]
        if after.get("unreadable"):
            return {**outcome, "error": f"it is not known whether the commit landed: {after['unreadable']}"}
        if plan["pending"] and not made:
            left = (f"its {len(after['staged'])} staged file(s) are left staged" if after["staged"]
                    else "nothing is staged")
            return {**outcome, "error": f"no commit was made ({failed or 'the agent stopped without one'}) — {left}"}
        if made and not plan["pending"]:
            return {**outcome, "error": f"nothing was staged, yet a commit {sha} was made — check it on the laptop"}
        if after["extra"]:
            return {**outcome, "error": (f"committed {sha}, but with files outside the approved work "
                                         f"({', '.join(after['extra'][:5])}) — check it on the laptop")}
        if after["pushed"] is False:                     # not on the remote, whatever the agent said
            what = f"committed {sha}, but" if made else "nothing new to commit, and"
            if after.get("landing_error"):               # the bridge's own push, on a clone that follows a branch
                again = "" if after.get("stuck") else " — Approve again to push it"
                return {**outcome, "error": f"{what} the push did not land: {after['landing_error']}{again}"}
            if failed:
                return {**outcome, "error": f"{what} the push did not land: {failed}"}
            return {**outcome, "error": (f"{what} the push did not land: the remote does not have it — "
                                         "if the remote has moved, pull on the laptop first; "
                                         "then Approve again to push it")}
        # git says it landed: that is the whole job, whatever else the run did
        self.store.mark_approved(ids, {"job": job["id"], "at": now(), "sha": sha})
        reply = outcome.get("reply") or _landed(after)
        if after.get("side"):
            reply = _aside(after, project.track)
        elif after.get("rebased") or project.track:
            # git's words, not the agent's: on a clone that follows a branch the
            # agent's part was the commit alone, and the commit may even have a
            # new sha since the agent saw it
            reply = _landed(after)
        if after.get("left_behind"):
            reply += (f" The checkout that ran it could not be put back ({after['left_behind'][:160]}) — look at "
                      "it on that machine; the commit is on the branch.")
        if after.get("tip_unread"):
            reply += f" (Its sha as it landed could not be read: {after['tip_unread'][:120]})"
        if failed:
            reply += f" (The run itself ended early: {failed[:160]})"
        return {"session": outcome.get("session"), "reply": reply, "error": None}

    def _land(self, job: dict, project: Project, after: dict, plan: dict, before: dict) -> dict:
        """The push of an approval on a checkout that follows a branch of its
        remote (dev_host.land), and git's answer afterwards. The agent only
        committed; whether the commit is on the remote is the bridge's to
        see to. Nothing is pushed that is not the approved work — [after] is
        returned as it is when the commit did not come out right, and the
        caller says why."""
        made = after["new_commits"]
        if (plan["pending"] and not made) or (made and not plan["pending"]) or after["extra"]:
            return after
        try:
            landing = self._lander(project.directory, project.track, job["id"])
        except dev_host.HostError as exc:             # git failed before anything was pushed
            return {**after, "pushed": False, "landing_error": f"git did not answer: {exc}"}
        if landing.get("error"):
            # ``stuck``: the clone was left mid-rebase, which Approve again cannot undo
            return {**after, "pushed": False, "landing_error": landing["error"],
                    "stuck": bool(landing.get("stuck"))}
        if landing.get("side"):
            # the commit named is the one on the branch of its own, as it was
            # made; the clone is back on the remote's branch unless ``left_behind``
            remote = project.track.partition("/")[0]
            return {**after, "pushed": True, "rebased": False, "side": landing["side"],
                    "behind": landing.get("behind") or 0, "left_behind": landing.get("left_behind"),
                    "branch": landing["side"], "upstream": f"{remote}/{landing['side']}"}
        try:
            place, tip = dev_approve.where(project.directory), dev_approve.tip(project.directory)
            unreadable = None
        except dev_approve.GitError as exc:
            # the push went through — `landing` would say otherwise — and only the
            # reading after it failed; that must not make a landed approval a failed job
            log.warning("after landing the approval of %s, git could not be read: %s", job["id"], exc)
            place, tip, unreadable = before, {}, str(exc)
        return {**after, **tip, "pushed": True, "branch": place["branch"], "upstream": place["upstream"],
                "rebased": bool(landing.get("rebased")), "tip_unread": unreadable}

    # ── deleting ───────────────────────────────────────────────────────────
    # A finished job's record can be deleted from the phone, together with
    # the follow-ups and approvals filed on it. With `revert` the working
    # tree is first put back to the job's pre-job snapshot: everything that
    # differs from it goes, which is the job's work and anything changed
    # since — so a later job on the same project blocks it, and the phone
    # shows the files before asking.

    def delete_preview(self, job_id: str) -> Optional[dict]:
        """What deleting [job_id] would do: whether it can, whether its
        changes can be reverted, and the files that would go back (the first
        DELETE_FILES, `more` counting the rest). None for an unknown job."""
        job = self.store.record(job_id)
        if job is None:
            return None
        view = {"job": job_id, "can_delete": False, "reason": None, "can_revert": False,
                "revert_reason": None, "files": [], "more": 0, "count": 0}
        reason = self._delete_blocker(job)
        if reason:
            return {**view, "reason": reason}
        why = self._revert_blocker(job)
        if why:
            return {**view, "can_delete": True, "revert_reason": why}
        try:
            files = dev_snapshot.changed(self._project_for(job).directory, job["snapshot"]["sha"])
        except (Unavailable, dev_snapshot.SnapshotError) as exc:
            return {**view, "can_delete": True, "revert_reason": f"the changes cannot be read: {exc}"}
        paths = sorted(path for _, path in files)
        return {**view, "can_delete": True, "can_revert": True, "count": len(paths),
                "files": paths[:DELETE_FILES], "more": max(0, len(paths) - DELETE_FILES)}

    def delete(self, job_id: str, revert: bool = False) -> dict:
        """Delete a finished job's record (and those of the follow-ups and
        approvals on it). With [revert], the working tree is put back to the
        job's pre-job snapshot first; if that fails nothing is deleted, so
        it can be tried again."""
        job = self.store.record(job_id)
        if job is None:
            raise Rejected(f"unknown job {job_id!r}")
        reason = self._delete_blocker(job)
        if reason:
            raise Rejected(reason)
        why = self._revert_blocker(job) if revert else None
        if revert and why:
            raise Rejected(why)
        undone = None
        if revert:
            with self.worker.idle:                 # nothing of this project runs or starts meanwhile
                active = self.store.active_in(job["project"])
                if active is not None:
                    raise Rejected(f"“{active['title'][:60]}” is {active['state']} on "
                                   f"{active['project']} — wait until it has finished")
                with self.worker.hold(job["project"]):   # other projects keep running
                    try:
                        undone = self._reverter(self._project_for(job).directory, job["snapshot"]["sha"])
                    except (Unavailable, dev_snapshot.SnapshotError) as exc:
                        raise Rejected(f"nothing was deleted — the changes could not be reverted: {exc}") from None
        ids = self.store.remove(job_id)
        return {"deleted": ids, "reverted": len(undone) if undone is not None else None,
                "paths": (undone or [])[:DELETE_FILES]}

    def _delete_blocker(self, job: dict) -> Optional[str]:
        if job.get("state") not in FINISHED:
            return f"wait until this job has finished — it is {job.get('state')}"
        # Deleting takes the follow-ups and approvals filed on it too, so one
        # that is still queued or running holds it here: an approval commits
        # and pushes, and must not vanish from under the worker mid-run.
        for child_id in self.store.children(job["id"]):
            child = self.store.record(child_id)
            if child is not None and child.get("state") in (QUEUED, RUNNING):
                what = ("its approval is" if child.get("kind") == COMMIT_KIND
                        else f"its follow-up “{child['title'][:40]}” is")
                return f"{what} {child['state']} — wait until it has finished"
        return None

    def _revert_blocker(self, job: dict) -> Optional[str]:
        """Why [job]'s changes cannot be reverted; None when they can."""
        if job.get("kind") == COMMIT_KIND:
            return "a commit job changes no files of its own — revert the job it approved"
        if job.get("approved"):
            return "this work is committed, so it is not undone from here — revert the commit on the laptop"
        sha = (job.get("snapshot") or {}).get("sha")
        if not sha:
            return ("it ran without a git repository, or its snapshot has been dropped (only the newest "
                    "are kept) — its changes cannot be put back from here")
        project = self.registry.get(job.get("project"))
        if project is not None and project.track:
            # a clone nobody edits, brought forward between jobs: the snapshot's
            # files are older than the checkout now, and writing them back would
            # undo the newer commits with the job's work
            moved = dev_host.base_moved(project.directory, sha)
            if moved:
                return moved
        children = [c for c in self.store.children(job["id"])]
        if children:
            return (f"its {len(children)} follow-up(s) were made on top of it and would be undone too — "
                    "delete those first")
        later = self.store.ran_after(job)
        if later:
            return (f"{len(later)} later job(s) on {job['project']} were made on top of it and would "
                    "be undone too — delete those first")
        return None

    def latest(self, project: str = "") -> Optional[dict]:
        return self.store.latest(project)

    def list(self, project: str = "", limit: int = 50) -> List[dict]:
        return self.store.list(project, limit)

    def detail(self, job_id: str) -> Optional[dict]:
        return self.store.detail(job_id)

    def _wake(self) -> None:
        """Caller holds worker.idle: start the worker and let it look again."""
        self.worker.start_once()
        self.worker.idle.notify_all()


def _forget_snapshot(job: dict) -> None:
    project = REGISTRY.get(job.get("project"))
    if project is not None:
        dev_snapshot.forget(project.directory, job["id"])


def _landed(commit: dict) -> str:
    """What a commit job did, in one line, for when the agent's own reply is
    missing: git's answer in words."""
    where_ = (f"pushed to {commit['upstream']}" if commit.get("pushed")
              else "it stays on this machine (the repository has no remote)")
    if commit.get("new_commits"):
        return f"Committed {commit['sha']}: {commit['subject']}. {where_}."
    return f"Nothing new to commit. {where_}."


def _aside(commit: dict, track: str) -> str:
    """An approval whose commit went to a branch of its own, because the
    branch it was made for ([track]) had moved onto lines it touches."""
    branch = track.partition("/")[2] or track
    return (f"Committed {commit['sha']}: {commit['subject']}. {branch} had moved on — {commit['behind']} "
            f"newer commit{'s' if commit['behind'] != 1 else ''} touching the same lines — so it could "
            f"not go on top of it cleanly and was pushed to the branch {commit['side']} instead. "
            "Nothing is lost: merge that branch by hand.")


# The bridge's instances. Nothing runs until start() is called from the app's
# lifespan, so importing this module has no side effects. The registry is
# the file in ~/.config/tail_bridge, DEV_PROJECTS_JSON, or Tail alone.
REGISTRY = dev_projects.Registry(seed=os.environ.get("DEV_PROJECTS_JSON"))
JOBS = DevJobs(JobStore(STORE_PATH, on_snapshot_drop=_forget_snapshot), REGISTRY,
               on_finish=dev_job_notify.report_finished,
               auto_commit=os.environ.get("DEV_AUTO_COMMIT", "1") != "0")   # off: DEV_AUTO_COMMIT=0


def _job_busy(project: str) -> bool:
    """Whether a job is queued or running on [project]: its tree is being worked on."""
    counts = JOBS.store.active_counts().get(project) or {}
    return bool(counts.get("running") or counts.get("queued"))


# Started from the app's lifespan, next to the worker (bridge_server.py).
# The deployer never installs on a project a job is working on; the restart
# watcher waits until no job is and no install is under way.
DEPLOYER = dev_deploy.Deployer(REGISTRY, dev_deploy.DeployQueue(), is_busy=_job_busy,
                               report=dev_deploy.report)
RESTARTS = bridge_restart.RestartWatcher(
    is_idle=lambda: not DEPLOYER.installing
    and not any(_job_busy(name) for name in REGISTRY.names()))
