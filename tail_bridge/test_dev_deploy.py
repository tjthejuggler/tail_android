#!/usr/bin/env python3
"""Installs the phone missed, made once it is back (dev_deploy.py).

Run:  python3 -m unittest test_dev_deploy -v   (from tail_bridge/)

Why this exists (2026-12-25): a job ended with "APK built but not
installed" because the phone left the network, and nothing came back to
install it. The queue keeps what a job hands over; the check finds what no
job reported — source newer than the build on the phone.
"""

import json
import os
import sys
import tempfile
import time
import unittest
from pathlib import Path

import dev_deploy
from dev_deploy import (DONE, FAILED, INSTALLING, PENDING, DeployQueue, Deployer, is_stale,
                        parse_devices, parse_installed, phone_epoch, source_mtime)
from dev_job_prompt import Project
from dev_projects import Registry


def write(path: Path, mtime: float) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("x")
    os.utime(path, (mtime, mtime))


class FactsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.base = time.time() - 3600

    def test_only_source_files_count_and_build_folders_are_skipped(self):
        write(self.root / "app/src/main/kotlin/A.kt", self.base)
        write(self.root / "app/build/generated/Big.kt", self.base + 500)     # not source
        write(self.root / "README.md", self.base + 400)                      # not source
        write(self.root / "app/build.gradle.kts", self.base + 100)
        write(self.root / "gradle/libs.versions.toml", self.base + 200)
        self.assertAlmostEqual(source_mtime(self.root), self.base + 200, delta=1)

    def test_a_missing_checkout_has_no_source(self):
        self.assertEqual(source_mtime(self.root / "nope"), 0.0)

    def test_a_phone_time_is_read_in_the_phones_zone(self):
        utc = phone_epoch("2026-12-25 12:56:12", "UTC")
        self.assertEqual(utc, phone_epoch("2026-12-25 20:56:12", "Asia/Shanghai"))
        self.assertEqual(phone_epoch("2026-12-25 13:56:12", "Asia/Shanghai") - utc, -7 * 3600)
        self.assertIsNone(phone_epoch("yesterday", "UTC"))
        self.assertIsNone(phone_epoch("2026-12-25 12:56:12", "Mars/Olympus"))

    def test_devices_and_the_installed_time_are_read_from_what_adb_prints(self):
        self.assertEqual(parse_devices("List of devices attached\n\n100.65.1.2:5555\tdevice\n"),
                         "100.65.1.2:5555")
        self.assertIsNone(parse_devices("List of devices attached\n100.65.1.2:5555\toffline\n"))
        self.assertIsNone(parse_devices("List of devices attached\n"))
        self.assertEqual(parse_installed("    lastUpdateTime=2026-12-25 12:56:12 \n"), "2026-12-25 12:56:12")
        self.assertIsNone(parse_installed("    firstInstallTime=2026-12-25 08:50:58"))

    def test_stale_means_newer_than_the_build_on_the_phone_by_more_than_the_clocks_may_differ(self):
        self.assertTrue(is_stale(1000.0, 500.0))
        self.assertFalse(is_stale(1000.0, 1000.0 + dev_deploy.CLOCK_TOLERANCE_SEC))   # within tolerance
        self.assertFalse(is_stale(1000.0, None))                                      # never installed: not ours to add


class QueueTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = Path(self.tmp.name) / "state" / "dev_deploys.json"
        self.queue = DeployQueue(self.path)
        self.queue.load()

    def test_a_queued_project_is_kept_once_and_survives_a_reload(self):
        one = self.queue.queue("wags", "com.example.wags", "/tmp/wags", "the phone left")
        two = self.queue.queue("wags", "com.example.wags", "/tmp/wags", "asked again")
        self.assertEqual(one["requested"], two["requested"])
        self.assertEqual(len(self.queue.active()), 1)
        again = DeployQueue(self.path)
        again.load()
        self.assertEqual(again.active()[0]["project"], "wags")

    def test_an_install_the_bridge_died_during_is_pending_again(self):
        record = self.queue.queue("wags", "com.example.wags", "/tmp/wags")
        self.queue.update(record, state=INSTALLING)
        self.assertEqual([r["state"] for r in self.queue.active()], [PENDING])

    def test_forget_takes_out_only_what_waited(self):
        record = self.queue.queue("wags", "com.example.wags", "/tmp/wags")
        self.assertTrue(self.queue.forget("wags"))
        self.assertFalse(self.queue.forget("wags"))
        self.queue.queue("octo", "com.example.octo", "/tmp/octo")
        self.queue.update(self.queue.get("octo"), state=DONE)
        self.assertFalse(self.queue.forget("octo"))            # finished records are history

    def test_finished_records_are_kept_up_to_a_limit(self):
        for i in range(dev_deploy.KEEP_DONE + 5):
            self.queue.queue(f"p{i}", "com.example.p", "/tmp/p")
            self.queue.update(self.queue.get(f"p{i}"), state=DONE)
        self.assertEqual(len(self.queue.view()), dev_deploy.KEEP_DONE)


