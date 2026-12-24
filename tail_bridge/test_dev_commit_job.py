#!/usr/bin/env python3
"""Approving a job from the phone, as the bridge does it end to end:
dev_jobs.approve / approve_preview / _run_commit, the store's part, and the
two routes — and where approving meets deleting a job's record.

Run:  python3 -m unittest test_dev_commit_job -v   (from tail_bridge/)

Everything is real but the OpenCode run: a real repository with the user's
own uncommitted work, the real pre-job snapshot, a real push to a bare
remote in a temp directory. The stand-in for the run changes files the way
an agent would, and for a commit job does what that run is allowed to —
`git commit -m`, `git push` — or misbehaves on purpose.

Regression origins (2026-12-23), all caught while building:
   - "pending" counted a file the job created as pending even after it was
     committed by hand, so "nothing left" and "push only" started a run
     that had nothing to commit (test_dev_approve.py pins the git side);
   - a push that did not land after a push-only run let the work be marked
     approved: "not on the remote" must block approval whether or not a
     commit was made;
   - a run that failed after its push (a timeout, a non-zero exit) reported
     failure and skipped marking the work approved, though git said it
     landed;
   - deleting a job removed a commit job that was still running from under
     the worker: the commit and the push landed, and nothing recorded them.
"""

import subprocess
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest import mock

import dev_approve
import dev_host
import dev_job_prompt as prompt
import dev_job_runner
import dev_jobs
import dev_projects
import dev_snapshot
from dev_jobs import DevJobs, JobStore, Rejected
from dev_store import COMMIT_KIND
from dev_worker import CANCELLED, DONE, FAILED, QUEUED, RUNNING
from fastapi import HTTPException
from test_dev_jobs import _wait_for, _wait_state

TITLE = "[BUG] The watch icon should be black and white"
APPROVAL = "Commit and push approved work: " + TITLE


def git(repo, *args, check=True):
    return subprocess.run(["git", "-C", str(repo), "-c", "user.name=t", "-c", "user.email=t@x",
                           *args], capture_output=True, text=True, check=check).stdout.strip()


class Agent:
    """The stand-in for `opencode run`. A normal job leaves a file behind; a
    commit job does what that run is allowed to — `git commit -m`, `git
    push` — or misbehaves on purpose ([behaviour]). With [gate] set, a run
    waits on it, which is how a test holds a job running; released after
    [stopped] was set, it answers like a killed process."""

    def __init__(self, repo):
        self.repo, self.calls, self.behaviour, self.gate, self.stopped = repo, [], "commit-and-push", None, False

    def __call__(self, job=None, project=None, agent=None, title="", prompt=None, session=None, model=None,
                 timeout=None, binary=None, on_event=None, on_session=None, set_child=None,
                 rules=None, auto=True, **kw):
        self.calls.append({"title": title, "prompt": prompt, "rules": rules, "auto": auto,
                           "timeout": timeout, "session": session})
        if self.gate is not None:
            self.gate.wait(10)
        if self.stopped:
            return {"session": None, "reply": None, "error": "opencode run was terminated: signal 15"}
        if rules is None:                               # a normal job: an agent's work
            name = "fix2.txt" if session else "fix.txt"
            (project.directory / name).write_text(f"fixed: {title}\n")
            return {"session": "ses_" + name, "reply": "Fixed it.", "error": None}
        return getattr(self, self.behaviour.replace("-", "_"))()

    def _git(self, *args):
        return git(self.repo, *args)

    def commit_and_push(self):
        self._git("commit", "-q", "-m", "phone: fix it", "-m", "The banner hid the icon.")
        sha = self._git("rev-parse", "--short", "HEAD")
        self._git("push", "-q")
        return {"session": "ses_commit", "reply": f"{sha} phone: fix it\npushed to origin/main",
                "error": None}

    def push_only(self):
        self._git("push", "-q")
        return {"session": "ses_commit", "reply": "no commit: nothing to commit\npushed to origin/main",
                "error": None}

    def refuse(self):
        return {"session": "ses_commit", "reply": "Every command was refused.", "error": None}

    def commit_only(self):
        self._git("commit", "-q", "-m", "phone: fix it")
        return {"session": "ses_commit", "reply": "Committed; not pushed.", "error": None}

    def push_then_fail(self):
        return {**self.commit_and_push(), "error": "opencode exited with code 1: boom"}

    def partial_commit(self):
        """`git commit <path>`: half of what was staged, the rest left staged."""
        self._git("commit", "-q", "-m", "phone: half of it", "--", "fix.txt")
        return {"session": "ses_commit", "reply": "Committed; not pushed.", "error": None}

    def commit_and_leave_a_lock(self):
        """A commit, then what a killed git leaves behind."""
        self.commit_only()
        (self.repo / ".git" / "index.lock").write_text("")
        return {"session": "ses_commit", "reply": "Committed; not pushed.", "error": None}


class ApproveBase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        self.remote = root / "remote.git"
        self.repo = root / "tail"
        self.plain = root / "plain"                    # a project that has no git at all
        self.plain.mkdir()
        subprocess.run(["git", "init", "-q", "--bare", "-b", "main", str(self.remote)], check=True)
        subprocess.run(["git", "init", "-q", "-b", "main", str(self.repo)], check=True)
        git(self.repo, "config", "user.name", "t")
        git(self.repo, "config", "user.email", "t@x")
        git(self.repo, "remote", "add", "origin", str(self.remote))
        (self.repo / "tracked.txt").write_text("one\n")
        git(self.repo, "add", ".")
        git(self.repo, "commit", "-q", "-m", "first")
        git(self.repo, "push", "-q", "-u", "origin", "main")
        # the user's own uncommitted work, there before any job
        (self.repo / "tracked.txt").write_text("one\nuser's own line\n")
        (self.repo / "mine.txt").write_text("untracked, the user's\n")
        self.agent = Agent(self.repo)
        self.finished = []
        self.jobs = DevJobs(JobStore(root / "jobs.json"),
                            dev_projects.Registry.in_memory({
                                "tail": prompt.Project("tail", self.repo, "DO: install"),
                                "plain": prompt.Project("plain", self.plain, "DO: install")}),
                            runner=self.agent, opencode=Path(sys.executable),
                            on_finish=self.finished.append)      # the real snapshotter, as in production
        self.addCleanup(self.jobs.shutdown)

    def _job(self, text="The watch icon should be black and white"):
        job = self.jobs.submit("tail", [{"noteText": text, "noteType": "BUG"}], {})
        return _wait_for(self.jobs.store, job["id"])

    def _approve(self, job_id, note="", request_id=None):
        meta = {"request_id": request_id} if request_id else None
        return self.jobs.approve(job_id, note, meta)

    def _approve_and_wait(self, job_id, **kw):
        return _wait_for(self.jobs.store, self._approve(job_id, **kw)["id"])

    def commit_runs(self):
        return [c for c in self.agent.calls if c["rules"] is not None]

    def _wait_run(self, count):
        """Block until the stand-in has been entered [count] times — so a run
        held on a gate is inside it (a job is `running` a moment before)."""
        deadline = time.monotonic() + 5
        while time.monotonic() < deadline and len(self.agent.calls) < count:
            time.sleep(0.02)

    def committed_paths(self):
        return git(self.repo, "show", "--name-only", "--format=", "HEAD").split()

    def head(self):
        return git(self.repo, "rev-parse", "HEAD")

    def short_head(self):
        return git(self.repo, "rev-parse", "--short", "HEAD")

    def status(self):
        """`git status --short`, one entry per line — the first line's leading
        column intact (the git() helper strips it)."""
        out = subprocess.run(["git", "-C", str(self.repo), "status", "--short"],
                             capture_output=True, text=True, check=True).stdout
        return out.splitlines()


