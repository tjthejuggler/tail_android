#!/usr/bin/env python3
"""Unit tests for the dev-bubble job store (dev_store.py), worker and service
(dev_jobs.py, dev_worker.py). Follow-ups and cancelling are in
test_dev_followups.py; the prompt builder, the rule set and the `opencode
run` runner in test_dev_job_runner.py; the snapshot in test_dev_snapshot.py;
the registry in test_dev_projects.py; the endpoints and the finish
notification in test_dev_endpoints.py.

Run:  python3 -m unittest discover -p "test_dev*.py" -v

Nothing real is touched: the worker gets a fake runner and a fake
snapshotter, the endpoints are called in-process with that worker, and the
dashboard's history log is silenced — so these pass on a machine without
OpenCode, git, a bridge or a network.

Regression origins (2026-12-22), all caught while building:
  - a job left `running` by a stopped bridge must never be reported as still
    running after the restart;
  - `/api/v1/dev/jobs/latest` must be matched before `/jobs/{job_id}`, or
    "latest" would be read as a job id;
  - a job cancelled while queued must not start: the worker picks a job and
    only later marks it running, and in between `queued → running` would
    have overwritten `cancelled`.
"""

import json
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

import dev_job_notify
import dev_job_prompt as prompt
import dev_jobs
import dev_projects
import dev_snapshot
import dev_store
from dev_worker import CANCELLED, DONE, FAILED, QUEUED, RUNNING
from dev_jobs import Rejected, DevJobs, JobStore, Unavailable
from dev_worker import FINISHED

FINISHED_STATES = FINISHED


