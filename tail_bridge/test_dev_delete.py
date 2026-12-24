#!/usr/bin/env python3
"""Deleting a job's record from the phone, with or without putting the
working tree back (dev_jobs.delete / delete_preview, dev_store.remove,
dev_snapshot.revert) — against a real throwaway git repository and a fake
runner that edits files the way an agent would. The same file covers a job
in a project that has no git yet.

Run:  python3 -m unittest test_dev_delete -v   (from tail_bridge/)
"""

import shutil
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

import dev_job_prompt as prompt
import dev_snapshot
import dev_jobs
import dev_projects
from dev_jobs import Rejected, DevJobs, JobStore
from dev_worker import DONE, QUEUED


def git(repo, *args):
    proc = subprocess.run(["git", "-C", str(repo), *args], capture_output=True, text=True,
                          env={"PATH": "/usr/bin:/bin", "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t",
                               "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@t",
                               "GIT_CONFIG_GLOBAL": "/dev/null", "GIT_CONFIG_SYSTEM": "/dev/null",
                               "HOME": "/nonexistent"})
    if proc.returncode != 0:
        raise AssertionError(f"git {' '.join(args)} failed: {proc.stderr}")
    return proc.stdout.strip()


def _note(text="the icon is wrong"):
    return {"noteType": "BUG", "noteText": text}


def _wait_for(store, job_id, timeout=5.0):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        job = store.get(job_id)
        if job and job["state"] == DONE:
            return job
        time.sleep(0.02)
    return store.get(job_id)


