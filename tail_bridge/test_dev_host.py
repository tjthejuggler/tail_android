#!/usr/bin/env python3
"""What the bridge does around a job on a machine that is not the laptop
(dev_host.py): a clone brought forward before a job, the phone attached,
and an approval landed on a branch that may have moved since.

Run:  python3 -m unittest test_dev_host -v   (from tail_bridge/)

Everything is real but adb: a bare remote in a temp directory, the clone
that follows it, a second clone standing in for "the laptop pushed too",
and a shell script standing in for adb.
"""

import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import dev_host
import dev_snapshot
from dev_job_prompt import Project

TRACK = "origin/main"


def git(repo, *args, check=True):
    return subprocess.run(["git", "-C", str(repo), *args], capture_output=True, text=True,
                          check=check).stdout.strip()


def git_clone(source, target):
    return subprocess.run(["git", "clone", "-q", str(source), str(target)], capture_output=True, text=True,
                          check=True).stdout


class RepoBase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        self.remote = root / "remote.git"
        self.repo = root / "tail"                 # the clone on the server
        self.other = root / "elsewhere"           # the laptop, pushing to the same remote
        subprocess.run(["git", "init", "-q", "--bare", "-b", "main", str(self.remote)], check=True)
        git_clone(self.remote, self.repo)
        git_clone(self.remote, self.other)
        for clone in (self.repo, self.other):
            git(clone, "config", "user.name", "t")
            git(clone, "config", "user.email", "t@x")
        (self.other / "base.txt").write_text("one\n")
        self.commit(self.other, "first")
        git(self.other, "push", "-q", "origin", "main")
        git(self.repo, "pull", "-q")
        git(self.repo, "branch", "--set-upstream-to=origin/main", "main")

    def commit(self, clone, message):
        git(clone, "add", ".")
        git(clone, "-c", "user.name=t", "-c", "user.email=t@x", "commit", "-q", "-m", message)
        return git(clone, "rev-parse", "HEAD")

    def pushed(self, name, text):
        """A commit from elsewhere lands on the remote — the laptop pushed."""
        (self.other / name).write_text(text)
        self.commit(self.other, f"elsewhere: {name}")
        git(self.other, "push", "-q", "origin", "main")
        return git(self.other, "rev-parse", "HEAD")

    def local(self, name, text):
        """A commit made in the clone and not pushed — an approval's."""
        (self.repo / name).write_text(text)
        return self.commit(self.repo, f"local: {name}")

    def on_remote(self, ref):
        return git(self.remote, "rev-parse", ref)

    def on_remote_or_none(self, ref):
        """The remote's [ref], or '' when it has none."""
        return git(self.remote, "rev-parse", "--verify", "--quiet", ref, check=False)

    def clean(self):
        return git(self.repo, "status", "--porcelain") == ""

    def project(self):
        return Project("tail", self.repo, "DO: install", track=TRACK)


