#!/usr/bin/env python3
"""Unit tests for dev_snapshot.py — the pre-job safety net — against real,
throwaway git repositories (skipped where git is missing).

Run:  python3 -m unittest test_dev_snapshot -v   (from tail_bridge/)

Regression origins (2026-12-22), both by design from the start:
  - the snapshot must capture untracked files (new files are most of a work
    in progress; `git stash create` would miss them) and deletions;
  - it must leave the user's index exactly as it was, staged changes
    included — a snapshot that reordered the staging area would be worse
    than none.

Regression origin (2026-12-24), from a real job on the VPS: deleting that
job with a revert listed and rewrote `.lsp_mcp.port`, which nothing had
touched — the tail repo has tracked that file since March 2026 and
gitignored it since September, and `changed()` built its tree of "now"
from an empty index, which skips such a file as ignored.
"""

import os
import shutil
import subprocess
import tempfile
import unittest
import unittest.mock
from pathlib import Path

import dev_snapshot


def git(repo, *args, env=None):
    proc = subprocess.run(["git", "-C", str(repo), *args], capture_output=True, text=True,
                          env={**os.environ, "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t",
                               "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@t", **(env or {})})
    if proc.returncode != 0:
        raise AssertionError(f"git {' '.join(args)} failed: {proc.stderr}")
    return proc.stdout.strip()


