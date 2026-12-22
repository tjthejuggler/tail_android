#!/usr/bin/env python3
"""Follow-ups and cancelling (dev_jobs.py, dev_worker.py), on the fake
runner from test_dev_jobs.py.

Run:  python3 -m unittest test_dev_followups -v   (from tail_bridge/)

Regression origins (2026-12-22), each a race between the phone, the worker
and the user:
  - a follow-up to a job that began between two lines of code used to be
    refused with a 400 the user had to resubmit by hand;
  - cancelling a queued job could overwrite `running` a moment after it
    began — the job then ran to completion and reported `done`;
  - cancel or shutdown arriving while the pre-job snapshot was still being
    taken flagged the job but never killed the process that appeared after.
"""

import subprocess
import sys
import threading
import time
import unittest
from pathlib import Path

import dev_snapshot
from dev_worker import CANCELLED, DONE, FAILED, QUEUED, RUNNING
from dev_jobs import Rejected, DevJobs, JobStore
from test_dev_jobs import DevJobsBase, _wait_for, _wait_state, fake_snapshot


class FollowUpTest(DevJobsBase):

    def test_a_follow_up_to_a_queued_job_becomes_part_of_the_same_run(self):
        self.jobs.shutdown()                             # nothing starts while we set this up
        job = self._submit()
        merged = self.jobs.followup(job["id"], "  and the icon is too small\n\n\nthanks  ",
                                    {"app_version": "2026.12.22"})
        self.assertEqual(merged["id"], job["id"])        # no second job, no second build
        self.assertEqual(merged["state"], QUEUED)
        record = self.jobs.store.record(job["id"])
        self.assertEqual([n["noteText"] for n in record["notes"]],
                         ["The watch icon should be black and white", "and the icon is too small\n\nthanks"])
        self.assertEqual(record["notes"][1]["noteType"], "FOLLOWUP")
        self.assertIn("and the icon is too small", record["prompt"])
        self.assertIn("Added before the job started", record["prompt"])
        self.assertEqual(self.jobs.list(), [merged])

    def test_a_follow_up_to_a_finished_job_continues_its_session(self):
        parent = self._submit()
        _wait_for(self.jobs.store, parent["id"])
        follow = self.jobs.followup(parent["id"], "also fix dark mode")
        self.assertEqual(follow["state"], QUEUED)
        self.assertEqual(follow["kind"], "followup")
        self.assertEqual(follow["parent_id"], parent["id"])
        self.assertEqual(follow["title"], "↳ also fix dark mode")
        final = _wait_for(self.jobs.store, follow["id"])
        self.assertEqual(final["state"], DONE)
        kw = self.calls[-1]
        self.assertEqual(kw["session"], "ses_" + parent["title"])   # the same conversation
        self.assertEqual(kw["agent"], "build")
        self.assertIn("also fix dark mode", kw["prompt"])
        self.assertIn("Follow-up from the phone", kw["prompt"])
        self.assertNotIn("## Running unattended", kw["prompt"])     # it still knows the rules
        self.assertEqual(self.jobs.detail(follow["id"])["prompt"], kw["prompt"])
        # and the parent's page lists it
        self.assertEqual([c["id"] for c in self.jobs.detail(parent["id"])["children"]], [follow["id"]])
        self.assertEqual(self.snapshots, [parent["id"], follow["id"]])   # every run, its own

    def test_a_follow_up_to_a_job_that_left_no_session_restarts_with_the_context(self):
        self.outcomes["ok"] = {"session": None, "reply": "Fixed the icon.", "error": None}
        parent = self._submit()
        _wait_for(self.jobs.store, parent["id"])
        follow = self.jobs.followup(parent["id"], "now the spacing")
        _wait_for(self.jobs.store, follow["id"])
        kw = self.calls[-1]
        self.assertIsNone(kw["session"])                 # a new conversation…
        for needle in ("could not be continued", "## Earlier request", "Fixed the icon.",
                       "## Follow-up", "now the spacing", "## Running unattended", "DO: install"):
            self.assertIn(needle, kw["prompt"])          # …told everything the old one knew

    def test_a_follow_up_to_a_running_job_waits_for_it_and_takes_its_session(self):
        release, started = threading.Event(), threading.Event()

        def gated(job=None, on_session=None, **kw):
            self.calls.append(kw)
            if kw["title"].startswith("[BUG]"):
                on_session("ses_long")                   # known long before the run ends
                started.set()
                release.wait(5)
                return {"session": "ses_long", "reply": "long one done", "error": None}
            return {"session": kw["session"], "reply": "followed up", "error": None}

        self.jobs._runner = gated
        parent = self._submit()
        self.assertTrue(started.wait(5))
        follow = self.jobs.followup(parent["id"], "and while you are there")
        self.assertEqual(follow["state"], QUEUED)
        self.assertEqual(self.jobs.status(parent["id"])["state"], RUNNING)   # not interrupted
        self.assertEqual(self.jobs.status(parent["id"])["session"], "ses_long")
        release.set()
        self.assertEqual(_wait_for(self.jobs.store, parent["id"])["state"], DONE)
        final = _wait_for(self.jobs.store, follow["id"])
        self.assertEqual(final["state"], DONE)
        self.assertEqual(self.calls[-1]["session"], "ses_long")
        self.assertLess([c["title"] for c in self.calls].index(parent["title"]),
                        len(self.calls) - 1)             # the parent ran first

    def test_follow_ups_that_cannot_be_taken_are_rejected(self):
        with self.assertRaises(Rejected):
            self.jobs.followup("nope", "hello")
        with self.assertRaises(Rejected):
            self.jobs.followup("nope", "   \n ")
        parent = self._submit()
        self.jobs.cancel(parent["id"])
        with self.assertRaises(Rejected) as cm:
            self.jobs.followup(parent["id"], "try again")
        self.assertIn("cancelled", str(cm.exception))
        self.assertEqual(self.calls, [])