def _wait_for(store, job_id, timeout=5.0):
    """Block until the job leaves queued/running; return its final view."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        job = store.get(job_id)
        if job and job["state"] in FINISHED_STATES:
            return job
        time.sleep(0.02)
    return store.get(job_id)


def _wait_state(store, job_id, state, timeout=5.0):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        job = store.get(job_id)
        if job and job["state"] == state:
            return job
        time.sleep(0.02)
    return store.get(job_id)


def fake_snapshot(directory, job_id):
    return {"ref": f"{dev_snapshot.NAMESPACE}/{job_id}", "sha": job_id.ljust(40, "0")}


def _note(text="The watch icon should be black and white"):
    return {"id": "1", "noteText": text, "noteType": "BUG",
            "sourceFile": "ui/settings/SettingsScreen.kt"}


class JobStoreTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = Path(self.tmp.name) / "state" / "dev_jobs.json"
        self.dropped = []

    def tearDown(self):
        self.tmp.cleanup()

    def _job(self, store, state=QUEUED, title="t", snapshot=None):
        job = store.create("tail", title, [{"noteText": "x", "noteType": "BUG"}], {}, "PROMPT")
        if snapshot:
            job = store.update(job["id"], snapshot=snapshot)
        if state != QUEUED:
            job = store.update(job["id"], state=state, started=job["created"])
        return job

    def test_reload_marks_a_job_left_running_as_interrupted(self):
        store = JobStore(self.path)
        running = self._job(store, RUNNING)
        queued = self._job(store, QUEUED)
        again = JobStore(self.path)                      # a fresh bridge
        self.assertEqual(again.get(running["id"])["state"], FAILED)
        self.assertIn("interrupted", again.get(running["id"])["error"])
        self.assertEqual(again.next_queued()["id"], queued["id"])

    def test_view_hides_notes_and_prompt_and_counts_the_queue(self):
        store = JobStore(self.path)
        first = self._job(store)
        second = self._job(store)
        self.assertEqual(first["position"], 0)
        self.assertEqual(second["position"], 1)
        self.assertNotIn("notes", second)
        self.assertNotIn("prompt", second)
        self.assertEqual(second["kind"], "job")
        self.assertEqual(second["note_type"], "bug")
        self.assertEqual(store.record(second["id"])["prompt"], "PROMPT")

    def test_a_running_job_counts_toward_every_queued_position(self):
        store = JobStore(self.path)
        self._job(store, RUNNING)
        waiting = self._job(store)
        self.assertEqual(waiting["position"], 1)

    def test_another_projects_running_job_holds_nothing_up(self):
        store = JobStore(self.path)
        self._job(store, RUNNING, title="the long one")
        other = store.create("wags", "elsewhere", [{"noteText": "x", "noteType": "BUG"}], {}, "PROMPT")
        self.assertEqual(other["position"], 0)           # nothing of wags is ahead of it
        picked = store.next_queued({"tail"})            # tail is busy: wags is taken all the same
        self.assertEqual(picked["id"], other["id"])
        self.assertEqual(store.next_queued({"tail", "wags"}), None)

    def test_begin_starts_a_queued_job_and_refuses_one_that_was_cancelled(self):
        store = JobStore(self.path)
        cancelled = self._job(store)
        store.update(cancelled["id"], state=CANCELLED)
        self.assertFalse(store.begin(cancelled["id"]))  # the worker had already picked it
        waiting = self._job(store)
        self.assertTrue(store.begin(waiting["id"]))
        self.assertEqual(store.get(waiting["id"])["state"], RUNNING)

    def test_corrupt_file_starts_empty(self):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.path.write_text("{not json")
        store = JobStore(self.path)
        self.assertIsNone(store.next_queued())
        job = self._job(store)
        self.assertEqual(json.loads(self.path.read_text())["jobs"][0]["id"], job["id"])

    def test_finished_history_is_bounded_but_active_jobs_never_drop(self):
        store = JobStore(self.path, on_snapshot_drop=self.dropped.append)
        saved = dev_store.HISTORY_MAX
        dev_store.HISTORY_MAX = 3
        try:
            active = self._job(store, QUEUED)             # oldest of all, never finished
            done = [self._job(store, DONE, snapshot=f"s{i}") for i in range(5)]
        finally:
            dev_store.HISTORY_MAX = saved
        self.assertIsNotNone(store.get(active["id"]))
        self.assertIsNone(store.get(done[0]["id"]))
        self.assertIsNone(store.get(done[1]["id"]))
        for job in done[2:]:
            self.assertIsNotNone(store.get(job["id"]))
        # a job that leaves takes its snapshot ref with it
        self.assertEqual(sorted(d["snapshot"] for d in self.dropped), ["s0", "s1"])

    def test_only_the_newest_jobs_keep_their_snapshot(self):
        store = JobStore(self.path, on_snapshot_drop=self.dropped.append)
        saved = dev_store.SNAPSHOT_KEEP
        dev_store.SNAPSHOT_KEEP = 2
        try:
            jobs = [self._job(store, DONE, snapshot=f"s{i}") for i in range(4)]
        finally:
            dev_store.SNAPSHOT_KEEP = saved
        self.assertEqual([j["id"] for j in jobs if store.get(j["id"])["snapshot"]],
                         [j["id"] for j in jobs[2:]])
        self.assertEqual(sorted(d["snapshot"] for d in self.dropped), ["s0", "s1"])
        for job in jobs:                                   # the job records themselves remain
            self.assertIsNotNone(store.get(job["id"]))

    def test_list_is_newest_first_with_brief_replies_and_detail_is_whole(self):
        store = JobStore(self.path)
        store.create("tail", "first", [_note("a")], {}, "PROMPT A")
        long_reply = "R" * (dev_store.REPLY_BRIEF_CHARS + 50)
        second = store.create("tail", "second", [_note("b")], {}, "PROMPT B")
        store.update(second["id"], state=DONE, reply=long_reply, session="ses_2")
        store.create("tail", "↳ and?", [{"noteText": "and?", "noteType": "FOLLOWUP"}], {}, "",
                     kind="followup", parent_id=second["id"])

        listed = store.list()
        self.assertEqual([j["title"] for j in listed], ["↳ and?", "second", "first"])
        self.assertTrue(listed[1]["reply"].endswith("…"))
        self.assertLess(len(listed[1]["reply"]), len(long_reply))
        self.assertEqual([c["title"] for c in listed[1]["children"]], ["↳ and?"])
        self.assertEqual(listed[1]["session"], "ses_2")
        self.assertEqual(len(store.list(limit=2)), 2)
        self.assertEqual(store.list("wags"), [])

        detail = store.detail(second["id"])
        self.assertEqual(detail["reply"], long_reply)
        self.assertEqual(detail["prompt"], "PROMPT B")
        self.assertEqual(detail["notes"][0]["noteText"], "b")
        self.assertEqual(detail["parent_id"], None)
        self.assertEqual(store.detail("nope"), None)
        self.assertEqual(store.list()[0]["parent_id"], second["id"])
        self.assertEqual(store.list()[0]["note_type"], "followup")


class DevJobsBase(unittest.TestCase):
    """A [DevJobs] on a temp dir with a fake runner and snapshotter, plus the
    helpers its tests share. Subclasses hold the tests."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        (root / "tail").mkdir()
        self.finished = []
        self.calls = []
        self.snapshots = []
        self.live = 0
        self.max_live = 0
        self.lock = threading.Lock()
        self.outcomes = {}

        def fake(job=None, **kw):
            with self.lock:
                self.live += 1
                self.max_live = max(self.max_live, self.live)
            try:
                self.calls.append({**kw, "title": kw["title"], "job": job})
                time.sleep(0.02)
                if isinstance(self.outcomes.get("raise"), Exception):
                    raise self.outcomes["raise"]
                return self.outcomes.get("ok", {"session": "ses_" + kw["title"],
                                                "reply": "done: " + kw["title"], "error": None})
            finally:
                with self.lock:
                    self.live -= 1

        def snap(directory, job_id):
            self.snapshots.append(job_id)
            return fake_snapshot(directory, job_id)

        self.jobs = DevJobs(JobStore(root / "jobs.json"),
                            dev_projects.Registry.in_memory(
                                {"tail": prompt.Project("tail", root / "tail", "DO: install")}),
                            runner=fake, opencode=Path(sys.executable),
                            snapshotter=snap, on_finish=self.finished.append)

    def tearDown(self):
        self.jobs.shutdown()
        self.tmp.cleanup()

    def _submit(self, notes=None, project="tail", meta=None):
        notes = notes if notes is not None else [_note()]
        return self.jobs.submit(project, notes, meta)