class ApproveTest(ApproveBase):
    def test_the_preview_shows_what_an_approval_would_commit(self):
        job = self._job()
        view = self.jobs.approve_preview(job["id"])
        self.assertEqual((view["can_approve"], view["reason"], view["approved"]), (True, None, None))
        self.assertEqual((view["job"], view["project"], view["branch"], view["upstream"]),
                         (job["id"], "tail", "main", "origin/main"))
        self.assertEqual((view["pending"], view["unpushed"], view["remote_ahead"], view["more"]), (1, 0, 0, 0))
        self.assertEqual([f["path"] for f in view["files"]], ["fix.txt"])     # not the user's
        self.assertEqual([(j["id"], j["state"]) for j in view["jobs"]], [(job["id"], DONE)])
        self.assertEqual(view["warnings"], [])                                # a new file, nothing of the user's in it
        self.assertIsNone(self.jobs.approve_preview("nope"))

    def test_a_file_that_already_held_the_users_edits_is_named(self):
        """A file is committed whole, so one with edits of the user's own in
        it takes them along: the preview says so before it happens."""
        job = self._job()
        (self.repo / "tracked.txt").write_text("one\nuser's own line\nand the job's line\n")
        view = self.jobs.approve_preview(job["id"])
        self.assertEqual(sorted(f["path"] for f in view["files"]), ["fix.txt", "tracked.txt"])
        self.assertEqual(len(view["warnings"]), 1)
        self.assertIn("1 of these files already held edits of your own", view["warnings"][0])
        self.assertIn("(tracked.txt)", view["warnings"][0])

    def test_approving_commits_the_jobs_work_and_pushes_it(self):
        job = self._job()
        created = self._approve(job["id"], request_id="approve-1")
        self.assertEqual((created["state"], created["kind"], created["parent_id"]), (QUEUED, COMMIT_KIND, job["id"]))
        self.assertEqual(created["title"], APPROVAL)
        self.assertEqual(created["note_type"], "approval")
        final = _wait_for(self.jobs.store, created["id"])
        self.assertEqual((final["state"], final["error"]), (DONE, None))
        # git's answer, on the commit job
        commit = final["commit"]
        self.assertEqual((commit["new_commits"], commit["pushed"], commit["extra"]), (1, True, []))
        self.assertEqual((commit["subject"], commit["upstream"]), ("phone: fix it", "origin/main"))
        self.assertEqual(commit["sha"], git(self.repo, "rev-parse", "--short", "HEAD"))
        self.assertEqual(final["approves"], [job["id"]])
        # …and the job it covered is approved by it
        approved = self.jobs.status(job["id"])["approved"]
        self.assertEqual((approved["job"], approved["sha"]), (created["id"], commit["sha"]))
        # exactly the job's file: the user's own work is where it was
        self.assertEqual(self.committed_paths(), ["fix.txt"])
        self.assertEqual(git(self.remote, "rev-parse", "main"), self.head())
        self.assertEqual(self.status(), [" M tracked.txt", "?? mine.txt"])

    def test_the_run_gets_the_strict_rules_no_auto_and_its_own_timeout(self):
        job = self._job()
        self._approve_and_wait(job["id"])
        run = self.agent.calls[-1]
        self.assertEqual(run["rules"], dev_job_runner.COMMIT_RULES)
        self.assertIs(run["auto"], False)
        self.assertIsNone(run["session"])                       # a conversation of its own
        self.assertEqual((run["timeout"], run["title"]), (dev_jobs.COMMIT_TIMEOUT_SEC, APPROVAL))

    def test_the_prompt_tells_the_run_what_is_staged_and_what_was_asked(self):
        job = self._job()
        self._approve_and_wait(job["id"], note="mention the icon in the subject")
        text = self.agent.calls[-1]["prompt"]
        for needle in ("approved work on `tail`", "the commit, then the push", "## The commit message",
                       '`git commit -m "<subject>" -m "<body>"`', "no `$`", "## Staged files (1)",
                       "- [A] `fix.txt`", "Fixed it.", "The watch icon should be black and white",
                       "## The user's note with the approval", "mention the icon in the subject",
                       "`git push` — with no arguments", "pushes `main` to its upstream, `origin/main`",
                       "## Final message"):
            self.assertIn(needle, text)
        self.assertNotIn("## Definition of done", text)

    def test_an_approval_asked_again_makes_no_second_commit_job(self):
        job = self._job()
        first = self._approve(job["id"], request_id="approve-1")
        self.assertEqual(self._approve(job["id"], request_id="approve-1")["id"], first["id"])   # the retry
        self.assertEqual(self._approve(job["id"])["id"], first["id"])                             # the second tap
        self.assertEqual(self._approve(job["id"], request_id="approve-2")["id"], first["id"])   # while it waits
        _wait_for(self.jobs.store, first["id"])
        with self.assertRaises(Rejected):                             # finished: the work is approved, nothing left to ask
            self._approve(job["id"], request_id="approve-2")
        self.assertEqual(len(self.commit_runs()), 1)                  # one commit run
        self.assertEqual(len(self.jobs.store.list()), 2)              # one job, one approval

    def test_a_note_is_optional(self):
        job = self._job()
        final = self._approve_and_wait(job["id"])
        self.assertEqual(self.jobs.detail(final["id"])["notes"][0]["noteText"], "approved from the phone")

    def test_nothing_pending_and_nothing_unpushed_needs_no_run(self):
        job = self._job()
        git(self.repo, "add", "fix.txt")
        git(self.repo, "commit", "-q", "-m", "by hand on the laptop")
        git(self.repo, "push", "-q")
        final = self._approve_and_wait(job["id"])
        self.assertEqual((final["state"], final["error"]), (DONE, None))
        self.assertIn("Nothing to commit and nothing to push", final["reply"])
        self.assertEqual(len(self.agent.calls), 1)                     # only the job's own run
        self.assertEqual((final["commit"]["new_commits"], final["commit"]["pushed"]), (0, True))
        self.assertEqual(self.jobs.status(job["id"])["approved"]["sha"], self.short_head())

    def test_work_committed_by_hand_but_not_pushed_is_push_only(self):
        job = self._job()
        git(self.repo, "add", "fix.txt")
        git(self.repo, "commit", "-q", "-m", "by hand on the laptop")
        hand = self.head()
        self.agent.behaviour = "push-only"
        view = self.jobs.approve_preview(job["id"])
        self.assertEqual((view["pending"], view["unpushed"], view["can_approve"]), (0, 1, True))
        final = self._approve_and_wait(job["id"])
        self.assertEqual((final["state"], final["commit"]["new_commits"], final["commit"]["pushed"]),
                         (DONE, 0, True))
        self.assertEqual((self.head(), git(self.remote, "rev-parse", "main")), (hand, hand))   # no new commit; that one is on the remote
        text = self.agent.calls[-1]["prompt"]
        self.assertIn("the push of commits that are already made", text)
        self.assertNotIn("## The commit message", text)
        self.assertNotIn("## Staged files", text)
        self.assertEqual(self.jobs.status(job["id"])["approved"]["sha"], self.short_head())

    def test_a_run_that_fails_after_its_push_still_counts(self):
        job = self._job()
        self.agent.behaviour = "push-then-fail"
        final = self._approve_and_wait(job["id"])
        self.assertEqual((final["state"], final["error"]), (DONE, None))
        self.assertIn("pushed to origin/main", final["reply"])
        self.assertIn("(The run itself ended early: opencode exited with code 1: boom)", final["reply"])
        self.assertEqual(self.jobs.status(job["id"])["approved"]["job"], final["id"])

    def test_a_run_that_makes_no_commit_fails_and_nothing_is_marked_approved(self):
        job = self._job()
        self.agent.behaviour = "refuse"
        final = self._approve_and_wait(job["id"])
        self.assertEqual(final["state"], FAILED)
        self.assertEqual(final["error"],
                         "no commit was made (the agent stopped without one) — its 1 staged file(s) are left staged")
        self.assertEqual((final["commit"]["new_commits"], final["commit"]["staged"]), (0, ["fix.txt"]))
        self.assertNotIn("approved", self.jobs.status(job["id"]))
        self.assertEqual(self.status(), ["A  fix.txt", " M tracked.txt", "?? mine.txt"])
        # …and approving again picks the staged work up where it was left
        self.agent.behaviour = "commit-and-push"
        again = self._approve_and_wait(job["id"])
        self.assertEqual((again["state"], again["commit"]["new_commits"]), (DONE, 1))
        self.assertEqual(self.jobs.status(job["id"])["approved"]["job"], again["id"])

    def test_a_push_that_does_not_land_is_not_an_approval(self):
        job = self._job()
        self.agent.behaviour = "commit-only"
        final = self._approve_and_wait(job["id"])
        self.assertEqual(final["state"], FAILED)
        self.assertEqual(final["error"], "committed " + final["commit"]["sha"] + ", but the push did not land: "
                         "the remote does not have it — if the remote has moved, pull on the laptop first; "
                         "then Approve again to push it")
        self.assertIs(final["commit"]["pushed"], False)
        self.assertNotIn("approved", self.jobs.status(job["id"]))
        # approving again is a push of that commit, and then it is approved
        self.agent.behaviour = "push-only"
        again = self._approve_and_wait(job["id"])
        self.assertEqual((again["state"], again["commit"]["new_commits"]), (DONE, 0))
        self.assertEqual(self.jobs.status(job["id"])["approved"]["job"], again["id"])
        self.assertEqual(git(self.remote, "rev-parse", "main"), self.head())

    def test_a_push_only_run_that_does_not_push_is_not_an_approval_either(self):
        job = self._job()
        git(self.repo, "add", "fix.txt")
        git(self.repo, "commit", "-q", "-m", "by hand on the laptop")
        self.agent.behaviour = "refuse"
        final = self._approve_and_wait(job["id"])
        self.assertEqual(final["state"], FAILED)
        self.assertIn("nothing new to commit, and the push did not land: the remote does not have it", final["error"])
        self.assertNotIn("approved", self.jobs.status(job["id"]))

    def test_a_crashing_run_leaves_the_work_staged_and_unapproved(self):
        job = self._job()
        self.agent.behaviour = "no-such-behaviour"                 # AttributeError inside the run
        final = self._approve_and_wait(job["id"])
        self.assertEqual(final["state"], FAILED)
        self.assertIn("AttributeError", final["error"])
        self.assertNotIn("approved", self.jobs.status(job["id"]))
        self.assertEqual(git(self.repo, "status", "--short", "--", "fix.txt"), "A  fix.txt")

    def test_a_cancelled_commit_job_leaves_the_work_unapproved(self):
        job = self._job()
        before = self.head()
        self.agent.gate = threading.Event()                        # the commit run is held…
        created = self._approve(job["id"])
        _wait_state(self.jobs.store, created["id"], RUNNING)
        self._wait_run(2)
        self.assertEqual(git(self.repo, "status", "--short", "--", "fix.txt"), "A  fix.txt")   # staged first
        view = self.jobs.cancel(created["id"])
        self.assertEqual((view["state"], view["cancel_requested"]), (RUNNING, True))
        self.agent.stopped = True                                   # …and the run is killed
        self.agent.gate.set()
        done = _wait_for(self.jobs.store, created["id"])
        self.assertEqual((done["state"], done["error"]), (CANCELLED, "cancelled"))
        self.assertNotIn("approved", self.jobs.status(job["id"]))
        self.assertEqual((git(self.remote, "rev-parse", "main"), self.head()), (before, before))
        self.agent.gate, self.agent.stopped = None, False
        again = self._approve_and_wait(job["id"])
        self.assertEqual((again["state"], again["commit"]["new_commits"]), (DONE, 1))
        self.assertNotEqual(again["id"], created["id"])

    def test_a_follow_up_and_its_parent_are_committed_together(self):
        first = self._job()
        followup = self.jobs.followup(first["id"], "and the label too", {})
        _wait_for(self.jobs.store, followup["id"])
        view = self.jobs.approve_preview(followup["id"])
        self.assertEqual([j["id"] for j in view["jobs"]], [first["id"], followup["id"]])
        self.assertEqual(sorted(f["path"] for f in view["files"]), ["fix.txt", "fix2.txt"])
        final = self._approve_and_wait(followup["id"])
        self.assertEqual(final["state"], DONE)
        self.assertEqual(final["approves"], [first["id"], followup["id"]])
        for job in (first, followup):
            self.assertEqual(self.jobs.status(job["id"])["approved"]["job"], final["id"])
        self.assertEqual(sorted(self.committed_paths()), ["fix.txt", "fix2.txt"])
        # the follow-up sits under its parent, the commit job under the job approved
        rows = self.jobs.detail(first["id"])["children"]
        self.assertEqual([(c["id"], c["kind"]) for c in rows], [(followup["id"], "followup")])
        self.assertEqual(self.jobs.detail(followup["id"])["children"][0]["kind"], COMMIT_KIND)
        history = {j["id"]: j for j in self.jobs.list()}
        self.assertEqual(history[followup["id"]]["approved"]["job"], final["id"])   # the history list carries it too

    def test_a_job_queued_behind_the_approval_is_not_swept_into_it(self):
        """An approval speaks for the jobs finished when it runs. One queued
        behind it is left for the next approval, and is not marked by it."""
        first = self._job()
        self.agent.gate = threading.Event()                        # the commit run is held…
        created = self._approve(first["id"])
        _wait_state(self.jobs.store, created["id"], RUNNING)
        later = self.jobs.submit("tail", [{"noteText": "and the label", "noteType": "BUG"}], {})
        self.assertEqual(later["state"], QUEUED)                   # …so this one waits behind it
        self.agent.gate.set()
        _wait_for(self.jobs.store, created["id"])
        self.assertEqual(_wait_for(self.jobs.store, later["id"])["state"], DONE)
        self.assertEqual(self.jobs.status(first["id"])["approved"]["job"], created["id"])
        self.assertNotIn("approved", self.jobs.status(later["id"]))

    def test_a_machine_that_cannot_be_prepared_does_not_stop_the_job(self):
        """dev_host.prepare has its own part around a job (forward the clone,
        attach the phone); nothing it does may keep the job from starting."""
        calls = []

        def broken(project):
            calls.append(project.name)
            raise OSError("adb: boom")
        self.jobs._preparer = broken
        job = self._job()
        self.assertEqual((job["state"], calls), (DONE, ["tail"]))
        self.assertTrue((self.repo / "fix.txt").exists())


