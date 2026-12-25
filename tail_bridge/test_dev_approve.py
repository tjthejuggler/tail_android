#!/usr/bin/env python3
"""Unit tests for the git side of approving a job (dev_approve.py): what is
pending since a job's snapshot, what the preview says, and what git reports
afterwards.

Run:  python3 -m unittest test_dev_approve -v   (from tail_bridge/)

Each test gets a real repository in a temp directory with a real bare
remote, and the baseline is a real snapshot (dev_snapshot.take) — the same
one a job gets. No network: the "remote" is a directory.

Regression origins (2026-12-23), all caught while building:
   - a branch with no upstream reported nothing as unpushed, which the job
     read as "nothing to push" — it would have marked the work approved
     without pushing it;
   - git's paths are relative to the repository's top level, so a project
     that is a sub-directory of a repository staged the wrong paths;
   - a file the user had not committed before the job is not the job's work
     and must stay out of the commit.
"""

import subprocess
import tempfile
import unittest
from pathlib import Path

import dev_approve
import dev_snapshot

JOB_PATHS = ["gone.txt", "new.txt", "tracked.txt"]       # what job_changes() touches


def git(repo, *args, check=True):
    return subprocess.run(["git", "-C", str(repo), "-c", "user.name=t", "-c", "user.email=t@x",
                           *args], capture_output=True, text=True, check=check).stdout.strip()


