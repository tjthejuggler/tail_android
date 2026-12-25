#!/usr/bin/env python3
"""The bridge's /api/v1/dev routes and the finish notification
(dev_job_notify.py, routes in bridge_server.py), called in-process.

Run:  python3 -m unittest test_dev_endpoints -v   (from tail_bridge/)

The venv has no httpx, so there is no TestClient: each route function is
called directly with the worker replaced by a fake, which is what maps
exceptions to HTTP statuses and checks the payloads and the declaration
order. A route declared after `/jobs/{job_id}` would never be reached,
because "latest" and bare "jobs" would be read as a job id.
"""

import asyncio
import json
import sys
import tempfile
import time
import unittest
import unittest.mock
from pathlib import Path

import dev_job_notify
import dev_job_prompt as prompt
import dev_jobs
import dev_projects
from dev_worker import CANCELLED, DONE, FAILED, QUEUED
from dev_jobs import DevJobs, JobStore
from fastapi import HTTPException
from test_dev_jobs import _wait_for, fake_snapshot


class NotifyTest(unittest.TestCase):
    """A finished job reaches the user on the PC: desktop + dashboard."""

    def setUp(self):
        self.sent = []
        self.patched = unittest.mock.patch.object(dev_job_notify.subprocess, "run",
                                                  side_effect=lambda cmd, **kw: self.sent.append(cmd))
        self.patched.start()
        self.addCleanup(self.patched.stop)

    def _job(self, **fields):
        return {"id": "j1", "state": DONE, "title": "[BUG] the icon", "reply": "Fixed it in ui/x.kt " * 30,
                "error": None, "elapsed_sec": 125, "snapshot": {"sha": "abcdef1234567890"}, **fields}

    def test_a_done_job_is_announced_with_its_reply_and_snapshot(self):
        class Dashboard:
            notes = []
            note = lambda self, *a: self.notes.append(a)
        dash = Dashboard()
        dev_job_notify.note(self._job(), dash)
        (actor, action, text, data), = dash.notes
        self.assertEqual((actor, action), ("bridge", "dev_job_done"))
        self.assertIn("done", text)
        self.assertEqual(data["job"], "j1")
        self.assertTrue(dev_job_notify.notify(self._job()))
        cmd, = self.sent
        self.assertEqual(cmd[:7], ["notify-send", "-a", "Tail Bridge", "-i", "utilities-terminal",
                                   "Dev job done: [BUG] the icon", self._job()["reply"][:240] + "…\n\n2m 05s · pre-job snapshot abcdef1234"])

    def test_a_failed_job_is_urgent_and_shows_the_error(self):
        dev_job_notify.notify(self._job(state=FAILED, reply=None, error="timed out after 45 min"))
        cmd, = self.sent
        self.assertIn("-u", cmd)
        self.assertIn("critical", cmd)
        self.assertIn("Dev job FAILED: [BUG] the icon", cmd)

    def test_an_approval_says_what_git_reported_afterwards(self):
        class Dashboard:
            notes = []
            note = lambda self, *a: self.notes.append(a)
        commit = {"sha": "abc1234", "subject": "phone: fix it", "new_commits": 1, "pushed": True,
                  "upstream": "origin/main", "extra": [], "staged": []}
        job = self._job(title="Commit and push approved work: [BUG] the icon", snapshot=None,
                        reply="abc1234 phone: fix it\npushed to origin/main", commit=commit)
        dev_job_notify.note(job, Dashboard())
        self.assertEqual(Dashboard.notes[-1][3]["commit"], commit)
        dev_job_notify.notify(job)
        self.assertTrue(self.sent[0][-1].endswith("\n\n2m 05s\n\ncommitted abc1234, pushed to origin/main"))

    def test_an_approval_whose_push_did_not_land_says_so(self):
        job = self._job(snapshot=None, commit={"sha": "abc1234", "new_commits": 1, "pushed": False,
                                               "upstream": "origin/main"})
        dev_job_notify.notify(job)
        self.assertTrue(self.sent[0][-1].endswith("\n\ncommitted abc1234, not on the remote"))

    def test_notifications_can_be_switched_off(self):
        with unittest.mock.patch.object(dev_job_notify, "NOTIFY_ENABLED", False):
            self.assertFalse(dev_job_notify.notify(self._job()))
        self.assertEqual(self.sent, [])

    def test_reporting_never_raises(self):
        with unittest.mock.patch.object(dev_job_notify, "note", side_effect=RuntimeError("x")):
            dev_job_notify.report_finished(self._job())    # swallow, then still notify
        self.assertEqual(len(self.sent), 1)