TRACK = "origin/main"


class TrackedBase(ApproveBase):
    """The same on a server. There the checkout is a clone nobody works in,
    which follows a branch of its remote (the registry's ``track``), and
    "the laptop" is a second clone pushing to the same remote. No phone is
    attached: ``DEV_ADB_TARGET`` is not set."""

    def setUp(self):
        super().setUp()
        # nobody edits this checkout by hand: the user's own work is not there
        git(self.repo, "checkout", "--", "tracked.txt")
        (self.repo / "mine.txt").unlink()
        self.laptop = Path(self.tmp.name) / "laptop"
        subprocess.run(["git", "clone", "-q", str(self.remote), str(self.laptop)], check=True)
        self.jobs.shutdown()
        self.jobs = DevJobs(JobStore(Path(self.tmp.name) / "jobs.json"),
                            dev_projects.Registry.in_memory(
                                {"tail": prompt.Project("tail", self.repo, "DO: install", track=TRACK)}),
                            runner=self.agent, opencode=Path(sys.executable), on_finish=self.finished.append)
        self.addCleanup(self.jobs.shutdown)
        self.agent.behaviour = "commit-only"      # what that run is allowed to: commit, and no push

    def laptop_pushes(self, name, text):
        """A commit from the laptop reaches the remote: main has moved."""
        (self.laptop / name).write_text(text)
        git(self.laptop, "add", ".")
        git(self.laptop, "commit", "-q", "-m", f"laptop: {name}")
        git(self.laptop, "push", "-q")
        return git(self.laptop, "rev-parse", "HEAD")

    def clean(self):
        return git(self.repo, "status", "--porcelain") == ""


