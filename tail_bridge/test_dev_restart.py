#!/usr/bin/env python3
"""The bridge restarting itself once no job runs (bridge_restart.py).

Run:  python3 -m unittest test_dev_restart -v   (from tail_bridge/)

Why this exists (2026-12-25): bridge code a job changed was not live until
the bridge restarted, and a restart killed the job doing the restarting —
so an agent twice wrote a throwaway watcher into /tmp. The request is a
file now, and the bridge acts on it itself.
"""

import json
import tempfile
import time
import unittest
from datetime import datetime, timezone
from pathlib import Path

import bridge_restart as br


class RequestFileTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = Path(self.tmp.name) / "state" / "restart_requested"

    def test_a_request_is_a_file_that_can_be_read_and_removed(self):
        self.assertIsNone(br.pending(self.path))
        req = br.request("the worker changed", self.path)
        self.assertEqual(br.pending(self.path)["why"], "the worker changed")
        self.assertIsNotNone(br._epoch(req["requested"]))
        br.clear(self.path)
        self.assertIsNone(br.pending(self.path))

    def test_asking_again_before_it_happened_keeps_the_first_request(self):
        first = br.request("a", self.path)
        time.sleep(1.1)
        self.assertEqual(br.request("b", self.path)["requested"], first["requested"])

    def test_a_damaged_file_is_no_request(self):
        self.path.parent.mkdir(parents=True)
        self.path.write_text("{not json")
        self.assertIsNone(br.pending(self.path))
        self.path.write_text(json.dumps({"why": "no time in it"}))
        self.assertIsNone(br.pending(self.path))


class WatcherTest(unittest.TestCase):
    """A watcher whose file, clock and exit are fakes."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = Path(self.tmp.name) / "restart_requested"
        self.now = time.time()
        self.idle = True
        self.exits = 0
        self.notes = []
        self.watcher = br.RestartWatcher(
            is_idle=lambda: self.idle, read=lambda: br.pending(self.path),
            remove=lambda: br.clear(self.path), on_restart=self.notes.append,
            exit_=self._exit, clock=lambda: self.now, quiet_sec=10, give_up_sec=3600)

    def _exit(self):
        self.exits += 1

    def _advance(self, seconds: float) -> None:
        self.now += seconds

    def test_with_no_request_asked_nothing_happens(self):
        self.assertFalse(self.watcher.tick())
        self.assertEqual(self.exits, 0)

    def test_the_bridge_stops_once_the_store_has_stayed_quiet(self):
        self.watcher._process_started = self.now - 600
        br.request("new code", self.path)
        self.assertFalse(self.watcher.tick())          # quiet, but only just
        self._advance(5)
        self.assertFalse(self.watcher.tick())          # still inside the quiet time
        self._advance(5.01)
        self.assertTrue(self.watcher.tick())
        self.assertEqual(self.exits, 1)
        self.assertEqual(len(self.notes), 1)           # one line in the dashboard
        self.assertIsNone(br.pending(self.path))       # the request is served: gone

    def test_a_running_job_keeps_the_request_waiting_and_resets_the_quiet_time(self):
        self.watcher._process_started = self.now - 600
        br.request("", self.path)
        self.idle = False
        self.assertFalse(self.watcher.tick())
        self._advance(100)
        self.idle = True
        self.assertFalse(self.watcher.tick())          # quiet from now, not from 100 s ago
        self._advance(9)
        self.assertFalse(self.watcher.tick())
        self.idle = False                              # a job was filed in the meantime
        self._advance(30)
        self.assertFalse(self.watcher.tick())
        self.assertEqual(self.exits, 0)
        self.assertIsNotNone(br.pending(self.path))

    def test_a_request_older_than_this_bridge_was_already_served(self):
        self.watcher._process_started = self.now
        br.request("", self.path)
        self._advance(600)
        self.watcher._process_started = self.now               # the bridge started again after the request
        self.assertFalse(self.watcher.tick())
        self.assertIsNone(br.pending(self.path))
        self.assertEqual(self.exits, 0)

    def test_a_request_that_never_became_due_is_dropped_rather_than_fired_days_later(self):
        self.watcher._process_started = self.now - 48 * 3600
        br.request("", self.path)
        self._advance(br.GIVE_UP_AFTER_SEC + 60)
        self.assertFalse(self.watcher.tick())
        self.assertIsNone(br.pending(self.path))
        self.assertEqual(self.exits, 0)


class ProcessFactsTest(unittest.TestCase):
    def test_this_process_started_recently_and_its_code_is_not_newer_than_it(self):
        started = br.process_started_at()
        self.assertIsNotNone(started)
        self.assertLess(started, time.time())
        self.assertGreater(started, time.time() - 365 * 86400)
        self.assertIsNone(br.code_changed_since(started))
        self.assertEqual(br.code_changed_since(started - 10**9).name, max(
            (p for p in Path(br.__file__).parent.glob("*.py")), key=lambda p: p.stat().st_mtime).name)
        self.assertIsNone(br.code_changed_since(None))

    def test_the_command_line_answers(self):
        tmp = tempfile.TemporaryDirectory()
        out = []
        self.assertEqual(br.main(["status"], say=out.append, path=Path(tmp.name) / "r"), 0)
        self.assertTrue(any("restart pending: no" in line for line in out), out)
        self.assertEqual(br.main(["restart", "tests"], say=out.append, path=Path(tmp.name) / "r"), 0)
        self.assertEqual(br.main(["restart", "tests"], say=out.append, path=Path(tmp.name) / "r"), 0)
        self.assertTrue(any("asked for" in line for line in out))
        self.assertTrue(any("already pending" in line for line in out))
        self.assertEqual(br.main(["status"], say=out.append, path=Path(tmp.name) / "r"), 0)
        self.assertTrue(any("restart pending: yes" in line for line in out))
        self.assertTrue(any("behind its code" in line or "on its current code" in line for line in out), out)


if __name__ == "__main__":
    unittest.main()
