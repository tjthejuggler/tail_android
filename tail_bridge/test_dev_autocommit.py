#!/usr/bin/env python3
"""A finished job commits its own work; a follow-up amends it (dev_autocommit.py).

Run:  python3 -m unittest test_dev_autocommit -v   (from tail_bridge/)

Why this exists (2026-12-25): the user asked that committing happen by
itself after every job, instead of an approval from the phone — locally,
nothing pushed — and that a follow-up adjust the commit rather than pile a
second one on.
"""

import sys
import threading
import time
import unittest
from pathlib import Path

import dev_job_runner
import dev_job_prompt as prompt
import dev_projects
from dev_jobs import DevJobs, JobStore
from dev_store import COMMIT_KIND
from dev_worker import DONE, FAILED, QUEUED
from test_dev_commit_job import Agent, ApproveBase, git
from test_dev_jobs import _wait_for

TITLE = "[BUG] The watch icon should be black and white"


class AutoAgent(Agent):
    """The stand-in for `opencode run`, doing what the automatic commit jobs
    are allowed to: commit, or amend — or misbehave on purpose."""

    def __init__(self, repo):
        super().__init__(repo)
        self.behaviour, self.edits = "commit-local", True

    def __call__(self, job=None, project=None, agent=None, title="", prompt=None, session=None, model=None,
                 timeout=None, binary=None, on_event=None, on_session=None, set_child=None,
                 rules=None, auto=True, **kw):
        if rules is None and not self.edits:           # a job that changed no file
            self.calls.append({"title": title, "prompt": prompt, "rules": None, "auto": auto,
                               "timeout": timeout, "session": session})
            return {"session": "ses_answer", "reply": "It is already black and white.", "error": None}
        return super().__call__(job=job, project=project, agent=agent, title=title, prompt=prompt,
                                session=session, model=model, timeout=timeout, binary=binary,
                                on_event=on_event, on_session=on_session, set_child=set_child,
                                rules=rules, auto=auto, **kw)

    def commit_local(self):
        self._git("commit", "-q", "-m", "tail: the watch icon is black and white")
        return {"session": "ses_commit", "reply": f"{self.short_head()} tail: the watch icon is black and white",
                "error": None}

    def amend(self):
        self._git("commit", "-q", "--amend", "-m", "tail: the watch icon is black, white and round",
                  "-m", "Asked for from the phone.")
        return {"session": "ses_commit", "reply": f"{self.short_head()} tail: the watch icon is black, white and round",
                "error": None}

    def commit_when_asked_to_amend(self):
        return self.commit_local()

    def short_head(self):
        return self._git("rev-parse", "--short", "HEAD")


class AutoBase(ApproveBase):
    """ApproveBase's checkout and stand-in, with jobs that commit themselves."""

    def setUp(self):
        super().setUp()
        self.jobs.shutdown()
        self.agent = AutoAgent(self.repo)
        self.jobs = DevJobs(JobStore(Path(self.tmp.name) / "jobs2.json"),
                            dev_projects.Registry.in_memory({
                                "tail": prompt.Project("tail", self.repo, "DO: install"),
                                "plain": prompt.Project("plain", self.plain, "DO: install")}),
                            runner=self.agent, opencode=Path(sys.executable),
                            on_finish=self.finished.append, auto_commit=True)
        self.addCleanup(self.jobs.shutdown)

    def _commit_of(self, job_id):
        """The commit job filed for [job_id], once it is there and finished."""
        deadline = time.monotonic() + 5
        while time.monotonic() < deadline and not self._commit_job(job_id):
            time.sleep(0.02)
        return _wait_for(self.jobs.store, self._commit_job(job_id)["id"])

    def _ahead(self):
        return int(git(self.repo, "rev-list", "--count", "origin/main..HEAD"))

    def _commit_job(self, job_id):
        """The commit job of [job_id], waiting, running or finished."""
        found = self.jobs.store.approving(job_id)
        if found is not None:
            return found
        return next((self.jobs.store.record(c) for c in self.jobs.store.children(job_id)
                     if (self.jobs.store.record(c) or {}).get("kind") == COMMIT_KIND), None)