class TrackedApproveTest(TrackedBase):
    def test_the_clone_is_brought_forward_before_a_job_starts(self):
        """A job is made on the remote's tip, not on a checkout that was
        left behind — and its snapshot is taken of what it found there."""
        theirs = self.laptop_pushes("new.txt", "from the laptop\n")
        job = self._job()
        self.assertEqual(self.head(), theirs)
        self.assertEqual((self.repo / "new.txt").read_text(), "from the laptop\n")
        self.assertEqual(git(self.repo, "rev-parse", job["snapshot"]["sha"] + "^"), theirs)
        self.assertEqual((self.repo / "fix.txt").exists(), True)

    def test_the_agent_only_commits_and_the_bridge_pushes(self):
        job = self._job()
        final = self._approve_and_wait(job["id"])
        self.assertEqual((final["state"], final["error"]), (DONE, None))
        commit = final["commit"]
        self.assertEqual((commit["new_commits"], commit["pushed"], commit["upstream"]), (1, True, TRACK))
        self.assertEqual((commit["sha"], commit["subject"]), (self.short_head(), "phone: fix it"))
        self.assertEqual(git(self.remote, "rev-parse", "main"), self.head())
        self.assertEqual(self.jobs.status(job["id"])["approved"]["job"], final["id"])
        # the run: the rules without the push, and a prompt that offers none
        run = self.agent.calls[-1]
        self.assertIs(run["rules"], dev_job_runner.COMMIT_ONLY_RULES)
        self.assertIs(run["auto"], False)
        for needle in ("the commit.", "and run one\ncommand: `git commit`", "The Tail\nBridge pushes",
                       "## Staged files (1)", "One line, nothing else"):
            self.assertIn(needle, run["prompt"])
        self.assertNotIn("`git push`", run["prompt"])
        # …and the reply is git's answer to the whole job, not the run's half of it
        self.assertEqual(final["reply"], f"Committed {self.short_head()}: phone: fix it. pushed to {TRACK}.")

    def test_a_remote_that_moved_meanwhile_gets_the_commit_on_top(self):
        job = self._job()
        theirs = self.laptop_pushes("new.txt", "from the laptop\n")
        final = self._approve_and_wait(job["id"])
        self.assertEqual((final["state"], final["error"]), (DONE, None))
        landed = git(self.remote, "rev-parse", "main")
        self.assertEqual(git(self.remote, "rev-parse", "main^"), theirs)            # on top of the laptop's commit
        self.assertEqual(git(self.remote, "show", "main:fix.txt"), "fixed: [BUG] The watch icon should be black and white")
        self.assertEqual(git(self.remote, "show", "main:new.txt"), "from the laptop")
        commit = final["commit"]
        self.assertEqual((commit["new_commits"], commit["pushed"], commit["rebased"]), (1, True, True))
        self.assertEqual((commit["sha"], commit["subject"]), (landed[:7], "phone: fix it"))   # a new sha, the same change
        self.assertEqual((self.head(), self.clean()), (landed, True))
        self.assertEqual(final["reply"], f"Committed {landed[:7]}: phone: fix it. pushed to {TRACK}.")
        self.assertEqual(self.jobs.status(job["id"])["approved"]["job"], final["id"])

    def test_a_commit_the_laptop_beat_to_the_same_file_goes_to_a_branch_of_its_own(self):
        """Nothing is lost and nothing is forced: the commit is on the remote,
        next to the laptop's, and the phone says where."""
        job = self._job()
        theirs = self.laptop_pushes("fix.txt", "the laptop's fix\n")
        final = self._approve_and_wait(job["id"])
        side = f"tail-dev/{final['id']}"
        self.assertEqual((final["state"], final["error"]), (DONE, None))
        commit = final["commit"]
        self.assertEqual((commit["side"], commit["pushed"], commit["behind"]), (side, True, 1))
        self.assertEqual((commit["branch"], commit["upstream"]), (side, f"origin/{side}"))
        self.assertEqual(git(self.remote, "rev-parse", "main"), theirs)             # the laptop's commit, as it was
        self.assertEqual(git(self.remote, "show", "main:fix.txt"), "the laptop's fix")
        self.assertEqual(git(self.remote, "show", f"{side}:fix.txt"), "fixed: [BUG] The watch icon should be black and white")
        # beside the laptop's commit, not on it: both start where main was
        self.assertEqual(git(self.remote, "rev-parse", f"{side}^"), git(self.remote, "rev-parse", f"{theirs}^"))
        # the clone is back on main, clean; the work is on the remote, so the job counts as approved
        self.assertEqual((self.head(), self.clean()), (theirs, True))
        self.assertEqual(self.jobs.status(job["id"])["approved"]["job"], final["id"])
        self.assertEqual(final["reply"], f"Committed {commit['sha']}: phone: fix it. main had moved on — 1 newer "
                         f"commit touching the same lines — so it could not go on top of it cleanly and was pushed "
                         f"to the branch {side} instead. Nothing is lost: merge that branch by hand.")

    def test_a_push_the_remote_refuses_is_tried_again_without_the_agent(self):
        job = self._job()
        hook = self.remote / "hooks" / "pre-receive"
        hook.write_text("#!/bin/sh\necho 'refused by the remote' >&2\nexit 1\n")
        hook.chmod(0o755)
        final = self._approve_and_wait(job["id"])
        self.assertEqual(final["state"], FAILED)
        self.assertIn(f"committed {final['commit']['sha']}, but the push did not land: the push to {TRACK} was refused",
                      final["error"])
        self.assertIn("Approve again to push it", final["error"])
        self.assertNotIn("approved", self.jobs.status(job["id"]))
        made = self.head()
        hook.unlink()
        again = self._approve_and_wait(job["id"])
        self.assertEqual((again["state"], again["error"]), (DONE, None))
        self.assertEqual((again["commit"]["new_commits"], again["commit"]["pushed"]), (0, True))
        self.assertEqual(len(self.commit_runs()), 1)                     # the bridge pushed it: no second run
        self.assertEqual((self.head(), git(self.remote, "rev-parse", "main")), (made, made))
        self.assertEqual(self.jobs.status(job["id"])["approved"]["job"], again["id"])
        self.assertEqual(again["reply"], f"Nothing new to commit. pushed to {TRACK}.")

    def test_the_preview_warns_of_a_remote_that_moved_instead_of_stopping_it(self):
        job = self._job()
        self.laptop_pushes("new.txt", "from the laptop\n")
        view = self.jobs.approve_preview(job["id"])
        self.assertEqual((view["can_approve"], view["reason"], view["remote_ahead"]), (True, None, 1))
        self.assertEqual(view["warnings"], ["the remote has 1 commit(s) this checkout does not: the commit is put "
                                            "on top of them when it is pushed — or, where the two touch the same "
                                            "lines, on a branch of its own"])

    def test_a_run_that_makes_no_commit_leaves_the_work_staged(self):
        job = self._job()
        self.agent.behaviour = "refuse"
        final = self._approve_and_wait(job["id"])
        self.assertEqual(final["state"], FAILED)
        self.assertIn("no commit was made", final["error"])
        self.assertEqual(git(self.repo, "status", "--porcelain", "--", "fix.txt"), "A  fix.txt")
        self.assertNotIn("approved", self.jobs.status(job["id"]))
        # nothing reached the remote, and nothing is tried again until the user asks
        self.assertEqual(git(self.remote, "rev-parse", "main"), self.head())

    def test_a_partial_commit_pushes_nothing_until_the_rest_is_committed(self):
        """`git commit <path>` is on the agent's list. Half a commit is not
        landed — on a moved remote the rebase would refuse the staged rest —
        and the work does not count as approved with part of it still waiting."""
        job = self._job()
        (self.repo / "fix2.txt").write_text("the other half")     # a second approved file, changed since the snapshot
        self.agent.behaviour = "partial-commit"
        final = self._approve_and_wait(job["id"])
        self.assertEqual(final["state"], FAILED)
        self.assertIn("the push did not land: the checkout is not clean after the commit (fix2.txt)", final["error"])
        self.assertIn("nothing was pushed — Approve again to push it", final["error"])
        self.assertNotIn("approved", self.jobs.status(job["id"]))
        made = self.head()                                          # the half that was committed
        self.assertEqual(final["commit"]["sha"], made[:7])
        self.assertEqual(git(self.remote, "rev-parse", "main"), git(self.repo, "rev-parse", f"{made}^"))
        self.assertEqual(git(self.remote, "rev-parse", "--verify", "--quiet", f"tail-dev/{final['id']}", check=False), "")

        theirs = self.laptop_pushes("new.txt", "from the laptop\n")
        self.agent.behaviour = "commit-only"
        again = self._approve_and_wait(job["id"])                  # Approve again: the rest is committed, all of it landed
        self.assertEqual((again["state"], again["error"]), (DONE, None))
        landed = git(self.remote, "rev-parse", "main")
        self.assertEqual(git(self.remote, "rev-parse", "main~2"), theirs)   # both on top of the laptop's commit
        self.assertEqual(git(self.remote, "show", "main:fix.txt"), "fixed: [BUG] The watch icon should be black and white")
        self.assertEqual(git(self.remote, "show", "main:fix2.txt"), "the other half")
        self.assertEqual((self.head(), self.clean()), (landed, True))
        self.assertEqual(len(self.commit_runs()), 2)
        self.assertEqual(self.jobs.status(job["id"])["approved"]["job"], again["id"])

    def test_a_clone_left_mid_rebase_is_for_a_person_not_for_approve_again(self):
        """When the rebase was stopped and could not be undone, nothing is
        pushed — neither to the branch nor to a branch of its own — and the
        reply does not send the user round Approve again, which cannot help."""
        job = self._job()
        self.agent.behaviour = "commit-only"
        theirs = self.laptop_pushes("fix.txt", "the laptop's fix\n")
        self.addCleanup(git, self.repo, "rebase", "--abort", check=False)
        real = dev_host._try

        def no_abort(repo, *args, timeout=dev_host.GIT_TIMEOUT_SEC):
            if args[:2] == ("rebase", "--abort"):                  # a lock the stopped rebase left behind
                return False, "fatal: Unable to create '.git/index.lock': File exists"
            return real(repo, *args, timeout=timeout)

        with mock.patch.object(dev_host, "_try", no_abort):
            final = self._approve_and_wait(job["id"])
        self.assertEqual(final["state"], FAILED)
        self.assertIn("the push did not land: the remote has moved and the commit does not go on top of it", final["error"])
        self.assertIn("could not be put back (fatal: Unable to create '.git/index.lock': File exists)", final["error"])
        self.assertNotIn("Approve again", final["error"])
        self.assertNotIn("approved", self.jobs.status(job["id"]))
        self.assertEqual(git(self.remote, "rev-parse", "main"), theirs)
        self.assertEqual(git(self.remote, "rev-parse", "--verify", "--quiet", f"tail-dev/{final['id']}", check=False), "")
        made = git(self.repo, "rev-parse", "main")                # the commit is still on the clone's branch
        self.assertEqual(git(self.repo, "rev-parse", "--short", made), final["commit"]["sha"])
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), theirs)    # stopped on the upstream's tip

    def test_when_the_clone_cannot_be_put_back_the_reply_says_so(self):
        """The commit is safe on the remote's branch of its own, so the job is
        done and the work approved — and the reply says that the clone still
        has it, with git's word, instead of raising after the push."""
        job = self._job()
        self.laptop_pushes("fix.txt", "the laptop's fix\n")
        self.agent.behaviour = "commit-and-leave-a-lock"
        final = self._approve_and_wait(job["id"])
        side = f"tail-dev/{final['id']}"
        self.assertEqual((final["state"], final["error"]), (DONE, None))
        self.assertEqual((final["commit"]["side"], final["commit"]["pushed"]), (side, True))
        self.assertEqual(git(self.remote, "rev-parse", side), self.head())   # on the remote, and still the clone's HEAD
        self.assertEqual(self.jobs.status(job["id"])["approved"]["job"], final["id"])
        self.assertIn(f"pushed to the branch {side} instead. Nothing is lost: merge that branch by hand.",
                      final["reply"])
        self.assertIn("The checkout that ran it could not be put back (fatal: Unable to create ", final["reply"])
        self.assertIn("index.lock", final["reply"])                     # git's own complaint, not the advice after it
        self.assertIn(" — look at it on that machine; the commit is on the branch.", final["reply"])

    def test_a_git_that_cannot_be_read_after_the_push_does_not_fail_the_job(self):
        """The push went through and then git could not be read: the commit is
        on the remote, so the job is done and the work approved — not failed
        with nothing recorded, leaving the user to Approve again for a
        "nothing left" answer."""
        job = self._job()
        self.agent.behaviour = "commit-only"
        real = dev_jobs.dev_approve.where

        def where_until_landed(repo):
            # `where` is read all through an approval; only the read made after
            # the push — the one in the landing step — fails
            if sys._getframe(1).f_code.co_name == "_land":
                raise dev_approve.GitError("git rev-parse did not finish in 90s")
            return real(repo)

        with mock.patch.object(dev_jobs.dev_approve, "where", where_until_landed), \
                mock.patch.object(dev_jobs.dev_approve, "tip",
                                  side_effect=dev_approve.GitError("git log did not finish in 90s")):
            final = self._approve_and_wait(job["id"])
        self.assertEqual((final["state"], final["error"]), (DONE, None))
        commit = final["commit"]
        self.assertEqual((commit["pushed"], commit["upstream"], commit["branch"]), (True, TRACK, "main"))
        self.assertEqual(git(self.remote, "rev-parse", "main"), self.head())
        self.assertEqual(self.jobs.status(job["id"])["approved"]["job"], final["id"])
        self.assertIn(f"Committed {self.short_head()}: phone: fix it. pushed to {TRACK}.", final["reply"])
        self.assertIn("could not be read: git rev-parse did not finish in 90s", final["reply"])

