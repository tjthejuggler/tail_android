#!/usr/bin/env python3
"""A request the phone sends twice is filed once (dev_jobs.py, dev_store.py).

Run:  python3 -m unittest test_dev_retries -v   (from tail_bridge/)

Why this exists (2026-12-22): the phone keeps an item "waiting" until the
laptop has taken it, and sends it again whenever the laptop is reachable.
If the laptop took it but the 202 was lost on the wireless link, a naive
retry would file the same request a second time — a second unattended agent
run in the checkout, for as long as 45 minutes. Every request now carries
the phone's own id for it, and the bridge answers a repeat with the job it
already made.
"""

import unittest
from pathlib import Path

from dev_jobs import Unavailable
from test_dev_jobs import DevJobsBase, _note, _wait_for


class RetriedSubmitTest(DevJobsBase):

    def test_the_same_request_id_is_answered_with_the_first_job(self):
        self.jobs.shutdown()                          # nothing starts: the list stays put
        first = self._submit(meta={"request_id": "item-1"})
        again = self._submit(notes=[_note("something else entirely")], meta={"request_id": "item-1"})
        self.assertEqual(again["id"], first["id"])
        self.assertEqual(len(self.jobs.list()), 1)
        self.assertEqual(self.jobs.detail(first["id"])["notes"][0]["noteText"],
                         "The watch icon should be black and white")   # the original request

    def test_a_retry_is_answered_even_once_the_bridge_could_no_longer_take_it(self):
        """The item WAS accepted; the laptop losing OpenCode later must not
        turn the phone's honest retry into a 503 it would keep waiting on."""
        self.jobs.shutdown()
        first = self._submit(meta={"request_id": "item-1"})
        self.jobs.opencode = Path(self.tmp.name) / "no-such-opencode"
        again = self._submit(meta={"request_id": "item-1"})
        self.assertEqual(again["id"], first["id"])
        with self.assertRaises(Unavailable):          # anything new is still refused
            self._submit(meta={"request_id": "item-2"})

    def test_without_an_id_identical_requests_are_two_jobs_as_before(self):
        self.jobs.shutdown()
        one = self._submit(meta={"request_id": None})
        two = self._submit()
        self.assertNotEqual(one["id"], two["id"])
        self.assertIsNone(self.jobs.store.record(one["id"])["meta"].get("request_id"))

    def test_only_a_well_formed_id_is_kept(self):
        self.jobs.shutdown()
        uuid = "3f2a9c1e-7b4d-4e0a-9f11-2c6d8a5b7e90"
        kept = self._submit(meta={"request_id": "  %s \n" % uuid})        # whitespace is trimmed
        self.assertEqual(kept["meta"]["request_id"], uuid)
        long = self._submit(meta={"request_id": "x" * 81})                 # cut to 80, then valid
        self.assertEqual(long["meta"]["request_id"], "x" * 80)
        for odd in ("", "   ", "has space", "é", "<script>", "a" * 3 + "\t" + "b"):
            job = self._submit(meta={"request_id": odd})
            self.assertIsNone(job["meta"].get("request_id"), repr(odd))
            self.assertIsNone(self.jobs.store.find_by_request_id(odd), repr(odd))


class RetriedFollowUpTest(DevJobsBase):

    def test_a_retried_follow_up_to_a_queued_job_adds_its_note_once(self):
        self.jobs.shutdown()
        job = self._submit()
        meta = {"request_id": "follow-1"}
        self.jobs.followup(job["id"], "also the spacing", meta)
        again = self.jobs.followup(job["id"], "also the spacing", meta)
        self.assertEqual(again["id"], job["id"])                 # no second job
        notes = self.jobs.store.record(job["id"])["notes"]
        self.assertEqual([n["noteText"] for n in notes],
                         ["The watch icon should be black and white", "also the spacing"])
        self.assertEqual(notes[1]["id"], "follow-1")
        self.assertEqual(len(self.jobs.list()), 1)

    def test_a_retried_follow_up_to_a_finished_job_is_the_job_it_made(self):
        parent = self._submit()
        _wait_for(self.jobs.store, parent["id"])
        first = self.jobs.followup(parent["id"], "and dark mode", {"request_id": "follow-2"})
        _wait_for(self.jobs.store, first["id"])
        again = self.jobs.followup(parent["id"], "and dark mode", {"request_id": "follow-2"})
        self.assertEqual(again["id"], first["id"])
        self.assertNotEqual(again["id"], parent["id"])
        self.assertEqual([c["id"] for c in self.jobs.detail(parent["id"])["children"]], [first["id"]])
        self.assertEqual(len(self.snapshots), 2)                 # parent and follow-up, no third run


if __name__ == "__main__":
    unittest.main()