class EndpointTest(unittest.TestCase):
    """The bridge's /api/v1/dev routes, called in-process (the venv has no
    httpx, so no TestClient): exception → HTTP status mapping, the payload
    shape the phone sends, and the order the routes are declared in."""

    @classmethod
    def setUpClass(cls):
        import bridge_server
        cls.bs = bridge_server

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        (root / "tail").mkdir()
        self.jobs = DevJobs(
            JobStore(root / "jobs.json"),
            dev_projects.Registry.in_memory(
                {"tail": prompt.Project("tail", root / "tail", "DO: install")}),
            runner=lambda job=None, **kw: {"session": "ses_x", "reply": "done", "error": None},
            opencode=Path(sys.executable), snapshotter=fake_snapshot)
        saved = (dev_jobs.JOBS, self.bs.dashboard.note)
        dev_jobs.JOBS = self.jobs
        self.bs.dashboard.note = lambda *a, **k: None     # keep the real history clean
        def restore():
            dev_jobs.JOBS, self.bs.dashboard.note = saved
            self.jobs.shutdown()
        self.addCleanup(restore)

    def _submit(self, payload):
        return asyncio.run(self.bs.dev_submit_opencode(payload, "key"))

    def _run(self, fn, *args):
        return asyncio.run(fn(*args, "key"))

    def test_submit_acknowledges_with_the_queued_job(self):
        job = self._submit({"notes": [{"noteText": "Fix it", "noteType": "BUG"}],
                            "appVersion": "2026.12.22"})
        self.assertEqual(job["state"], QUEUED)
        self.assertEqual(job["position"], 0)
        self.assertEqual(job["meta"]["app_version"], "2026.12.22")
        self.assertNotIn("prompt", job)
        self.assertEqual(_wait_for(self.jobs.store, job["id"])["state"], DONE)

    def test_bad_requests_are_400_and_unavailable_hosts_are_503(self):
        from fastapi import HTTPException
        with self.assertRaises(HTTPException) as cm:
            self._submit({"notes": []})
        self.assertEqual(cm.exception.status_code, 400)
        with self.assertRaises(HTTPException) as cm:
            self._submit({"project": "wags", "notes": [{"noteText": "x"}]})
        self.assertEqual(cm.exception.status_code, 400)
        self.jobs.opencode = Path("/nonexistent/opencode")
        with self.assertRaises(HTTPException) as cm:
            self._submit({"notes": [{"noteText": "x"}]})
        self.assertEqual(cm.exception.status_code, 503)

    def test_history_latest_and_detail(self):
        from fastapi import HTTPException
        first = self._submit({"notes": [{"noteText": "first one"}]})
        _wait_for(self.jobs.store, first["id"])
        second = self._submit({"notes": [{"noteText": "second one", "noteType": "FEATURE"}]})
        _wait_for(self.jobs.store, second["id"])

        listed = self._run(self.bs.dev_list_jobs, "tail", 50)
        self.assertEqual([j["title"] for j in listed], ["[FEATURE] second one", "[NOTE] first one"])
        self.assertEqual([j["id"] for j in self._run(self.bs.dev_list_jobs, "tail", 1)],
                         [listed[0]["id"]])
        self.assertEqual(self._run(self.bs.dev_list_jobs, "wags", 50), [])

        detail = self._run(self.bs.dev_job_status, second["id"])
        self.assertEqual(detail["notes"][0]["noteText"], "second one")
        self.assertIn("## Running unattended", detail["prompt"])
        self.assertEqual(detail["reply"], "done")
        self.assertEqual(asyncio.run(self.bs.dev_latest_job("", "key"))["id"], second["id"])
        for unknown in (lambda: asyncio.run(self.bs.dev_latest_job("wags", "key")),
                        lambda: self._run(self.bs.dev_job_status, "nope")):
            with self.assertRaises(HTTPException) as cm:
                unknown()
            self.assertEqual(cm.exception.status_code, 404)

    def test_followup_route_makes_a_new_job_on_the_same_session(self):
        from fastapi import HTTPException
        parent = self._submit({"notes": [{"noteText": "first one"}]})
        _wait_for(self.jobs.store, parent["id"])
        follow = self._run(self.bs.dev_job_followup, parent["id"], {"text": "and the spacing"})
        self.assertEqual(follow["parent_id"], parent["id"])
        self.assertEqual(follow["kind"], "followup")
        with self.assertRaises(HTTPException) as cm:
            asyncio.run(self.bs.dev_job_followup(parent["id"], {"text": " "}, "key"))
        self.assertEqual(cm.exception.status_code, 400)
        with self.assertRaises(HTTPException) as cm:
            asyncio.run(self.bs.dev_job_followup("nope", {"text": "x"}, "key"))
        self.assertEqual(cm.exception.status_code, 404)
        route = next(r for r in self.bs.app.routes if r.path == "/api/v1/dev/jobs/{job_id}/followup")
        self.assertEqual(route.status_code, 202)

    def test_submit_and_followup_routes_pass_the_app_package_through(self):
        """Regression (2026-12-22): the routes forwarded only app_version, so a
        job filed from another of the user's apps never named that app in its
        prompt — the service read a key the route had dropped."""
        created = []
        real = self.jobs.store.create

        def spy(*a, **k):                  # every job the service hands the store
            job = real(*a, **k)
            created.append(job)
            return job
        self.jobs.store.create = spy
        try:
            parent = self._submit({"appPackage": "com.example.pack",    # the camelCase spelling too
                                   "requestId": "item-7", "notes": [{"noteText": "x"}]})
            self.assertEqual(created[-1]["meta"]["app_package"], "com.example.pack")
            self.assertEqual(created[-1]["meta"]["request_id"], "item-7")
            self.jobs.shutdown()           # the worker is stopped, so nothing begins
            self.jobs.store.update(parent["id"], state=DONE)      # finished: a follow-up is a new job
            follow = self._run(self.bs.dev_job_followup, parent["id"],
                               {"text": "also this", "app_package": "com.example.pack",
                                "request_id": "follow-7"})
        finally:
            self.jobs.store.create = real
        self.assertEqual(follow["parent_id"], parent["id"])
        self.assertEqual(follow["kind"], "followup")
        self.assertEqual(created[-1]["meta"]["app_package"], "com.example.pack")
        self.assertEqual(created[-1]["meta"]["request_id"], "follow-7")
        self.assertEqual(len(created), 2)       # the follow-up really was a second job

    def test_cancel_route(self):
        from fastapi import HTTPException
        self.jobs.shutdown()
        job = self._submit({"notes": [{"noteText": "x"}]})
        cancelled = asyncio.run(self.bs.dev_job_cancel(job["id"], "key"))
        self.assertEqual(cancelled["state"], CANCELLED)
        with self.assertRaises(HTTPException) as cm:       # already finished: leave it alone
            asyncio.run(self.bs.dev_job_cancel(job["id"], "key"))
        self.assertEqual(cm.exception.status_code, 400)
        with self.assertRaises(HTTPException) as cm:
            asyncio.run(self.bs.dev_job_cancel("nope", "key"))
        self.assertEqual(cm.exception.status_code, 404)

    def test_routes_are_declared_so_that_no_id_shadow_a_name(self):
        paths = [r.path for r in self.bs.app.routes if r.path.startswith("/api/v1/dev/jobs")]
        self.assertEqual(paths, ["/api/v1/dev/jobs/latest", "/api/v1/dev/jobs",
                                 "/api/v1/dev/jobs/{job_id}", "/api/v1/dev/jobs/{job_id}/followup",
                                 "/api/v1/dev/jobs/{job_id}/cancel",
                                 "/api/v1/dev/jobs/{job_id}/delete",
                                 "/api/v1/dev/jobs/{job_id}",
                                 "/api/v1/dev/jobs/{job_id}/approve",
                                 "/api/v1/dev/jobs/{job_id}/approve",
                                 "/api/v1/dev/jobs/{job_id}/commit"])
        route = next(r for r in self.bs.app.routes if r.path == "/api/v1/dev/opencode")
        self.assertEqual(route.status_code, 202)