class TrackedDeleteTest(TrackedBase):
    def test_changes_are_not_put_back_onto_a_clone_that_has_moved_on(self):
        """The clone only moves forward when it is clean, so a job whose work
        is still there can be reverted — and one from before it moved cannot:
        its files would undo the newer commits with it."""
        first = self._job()
        (self.repo / "fix.txt").unlink()                    # dealt with by hand: the clone is clean again
        theirs = self.laptop_pushes("new.txt", "from the laptop\n")
        later = self._job("a later job")                   # made on the moved-forward clone
        self.assertEqual(self.head(), theirs)
        view = self.jobs.delete_preview(first["id"])
        self.assertEqual((view["can_delete"], view["can_revert"]), (True, False))
        self.assertEqual(view["revert_reason"], "the checkout has moved forward since this job ran — it follows its "
                         "branch — so putting its files back would undo the newer commits too. Delete it without "
                         "reverting, or revert the files by hand")
        with self.assertRaises(Rejected):
            self.jobs.delete(first["id"], revert=True)
        self.assertEqual(self.jobs.delete(first["id"])["deleted"], [first["id"]])          # without reverting: yes
        # …while the later job, made where the clone still is, is reverted
        out = self.jobs.delete(later["id"], revert=True)
        self.assertEqual((out["reverted"], out["paths"]), (1, ["fix.txt"]))
        self.assertEqual((self.head(), self.clean(), (self.repo / "new.txt").exists()), (theirs, True, True))


