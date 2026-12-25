#!/usr/bin/env python3
"""Unit tests for dev_projects.py — the registry that decides which Android
app leads to which project — against a throwaway directory tree.

Run:  python3 -m unittest test_dev_projects -v   (from tail_bridge/)

What these pin down (2026-12-22), because each is a way an unattended agent
could end up in the wrong checkout, or Quick Capture in the wrong app:
  - linking never registers a directory that discovery did not find: the
    phone may only choose among the laptop's own Gradle projects;
  - a package leads to exactly one project — a re-link takes it away from
    the previous one;
  - discovery reads application ids only as a hint, and skips projects
    nested inside another one (two ``settings`` files, one path).
"""

import json
import os
import shutil
import tempfile
import time
import unittest
from pathlib import Path
from typing import Optional

import dev_projects
from dev_job_prompt import default_done


def make_project(root: Path, relative: str, application_id: Optional[str] = None,
                 git: bool = True) -> Path:
    directory = root / relative
    (directory / "app").mkdir(parents=True)
    (directory / "settings.gradle.kts").write_text('rootProject.name = "x"\n')
    gradle = directory / "app" / "build.gradle.kts"
    gradle.write_text(
        f'android {{ defaultConfig {{ applicationId = "{application_id}" }} }}\n' if application_id
        else "plugins { id(\"com.android.application\") }\n")
    if git:
        (directory / ".git").mkdir()
    return directory


class RegistryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.roots = (self.root / "Studio",)
        self.roots[0].mkdir()
        self.path = self.root / "state" / "dev_projects.json"
        make_project(self.root, "Studio/tail", "com.example.tail")
        self.seed = json.dumps({"tail": {"dir": str(self.root / "Studio" / "tail"), "done": "DO: install",
                                         "packages": ["com.example.tail"]}})
        self.pack = make_project(self.root, "Studio/pack", "com.example.pack")
        self.wags = make_project(self.root, "Studio/wags", "com.example.wags", git=False)

    def tearDown(self):
        self.tmp.cleanup()

    def registry(self, seed: Optional[str] = None) -> dev_projects.Registry:
        """A fresh bridge. Seeded with the temp ``tail`` so that discovery and
        the registry agree on where Tail lives (as they do on the real machine)."""
        return dev_projects.Registry(path=self.path, seed=self.seed if seed is None else seed,
                                     roots=self.roots)

    def test_without_a_file_the_seed_or_the_default_is_used_and_nothing_is_written(self):
        default = self.registry(seed="")            # no file, no seed: the built-in default
        self.assertEqual(default.names(), ["tail"])
        self.assertEqual(default.get("tail").packages, ("com.example.tail",))
        self.assertFalse(self.path.exists())        # written only when a link changes

        seeded = self.registry(seed='{"wags": {"dir": "/tmp/wags", "packages": ["com.example.wags"]}}')
        self.assertEqual(seeded.names(), ["wags"])
        self.assertEqual(seeded.project_for_package("com.example.wags").directory, Path("/tmp/wags"))

    def test_linking_an_app_writes_the_file_and_survives_a_restart(self):
        self.registry().link("com.example.pack", project="tail")
        self.assertTrue(self.path.exists())
        stored = json.loads(self.path.read_text())
        self.assertEqual(stored["tail"]["packages"], ["com.example.pack", "com.example.tail"])
        self.assertEqual(stored["tail"]["done"], "DO: install")   # a project keeps its own terms
        again = self.registry()                     # a fresh bridge reads the file, not the seed
        self.assertIs(again.project_for_package("com.example.pack"), again.get("tail"))

    def test_a_package_leads_to_one_project_only(self):
        registry = self.registry()
        registry.link("com.example.pack", project="tail")
        registry.link("com.example.pack", directory=str(self.wags))   # wags, found under the root
        self.assertEqual(registry.get("tail").packages, ("com.example.tail",))
        self.assertEqual(registry.get("wags").packages, ("com.example.pack",))
        self.assertTrue(registry.unlink("com.example.pack"))
        self.assertFalse(registry.unlink("com.example.pack"))
        self.assertEqual(registry.names(), ["tail", "wags"])    # the project stays, the app goes

    def test_registering_by_directory_uses_the_folder_name_and_the_default_done(self):
        registry = self.registry()
        wags = registry.link("com.example.wags", directory=str(self.wags))
        self.assertEqual(wags.name, "wags")
        self.assertEqual(wags.directory, self.wags)
        self.assertEqual(wags.done, default_done('wags'))
        # a taken name gets a number rather than stealing the other project's
        make_project(self.root, "Other/wags", "com.example.other.wags")
        registry.roots = (self.root / "Studio", self.root / "Other")
        other = registry.link("com.example.other.wags", directory=str(self.root / "Other" / "wags"))
        self.assertEqual(other.name, "wags-2")
        self.assertEqual(registry.get("wags").directory, self.wags)

    def test_linking_refuses_what_discovery_did_not_find_or_malformed_names(self):
        registry = self.registry()
        for bad in ("pack", "com..pack", "", "com.example.pack; rm -rf /"):
            with self.assertRaises(dev_projects.LinkError):
                registry.link(bad, project="tail")
        with self.assertRaises(dev_projects.LinkError) as cm:
            registry.link("com.example.other", directory=str(self.root))     # not a Gradle project
        self.assertIn("not a Gradle project", str(cm.exception))
        with self.assertRaises(dev_projects.LinkError) as cm:
            registry.link("com.example.other", directory="/etc")             # outside the roots
        with self.assertRaises(dev_projects.LinkError) as cm:
            registry.link("com.example.other", project="nope")
        self.assertIn("known: tail", str(cm.exception))
        with self.assertRaises(dev_projects.LinkError):
            registry.link("com.example.other")
        self.assertFalse(self.path.exists())       # a refused link changes nothing
        self.assertEqual(registry.names(), ["tail"])

    def test_an_existing_directory_links_even_when_not_a_candidate(self):
        """A project outside the roots, registered by hand in the file, can
        still take an app."""
        self.path.parent.mkdir(parents=True)
        self.path.write_text(json.dumps({"outside": {"dir": "/tmp/outside"}}))
        registry = self.registry()
        self.assertEqual(registry.link("com.example.out", directory="/tmp/outside").name, "outside")

    def test_view_lists_projects_with_their_apps_and_only_unregistered_candidates(self):
        registry = self.registry()
        registry.link("com.example.pack", project="tail")
        view = registry.view()
        tail, = view["projects"]
        self.assertEqual(tail["name"], "tail")
        self.assertEqual(tail["packages"], ["com.example.pack", "com.example.tail"])
        self.assertEqual(tail["application_ids"], ["com.example.tail"])
        self.assertTrue(tail["available"])
        self.assertIsNone(tail["reason"])
        self.assertEqual([c["name"] for c in view["candidates"]], ["pack", "wags"])
        self.assertEqual({c["name"]: c["git"] for c in view["candidates"]}, {"pack": True, "wags": False})

    def test_a_missing_checkout_is_reported_and_no_git_is_only_noted(self):
        registry = self.registry()
        registry.link("com.example.wags", directory=str(self.wags))
        by_name = {p["name"]: p for p in registry.view()["projects"]}
        self.assertTrue(by_name["wags"]["available"])         # no git is no reason to refuse a job
        self.assertFalse(by_name["wags"]["git"])
        self.assertIsNone(by_name["wags"]["reason"])
        self.assertTrue(by_name["tail"]["available"])
        self.assertTrue(by_name["tail"]["git"])
        self.assertIsNone(by_name["tail"]["reason"])
        shutil.rmtree(self.root / "Studio" / "tail")
        tail, = [p for p in registry.view()["projects"] if p["name"] == "tail"]
        self.assertFalse(tail["available"])
        self.assertIn("missing", tail["reason"])
        self.assertEqual(tail["application_ids"], [])

    def test_editing_the_file_by_hand_is_picked_up_without_a_restart(self):
        registry = self.registry()
        registry.link("com.example.pack", project="tail")
        stored = json.loads(self.path.read_text())
        stored["tail"]["done"] = "ship it"
        future = time.time() + 5          # some filesystems keep the old mtime on a fast rewrite
        self.path.write_text(json.dumps(stored))
        os.utime(self.path, (future, future))
        self.assertEqual(registry.get("tail").done, "ship it")
        self.assertEqual(registry.view()["projects"][0]["name"], "tail")

    def test_a_damaged_file_is_moved_aside_and_never_overwritten_with_nothing(self):
        self.path.parent.mkdir(parents=True)
        self.path.write_text("{not json")
        registry = self.registry()
        self.assertEqual(registry.names(), ["tail"])              # the default, not a crash
        damaged = self.path.with_suffix(".json.damaged")
        self.assertEqual(damaged.read_text(), "{not json")
        self.assertFalse(self.path.exists())


class DiscoverTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def test_finds_gradle_projects_two_levels_down_with_their_application_ids(self):
        make_project(self.root, "Studio/tail", "com.example.tail")
        make_project(self.root, "Projects/SleepTool/SleepGarmin", "com.urbandroid.catches")
        make_project(self.root, "Studio/bare")
        (self.root / "Studio" / "notgradle").mkdir()
        (self.root / "Studio" / "tail" / "build" / "inner").mkdir(parents=True)   # build output: skipped
        (self.root / "Studio" / "tail" / "build" / "inner" / "settings.gradle").write_text("")
        found = dev_projects.discover((self.root / "Studio", self.root / "Projects", self.root / "nope"))
        by_dir = {Path(c["directory"]).relative_to(self.root).as_posix(): c for c in found}
        self.assertEqual(sorted(by_dir), ["Projects/SleepTool/SleepGarmin", "Studio/bare", "Studio/tail"])
        self.assertEqual(by_dir["Studio/tail"]["application_ids"], ["com.example.tail"])
        self.assertEqual(by_dir["Studio/bare"]["application_ids"], [])
        self.assertTrue(by_dir["Projects/SleepTool/SleepGarmin"]["git"])

    def test_a_project_nested_inside_another_is_skipped(self):
        outer = make_project(self.root, "Studio/outer", "com.example.outer")
        make_project(self.root, "Studio/outer/samples/inner", "com.example.inner")
        found = dev_projects.discover((self.root / "Studio",))
        self.assertEqual([Path(c["directory"]).name for c in found], ["outer"])

    def test_application_ids_follow_suffixes_and_groovy_and_kotlin_alike(self):
        d = self.root / "flavors"
        (d / "app").mkdir(parents=True)
        (d / "app" / "build.gradle").write_text(
            'defaultConfig {\n  applicationId "com.example.base"\n'
            '  applicationIdSuffix ".debug"\n}\n')
        self.assertEqual(dev_projects.application_ids(d), ["com.example.base.debug"])
        d2 = self.root / "kts"
        (d2 / "mobile" / "kotlin").mkdir(parents=True)
        (d2 / "mobile" / "kotlin" / "build.gradle.kts").write_text(
            'android { namespace = "x" }\nflavorDimensions += "x"\n')
        self.assertEqual(dev_projects.application_ids(d2), [])      # a namespace is not an app id


if __name__ == "__main__":
    unittest.main()