class DeployerTest(unittest.TestCase):
    """A deployer on fake projects with a fake phone and a fake gradle."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.projects = {}
        for name in ("wags", "octo"):
            directory = self.root / name
            write(directory / "gradlew", 1.0)
            write(directory / "app/src/A.kt", 1000.0)
            self.projects[name] = Project(name, directory, "DO", (f"com.example.{name}",))
        self.registry = Registry.in_memory(self.projects)
        self.queue = DeployQueue(self.root / "queue.json")
        self.queue.load()
        self.serial = "phone:5555"
        self.installed = {"com.example.wags": 700.0, "com.example.octo": 1000.0}   # octo is current
        self.results = []            # (ok, detail) per install, last first
        self.installed_dirs = []
        self.busy = set()
        self.reported = []
        self.sources = {}
        self.deployer = Deployer(
            self.registry, self.queue, is_busy=self.busy.__contains__,
            install=self._install, serial_of=lambda: self.serial,
            installed=lambda serial, package: self.installed.get(package),
            newest_source=lambda d: self.sources.get(d, source_mtime(d)),
            report=self.reported.append)

    def _install(self, directory, set_proc):
        self.installed_dirs.append(directory)
        ok, detail = self.results.pop() if self.results else (True, "Installed on 1 device.")
        if ok:
            self.installed[f"com.example.{directory.name}"] = time.time()
        return ok, detail

    def test_without_a_phone_nothing_runs_and_nothing_is_spent(self):
        self.serial = None
        self.queue.queue("wags", "com.example.wags", str(self.root / "wags"))
        self.assertIsNone(self.deployer.tick())
        self.assertEqual(self.installed_dirs, [])
        self.assertEqual(self.queue.get("wags")["attempts"], 0)

    def test_a_queued_build_is_installed_once_the_phone_is_there(self):
        self.queue.queue("wags", "com.example.wags", str(self.root / "wags"), "the phone left")
        final = self.deployer.tick()
        self.assertEqual((final["state"], final["attempts"]), (DONE, 1))
        self.assertEqual(self.installed_dirs, [self.root / "wags"])
        self.assertEqual(self.reported, [final])

    def test_nothing_is_installed_on_a_project_a_job_is_working_on(self):
        self.queue.queue("wags", "com.example.wags", str(self.root / "wags"))
        self.busy.add("wags")
        self.assertIsNone(self.deployer.tick())
        self.assertEqual(self.installed_dirs, [])
        self.assertEqual(self.queue.get("wags")["state"], PENDING)

    def test_failures_are_counted_and_then_the_build_is_given_up_on(self):
        self.results = [(False, "No connected devices")] * 3
        record = self.queue.queue("wags", "com.example.wags", str(self.root / "wags"))
        self.assertEqual(self.deployer.tick()["state"], PENDING)
        self.assertEqual(self.queue.get("wags")["attempts"], 1)
        self.deployer.tick()
        final = self.deployer.tick()
        self.assertEqual((final["state"], final["attempts"], final["error"]), (FAILED, 3, "No connected devices"))
        self.assertIsNone(self.deployer.tick())                       # given up on: this source is not retried
        self.assertEqual(self.installed_dirs, [self.root / "wags"] * 3)

    def test_a_new_edit_to_the_same_project_is_tried_again(self):
        self.results = [(False, "boom")] * 3
        record = self.queue.queue("wags", "com.example.wags", str(self.root / "wags"))
        for _ in range(3):
            self.deployer.tick()
        self.assertEqual(self.queue.latest("wags")["state"], FAILED)
        self.results = [(True, "Installed on 1 device.")]
        self.sources[self.root / "wags"] = 2000.0                     # the agent fixed it since
        final = self.deployer.tick()
        self.assertEqual(final["state"], DONE)

    def test_the_check_queues_a_project_whose_source_is_newer_than_the_phone(self):
        final = self.deployer.tick()                                  # nothing was queued by anyone
        self.assertEqual(final["project"], "wags")
        self.assertIn("source changed", final["why"])
        self.assertEqual(self.installed_dirs, [self.root / "wags"])

    def test_a_project_that_is_up_to_date_is_left_alone_and_one_never_installed_is_not_added(self):
        self.deployer.tick()                                          # wags: brought up to date
        self.assertIsNone(self.deployer.tick())                       # both are current now
        self.assertEqual(self.installed_dirs, [self.root / "wags"])
        del self.installed["com.example.octo"]                        # not on the phone at all
        self.assertIsNone(self.deployer.tick())
        self.assertIsNone(self.queue.get("octo"))

    def test_the_check_can_be_switched_off(self):
        self.deployer._drift = False
        self.assertIsNone(self.deployer.tick())
        self.queue.queue("wags", "com.example.wags", str(self.root / "wags"))
        self.assertEqual(self.deployer.tick()["state"], DONE)         # the queue itself still works

    def test_a_project_that_left_the_machine_is_marked_failed_not_crashed_on(self):
        record = self.queue.queue("gone", "com.example.gone", str(self.root / "gone"))
        final = self.deployer.tick()
        self.assertEqual(final["state"], FAILED)
        self.assertIn("no longer", final["error"])


class CommandLineTest(unittest.TestCase):
    def test_queue_adds_the_project_and_status_shows_it(self):
        tmp = tempfile.TemporaryDirectory()
        root = Path(tmp.name)
        write(root / "wags/gradlew", 1.0)
        seed = json.dumps({"wags": {"dir": str(root / "wags"), "packages": ["com.example.wags"]}})
        state = root / "state"
        old = (dev_deploy.STATE_DIR, dev_deploy.QUEUE_PATH)
        try:
            dev_deploy.STATE_DIR, dev_deploy.QUEUE_PATH = state, state / "dev_deploys.json"
            lines = []
            registry = Registry(Path(root / "registry.json"), seed=seed)
            def run(*args):
                return dev_deploy.main(list(args), say=lines.append, serial_of=lambda: None, registry=registry)
            self.assertEqual(run("queue", "wags", "--why", "phone left"), 0)
            self.assertEqual(run("queue", "nope"), 2)
            self.assertEqual(run("status"), 0)
        finally:
            dev_deploy.STATE_DIR, dev_deploy.QUEUE_PATH = old
        self.assertTrue(any("phone left" in line for line in lines))
        self.assertTrue(any("wags" in line and "pending" in line for line in lines))


if __name__ == "__main__":
    unittest.main()