class FollowTest(RepoBase):
    def test_a_clean_clone_behind_is_moved_forward(self):
        before = git(self.repo, "rev-parse", "--short", "HEAD")
        tip = self.pushed("new.txt", "from the laptop\n")
        self.assertEqual(dev_host.follow(self.repo, TRACK),
                         f"the checkout was moved forward from {before} to {tip[:7]} ({TRACK})")
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), tip)
        self.assertTrue(self.clean())

    def test_a_current_clone_is_left_alone(self):
        before = git(self.repo, "rev-parse", "HEAD")
        self.assertIsNone(dev_host.follow(self.repo, TRACK))
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), before)

    def test_a_clone_with_uncommitted_work_is_left_alone(self):
        """A job's work waits for its approval there: the checkout under it
        does not move, however far the remote has gone."""
        (self.repo / "fix.txt").write_text("a job's work\n")
        before = git(self.repo, "rev-parse", "HEAD")
        self.pushed("new.txt", "from the laptop\n")
        self.assertIsNone(dev_host.follow(self.repo, TRACK))
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), before)
        self.assertEqual((self.repo / "fix.txt").read_text(), "a job's work\n")
        self.assertFalse((self.repo / "new.txt").exists())

    def test_why_the_clone_stays_behind_is_logged(self):
        """A clone that was not brought forward looks current from the
        outside; this line is what tells the two apart."""
        (self.repo / "fix.txt").write_text("a job's work\n")
        self.pushed("new.txt", "from the laptop\n")
        with self.assertLogs("dev_host", level="INFO") as logs:
            self.assertIsNone(dev_host.follow(self.repo, TRACK))
        self.assertEqual(len(logs.output), 1)
        self.assertIn("keeps its uncommitted work", logs.output[0])
        self.assertIn(f"not moved forward to {TRACK}", logs.output[0])

    def test_a_diverged_clone_keeps_its_commit(self):
        """A commit that never reached the remote is never thrown away."""
        mine = self.local("mine.txt", "approved, but the push failed\n")
        self.pushed("new.txt", "from the laptop\n")
        self.assertIsNone(dev_host.follow(self.repo, TRACK))
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), mine)
        self.assertTrue(self.clean())

    def test_a_ref_that_is_not_remote_branch_is_refused(self):
        with self.assertRaises(dev_host.HostError):
            dev_host.follow(self.repo, "main")

    def test_an_unreachable_remote_is_an_error(self):
        git(self.repo, "remote", "set-url", "origin", "/nonexistent/remote.git")
        with self.assertRaises(dev_host.HostError):
            dev_host.follow(self.repo, TRACK)
        self.assertTrue(self.clean())


class BaseMovedTest(RepoBase):
    def test_a_snapshot_taken_where_the_checkout_still_is_reverts(self):
        (self.repo / "fix.txt").write_text("a job's work\n")
        snap = dev_snapshot.take(self.repo, "j1")
        self.assertIsNone(dev_host.base_moved(self.repo, snap["sha"]))

    def test_a_snapshot_older_than_the_checkout_does_not(self):
        """The job changed nothing, the clone moved on: putting its files
        back would undo the newer commits."""
        snap = dev_snapshot.take(self.repo, "j-old")
        self.pushed("new.txt", "from the laptop\n")
        dev_host.follow(self.repo, TRACK)
        why = dev_host.base_moved(self.repo, snap["sha"])
        self.assertIn("the checkout has moved forward since this job ran", why)
        self.assertIn("Delete it without reverting", why)

    def test_a_repository_without_commits_has_no_base_to_compare(self):
        empty = Path(self.tmp.name) / "empty"
        subprocess.run(["git", "init", "-q", str(empty)], check=True)
        (empty / "a.txt").write_text("a\n")
        snap = dev_snapshot.take(empty, "j1")
        self.assertIsNone(dev_host.base_moved(empty, snap["sha"]))


class AttachTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.bin = Path(self.tmp.name) / "bin"
        self.bin.mkdir()
        self.log = Path(self.tmp.name) / "adb.log"
        adb = self.bin / "adb"
        adb.write_text("#!/bin/sh\necho \"args: $* | home: ${HOME:-<none>}\" >> \"$ADB_LOG\"\n"
                       "echo \"connected to $2\"\n")
        adb.chmod(0o755)

    def test_the_phone_is_attached_and_adb_gets_a_home(self):
        """A systemd unit without `User=` has no HOME; adb looks for its key there."""
        with mock.patch.dict(os.environ, {"PATH": f"{self.bin}:{os.environ['PATH']}", "ADB_LOG": str(self.log)}):
            os.environ.pop("HOME", None)
            self.assertEqual(dev_host.attach("100.65.1.2:5555"), "connected to 100.65.1.2:5555")
        self.assertIn(f"args: connect 100.65.1.2:5555 | home: {Path.home()}", self.log.read_text())

    def test_without_adb_on_the_path_nothing_is_attached(self):
        with mock.patch.dict(os.environ, {"PATH": "/nonexistent"}):
            self.assertIsNone(dev_host.attach("100.65.1.2:5555"))

    def test_an_adb_that_says_no_is_only_reported(self):
        (self.bin / "adb").write_text("#!/bin/sh\necho 'cannot connect: timeout' >&2\nexit 1\n")
        with mock.patch.dict(os.environ, {"PATH": f"{self.bin}:{os.environ['PATH']}"}):
            self.assertEqual(dev_host.attach("10.0.0.9:5555"), "cannot connect: timeout")