@unittest.skipUnless(shutil.which("git"), "git is not installed")
class SnapshotTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.repo = Path(self.tmp.name) / "proj"
        self.repo.mkdir()
        git(self.repo, "init", "-q", "-b", "main")
        (self.repo / ".gitignore").write_text("build/\n")
        (self.repo / "tracked.txt").write_text("as committed\n")
        (self.repo / "gone.txt").write_text("to be deleted\n")
        git(self.repo, "add", "-A")
        git(self.repo, "commit", "-q", "-m", "init")
        self.head = git(self.repo, "rev-parse", "HEAD")
        # uncommitted state: a modification, a deletion, an untracked file,
        # an ignored file, and one change staged by the user
        (self.repo / "tracked.txt").write_text("edited in the tree\n")
        (self.repo / "gone.txt").unlink()
        (self.repo / "new.txt").write_text("untracked work\n")
        (self.repo / "build").mkdir()
        (self.repo / "build" / "out.bin").write_text("ignored build output\n")
        (self.repo / "staged.txt").write_text("staged by the user\n")
        git(self.repo, "add", "staged.txt")
        self.index_before = git(self.repo, "ls-files", "-s")
        self.status_before = git(self.repo, "status", "--short")

    def tearDown(self):
        self.tmp.cleanup()

    def test_captures_the_tree_including_untracked_and_deletions_but_not_ignored(self):
        snap = dev_snapshot.take(self.repo, "job-1")
        self.assertEqual(snap["ref"], "refs/tail-bridge/dev-jobs/job-1")
        self.assertEqual(git(self.repo, "rev-parse", snap["ref"]), snap["sha"])
        self.assertEqual(git(self.repo, "rev-parse", snap["sha"] + "^"), self.head)   # parent = HEAD
        names = git(self.repo, "ls-tree", "-r", "--name-only", snap["sha"]).split()
        self.assertIn("new.txt", names)                       # untracked
        self.assertNotIn("gone.txt", names)                   # deleted in the tree
        self.assertNotIn("out.bin", " ".join(names))          # ignored
        self.assertEqual(git(self.repo, "show", f"{snap['sha']}:tracked.txt"), "edited in the tree")
        self.assertEqual(git(self.repo, "show", f"{snap['sha']}:staged.txt"), "staged by the user")

    def test_leaves_the_index_the_stash_list_and_the_worktree_alone(self):
        dev_snapshot.take(self.repo, "job-1")
        self.assertEqual(git(self.repo, "ls-files", "-s"), self.index_before)
        self.assertEqual(git(self.repo, "status", "--short"), self.status_before)
        self.assertEqual(git(self.repo, "stash", "list"), "")
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), self.head)   # no commit on the branch
        self.assertEqual((self.repo / "tracked.txt").read_text(), "edited in the tree\n")

    def test_each_job_gets_its_own_ref_and_forget_removes_only_that_one(self):
        first = dev_snapshot.take(self.repo, "job-1")
        second = dev_snapshot.take(self.repo, "job-2")
        self.assertNotEqual(first["sha"], second["sha"])
        self.assertEqual(sorted(dev_snapshot.existing(self.repo)), ["job-1", "job-2"])
        self.assertTrue(dev_snapshot.forget(self.repo, "job-1"))
        self.assertFalse(dev_snapshot.forget(self.repo, "job-1"))       # already gone
        self.assertEqual(list(dev_snapshot.existing(self.repo)), ["job-2"])

    def test_a_tracked_file_that_matches_an_ignore_rule_is_compared_like_any_other(self):
        """Tracked before its rule existed — the rule does not untrack it.
        From an empty index `git add --all` skipped it as ignored, so it
        came out as changed (`D`) on every look and every revert rewrote it;
        and a real change to it was reported as a deletion."""
        name = "tracked-ignored.txt"
        (self.repo / name).write_text("37142\n")
        git(self.repo, "add", name)
        (self.repo / ".gitignore").write_text("build/\ntracked-ignored.txt\n")
        git(self.repo, "add", ".gitignore")
        git(self.repo, "commit", "-q", "-m", "the rule, which does not untrack")
        self.assertEqual(git(self.repo, "ls-files", name), name)
        snap = dev_snapshot.take(self.repo, "job-1")

        self.assertEqual(dev_snapshot.changed(self.repo, snap["sha"]), [])   # nothing differs from a snapshot just taken

        (self.repo / name).write_text("37199\n")                # what an LSP helper would do, were it to rewrite it
        (self.repo / "build" / "out.bin").write_text("rebuilt\n")   # never tracked, ignored: left out, as before
        self.assertEqual(dev_snapshot.changed(self.repo, snap["sha"]), [("M", name)])
        self.assertEqual(dev_snapshot.revert(self.repo, snap["sha"]), [name])
        self.assertEqual((self.repo / name).read_text(), "37142\n")
        self.assertEqual((self.repo / "build" / "out.bin").read_text(), "rebuilt\n")

        (self.repo / name).unlink()
        self.assertEqual(dev_snapshot.changed(self.repo, snap["sha"]), [("D", name)])
        self.assertEqual(dev_snapshot.revert(self.repo, snap["sha"]), [name])
        self.assertEqual((self.repo / name).read_text(), "37142\n")
        self.assertEqual(dev_snapshot.changed(self.repo, snap["sha"]), [])

    def test_a_repo_without_commits_and_a_missing_checkout_fail_cleanly(self):
        empty = Path(self.tmp.name) / "empty"
        empty.mkdir()
        git(empty, "init", "-q", "-b", "main")
        (empty / "a.txt").write_text("a\n")
        snap = dev_snapshot.take(empty, "job-0")                        # no HEAD yet
        self.assertEqual(git(empty, "show", f"{snap['sha']}:a.txt"), "a")
        plain = Path(self.tmp.name) / "elsewhere"             # a directory that is no repo
        plain.mkdir()
        with self.assertRaises(dev_snapshot.SnapshotError) as cm:
            dev_snapshot.take(plain, "job-9")
        self.assertIn("not a git repository", str(cm.exception))
        with self.assertRaises(dev_snapshot.SnapshotError) as cm:
            dev_snapshot.take(Path(self.tmp.name) / "missing", "job-9")
        self.assertIn("does not exist", str(cm.exception))

    def test_no_git_means_a_clear_refusal_not_a_traceback(self):
        with unittest.mock.patch.dict(os.environ, {"PATH": ""}):
            with self.assertRaises(dev_snapshot.SnapshotError) as cm:
                dev_snapshot.take(self.repo, "job-1")
        self.assertIn("git is not installed", str(cm.exception))


if __name__ == "__main__":
    unittest.main()