class DevJobsTest(DevJobsBase):
    def test_a_submitted_job_is_snapshotted_then_runs_and_reports_done(self):
        job = self._submit(meta={"app_version": "2026.12.22"})
        self.assertEqual(job["state"], QUEUED)
        self.assertEqual(job["title"], "[BUG] The watch icon should be black and white")
        final = _wait_for(self.jobs.store, job["id"])
        self.assertEqual(final["state"], DONE)
        self.assertEqual(final["session"], "ses_" + job["title"])
        self.assertEqual(final["reply"], "done: " + job["title"])
        self.assertIsNone(final["error"])
        self.assertEqual(final["snapshot"]["ref"], dev_snapshot.NAMESPACE + "/" + job["id"])
        self.assertEqual(self.snapshots, [job["id"]])     # exactly one, before anything ran
        self.assertEqual(self.finished[-1]["id"], job["id"])

    def test_the_runner_gets_the_stock_agent_the_low_model_and_the_full_prompt(self):
        self._submit()
        _wait_for(self.jobs.store, self.jobs.latest()["id"])
        kw = self.calls[0]
        self.assertEqual(kw["project"].directory.name, "tail")
        self.assertEqual(kw["agent"], "build")
        self.assertEqual(kw["model"], "zai-coding-plan/glm-5.4-low")
        self.assertIsNone(kw["session"])                  # a new conversation
        self.assertIn("DO: install", kw["prompt"])
        self.assertIn("## Running unattended", kw["prompt"])
        self.assertIn("Location: ui/settings/SettingsScreen.kt", kw["prompt"])
        self.assertIn("filed unattended", kw["prompt"])

    def test_jobs_run_one_at_a_time_in_order(self):
        ids = [self._submit([{"noteText": f"job {i}"}])["id"] for i in range(4)]
        for job_id in ids:
            self.assertEqual(_wait_for(self.jobs.store, job_id)["state"], DONE)
        self.assertEqual([c["title"] for c in self.calls], [f"[NOTE] job {i}" for i in range(4)])
        self.assertEqual(self.max_live, 1)

    def test_an_error_outcome_is_a_failure_not_a_success(self):
        self.outcomes["ok"] = {"session": "ses_x", "reply": None, "error": "opencode exited with code 1"}
        job = self._submit()
        final = _wait_for(self.jobs.store, job["id"])
        self.assertEqual(final["state"], FAILED)
        self.assertEqual(final["error"], "opencode exited with code 1")

    def test_a_crashing_runner_fails_that_job_and_the_worker_survives(self):
        self.outcomes["raise"] = RuntimeError("boom")
        first = self._submit()
        self.assertEqual(_wait_for(self.jobs.store, first["id"])["state"], FAILED)
        self.assertIn("RuntimeError: boom", self.jobs.status(first["id"])["error"])
        self.outcomes.clear()
        second = self._submit()
        self.assertEqual(_wait_for(self.jobs.store, second["id"])["state"], DONE)

    def test_no_snapshot_means_no_agent(self):
        """The agent works on top of the user's uncommitted work; without a
        capture of it the job must not start at all."""
        def broken(directory, job_id):
            raise dev_snapshot.SnapshotError("git add failed: disk full")
        self.jobs._snapshotter = broken
        job = self._submit()
        final = _wait_for(self.jobs.store, job["id"])
        self.assertEqual(final["state"], FAILED)
        self.assertIn("pre-job snapshot failed", final["error"])
        self.assertIn("disk full", final["error"])
        self.assertEqual(self.calls, [])
        self.assertEqual(self.finished[-1]["id"], job["id"])

    def test_bad_requests_are_rejected_before_anything_is_queued(self):
        with self.assertRaises(Rejected):
            self._submit(project="wags")
        with self.assertRaises(Rejected):
            self._submit(notes=["text", {"noteText": " "}])
        self.assertIsNone(self.jobs.latest())
        self.assertEqual(self.calls, [])

    def test_the_prompt_names_the_app_the_note_came_from(self):
        """A project may build several apps: the agent is told which one the
        phone runs. Anything that is not a package name is dropped."""
        self.jobs.registry.link("com.example.pack", project="tail")
        self._submit(meta={"app_version": "1.0, installed 2026-12-22 18:00",
                           "app_package": "com.example.pack"})
        _wait_for(self.jobs.store, self.jobs.latest()["id"])
        prompt_text = self.calls[0]["prompt"]
        self.assertIn("App on the phone: com.example.pack 1.0, installed 2026-12-22 18:00",
                      prompt_text)
        self._submit(meta={"app_package": "not a package; DROP TABLE"})
        _wait_for(self.jobs.store, self.jobs.latest()["id"])
        self.assertNotIn("DROP TABLE", self.calls[-1]["prompt"])

    def test_linking_an_app_to_a_project_lets_its_notes_in(self):
        """The registry is read live: an app linked after start-up is routed
        without a restart, and an unknown project still names the known ones."""
        self.jobs.registry.link("com.example.pack", project="tail")
        self.assertIs(self.jobs.registry.project_for_package("com.example.pack"),
                      self.jobs.registry.get("tail"))
        job = self._submit([{"noteText": "Crashes on start"}])
        self.assertEqual(_wait_for(self.jobs.store, job["id"])["state"], DONE)
        with self.assertRaises(Rejected) as cm:
            self._submit(project="pack")
        self.assertIn("known: tail", str(cm.exception))

    def test_the_projects_view_counts_what_is_active_and_checks_the_checkout(self):
        self.jobs.shutdown()                        # nothing starts: the jobs stay queued
        first = self._submit()
        second = self._submit()
        (Path(self.tmp.name) / "tail" / ".git").mkdir()
        view = self.jobs.projects_view()
        tail, = view["projects"]
        self.assertEqual(tail["name"], "tail")
        self.assertEqual(tail["active"], {"running": 0, "queued": 2})
        self.assertTrue(tail["available"])
        self.assertIsNone(view["bridge_reason"])
        self.assertEqual(self.jobs.store.active_counts(), {"tail": {"running": 0, "queued": 2}})
        (Path(self.tmp.name) / "tail" / ".git").rmdir()
        tail, = self.jobs.projects_view()["projects"]
        self.assertTrue(tail["available"])           # no git: jobs still run, without a snapshot
        self.assertFalse(tail["git"])
        self.assertIsNone(tail["reason"])
        self.assertEqual(first["state"], QUEUED)
        self.assertEqual(second["state"], QUEUED)

    def test_no_opencode_no_git_or_no_checkout_means_unavailable(self):
        self.jobs.opencode = Path(self.tmp.name) / "missing" / "opencode"
        with self.assertRaises(Unavailable):
            self._submit()
        self.jobs.opencode = Path(sys.executable)
        saved = dev_jobs.shutil.which
        dev_jobs.shutil.which = lambda _: None
        try:
            with self.assertRaises(Unavailable) as cm:
                self._submit()
            self.assertIn("git is not installed", str(cm.exception))
        finally:
            dev_jobs.shutil.which = saved
        self.jobs.registry.get("tail").directory.rmdir()
        with self.assertRaises(Unavailable):
            self._submit()

    def test_start_runs_what_a_previous_bridge_left_queued(self):
        self.jobs.shutdown()                             # the bridge died before seeing this…
        queued = self._submit()                          # …so the job only got persisted
        self.assertEqual(self.calls, [])
        self.assertEqual(self.jobs.status(queued["id"])["state"], QUEUED)
        again = DevJobs(JobStore(self.jobs.store.path), self.jobs.registry,
                        runner=self.jobs._runner, opencode=Path(sys.executable),
                        snapshotter=fake_snapshot)
        try:
            again.start()
            self.assertEqual(_wait_for(again.store, queued["id"])["state"], DONE)
        finally:
            again.shutdown()


if __name__ == "__main__":
    unittest.main()