class PrepareTest(RepoBase):
    def test_a_laptop_project_needs_nothing(self):
        """The user's own checkout is left where it is, however far its remote has gone."""
        self.pushed("new.txt", "from the laptop\n")
        before = git(self.repo, "rev-parse", "HEAD")
        with mock.patch.object(dev_host.shutil, "which", return_value=None):   # no phone to attach either
            self.assertEqual(dev_host.prepare(Project("tail", self.repo, "DO: install")), [])
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), before)
        self.assertFalse((self.repo / "new.txt").exists())

    def test_a_clone_with_work_waiting_and_a_phone_off_the_network(self):
        """Neither step may fail the job: each reports what it did, or why not."""
        (self.repo / "fix.txt").write_text("a job's work\n")
        self.pushed("new.txt", "from the laptop\n")
        with mock.patch.object(dev_host.shutil, "which", return_value=None):   # no adb on this machine
            self.assertEqual(dev_host.prepare(self.project(), "10.0.0.9:5555"), [])
        self.assertFalse((self.repo / "new.txt").exists())                      # the work held the clone where it was

    def test_a_clone_that_is_brought_forward(self):
        tip = self.pushed("new.txt", "from the laptop\n")
        notes = dev_host.prepare(self.project())
        self.assertEqual(len(notes), 1)
        self.assertIn("moved forward", notes[0])
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), tip)

    def test_a_checkout_that_is_not_a_repository_keeps_the_job_running(self):
        plain = Path(self.tmp.name) / "plain"
        plain.mkdir()
        with self.assertLogs("dev_host", level="WARNING") as logs:
            self.assertEqual(dev_host.prepare(Project("plain", plain, "DO", track=TRACK)), [])
        self.assertIn("starts without moving the checkout forward", "\n".join(logs.output))