class ProjectRoutesTest(unittest.TestCase):
    """The registry routes the phone uses to turn an app into a project.
    They act on the module's own [dev_jobs.REGISTRY], so that is swapped for
    one on a temp dir — the real ``~/.config/tail_bridge`` is never written."""

    @classmethod
    def setUpClass(cls):
        import bridge_server
        cls.bs = bridge_server

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        (root / "tail").mkdir()
        pack = root / "Studio" / "pack"
        (pack / "app").mkdir(parents=True)
        (pack / "settings.gradle.kts").write_text('rootProject.name = "pack"\n')
        (pack / "app" / "build.gradle.kts").write_text('android { defaultConfig { applicationId = "com.example.pack" } }\n')
        seed = json.dumps({"tail": {"dir": str(root / "tail"), "done": "DO: install",
                                    "packages": ["com.example.tail"]}})
        self.registry = dev_projects.Registry(path=root / "state" / "dev_projects.json", seed=seed,
                                              roots=(root / "Studio",))
        self.jobs = DevJobs(JobStore(root / "jobs.json"), self.registry,
                            runner=lambda job=None, **kw: {"session": "ses_x", "reply": "done", "error": None},
                            opencode=Path(sys.executable), snapshotter=fake_snapshot)
        saved = (dev_jobs.REGISTRY, dev_jobs.JOBS, self.bs.dashboard.note)
        dev_jobs.REGISTRY, dev_jobs.JOBS = self.registry, self.jobs
        self.bs.dashboard.note = lambda *a, **k: None

        def restore():
            dev_jobs.REGISTRY, dev_jobs.JOBS, self.bs.dashboard.note = saved
            self.jobs.shutdown()
        self.addCleanup(restore)

    def test_view_then_link_by_directory_registers_and_unlink_releases(self):
        view = asyncio.run(self.bs.dev_projects_view("key"))
        self.assertEqual([p["name"] for p in view["projects"]], ["tail"])
        self.assertIsNone(view["bridge_reason"])
        self.assertEqual(view["projects"][0]["active"], {"running": 0, "queued": 0})
        pack, = view["candidates"]
        self.assertEqual((pack["name"], pack["application_ids"]), ("pack", ["com.example.pack"]))

        linked = asyncio.run(self.bs.dev_projects_link(
            {"package": "com.example.pack", "directory": pack["directory"]}, "key"))
        by_name = {p["name"]: p for p in linked["projects"]}
        self.assertEqual(sorted(by_name), ["pack", "tail"])       # registered by the one call
        self.assertEqual(by_name["pack"]["packages"], ["com.example.pack"])
        self.assertEqual(linked["candidates"], [])
        self.assertTrue((self.registry.path).exists())             # and persisted
        self.assertEqual(sorted(self.jobs.projects_view()["projects"], key=lambda p: p["name"])[0]["name"], "pack")

        released = asyncio.run(self.bs.dev_projects_unlink("com.example.pack", "key"))
        self.assertEqual({p["name"]: p["packages"] for p in released["projects"]},
                         {"pack": [], "tail": ["com.example.tail"]})

    def test_linking_to_an_existing_project_and_what_is_refused(self):
        linked = asyncio.run(self.bs.dev_projects_link(
            {"package": "com.example.pack", "project": "tail"}, "key"))
        self.assertEqual(linked["projects"][0]["packages"], ["com.example.pack", "com.example.tail"])
        for body in ({"package": "nope"}, {"package": "com.example.x", "directory": "/etc"},
                     {"package": "com.example.x", "project": "missing"}, {}):
            with self.assertRaises(HTTPException) as cm:
                asyncio.run(self.bs.dev_projects_link(body, "key"))
            self.assertEqual(cm.exception.status_code, 400)
        self.assertFalse(self.registry.path.with_suffix(".json.damaged").exists())

    def test_unlinking_what_was_never_linked_or_malformed(self):
        with self.assertRaises(HTTPException) as cm:
            asyncio.run(self.bs.dev_projects_unlink("com.example.never", "key"))
        self.assertEqual(cm.exception.status_code, 404)
        with self.assertRaises(HTTPException) as cm:
            asyncio.run(self.bs.dev_projects_unlink("not a package", "key"))
        self.assertEqual(cm.exception.status_code, 400)

    def test_the_project_routes_are_declared(self):
        routes = {(r.path, tuple(sorted(r.methods))) for r in self.bs.app.routes
                  if r.path.startswith("/api/v1/dev/projects")}
        self.assertEqual(routes, {
            ("/api/v1/dev/projects", ("GET",)),
            ("/api/v1/dev/projects/link", ("POST",)),
            ("/api/v1/dev/projects/link/{package}", ("DELETE",)),
        })


if __name__ == "__main__":
    unittest.main()