@unittest.skipUnless(shutil.which("git"), "git is not installed")
class DeleteTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        self.repo = root / "tail"
        self.repo.mkdir()
        git(self.repo, "init", "-q", "-b", "main")
        (self.repo / ".gitignore").write_text("build/\n")
        (self.repo / "kept.txt").write_text("committed\n")
        (self.repo / "wip.txt").write_text("uncommitted before\n")
        (self.repo / "gone.txt").write_text("deleted before the job\n")
        git(self.repo, "add", "wip.txt", "gone.txt")
        git(self.repo, "commit", "-q", "-m", "init")
        (self.repo / "wip.txt").write_text("the user's own edit\n")
        (self.repo / "gone.txt").unlink()
        (self.repo / "staged.txt").write_text("staged by the user\n")
        git(self.repo, "add", "staged.txt")
        self.index_before = git(self.repo, "ls-files", "-s")
        self.edits = []
        self.lock = threading.Lock()
        self.jobs = DevJobs(JobStore(root / "jobs.json"),
                            dev_projects.Registry.in_memory(
                                {"tail": prompt.Project("tail", self.repo, "DO: install")}),
                            runner=self.runner, opencode=Path(sys.executable),
                            snapshotter=dev_snapshot.take,
                            on_snapshot_drop=None) if False else DevJobs(
                            JobStore(root / "jobs.json", on_snapshot_drop=self.drop_snapshot),
                            dev_projects.Registry.in_memory(
                                {"tail": prompt.Project("tail", self.repo, "DO: install")}),
                            runner=self.runner, opencode=Path(sys.executable))
        self.n = 0

    def tearDown(self):
        self.jobs.shutdown()
        self.tmp.cleanup()

    def drop_snapshot(self, job):
        dev_snapshot.forget(self.repo, job["id"])

    def runner(self, project, title, **kw):
        """The agent: does whatever the test queued up for this run."""
        time.sleep(0.02)
        with self.lock:
            edits = self.edits.pop(0) if self.edits else []
        for path, text in edits:
            (self.repo / path).parent.mkdir(parents=True, exist_ok=True)
            if text is None:
                (self.repo / path).unlink()
            else:
                (self.repo / path).write_text(text)
        return {"session": "ses", "reply": "done", "error": None}

    def _job(self, edits=None, text="the icon is wrong"):
        if edits is not None:
            with self.lock:
                self.edits.append(edits)
        self.n += 1
        job = self.jobs.submit("tail", [_note(text)], None)
        final = _wait_for(self.jobs.store, job["id"])
        self.assertEqual(final["state"], DONE, final.get("error"))
        return final

    # ── the preview ────────────────────────────────────────────────────────

    def test_the_preview_names_what_differs_from_the_snapshot(self):
        job = self._job([("made.txt", "new\n"), ("kept.txt", "edited\n")])
        (self.repo / "mine.txt").write_text("the user, afterwards\n")
        (self.repo / "build").mkdir()
        (self.repo / "build" / "out").write_text("ignored\n")
        view = self.jobs.delete_preview(job["id"])
        self.assertTrue(view["can_delete"])
        self.assertTrue(view["can_revert"])
        self.assertIsNone(view["reason"])
        self.assertEqual(view["files"], ["kept.txt", "made.txt", "mine.txt"])   # build/ is ignored
        self.assertEqual(view["count"], 3)
        self.assertEqual(view["more"], 0)
        self.assertEqual(self.jobs.delete_preview("nope"), None)

    def test_a_running_or_queued_job_cannot_be_deleted(self):
        self.jobs.shutdown()                                  # nothing starts: it stays queued
        job = self.jobs.submit("tail", [_note()], None)
        view = self.jobs.delete_preview(job["id"])
        self.assertFalse(view["can_delete"])
        self.assertIn("wait until this job has finished", view["reason"])
        with self.assertRaises(Rejected):
            self.jobs.delete(job["id"])
        self.assertIsNotNone(self.jobs.store.record(job["id"]))

    def test_later_jobs_and_followups_block_a_revert(self):
        first = self._job([("a.txt", "a\n")])
        later = self._job([("b.txt", "b\n")], text="something else")
        view = self.jobs.delete_preview(first["id"])
        self.assertTrue(view["can_delete"])
        self.assertFalse(view["can_revert"])
        self.assertIn("1 later job(s)", view["revert_reason"])
        follow = self.jobs.followup(first["id"], "and the colour", None)
        _wait_for(self.jobs.store, follow["id"])
        view = self.jobs.delete_preview(first["id"])
        self.assertIn("1 follow-up(s)", view["revert_reason"])
        # the last job on top has nothing above it
        self.assertTrue(self.jobs.delete_preview(follow["id"])["can_revert"])
        with self.assertRaises(Rejected) as cm:
            self.jobs.delete(first["id"], revert=True)
        self.assertIn("would be undone", str(cm.exception))
        self.assertEqual(len(self.jobs.store.list()), 3)      # nothing went

    def test_an_approved_or_commit_job_is_not_reverted(self):
        job = self._job([("a.txt", "a\n")])
        self.jobs.store.mark_approved([job["id"]], {"job": "c", "at": "now", "sha": "abc"})
        view = self.jobs.delete_preview(job["id"])
        self.assertIn("committed", view["revert_reason"])

    # ── deleting ───────────────────────────────────────────────────────────

    def test_deleting_the_record_leaves_the_files_and_takes_the_followups_along(self):
        first = self._job([("a.txt", "a\n")])
        follow = self.jobs.followup(first["id"], "and the colour", None)
        _wait_for(self.jobs.store, follow["id"])
        answer = self.jobs.delete(first["id"])
        self.assertEqual(answer["deleted"], [first["id"], follow["id"]])
        self.assertIsNone(answer["reverted"])
        self.assertEqual(self.jobs.store.list(), [])
        self.assertTrue((self.repo / "a.txt").exists())
        self.assertEqual(git(self.repo, "for-each-ref", dev_snapshot.NAMESPACE), "")   # refs dropped

    def test_revert_puts_the_tree_back_and_leaves_the_users_own_work_alone(self):
        job = self._job([("made.txt", "new\n"), ("new/dir/deep.txt", "x\n"), ("kept.txt", "edited\n"),
                         ("gone.txt", "back\n")])
        answer = self.jobs.delete(job["id"], revert=True)
        self.assertEqual(answer["reverted"], 4)
        self.assertEqual(answer["paths"], ["gone.txt", "kept.txt", "made.txt", "new/dir/deep.txt"])
        self.assertFalse((self.repo / "made.txt").exists())
        self.assertFalse((self.repo / "new").exists())
        self.assertEqual((self.repo / "kept.txt").read_text(), "committed\n")
        self.assertFalse((self.repo / "gone.txt").exists())             # deleted before the job
        self.assertEqual((self.repo / "wip.txt").read_text(), "the user's own edit\n")
        self.assertEqual(git(self.repo, "ls-files", "-s"), self.index_before)   # the index is the user's
        self.assertEqual(self.jobs.store.list(), [])

    def test_a_revert_that_cannot_be_done_deletes_nothing(self):
        job = self._job([("a.txt", "a\n")])
        (self.repo / "a.txt").unlink()
        (self.repo / "a.txt").mkdir()                                # a directory where a file was
        self.jobs._reverter = lambda repo, sha: (_ for _ in ()).throw(
            dev_snapshot.SnapshotError("git checkout-index failed: nope"))
        with self.assertRaises(Rejected) as cm:
            self.jobs.delete(job["id"], revert=True)
        self.assertIn("nothing was deleted", str(cm.exception))
        self.assertEqual(len(self.jobs.store.list()), 1)