class RepoCase(unittest.TestCase):
    """A repository on `main` with one commit pushed, and the user's own
    uncommitted work on top of it — the state a job starts in."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        self.remote = root / "remote.git"
        self.repo = root / "repo"
        subprocess.run(["git", "init", "-q", "--bare", "-b", "main", str(self.remote)], check=True)
        subprocess.run(["git", "init", "-q", "-b", "main", str(self.repo)], check=True)
        git(self.repo, "config", "user.name", "t")
        git(self.repo, "config", "user.email", "t@x")
        git(self.repo, "remote", "add", "origin", str(self.remote))
        (self.repo / "tracked.txt").write_text("one\n")
        (self.repo / "gone.txt").write_text("bye\n")
        (self.repo / ".gitignore").write_text("ignored/\n")
        git(self.repo, "add", ".")
        git(self.repo, "commit", "-q", "-m", "first")
        git(self.repo, "push", "-q", "-u", "origin", "main")
        # what the user had not committed when the job started
        (self.repo / "tracked.txt").write_text("one\nuser's own line\n")
        (self.repo / "mine.txt").write_text("untracked before the job\n")

    def snapshot(self, job_id="j1"):
        return dev_snapshot.take(self.repo, job_id)["sha"]

    def job_changes(self):
        """What an agent might leave behind: a fix, a new file, a deletion."""
        (self.repo / "tracked.txt").write_text("one\nuser's own line\nthe fix\n")
        (self.repo / "new.txt").write_text("hello\n")
        (self.repo / "gone.txt").unlink()

    def stage_job(self):
        """Snapshot, change, stage — what the bridge does before the agent runs."""
        baseline = self.snapshot()
        self.job_changes()
        dev_approve.stage(self.repo, [f["path"] for f in dev_approve.pending(self.repo, baseline)])
        return baseline

    def entry(self, files, path):
        return next(f for f in files if f["path"] == path)

    def push_from_elsewhere(self, text="elsewhere"):
        other = self.remote.parent / "other"
        subprocess.run(["git", "clone", "-q", str(self.remote), str(other)], check=True)
        (other / "other.txt").write_text("x\n")
        git(other, "add", ".")
        git(other, "commit", "-q", "-m", text)
        git(other, "push", "-q")


class PendingTest(RepoCase):
    def test_pending_is_the_jobs_work_and_nothing_of_the_users(self):
        baseline = self.snapshot()
        self.job_changes()
        files = dev_approve.pending(self.repo, baseline)
        self.assertEqual([f["path"] for f in files], JOB_PATHS)
        fix = self.entry(files, "tracked.txt")
        self.assertEqual((fix["status"], fix["add"], fix["del"]), ("M", 1, 0))
        self.assertEqual((self.entry(files, "new.txt")["status"],
                          self.entry(files, "new.txt")["add"]), ("A", 1))
        self.assertEqual((self.entry(files, "gone.txt")["status"],
                          self.entry(files, "gone.txt")["del"]), ("D", 1))

    def test_a_file_dirty_before_the_job_and_untouched_by_it_is_not_pending(self):
        baseline = self.snapshot()
        (self.repo / "new.txt").write_text("hello\n")
        self.assertEqual([f["path"] for f in dev_approve.pending(self.repo, baseline)], ["new.txt"])

    def test_a_scratch_file_the_job_created_and_deleted_is_not_pending(self):
        baseline = self.snapshot()
        (self.repo / "scratch.txt").write_text("x")
        (self.repo / "scratch.txt").unlink()
        self.assertEqual(dev_approve.pending(self.repo, baseline), [])

    def test_ignored_files_are_never_pending(self):
        baseline = self.snapshot()
        (self.repo / "ignored").mkdir()
        (self.repo / "ignored" / "build.txt").write_text("x")
        self.assertEqual(dev_approve.pending(self.repo, baseline), [])

    def test_what_was_committed_since_the_snapshot_is_not_pending_again(self):
        """By hand on the laptop, or by an approval whose answer never reached
        the phone: neither leaves work for the next approval to commit."""
        baseline = self.snapshot()
        self.job_changes()
        git(self.repo, "add", "--", "tracked.txt", "gone.txt", "new.txt")
        git(self.repo, "commit", "-q", "-m", "by hand")
        self.assertEqual(dev_approve.pending(self.repo, baseline), [])

    def test_an_unreadable_snapshot_is_an_error_not_an_empty_list(self):
        with self.assertRaises(dev_approve.GitError) as cm:
            dev_approve.pending(self.repo, "0" * 40)
        self.assertIn("could not be read", str(cm.exception))

    def test_staging_takes_exactly_the_paths_it_is_given(self):
        baseline = self.snapshot()
        self.job_changes()
        paths = [f["path"] for f in dev_approve.pending(self.repo, baseline)]
        (self.repo / "later.txt").write_text("made after the list was read\n")
        dev_approve.stage(self.repo, paths)
        self.assertEqual(dev_approve.staged(self.repo), JOB_PATHS)
        self.assertEqual(git(self.repo, "status", "--short", "--", "later.txt"), "?? later.txt")
        self.assertEqual(git(self.repo, "status", "--short", "--", "mine.txt"), "?? mine.txt")
        self.assertEqual(git(self.repo, "show", ":tracked.txt"), "one\nuser's own line\nthe fix")

    def test_a_path_is_staged_literally_never_as_a_glob(self):
        baseline = self.snapshot()
        (self.repo / "a [1].txt").write_text("x\n")
        (self.repo / "a 1.txt").write_text("y\n")
        dev_approve.stage(self.repo, ["a [1].txt"])
        self.assertEqual(dev_approve.staged(self.repo), ["a [1].txt"])


class WhereTest(RepoCase):
    def test_where_names_the_branch_its_upstream_and_the_remote(self):
        place = dev_approve.where(self.repo)
        self.assertEqual((place["repo"], place["branch"], place["upstream"], place["remote"]),
                         (True, "main", "origin/main", "origin"))
        self.assertEqual(place["head"], git(self.repo, "rev-parse", "HEAD"))
        self.assertEqual(Path(place["root"]), self.repo.resolve())

    def test_a_directory_that_is_no_repository_says_so(self):
        nowhere = self.remote.parent / "elsewhere"
        self.assertEqual(dev_approve.where(nowhere)["repo"], False)
        with self.assertRaises(dev_approve.GitError):
            dev_approve.stage(nowhere, ["a"])

    def test_a_sub_directory_of_the_repository_answers_for_the_whole_of_it(self):
        sub = self.repo / "sub"
        sub.mkdir()
        (sub / "inner.txt").write_text("x\n")
        self.assertEqual(Path(dev_approve.where(sub)["root"]), self.repo.resolve())
        dev_approve.stage(sub, ["sub/inner.txt"])
        self.assertEqual(dev_approve.staged(sub), ["sub/inner.txt"])


class PreviewTest(RepoCase):
    def test_the_preview_shows_what_would_be_committed_on_which_branch(self):
        baseline = self.snapshot()
        self.job_changes()
        view = dev_approve.preview(self.repo, baseline)
        self.assertIsNone(view["blocked"])
        self.assertEqual(view["branch"], "main")
        self.assertEqual(view["upstream"], "origin/main")
        self.assertEqual((view["pending"], view["unpushed"], view["remote_ahead"]), (3, 0, 0))
        self.assertEqual(len(view["files"]), 3)
        # tracked.txt already held a line of the user's own: it goes in with the fix, whole
        self.assertEqual(view["warnings"], [
            "1 of these files already held edits of your own, uncommitted before the job (tracked.txt) — "
            "each is committed whole, those edits with it"])

    def test_a_checkout_that_was_clean_gives_no_warning(self):
        git(self.repo, "add", "-A")                     # the user's own work is committed before the job
        git(self.repo, "commit", "-q", "-m", "wip")
        baseline = self.snapshot()
        self.job_changes()
        self.assertEqual(dev_approve.preview(self.repo, baseline)["warnings"], [])

    def test_commits_not_on_the_remote_yet_are_counted(self):
        (self.repo / "tracked.txt").write_text("one\ncommitted by hand\n")
        git(self.repo, "commit", "-q", "-am", "by hand")
        baseline = self.snapshot()                       # the job starts here
        (self.repo / "tracked.txt").write_text("one\ncommitted by hand\nmore\n")
        view = dev_approve.preview(self.repo, baseline)
        self.assertEqual((view["pending"], view["unpushed"]), (1, 1))

    def test_nothing_pending_and_nothing_unpushed_is_nothing_to_do(self):
        view = dev_approve.preview(self.repo, self.snapshot())
        self.assertEqual((view["pending"], view["unpushed"], view["blocked"]), (0, 0, None))

    def test_a_branch_that_was_never_pushed_has_all_its_commits_unpushed(self):
        git(self.repo, "checkout", "-q", "-b", "feature")
        (self.repo / "tracked.txt").write_text("one\nuser's own line\non the branch\n")
        git(self.repo, "commit", "-q", "-am", "on the branch")
        view = dev_approve.preview(self.repo, self.snapshot())
        self.assertIsNone(view["upstream"])
        self.assertEqual((view["unpushed"], view["remote_ahead"], view["blocked"]), (2, 0, None))

    def test_the_users_own_staged_changes_block_the_approval(self):
        baseline = self.snapshot()
        self.job_changes()
        git(self.repo, "add", "mine.txt")
        view = dev_approve.preview(self.repo, baseline)
        self.assertIn("changes of your own are staged", view["blocked"])
        self.assertIn("mine.txt", view["blocked"])

    def test_staged_paths_inside_the_approved_work_do_not_block_it(self):
        baseline = self.snapshot()
        self.job_changes()
        git(self.repo, "add", "new.txt")
        self.assertIsNone(dev_approve.preview(self.repo, baseline)["blocked"])

    def test_a_remote_that_moved_ahead_blocks_the_push(self):
        baseline = self.snapshot()
        self.push_from_elsewhere()
        self.job_changes()
        view = dev_approve.preview(self.repo, baseline)
        self.assertEqual((view["unpushed"], view["remote_ahead"]), (0, 1))
        self.assertIn("the remote has 1 commit(s) this checkout does not", view["blocked"])

    def test_a_remote_that_moved_ahead_is_no_reason_to_block_when_nothing_is_pushed(self):
        self.push_from_elsewhere()
        view = dev_approve.preview(self.repo, self.snapshot())
        self.assertEqual((view["pending"], view["unpushed"], view["remote_ahead"]), (0, 0, 1))
        self.assertIsNone(view["blocked"])

    def test_no_repository_no_branch_and_no_remote(self):
        plain = self.remote.parent / "plain"
        plain.mkdir()
        view = dev_approve.preview(plain, None)
        self.assertFalse(view["repo"])
        self.assertIn("is not a git repository", view["blocked"])

        git(self.repo, "checkout", "-q", "--detach")
        self.assertIn("on no branch (detached HEAD)", dev_approve.preview(self.repo, self.snapshot())["blocked"])

        git(self.repo, "checkout", "-q", "main")
        git(self.repo, "remote", "remove", "origin")
        view = dev_approve.preview(self.repo, self.snapshot())
        self.assertIsNone(view["blocked"])
        self.assertIsNone(view["unpushed"])
        self.assertIn("no remote", view["warnings"][0])

    def test_a_repository_without_a_commit_is_refused_and_not_called_detached(self):
        """`git init` and nothing else — what a "set up git" job leaves a project
        with. git answers "HEAD" here as it does for a detached checkout, but
        the reason shown must name what is actually so."""
        fresh = self.remote.parent / "fresh"
        subprocess.run(["git", "init", "-q", "-b", "main", str(fresh)], check=True)
        (fresh / "app.txt").write_text("the whole project, untracked\n")
        baseline = dev_snapshot.take(fresh, "j9")["sha"]       # the bridge can snapshot it all the same
        view = dev_approve.preview(fresh, baseline)
        self.assertIsNone(view["branch"])
        self.assertIsNone(view["head"])
        self.assertIn("has no commits yet", view["blocked"])
        self.assertNotIn("detached", view["blocked"])

        (fresh / "first.txt").write_text("committed by hand\n")
        git(fresh, "add", "first.txt")
        git(fresh, "commit", "-q", "-m", "first")
        view = dev_approve.preview(fresh, baseline)            # one commit later it is an ordinary branch
        self.assertEqual(view["branch"], "main")
        self.assertIsNone(view["blocked"])
        self.assertIn("no remote", view["warnings"][0])

    def test_an_unreachable_remote_is_a_warning_not_a_failure(self):
        baseline = self.snapshot()
        self.job_changes()
        self.remote.rename(self.remote.parent / "moved.git")
        view = dev_approve.preview(self.repo, baseline)
        self.assertIsNone(view["blocked"])
        self.assertTrue(any("could not be reached" in w for w in view["warnings"]))

    def test_a_missing_baseline_warns_and_commits_nothing_new(self):
        self.job_changes()
        view = dev_approve.preview(self.repo, None)
        self.assertEqual(view["pending"], 0)
        self.assertIn(dev_approve.NO_BASELINE, view["warnings"])

    def test_too_many_changed_files_are_not_approved_from_a_phone(self):
        baseline = self.snapshot()
        for i in range(dev_approve.MAX_PENDING + 1):
            (self.repo / f"f{i}.txt").write_text("x\n")
        view = dev_approve.preview(self.repo, baseline)
        self.assertEqual(view["pending"], dev_approve.MAX_PENDING + 1)
        self.assertIn("too many to approve from the phone", view["blocked"])

    def test_the_files_list_is_whole_the_caller_trims_it(self):
        baseline = self.snapshot()
        for i in range(dev_approve.MAX_FILES + 1):
            (self.repo / f"f{i}.txt").write_text("x\n")
        self.assertEqual(len(dev_approve.preview(self.repo, baseline)["files"]),
                         dev_approve.MAX_FILES + 1)


class VerifyTest(RepoCase):
    def test_a_commit_that_was_pushed_is_reported_from_git(self):
        self.stage_job()
        before = dev_approve.where(self.repo)
        git(self.repo, "commit", "-q", "-m", "phone: fix it", "-m", "and why")
        git(self.repo, "push", "-q")
        after = dev_approve.verify(self.repo, before, JOB_PATHS)
        self.assertEqual(after["new_commits"], 1)
        self.assertEqual(after["sha"], git(self.repo, "rev-parse", "--short", "HEAD"))
        self.assertEqual(after["subject"], "phone: fix it")
        self.assertIs(after["pushed"], True)
        self.assertEqual((after["extra"], after["staged"]), ([], []))
        self.assertEqual(git(self.remote, "rev-parse", "HEAD"), git(self.repo, "rev-parse", "HEAD"))

    def test_a_commit_that_was_not_pushed_is_not_on_the_remote(self):
        self.stage_job()
        before = dev_approve.where(self.repo)
        git(self.repo, "commit", "-q", "-m", "not pushed")
        after = dev_approve.verify(self.repo, before, JOB_PATHS)
        self.assertEqual(after["new_commits"], 1)
        self.assertIs(after["pushed"], False)

    def test_no_commit_leaves_the_approved_files_staged(self):
        self.stage_job()
        before = dev_approve.where(self.repo)
        after = dev_approve.verify(self.repo, before, JOB_PATHS)
        self.assertEqual(after["new_commits"], 0)
        self.assertEqual(after["sha"], git(self.repo, "rev-parse", "--short", "HEAD"))   # the old tip
        self.assertEqual(after["staged"], JOB_PATHS)
        self.assertIs(after["pushed"], True)                            # the old tip is on the remote

    def test_paths_outside_the_approved_work_are_reported(self):
        baseline = self.snapshot()
        (self.repo / "new.txt").write_text("x\n")
        dev_approve.stage(self.repo, ["new.txt", "mine.txt"])
        before = dev_approve.where(self.repo)
        git(self.repo, "commit", "-q", "-m", "too much")
        after = dev_approve.verify(self.repo, before, ["new.txt"])
        self.assertEqual(after["extra"], ["mine.txt"])

    def test_a_push_to_a_branch_without_upstream_counts_as_pushed(self):
        git(self.repo, "checkout", "-q", "-b", "feature")
        self.stage_job()
        before = dev_approve.where(self.repo)
        self.assertIsNone(before["upstream"])
        git(self.repo, "commit", "-q", "-m", "on feature")
        self.assertIs(dev_approve.verify(self.repo, before, JOB_PATHS)["pushed"], False)   # nowhere yet
        git(self.repo, "push", "-q", "-u", "origin", "feature")
        after = dev_approve.verify(self.repo, before, JOB_PATHS)
        self.assertEqual(after["upstream"], "origin/feature")
        self.assertIs(after["pushed"], True)


class CommitRulesTest(unittest.TestCase):
    """The rule set is data; only the real binary can match a command against
    it (measured 2026-12-23 — see the comment above COMMIT_RULES). What these
    pin down is the shape those measurements asked for."""

    def setUp(self):
        import dev_job_runner
        self.rules = dev_job_runner.COMMIT_RULES

    def shell(self):
        return [r for r in self.rules if r["action"] == "shell"]

    def test_nothing_is_allowed_unless_a_later_rule_says_so(self):
        self.assertEqual(self.rules[0], {"action": "*", "resource": "*", "effect": "deny"})
        self.assertEqual({r["action"] for r in self.rules if r["effect"] == "allow"},
                         {"read", "grep", "glob", "list", "shell"})     # nothing that writes, no runtime

    def test_the_only_shell_commands_allowed_are_reading_git_commit_and_push(self):
        self.assertEqual([r["resource"] for r in self.shell() if r["effect"] == "allow"],
                         ["git status*", "git diff*", "git log*", "git show*",
                          "head*", "tail*", "wc*",                 # what a pipe may end in
                          "git commit*", "git push*"])

    def test_the_commit_forms_that_exceed_the_staged_work_follow_the_allow(self):
        resources = [r["resource"] for r in self.shell()]
        refused = resources[resources.index("git commit*") + 1:resources.index("git push*")]
        self.assertTrue(all(r["effect"] == "deny" for r in self.shell()
                            if r["resource"] in refused))
        for cmd in ("git commit *--amend*", "git commit -a*", "git commit * -a*",
                    "git commit --all", "git commit *--all *",
                    "git commit *--allow-empty*", "git commit *$*"):
            self.assertIn(cmd, refused)
        self.assertNotIn("git commit *--all*", refused)   # it would also refuse --allow-empty (measured)

    def test_the_push_forms_that_cannot_be_undone_come_last(self):
        resources = [r["resource"] for r in self.shell()]
        rest = [r for r in self.shell()][resources.index("git push*") + 1:]
        self.assertTrue(all(r["effect"] == "deny" for r in rest))
        refused = [r["resource"] for r in rest]
        for cmd in ("git push --force*", "git push * --force*", "git push -f*", "git push * -f*",
                    "git push * +*", "git push *:*", "git push --all*", "git push *--tags*",
                    "git push *--delete*", "git push *--mirror*", "git push *--prune*"):
            self.assertIn(cmd, refused)

    def test_a_pipe_may_end_in_a_reader_and_in_nothing_else(self):
        """A pipe is checked command by command (measured 2026-12-25): with
        only `git diff*` allowed, `git diff --cached -- x | head -20` was
        refused, and a commit run stopped over it. The readers that only
        show what they are given are allowed; `cat` and `grep` are not, so
        they stay refused after a pipe (measured)."""
        allowed = [r["resource"] for r in self.shell() if r["effect"] == "allow"]
        for reader in ("head*", "tail*", "wc*"):
            self.assertIn(reader, allowed)
        for other in ("cat*", "grep*", "less*", "sh*", "bash*", "xargs*"):
            self.assertNotIn(other, allowed)

    def test_a_run_that_only_commits_is_offered_no_push(self):
        """The same rules where the bridge pushes (a checkout that follows a
        branch — dev_host.land): the one push allowed taken out, so `git push`
        falls through to the first rule and is refused like anything else."""
        import dev_job_runner
        only = dev_job_runner.COMMIT_ONLY_RULES
        self.assertEqual([r["resource"] for r in only if r["action"] == "shell" and r["effect"] == "allow"],
                         ["git status*", "git diff*", "git log*", "git show*", "head*", "tail*", "wc*", "git commit*"])
        self.assertEqual(only, [r for r in self.rules if r["resource"] != "git push*"])

    def test_normal_jobs_never_commit(self):
        import dev_job_runner
        denied = [r["resource"] for r in dev_job_runner.DENY_RULES
                  if r["action"] == "shell" and r["effect"] == "deny"]
        self.assertIn("git commit*", denied)


if __name__ == "__main__":
    unittest.main()