class LandTest(RepoBase):
    def test_a_commit_on_a_current_branch_is_pushed(self):
        mine = self.local("mine.txt", "approved\n")
        out = dev_host.land(self.repo, TRACK, "j1")
        self.assertEqual((out["error"], out["side"], out["rebased"]), (None, None, False))
        self.assertEqual(self.on_remote("main"), mine)
        self.assertTrue(self.clean())

    def test_a_commit_behind_a_moved_remote_is_put_on_top_of_it(self):
        mine = self.local("mine.txt", "approved\n")
        theirs = self.pushed("new.txt", "from the laptop\n")
        out = dev_host.land(self.repo, TRACK, "j1")
        self.assertEqual((out["error"], out["side"], out["rebased"], out["behind"]), (None, None, True, 1))
        landed = self.on_remote("main")
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), landed)
        self.assertEqual(git(self.repo, "rev-parse", "HEAD^"), theirs)       # on top of the laptop's commit
        self.assertEqual(git(self.repo, "log", "-1", "--format=%s"), "local: mine.txt")
        self.assertNotEqual(landed, mine)                                     # the same change, a new commit
        self.assertTrue(self.clean())

    def test_a_commit_that_conflicts_goes_to_a_branch_of_its_own(self):
        """The laptop changed the same file: nothing is lost and nothing is
        forced — the commit is on the remote, on its own branch, and the
        clone is back on main."""
        mine = self.local("same.txt", "the job's version\n")
        self.pushed("same.txt", "the laptop's version\n")
        out = dev_host.land(self.repo, TRACK, "20261224T090000Z-abc123")
        self.assertEqual((out["error"], out["rebased"]), (None, False))
        self.assertEqual(out["side"], "tail-dev/20261224T090000Z-abc123")
        self.assertEqual(self.on_remote("tail-dev/20261224T090000Z-abc123"), mine)
        self.assertEqual(git(self.remote, "show", "main:same.txt"), "the laptop's version")
        self.assertEqual(git(self.remote, "show", f"{out['side']}:same.txt"), "the job's version")
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), self.on_remote("main"))
        self.assertTrue(self.clean())
        self.assertEqual(git(self.repo, "status"), "On branch main\nYour branch is up to date with 'origin/main'.\n"
                         "\nnothing to commit, working tree clean")

    def test_two_commits_in_conflict_go_to_the_branch_together(self):
        self.local("one.txt", "1\n")
        mine = self.local("two.txt", "2\n")
        self.pushed("one.txt", "the laptop got there first\n")
        out = dev_host.land(self.repo, TRACK, "j9")
        self.assertEqual(self.on_remote(out["side"]), mine)
        self.assertEqual(git(self.remote, "rev-list", "--count", "main.." + out["side"]), "2")

    def test_a_push_the_remote_refuses_is_reported_and_nothing_is_lost(self):
        mine = self.local("mine.txt", "approved\n")
        hook = self.remote / "hooks" / "pre-receive"
        hook.write_text("#!/bin/sh\necho 'refused by the remote' >&2\nexit 1\n")
        hook.chmod(0o755)
        out = dev_host.land(self.repo, TRACK, "j1")
        self.assertIn("the push to origin/main was refused", out["error"])
        self.assertIn("refused by the remote", out["error"])
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), mine)        # still there, waiting for "Approve again"
        self.assertNotEqual(self.on_remote("main"), mine)

    def test_a_conflict_whose_branch_cannot_be_pushed_leaves_the_commit_in_the_clone(self):
        mine = self.local("same.txt", "the job's version\n")
        self.pushed("same.txt", "the laptop's version\n")
        hook = self.remote / "hooks" / "pre-receive"
        hook.write_text("#!/bin/sh\necho 'refused by the remote' >&2\nexit 1\n")
        hook.chmod(0o755)
        out = dev_host.land(self.repo, TRACK, "j1")
        self.assertIsNone(out["side"])
        self.assertIn("the commit does not go on top of it", out["error"])
        self.assertIn("the push to the branch tail-dev/j1 was refused too", out["error"])
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), mine)        # thrown away nowhere
        self.assertTrue(self.clean())

    def test_the_remote_cannot_be_read(self):
        self.local("mine.txt", "approved\n")
        git(self.repo, "remote", "set-url", "origin", "/nonexistent/remote.git")
        with self.assertRaises(dev_host.HostError):
            dev_host.land(self.repo, TRACK, "j1")

    def test_a_ref_that_is_not_remote_branch_is_refused(self):
        with self.assertRaises(dev_host.HostError):
            dev_host.land(self.repo, "main", "j1")

    def test_a_branch_with_a_slash_in_its_name(self):
        git(self.repo, "checkout", "-q", "-b", "release/next")
        git(self.repo, "push", "-q", "-u", "origin", "release/next")
        mine = self.local("mine.txt", "approved\n")
        out = dev_host.land(self.repo, TRACK.replace("main", "release/next"), "j1")
        self.assertEqual((out["error"], out["side"]), (None, None))
        self.assertEqual(self.on_remote("release/next"), mine)

    def test_a_partial_commit_pushes_nothing(self):
        """`git commit <path>` is on the agent's list. With approved work
        still staged nothing is pushed — onto a moved remote the rebase would
        refuse the index — and the clone is left as it is, for Approve again."""
        for name in ("one.txt", "two.txt"):
            (self.repo / name).write_text(name + "\n")
        git(self.repo, "add", ".")
        git(self.repo, "-c", "user.name=t", "-c", "user.email=t@x", "commit", "-q", "-m", "local: half",
            "--", "one.txt")
        made, base = git(self.repo, "rev-parse", "HEAD"), git(self.repo, "rev-parse", "HEAD^")

        out = dev_host.land(self.repo, TRACK, "j1")             # the remote where it was
        self.assertEqual((out["error"] is None, out["side"], out["rebased"]), (False, None, False))
        self.assertIn("the checkout is not clean after the commit (two.txt)", out["error"])
        self.assertIn("nothing was pushed", out["error"])
        self.assertEqual(self.on_remote("main"), base)

        theirs = self.pushed("new.txt", "from the laptop\n")
        out = dev_host.land(self.repo, TRACK, "j1")             # and with the remote ahead
        self.assertIn("not clean after the commit", out["error"])
        self.assertEqual(self.on_remote("main"), theirs)
        self.assertEqual(self.on_remote_or_none("tail-dev/j1"), "")
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), made)    # nothing reset, nothing rebased
        self.assertEqual(git(self.repo, "status", "--porcelain"), "A  two.txt")

    def test_a_stopped_rebase_that_cannot_be_undone_pushes_nothing(self):
        """The abort is checked, not trusted. With the clone not back where
        the commit was made, nothing goes to a branch of its own (that would
        be the upstream's tip, not the work) and nothing is reset: the commit
        stays on the clone's branch and the error says what a person must do."""
        mine = self.local("same.txt", "the job's version\n")
        theirs = self.pushed("same.txt", "the laptop's version\n")
        real = dev_host._try

        def no_abort(repo, *args, timeout=dev_host.GIT_TIMEOUT_SEC):
            if args[:2] == ("rebase", "--abort"):             # a lock the killed rebase left behind
                return False, "fatal: Unable to create '.git/index.lock': File exists"
            return real(repo, *args, timeout=timeout)

        with mock.patch.object(dev_host, "_try", no_abort):
            out = dev_host.land(self.repo, TRACK, "j1")
        self.assertEqual((out["side"], out["stuck"]), (None, True))
        self.assertIn("the commit does not go on top of it", out["error"])
        self.assertIn("could not be put back (fatal: Unable to create '.git/index.lock': File exists)", out["error"])
        self.assertIn(f"Nothing was pushed: the commit {mine[:7]} is still on the clone's branch", out["error"])
        self.assertIn("`git rebase --abort`", out["error"])
        # the remote: the laptop's commit as it was, and no branch of its own
        self.assertEqual(self.on_remote("main"), theirs)
        self.assertEqual(self.on_remote_or_none("tail-dev/j1"), "")
        # the clone: stopped mid-rebase, HEAD on the upstream's tip, the commit on its branch
        self.assertTrue(dev_host._stopped_rebase(self.repo))
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), theirs)
        self.assertEqual(git(self.repo, "rev-parse", "main"), mine)

    def test_a_clone_that_cannot_be_put_back_after_the_side_push_says_so(self):
        """The commit is on the remote's branch of its own; the reset that
        follows needs the index, and a lock some killed git left stops it.
        Nothing is thrown away and nothing raises: the answer keeps git's word."""
        mine = self.local("same.txt", "the job's version\n")
        self.pushed("same.txt", "the laptop's version\n")
        (self.repo / ".git" / "index.lock").write_text("")     # the rebase cannot start, nor the abort, nor the reset
        out = dev_host.land(self.repo, TRACK, "j1")
        self.assertEqual((out["error"], out["side"]), (None, "tail-dev/j1"))
        self.assertEqual(self.on_remote("tail-dev/j1"), mine)
        self.assertIn("index.lock", out["left_behind"])
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), mine)
        self.assertTrue((self.repo / ".git" / "index.lock").exists())


if __name__ == "__main__":
    unittest.main()