class CancelTest(DevJobsBase):

    def test_cancelling_a_queued_job_means_it_never_runs(self):
        self.jobs.shutdown()
        job = self._submit()
        view = self.jobs.cancel(job["id"])
        self.assertEqual(view["state"], CANCELLED)
        self.assertEqual(view["error"], "cancelled before it started")
        self.assertEqual(self.finished[-1]["id"], job["id"])   # the user is told
        again = DevJobs(JobStore(self.jobs.store.path), self.jobs.registry,
                        runner=self.jobs._runner, opencode=Path(sys.executable),
                        snapshotter=fake_snapshot)
        again.start()                                      # nor after a restart
        time.sleep(0.1)
        self.assertEqual(again.status(job["id"])["state"], CANCELLED)
        with self.assertRaises(Rejected):
            again.cancel(job["id"])

    def test_cancelling_a_running_job_stops_its_run_and_reports_cancelled(self):
        def hanging(job=None, set_child=None, **kw):
            proc = subprocess.Popen(["sleep", "30"])
            set_child(proc)
            proc.wait()                                    # returns once the tree is killed
            set_child(None)
            return {"session": None, "reply": None, "error": "opencode exited with code -9"}

        self.jobs._runner = hanging
        job = self._submit()
        running = _wait_state(self.jobs.store, job["id"], RUNNING)
        self.assertEqual(running["state"], RUNNING)
        self.jobs.cancel(job["id"])
        final = _wait_for(self.jobs.store, job["id"])
        self.assertEqual(final["state"], CANCELLED)        # not "failed"
        self.assertEqual(final["error"], "cancelled")
        self.assertEqual(self.finished[-1]["state"], CANCELLED)

    def test_a_crash_during_a_run_is_still_a_failure_not_a_cancel(self):
        self.outcomes["ok"] = {"session": None, "reply": None, "error": "opencode exited with code 1"}
        job = self._submit()
        self.assertEqual(_wait_for(self.jobs.store, job["id"])["state"], FAILED)


if __name__ == "__main__":
    unittest.main()
