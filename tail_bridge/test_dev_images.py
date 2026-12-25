#!/usr/bin/env python3
"""Pictures attached to a note or a follow-up from the phone (the OCDroid
popup's Screenshot / Browse / Paste): what is accepted, where it is saved,
and what the prompt says about it.

Run:  python3 -m unittest test_dev_images -v
"""

import base64
import json
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

import dev_job_prompt as prompt
import dev_projects
import dev_store
import dev_jobs

JPEG = b"\xff\xd8\xff\xe0" + b"\x00" * 40          # starts like a JPEG; nothing decodes it
PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 40


def _sent(data, name="Screenshot 12-25 13.04.jpg"):
    return {"name": name, "data": base64.b64encode(data).decode()}


class CleanImagesTest(unittest.TestCase):
    def test_what_starts_like_an_image_is_taken_and_nothing_else(self):
        raw = [_sent(JPEG), _sent(PNG, "x.png"), {"name": "a", "data": "!!!not base64!!!"},
               _sent(b"MZ\x90\x00executable"), {"data": 12}, "nope"]
        images = prompt.clean_images(raw)
        self.assertEqual([data for _, data in images], [JPEG, PNG])
        self.assertEqual([name for name, _ in images], ["Screenshot 12-25 13.04.jpg", "x.png"])

    def test_a_webp_is_taken_and_a_riff_that_is_not_one_is_not(self):
        webp = b"RIFF" + b"\x00" * 4 + b"WEBPVP8 " + b"\x00" * 8
        wav = b"RIFF" + b"\x00" * 4 + b"WAVE" + b"\x00" * 8
        self.assertEqual(len(prompt.clean_images([_sent(webp), _sent(wav)])), 1)

    def test_names_lose_what_a_path_could_do_with_them_and_gain_an_extension(self):
        name = prompt.clean_images([_sent(JPEG, "../../etc/passwd")])[0][0]
        self.assertEqual(name, "_.._etc_passwd.jpg")      # no slash survives
        self.assertEqual(prompt.clean_images([_sent(JPEG, "")])[0][0], "image-1.jpg")
        self.assertEqual(prompt.clean_images([_sent(JPEG, "shot.jpeg")])[0][0], "shot.jpg")
        self.assertEqual(prompt.clean_images([_sent(JPEG, "shot.exe")])[0][0], "shot.exe.jpg")

    def test_at_most_six_and_none_too_large(self):
        self.assertEqual(len(prompt.clean_images([_sent(JPEG)] * 9)), 6)
        too_big = b"\xff\xd8\xff" + b"\x00" * (prompt.MAX_IMAGE_B64)
        with self.assertRaises(ValueError):                 # too large to be taken: refused, as unreadable is
            prompt.clean_images([_sent(too_big)])

    def test_nothing_sent_is_nothing_and_something_unreadable_is_refused(self):
        self.assertEqual(prompt.clean_images(None), [])
        self.assertEqual(prompt.clean_images([]), [])
        with self.assertRaises(ValueError):
            prompt.clean_images([{"name": "a", "data": "AAAA"}])

    def test_a_note_keeps_its_pictures_for_the_service_to_save(self):
        note = prompt.clean_notes([{"noteText": "the icon is clipped", "images": [_sent(JPEG)]}])[0]
        self.assertEqual(note["images"], [_sent(JPEG)])
        self.assertNotIn("images", prompt.clean_notes([{"noteText": "no picture", "images": "x"}])[0])


class PromptTest(unittest.TestCase):
    def test_a_note_with_pictures_tells_the_agent_where_they_are(self):
        text = prompt.format_note({"noteType": "BUG", "noteText": "the icon is clipped",
                                   "images": ["/data/job-images/ab/1-shot.jpg"]})
        self.assertIn("/data/job-images/ab/1-shot.jpg", text)
        self.assertIn(prompt.IMAGE_HELP, text)

    def test_a_note_from_before_there_were_pictures_reads_as_it_did(self):
        self.assertEqual(prompt.image_block({"noteText": "x"}), [])
        self.assertEqual(prompt.image_block({"images": "not a list"}), [])
        self.assertEqual(prompt.follow_text({"noteText": "x"}), "x")

    def test_a_followups_text_carries_its_pictures_for_the_run_that_continues_the_session(self):
        text = prompt.follow_text({"noteText": "make it red", "images": ["/p/1-a.jpg"]})
        self.assertTrue(text.startswith("make it red"))
        self.assertIn("/p/1-a.jpg", text)


class SavedImagesTest(unittest.TestCase):
    """A [DevJobs] on a temp dir whose runner never runs: pictures are saved
    when a note is filed, not when the job starts."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        (root / "tail").mkdir()
        self.store = dev_store.JobStore(root / "jobs.json")
        self.jobs = dev_jobs.DevJobs(
            self.store, dev_projects.Registry.in_memory(
                {"tail": prompt.Project("tail", root / "tail", "DO: install")}),
            runner=lambda **kw: {"session": "s", "reply": "done", "error": None},
            opencode=Path(sys.executable), snapshotter=lambda d, j: None, on_finish=lambda j: None)

    def tearDown(self):
        self.jobs.shutdown()
        self.tmp.cleanup()

    def test_a_notes_pictures_are_saved_and_the_prompt_names_them(self):
        job = self.jobs.submit("tail", [{"id": "1", "noteText": "look at this",
                                         "images": [_sent(JPEG), _sent(PNG, "b.png")]}], None)
        images = self.store.record(job["id"])["notes"][0]["images"]
        self.assertEqual(len(images), 2)
        self.assertTrue(all(Path(p).is_file() for p in images))
        self.assertEqual(Path(images[0]).read_bytes(), JPEG)
        self.assertEqual(Path(images[0]).parent.parent.name, "job-images")
        for path in images:
            self.assertIn(path, self.store.record(job["id"])["prompt"])

    def test_a_note_without_pictures_is_as_it_was(self):
        job = self.jobs.submit("tail", [{"id": "1", "noteText": "no picture"}], None)
        self.assertNotIn("images", self.store.record(job["id"])["notes"][0])
        self.assertFalse((Path(self.tmp.name) / "job-images").exists())

    def test_an_unreadable_picture_is_refused_and_nothing_is_filed(self):
        with self.assertRaises(dev_jobs.Rejected):
            self.jobs.submit("tail", [{"id": "1", "noteText": "x", "images": [{"data": "AAAA"}]}], None)
        self.assertEqual(self.store.list(), [])

    def test_a_followup_carries_pictures_too(self):
        parent = self.jobs.submit("tail", [{"id": "1", "noteText": "first"}], None)
        follow = self.jobs.followup(parent["id"], "and this", None, [_sent(JPEG)])
        note = self.store.record(follow["id"])["notes"][0]
        self.assertEqual(len(note["images"]), 1)
        self.assertTrue(Path(note["images"][0]).is_file())


if __name__ == "__main__":
    unittest.main()