class CannotApproveTest(ApproveBase):
    def test_a_job_that_is_still_running_cannot_be_approved(self):
        self.agent.gate = threading.Event()
        job = self.jobs.submit("tail", [{"noteText": "x", "noteType": "BUG"}], {})
        _wait_state(self.jobs.store, job["id"], RUNNING)
        view = self.jobs.approve_preview(job["id"])
        self.assertEqual((view["can_approve"], view["reason"]), (False, "wait until this job has finished — it is running"))
        with self.assertRaises(Rejected) as cm:
            self._approve(job["id"])
        self.assertIn("wait until this job has finished", str(cm.exception))
        self.agent.gate.set()
        _wait_for(self.jobs.store, job["id"])

    def test_another_job_still_running_on_the_project_blocks_it(self):
        done = self._job()
        self.agent.gate = threading.Event()
        later = self.jobs.submit("tail", [{"noteText": "still going", "noteType": "NOTE"}], {})
        _wait_state(self.jobs.store, later["id"], RUNNING)
        view = self.jobs.approve_preview(done["id"])
        self.assertEqual((view["can_approve"], view["reason"]),
                         (False, "“[NOTE] still going” is still running on tail — approve once it has finished"))
        with self.assertRaises(Rejected):
            self._approve(done["id"])
        self.agent.gate.set()
        _wait_for(self.jobs.store, later["id"])

    def test_a_job_on_another_project_does_not_block_it(self):
        self._job()
        self.agent.gate = threading.Event()
        other = self.jobs.submit("plain", [{"noteText": "elsewhere", "noteType": "BUG"}], {})
        _wait_state(self.jobs.store, other["id"], RUNNING)
        self.assertTrue(self.jobs.approve_preview(self.jobs.store.list(project="tail")[0]["id"])["can_approve"])
        self.agent.gate.set()
        _wait_for(self.jobs.store, other["id"])

    def test_the_users_own_staged_changes_stop_it_before_anything_runs(self):
        job = self._job()
        git(self.repo, "add", "mine.txt")
        view = self.jobs.approve_preview(job["id"])
        self.assertEqual((view["can_approve"], view["reason"]),
                         (False, "changes of your own are staged in git outside this work (mine.txt) — "
                          "commit or unstage them on the laptop first"))
        with self.assertRaises(Rejected) as cm:
            self._approve(job["id"])
        self.assertIn("commit or unstage them on the laptop first", str(cm.exception))
        self.assertEqual(len(self.agent.calls), 1)                     # no commit run
        self.assertNotIn("approved", self.jobs.status(job["id"]))

    def test_a_checkout_that_stopped_being_a_repository_says_so(self):
        job = self._job()
        (self.repo / ".git").rename(self.repo / "git-moved-away")
        view = self.jobs.approve_preview(job["id"])
        self.assertEqual((view["can_approve"], view["reason"]),
                         (False, "tail is not a git repository, so there is nothing to commit to"))
        with self.assertRaises(Rejected):
            self._approve(job["id"])

    def test_an_approved_job_a_commit_job_and_one_without_a_snapshot(self):
        job = self._job()
        commit = self._approve_and_wait(job["id"])
        self.assertEqual(self.jobs.approve_preview(job["id"])["reason"], "this work is already approved")
        with self.assertRaises(Rejected):
            self._approve(job["id"])
        self.assertEqual(self.jobs.approve_preview(commit["id"])["reason"], "a commit job is not work to approve")
        with self.assertRaises(Rejected):
            self._approve(commit["id"])
        bare = self._job("a job whose snapshot is dropped")
        self.jobs.store.update(bare["id"], snapshot=None)
        self.assertIn("has no pre-job snapshot", self.jobs.approve_preview(bare["id"])["reason"])
        with self.assertRaises(Rejected):
            self._approve(bare["id"])
        # …and it is not swept into an approval of another job of the project either
        later = self._job("a later job")
        self.assertEqual([j["id"] for j in self.jobs.approve_preview(later["id"])["jobs"]], [later["id"]])

    def test_a_job_that_ran_without_git_has_nothing_to_approve(self):
        """A project without git gets its jobs (nothing is snapshotted), but
        its work cannot be told from the user's own, so it is never approved
        from the phone."""
        job = self.jobs.submit("plain", [{"noteText": "x", "noteType": "BUG"}], {})
        final = _wait_for(self.jobs.store, job["id"])
        self.assertEqual((final["state"], final["snapshot"]), (DONE, None))
        self.assertTrue((self.plain / "fix.txt").exists())
        self.assertIn("has no pre-job snapshot", self.jobs.approve_preview(job["id"])["reason"])
        with self.assertRaises(Rejected):
            self._approve(job["id"])

    def test_a_job_whose_snapshot_failed_is_not_work_to_approve(self):
        """The snapshot step failed, so no agent ran: there is nothing to commit."""
        def broken(directory, job_id):
            raise dev_snapshot.SnapshotError("git add --all failed: disk full")
        self.jobs._snapshotter = broken
        job = self.jobs.submit("tail", [{"noteText": "x", "noteType": "BUG"}], {})
        final = _wait_for(self.jobs.store, job["id"])
        self.assertEqual(final["state"], FAILED)
        self.assertIn("pre-job snapshot failed", final["error"])
        self.assertIn("has no pre-job snapshot", self.jobs.approve_preview(job["id"])["reason"])
        with self.assertRaises(Rejected):
            self._approve(job["id"])

    def test_an_unknown_job(self):
        self.assertIsNone(self.jobs.approve_preview("nope"))
        with self.assertRaises(Rejected):
            self._approve("nope")