class AutoCommitTest(AutoBase):
    def test_a_finished_job_commits_its_work_by_itself_and_nothing_is_pushed(self):
        job = self._job()
        commit = self._commit_of(job["id"])
        self.assertEqual((commit["state"], commit["kind"], commit["error"]), (DONE, COMMIT_KIND, None))
        self.assertEqual((commit["title"], commit["parent_id"]), ("Commit: " + TITLE, job["id"]))
        self.assertEqual(commit["note_type"], "approval")
        self.assertEqual((commit["commit"]["new_commits"], commit["commit"]["pushed"], commit["commit"]["amended"]),
                         (1, None, None))
        self.assertEqual(commit["approves"], [job["id"]])
        # …and the job says its work is committed
        approved = self.jobs.status(job["id"])["approved"]
        self.assertEqual((approved["job"], approved["sha"]), (commit["id"], self.short_head()))
        # exactly the job's file; the user's own work is where it was
        self.assertEqual(self.committed_paths(), ["fix.txt"])
        self.assertEqual(self.status(), [" M tracked.txt", "?? mine.txt"])
        # local only: the remote does not have it, and the run could not push
        self.assertEqual(git(self.remote, "rev-parse", "main"), git(self.repo, "rev-parse", "origin/main"))
        self.assertEqual(self._ahead(), 1)
        run = self.commit_runs()[-1]
        self.assertIs(run["rules"], dev_job_runner.COMMIT_ONLY_RULES)
        self.assertIs(run["auto"], False)
        self.assertIn("Nothing is pushed", run["prompt"])

    def test_a_job_that_changed_nothing_files_no_commit(self):
        self.agent.edits = False
        job = self._job()
        self.assertEqual((job["state"], job["reply"]), (DONE, "It is already black and white."))
        self.assertEqual(self.jobs.store.approving(job["id"]), None)
        deadline = time.monotonic() + 5                           # filed, or said why not, just after `done`
        while time.monotonic() < deadline and "auto_commit" not in self.jobs.status(job["id"]):
            time.sleep(0.02)
        self.assertEqual(self.jobs.status(job["id"])["auto_commit"]["state"], "nothing")
        self.assertEqual(self.commit_runs(), [])

    def test_a_project_without_git_has_nothing_to_commit(self):
        job = self.jobs.submit("plain", [{"noteText": "make it go", "noteType": "BUG"}], {})
        done = _wait_for(self.jobs.store, job["id"])
        self.assertEqual((done["state"], self.jobs.store.approving(job["id"])), (DONE, None))
        self.assertEqual(self.commit_runs(), [])

    def test_the_commit_job_goes_ahead_of_a_job_waiting_on_the_project(self):
        """Two jobs filed in a row: the first commits before the second starts,
        so the second's snapshot holds the first's commit."""
        gate = threading.Event()
        self.agent.gate = gate
        first = self.jobs.submit("tail", [{"noteText": "first", "noteType": "BUG"}], {})
        self._wait_run(1)
        second = self.jobs.submit("tail", [{"noteText": "second", "noteType": "BUG"}], {})
        gate.set()
        _wait_for(self.jobs.store, second["id"])
        self._commit_of(first["id"])
        self._commit_of(second["id"])
        kinds = ["commit" if c["rules"] is not None else "job" for c in self.agent.calls]
        self.assertEqual(kinds, ["job", "commit", "job", "commit"])
        self.assertEqual(self._ahead(), 2)
        snap = self.jobs.status(second["id"])["snapshot"]["sha"]   # a snapshot commit: its parent is the tip
        self.assertEqual(git(self.repo, "rev-parse", snap + "^"), git(self.repo, "rev-parse", "HEAD~1"))
        self.assertEqual(self.committed_paths(), ["fix.txt"])    # the second job's change to the same file

    def test_a_run_that_refused_to_commit_leaves_the_work_staged_and_says_so(self):
        self.agent.behaviour = "refuse"
        job = self._job()
        commit = self._commit_of(job["id"])
        self.assertEqual(commit["state"], FAILED)
        self.assertIn("no commit was made", commit["error"])
        self.assertIn("left staged", commit["error"])
        self.assertEqual(self.status()[0], "A  fix.txt")            # staged, not committed
        self.assertIsNone(self.jobs.status(job["id"]).get("approved"))
        self.assertEqual(self.jobs.approve_preview(job["id"])["can_approve"], True)   # a push can still be asked for
        self.assertEqual(self._ahead(), 0)