@unittest.skipUnless(shutil.which("git"), "git is not installed")
class NoGitTest(unittest.TestCase):
    """A project that has no git yet still gets its jobs: no snapshot, and
    the agent is told so — and may be asked to set git up."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        self.repo = root / "wags"
        self.repo.mkdir()
        (self.repo / "settings.gradle.kts").write_text('rootProject.name = "wags"\n')
        self.calls = []
        self.jobs = DevJobs(JobStore(root / "jobs.json"),
                            dev_projects.Registry.in_memory(
                                {"wags": prompt.Project("wags", self.repo, "DO: install")}),
                            runner=self.runner, opencode=Path(sys.executable))

    def tearDown(self):
        self.jobs.shutdown()
        self.tmp.cleanup()

    def runner(self, project, title, **kw):
        self.calls.append(kw)
        if "set up git" in kw["prompt"]:                # the feature the user asked for
            git(self.repo, "init", "-q", "-b", "main")
            (self.repo / ".gitignore").write_text("build/\n.gradle/\n")
        return {"session": "ses", "reply": "done", "error": None}

    def test_a_job_runs_without_a_snapshot_and_the_agent_is_told_there_is_no_git(self):
        job = self.jobs.submit("wags", [_note("no git has been initialized")], None)
        final = _wait_for(self.jobs.store, job["id"])
        self.assertEqual(final["state"], DONE, final.get("error"))
        self.assertIsNone(final["snapshot"])
        self.assertIn("No git in this project", self.calls[0]["prompt"])
        self.assertIn("[BUG] no git has been initialized", self.calls[0]["prompt"])
        self.assertEqual(self.jobs.delete_preview(job["id"])["can_delete"], True)
        self.assertIn("without a git repository",
                      self.jobs.delete_preview(job["id"])["revert_reason"])
        # the project is listed as ready, with git noted as absent
        view = self.jobs.projects_view()["projects"][0]
        self.assertTrue(view["available"])
        self.assertFalse(view["git"])

    def test_setting_git_up_is_a_feature_and_the_next_job_is_snapshotted(self):
        job = self.jobs.submit("wags", [_note("set up git for this project")], None)
        self.assertEqual(_wait_for(self.jobs.store, job["id"])["state"], DONE)
        self.assertTrue((self.repo / ".git").is_dir())
        second = self.jobs.submit("wags", [_note("now the icon")], None)
        final = _wait_for(self.jobs.store, second["id"])
        self.assertEqual(final["state"], DONE, final.get("error"))
        self.assertEqual(final["snapshot"]["ref"], dev_snapshot.NAMESPACE + "/" + second["id"])
        self.assertNotIn("No git in this project", self.calls[1]["prompt"])
        view = self.jobs.projects_view()["projects"][0]
        self.assertTrue(view["git"])

if __name__ == "__main__":
    unittest.main()