class DeleteMeetsApproveTest(ApproveBase):
    def test_a_job_cannot_be_deleted_while_its_approval_is_running(self):
        job = self._job()
        self.agent.gate = threading.Event()                    # the commit run is held…
        created = self._approve(job["id"])
        _wait_state(self.jobs.store, created["id"], RUNNING)
        view = self.jobs.delete_preview(job["id"])
        self.assertEqual((view["can_delete"], view["reason"]),
                         (False, "its approval is running — wait until it has finished"))
        with self.assertRaises(Rejected):
            self.jobs.delete(job["id"])
        self.assertIsNotNone(self.jobs.status(created["id"]))   # nothing went
        self.agent.gate.set()
        _wait_for(self.jobs.store, created["id"])
        self.assertTrue(self.jobs.delete_preview(job["id"])["can_delete"])

    def test_a_job_cannot_be_deleted_while_a_follow_up_on_it_is_running(self):
        first = self._job()
        self.agent.gate = threading.Event()
        later = self.jobs.followup(first["id"], "and the label too", {})
        _wait_state(self.jobs.store, later["id"], RUNNING)
        self.assertEqual(self.jobs.delete_preview(first["id"])["reason"],
                         "its follow-up “↳ and the label too” is running — wait until it has finished")
        with self.assertRaises(Rejected):
            self.jobs.delete(first["id"])
        self.agent.gate.set()
        _wait_for(self.jobs.store, later["id"])
        self.assertEqual(self.jobs.delete(first["id"])["deleted"], [first["id"], later["id"]])

    def test_deleting_an_approved_job_takes_its_commit_job_but_not_the_commit(self):
        job = self._job()
        commit = self._approve_and_wait(job["id"])
        self.assertEqual(self.jobs.delete(job["id"])["deleted"], [job["id"], commit["id"]])
        self.assertIsNone(self.jobs.status(commit["id"]))
        self.assertEqual(git(self.remote, "rev-parse", "main"), self.head())   # what was pushed stays pushed

    def test_approved_work_is_not_reverted_from_the_phone(self):
        job = self._job()
        self._approve_and_wait(job["id"])
        view = self.jobs.delete_preview(job["id"])
        self.assertEqual((view["can_delete"], view["can_revert"]), (True, False))
        self.assertEqual(view["revert_reason"],
                         "this work is committed, so it is not undone from here — revert the commit on the laptop")
        with self.assertRaises(Rejected):
            self.jobs.delete(job["id"], revert=True)