class AmendsTest(AutoBase):
    def _round(self, job_id, text="make it round too"):
        """A follow-up on the job [job_id]: it continues that job's session."""
        return self.jobs.followup(job_id, text, {})

    def test_a_followup_amends_the_commit_of_the_round_before_it(self):
        job = self._job()
        first = self._commit_of(job["id"])
        before = self.head()
        follow = self._round(job["id"])
        _wait_for(self.jobs.store, follow["id"])
        self.agent.behaviour = "amend"
        second = self._commit_of(follow["id"])
        self.assertEqual((second["state"], second["error"]), (DONE, None))
        after = self.head()
        self.assertEqual((self._ahead(), second["commit"]["relation"]), (1, "amended"))  # still one commit
        self.assertNotEqual(after, before)
        self.assertEqual(second["commit"]["amended"], first["commit"]["sha"])
        self.assertEqual(sorted(self.committed_paths()), ["fix.txt", "fix2.txt"])
        self.assertEqual(git(self.repo, "log", "-1", "--format=%s"),
                         "tail: the watch icon is black, white and round")
        self.assertEqual(self.jobs.status(follow["id"])["approved"]["sha"], self.short_head())
        run = self.commit_runs()[-1]
        self.assertIs(run["rules"], dev_job_runner.AMEND_RULES)
        self.assertIn(first["commit"]["sha"], run["prompt"])
        self.assertIn("--amend", run["prompt"])
        self.assertEqual(git(self.remote, "rev-parse", "main"), git(self.repo, "rev-parse", "origin/main"))

    def test_a_followup_whose_earlier_commit_reached_the_remote_gets_a_commit_of_its_own(self):
        job = self._job()
        self._commit_of(job["id"])
        git(self.repo, "push", "-q")                                  # the user pushed it, on the laptop
        follow = self._round(job["id"])
        _wait_for(self.jobs.store, follow["id"])
        second = self._commit_of(follow["id"])
        self.assertEqual((second["state"], second["commit"]["new_commits"], second["commit"]["amended"]),
                         (DONE, 1, None))
        self.assertEqual(self._ahead(), 1)
        self.assertIs(self.commit_runs()[-1]["rules"], dev_job_runner.COMMIT_ONLY_RULES)

    def test_a_followup_is_not_amended_onto_a_commit_something_else_was_made_on_top_of(self):
        job = self._job()
        self._commit_of(job["id"])
        (self.repo / "by_hand.txt").write_text("the user's own commit\n")
        git(self.repo, "add", "by_hand.txt")
        git(self.repo, "commit", "-q", "-m", "by hand")
        follow = self._round(job["id"])
        _wait_for(self.jobs.store, follow["id"])
        second = self._commit_of(follow["id"])
        self.assertEqual((second["commit"]["new_commits"], second["commit"]["amended"]), (1, None))
        self.assertEqual(self._ahead(), 3)
        self.assertEqual(self.committed_paths(), ["fix2.txt"])
        self.assertEqual(git(self.repo, "log", "-2", "--format=%s").splitlines()[1], "by hand")

    def test_a_run_that_commits_new_where_an_amend_was_asked_for_is_an_error_nothing_is_lost(self):
        job = self._job()
        first = self._commit_of(job["id"])
        follow = self._round(job["id"])
        _wait_for(self.jobs.store, follow["id"])
        self.agent.behaviour = "commit_when_asked_to_amend"
        second = self._commit_of(follow["id"])
        self.assertEqual(second["state"], FAILED)
        self.assertIn("was left as it was and a new commit", second["error"])
        self.assertEqual(self._ahead(), 2)                            # both are there; nothing dropped
        self.assertIsNone(self.jobs.status(follow["id"]).get("approved"))

    def test_a_failed_commit_can_be_asked_for_again(self):
        """An agent that is refused a command stops and commits nothing (it
        did, on 2026-12-25, over a `git diff … | head`). The work stays
        staged; asking again files the commit job once more, by the job's id
        or the failed commit job's."""
        self.agent.behaviour = "refuse"
        job = self._job()
        failed = self._commit_of(job["id"])
        self.assertEqual(failed["state"], FAILED)
        with self.assertRaises(Exception) as stopped:
            self.jobs.recommit("no-such-job")
        self.assertIn("unknown job", str(stopped.exception))
        self.agent.behaviour = "commit-local"
        again = self.jobs.recommit(failed["id"])             # the failed commit job's id
        self.assertEqual((again["state"], again["parent_id"]), (QUEUED, job["id"]))
        final = _wait_for(self.jobs.store, again["id"])
        self.assertEqual((final["state"], self._ahead()), (DONE, 1))
        with self.assertRaises(Exception) as done:
            self.jobs.recommit(job["id"])                    # committed now: nothing left
        self.assertIn("already committed", str(done.exception))


class AmendRulesShapeTest(unittest.TestCase):
    """The rule set is data; only the real binary matches a command against
    it (measured 2026-12-25, as COMMIT_RULES was — see the comment above
    AMEND_RULES). This pins the shape those measurements asked for."""

    def test_the_amend_run_can_read_and_amend_with_a_message_and_nothing_else(self):
        rules = dev_job_runner.AMEND_RULES
        shell = [r for r in rules if r["action"] == "shell"]
        self.assertEqual(rules[0], {"action": "*", "resource": "*", "effect": "deny"})
        self.assertEqual([r["resource"] for r in shell if r["effect"] == "allow"],
                         ["git status*", "git diff*", "git log*", "git show*", "head*", "tail*", "wc*", "git commit --amend*"])
        self.assertNotIn("git commit*", [r["resource"] for r in shell])      # a plain commit: refused
        self.assertEqual([r["resource"] for r in rules if r["action"] == "shell" and r["effect"] == "deny"]
                         [-9:], ["git commit --amend *--no-edit*", "git commit --amend *--edit*",
                                  "git commit --amend * -e*", "git commit --amend *--allow-empty*",
                                  "git commit --amend *--reset-author*", "git commit --amend * -a*",
                                  "git commit --amend * --all*", "git commit --amend *--all*",
                                  "git commit --amend *$*"])
        self.assertTrue(all(r["effect"] == "deny" for r in rules[-9:]))


class SwitchedOffTest(ApproveBase):
    """Without the switch a finished job waits for an approval, as before."""

    def test_by_default_nothing_is_committed_until_approved(self):
        job = self._job()
        self.assertEqual((job.get("approved"), self.jobs.store.approving(job["id"])), (None, None))
        self.assertEqual(self.commit_runs(), [])
        final = self._approve_and_wait(job["id"])
        self.assertEqual((final["commit"]["pushed"], git(self.repo, "rev-list", "--count", "origin/main..HEAD")),
                         (True, "0"))                                               # an approval still pushes