class ApproveRoutesTest(ApproveBase):
    """The two routes, called in-process (see test_dev_endpoints.py)."""

    @classmethod
    def setUpClass(cls):
        import bridge_server
        cls.bs = bridge_server

    def setUp(self):
        super().setUp()
        self.notes = []
        saved = (dev_jobs.JOBS, self.bs.dashboard.note)
        dev_jobs.JOBS = self.jobs
        self.bs.dashboard.note = lambda *a: self.notes.append(a)   # keep the real history clean
        def restore():
            dev_jobs.JOBS, self.bs.dashboard.note = saved
        self.addCleanup(restore)

    def test_the_preview_route_answers_and_404s(self):
        job = self._job()
        view = self.bs.dev_job_approve_preview(job["id"], "key")
        self.assertEqual((view["job"], view["can_approve"], len(view["files"])), (job["id"], True, 1))
        with self.assertRaises(HTTPException) as cm:
            self.bs.dev_job_approve_preview("nope", "key")
        self.assertEqual(cm.exception.status_code, 404)

    def test_the_approve_route_queues_the_commit_job_and_notes_the_dashboard(self):
        job = self._job()
        created = self.bs.dev_job_approve(job["id"], {"request_id": "approve-1", "note": "ship it"}, "key")
        self.assertEqual((created["kind"], created["parent_id"]), (COMMIT_KIND, job["id"]))
        self.assertEqual(self.jobs.detail(created["id"])["notes"][0]["noteText"], "ship it")
        self.assertEqual(self.notes, [("phone", "dev_job", f"Approved OpenCode job {job['id']}: {created['title'][:60]}",
                                       {"job": created["id"], "parent": job["id"]})])
        final = _wait_for(self.jobs.store, created["id"])
        self.assertEqual(final["state"], DONE)
        self.assertIn("ship it", self.agent.calls[-1]["prompt"])
        with self.assertRaises(HTTPException) as cm:
            self.bs.dev_job_approve("nope", {}, "key")
        self.assertEqual(cm.exception.status_code, 404)

    def test_the_approve_route_takes_the_phones_spellings_and_needs_no_note(self):
        job = self._job()
        created = self.bs.dev_job_approve(job["id"], {"requestId": "approve-9"}, "key")
        self.assertEqual(created["meta"]["request_id"], "approve-9")
        self.assertEqual(self.jobs.detail(created["id"])["notes"][0]["noteText"], "approved from the phone")
        again = self.bs.dev_job_approve(job["id"], {"requestId": "approve-9"}, "key")   # the retry
        self.assertEqual(again["id"], created["id"])
        _wait_for(self.jobs.store, created["id"])

    def test_the_approve_route_is_400_with_the_reason(self):
        job = self._job()
        git(self.repo, "add", "mine.txt")
        with self.assertRaises(HTTPException) as cm:
            self.bs.dev_job_approve(job["id"], {"request_id": "approve-1"}, "key")
        self.assertEqual(cm.exception.status_code, 400)
        self.assertIn("changes of your own are staged", cm.exception.detail)
        self.assertEqual(self.notes, [])


if __name__ == "__main__":
    unittest.main()
