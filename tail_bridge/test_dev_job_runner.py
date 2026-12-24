#!/usr/bin/env python3
"""Unit tests for the prompt builder, the unattended rule set and the
`opencode run` runner (dev_job_prompt.py, dev_job_runner.py).

Run:  python3 -m unittest test_dev_job_runner -v   (from tail_bridge/)

Nothing real is touched: the runner gets a fake `opencode` script, so these
pass on a machine without OpenCode, a bridge or a network.

Regression origins (2026-12-22), all caught while building:
  - a tool call arrives twice (pending, then completed) under one part id —
    counting events would double the tool count;
  - the CLI can exit while a child of its own still holds the stdout pipe —
    waiting for EOF would then stall a finished job until the timeout;
  - the deny rules must sit at the top level of the run's config as well as
    on the agent: an agent's rules do not reach the subagents it launches,
    and `build`'s own "allow questions" is appended after global rules.
"""

import json
import os
import subprocess
import tempfile
import textwrap
import time
import unittest
from pathlib import Path

import dev_job_prompt as prompt
import dev_job_runner as runner

# A stand-in for `opencode run`: emits a canned event stream, then behaves
# according to $FAKE_MODE. It writes what it saw to $FAKE_REPORT.
FAKE_OPENCODE = textwrap.dedent('''\
    #!/usr/bin/env python3
    import json, os, subprocess, sys, time
    args = sys.argv[1:]
    def ev(kind, **part):
        print(json.dumps({"type": kind, "sessionID": "ses_fake123", "part": part}), flush=True)
    ev("step_start", type="step-start")
    ev("text", type="text", text="Let me look.")
    ev("tool_use", id="prt_1", tool="read", state={"status": "pending", "input": {"path": "a.kt"}})
    ev("tool_use", id="prt_1", tool="read", state={"status": "completed", "input": {"path": "a.kt"}})
    ev("step_finish", reason="tool-calls")
    ev("step_start", type="step-start")
    ev("text", type="text", text="**Result** — fixed it.")
    ev("step_finish", reason="stop")
    report = os.environ.get("FAKE_REPORT")
    if report:
        json.dump({"argv": args, "cwd": os.getcwd(),
                   "opencode_env": sorted(k for k in os.environ if k.startswith("OPENCODE")),
                   "config": os.environ.get("OPENCODE_CONFIG_CONTENT")},
                  open(report, "w"))
    mode = os.environ.get("FAKE_MODE", "ok")
    if mode == "fail":
        sys.stderr.write("agent not found: dev-bubble\\n")
        sys.exit(2)
    if mode == "hang":
        time.sleep(60)
    if mode == "tree":              # the CLI with a server child of its own
        child = subprocess.Popen(["sleep", "40"])
        with open(os.environ["FAKE_REPORT"] + ".pid", "w") as f:
            f.write(str(child.pid))
        time.sleep(60)
    if mode == "pipe-holder":       # a child that outlives the CLI, holding stdout
        subprocess.Popen(["sleep", "30"])
''')


class PromptTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.project = prompt.Project("tail", Path(self.tmp.name), "DO: install")

    def tearDown(self):
        self.tmp.cleanup()

    def test_note_keeps_the_location_hints_the_old_watcher_sent(self):
        text = prompt.format_note({
            "noteType": "BUG", "noteText": "The watch icon should be black and white",
            "sourceFile": "ui/settings/SettingsScreen.kt", "sourceFunctions": "SettingsScreen",
            "screenLabel": "Settings", "screenRoute": "settings", "timestamp": "2026-12-22 17:01:02",
        })
        self.assertEqual(text, "\n".join([
            "[BUG] The watch icon should be black and white",
            "Location: ui/settings/SettingsScreen.kt → SettingsScreen",
            "Screen: Settings",                  # route equals the label → not repeated
            "Reported: 2026-12-22 17:01:02",
        ]))

    def test_unmapped_screen_sends_no_misleading_location(self):
        text = prompt.format_note({"noteText": "crash", "screenRoute": "map_stats",
                                   "sourceFile": "Unknown", "sourceFunctions": "Unknown"})
        self.assertNotIn("Location", text)
        self.assertIn("Screen: map_stats", text)

    def test_clean_notes_drops_junk_and_bounds_the_batch(self):
        kept = prompt.clean_notes([
            "just a string", {"noteText": "   "}, None,
            {"noteText": "  real  ", "noteType": "BUG"},
            {"noteText": "x" * 9999},
        ] + [{"noteText": f"n{i}"} for i in range(prompt.MAX_NOTES)])
        self.assertEqual(kept[0]["noteText"], "real")
        self.assertEqual(kept[0]["noteType"], "BUG")
        self.assertEqual(len(kept[1]["noteText"]), prompt.MAX_NOTE_CHARS)
        # 2 real + 50 = 52 in → 49 kept + the notice announcing the 3 dropped = 50
        self.assertEqual(len(kept), prompt.MAX_NOTES)
        self.assertIn("3 more note(s) were dropped", kept[-1]["noteText"])
        self.assertEqual([n["noteText"] for n in kept[-3:-1]], ["n45", "n46"])
        self.assertEqual(kept[-1]["noteType"], "NOTE")

    def test_title_is_the_first_note_or_a_count(self):
        one = [{"noteText": "Fix   the\nicon", "noteType": "BUG"}]
        self.assertEqual(prompt.job_title(one), "[BUG] Fix the icon")
        self.assertTrue(prompt.job_title(one + [{"noteText": "other"}]).startswith("2 dev notes: [BUG]"))

    def test_prompt_carries_how_to_behave_unattended(self):
        """The stock build agent has no instructions of its own for a run
        nobody is watching, so the prompt has to carry all of them."""
        text = prompt.build_prompt(self.project, [{"noteText": "Broken"}], {"filed": "t"})
        for needle in ("## Running unattended", "You cannot ask questions",
                       '"Needs attention"', "Do not commit, push, stash, reset or switch branches",
                       "## Final message", "**Result**", "**Build / deploy**",
                       "## Definition of done", "DO: install"):
            self.assertIn(needle, text)
        # the request itself comes after the behaviour, the job's own terms last
        self.assertLess(text.index("## Running unattended"), text.index("## Notes"))
        self.assertLess(text.index("## Notes"), text.index("## Definition of done"))

    def test_prompt_carries_notes_context_and_definition_of_done(self):
        text = prompt.build_prompt(
            self.project,
            [{"id": "7", "noteText": "Broken", "sourceFile": "ui/x.kt"}],
            {"app_version": "2026.12.22", "filed": "2026-12-22T09:00:00+00:00"})
        for needle in ("--- Issue 1 (id: 7) ---", "[NOTE] Broken", "Location: ui/x.kt",
                       "App on the phone: 2026.12.22",
                       f"Checkout: `{self.tmp.name}`", "## Definition of done", "DO: install"):
            self.assertIn(needle, text)
        without = prompt.build_prompt(self.project, [{"noteText": "x"}], {"filed": "t"})
        self.assertNotIn("App on the phone", without)

    def test_a_note_from_another_app_carries_its_activity_and_package(self):
        """Tail cannot know another app's source, so there is no Location
        line — but the screen the user was on, and which app it was."""
        pack = prompt.Project("pack", Path("/tmp/pack"), "DO: install")
        text = prompt.build_prompt(
            pack,
            [{"id": "9", "noteText": "Crashes on start", "noteType": "BUG",
              "screenLabel": "MainActivity", "screenRoute": "com.example.pack.ui.MainActivity"}],
            {"app_package": "com.example.pack", "app_version": "1.0, installed 2026-12-22 18:00",
             "filed": "t"})
        for needle in ("[BUG] Crashes on start",
                       "Screen: MainActivity (com.example.pack.ui.MainActivity)",
                       "App on the phone: com.example.pack 1.0, installed 2026-12-22 18:00",
                       "about `pack`"):
            self.assertIn(needle, text)
        self.assertNotIn("Location:", text)
        self.assertIn("A Screen line naming an Android activity class", text)

    def test_projects_registry_and_its_override(self):
        tail = prompt.load_projects()["tail"]
        self.assertEqual(tail.packages, ("com.example.tail",))     # Tail leads to itself
        over = prompt.load_projects(
            '{"wags": {"dir": "/tmp/wags", "done": "ship it", "packages": ["com.example.wags", 7]}}')
        self.assertEqual(over["wags"].directory, Path("/tmp/wags"))
        self.assertEqual(over["wags"].done, "ship it")
        self.assertEqual(over["wags"].packages, ("com.example.wags", "7"))
        self.assertEqual(prompt.load_projects("not json"), {})   # never an import-time crash
        self.assertEqual(prompt.load_projects('["not", "a", "mapping"]'), {})

    def test_followup_text_is_tidied_bounded_and_never_empty(self):
        self.assertEqual(prompt.clean_followup("  also fix dark mode\r\n\r\n\r\n\nthanks  "),
                         "also fix dark mode\n\nthanks")
        self.assertEqual(len(prompt.clean_followup("x" * 9999)), prompt.MAX_FOLLOWUP_CHARS)
        for blank in (None, "", "   \n  \n", {"text": 1}):
            with self.assertRaises(ValueError):
                prompt.clean_followup(blank)

    def test_followup_prompt_reminds_the_rules_and_the_definition_of_done(self):
        text = prompt.followup_prompt(self.project, "also fix dark mode",
                                      {"filed": "2026-12-22T10:00:00+00:00"})
        for needle in ("Follow-up from the phone", "still running unattended", "no commits, pushes",
                       "## Follow-up", "- Sent: 2026-12-22T10:00:00+00:00",
                       "also fix dark mode", "DO: install"):
            self.assertIn(needle, text)
        self.assertEqual(prompt.followup_title("also fix\nthe dark mode colours"), "↳ also fix the dark mode colours")

    def test_restart_prompt_carries_the_earlier_request_and_outcome(self):
        """A follow-up that cannot continue the earlier session is told
        everything that session would have remembered."""
        parent = {"state": "failed", "error": "timed out after 45 min",
                  "notes": [{"noteText": "Fix the icon", "noteType": "BUG", "sourceFile": "ui/x.kt"}]}
        text = prompt.restart_prompt(self.project, parent, "try again", {"filed": "t"})
        for needle in ("could not be continued", "## Earlier request", "[BUG] Fix the icon",
                       "## How it ended", "`failed`", "timed out after 45 min",
                       "## Follow-up", "try again", "## Running unattended", "DO: install"):
            self.assertIn(needle, text)
        done = {"state": "done", "reply": "Fixed it.", "notes": [{"noteText": "x"}]}
        self.assertIn("Fixed it.", prompt.restart_prompt(self.project, done, "and now y", {"filed": "t"}))


    # ── the run that commits an approved job ──────────────────────────────────

    PROJECT = prompt.Project("tail", Path("/p/tail"), "")
    COVERED = [{"title": "[BUG] The watch icon",
                "notes": [{"noteText": "make it black and white"}],
                "reply": "Fixed the tint."}]

    def test_the_commit_prompt_says_what_is_staged_who_asked_and_where_it_goes(self):
        plan = {"pending": 2, "unpushed": 1, "branch": "main", "upstream": "origin/main", "remote": "origin",
                "files": [{"path": "app/a.kt", "status": "M", "add": 12, "del": 3},
                          {"path": "app/b.kt", "status": "A", "add": 40, "del": 0}]}
        text = prompt.commit_prompt(self.PROJECT, self.COVERED, plan, "say it fixes the banner")
        self.assertIn("the commit, then the push.", text)
        self.assertIn("## Staged files (2)", text)                 # what the bridge staged, and nothing else may go in
        self.assertIn("- [M] `app/a.kt` (+12 -3)", text)
        self.assertIn("- [A] `app/b.kt` (+40)", text)               # nothing deleted: one count, no gap
        plan["files"].append({"path": "bin.dat", "status": "M", "add": 0, "del": 0})
        self.assertIn("- [M] `bin.dat`", prompt.commit_prompt(self.PROJECT, self.COVERED, plan))   # binary: no counts at all
        self.assertIn("### 1. [BUG] The watch icon", text)         # why: the jobs it speaks for
        self.assertIn("- Asked: make it black and white", text)
        self.assertIn("- Done: Fixed the tint.", text)
        self.assertIn("## The user's note with the approval\nsay it fixes the banner", text)
        self.assertIn("Push: `git push` — with no arguments: it pushes `main` to its upstream, `origin/main`.", text)
        for must in ("git commit -m", "Everything else is refused", "no `$`", "this repository's own style"):
            self.assertIn(must, text)
        # an ordinary commit of the work, worded as the prompt's sentence (which wraps across lines)
        self.assertIn("It is an ordinary commit: no mention of phones, notes, jobs, approvals or the bridge, "
                      "and no trailers.", " ".join(text.split()))
        self.assertNotIn("## No git", text)

    def test_the_push_step_matches_the_branch_and_a_push_only_run_commits_nothing(self):
        bare = prompt.commit_prompt(self.PROJECT, [], {"pending": 0, "unpushed": 2, "branch": "main",
                                                      "upstream": "origin/main", "remote": "origin"})
        self.assertIn("the push of commits that are already made.", bare)
        self.assertNotIn("## Staged files", bare)
        self.assertNotIn("## The commit message", bare)
        self.assertIn("1. Push: `git push`", bare)                 # pushing is its only step

        new_branch = prompt.commit_prompt(self.PROJECT, self.COVERED,
                                          {"pending": 1, "branch": "feature", "remote": "origin",
                                           "files": [{"path": "a", "status": "A", "add": 1, "del": 0}]})
        self.assertIn("Push: `git push -u origin feature` — the branch has no upstream yet, "
                      "and this push sets it.", new_branch)

        local = prompt.commit_prompt(self.PROJECT, self.COVERED,
                                     {"pending": 1, "branch": "main", "remote": None,
                                      "files": [{"path": "a", "status": "A", "add": 1, "del": 0}]})
        self.assertIn("Push: Nothing: this repository has no remote, so there is nothing to push.", local)
        self.assertNotIn("## The user's note", local)              # no note, no section


class RuleSetTest(unittest.TestCase):
    """What an unattended job may never do — and how the rules reach OpenCode."""

    def denied_shell(self):
        config = json.loads(runner.run_config())
        self.assertIn("build", config["agents"])                 # the agent by default
        for level in (config["permissions"], config["agents"]["build"]["permissions"]):
            yield [r["resource"] for r in level
                   if r["action"] == "shell" and r["effect"] == "deny"]

    def test_the_rules_sit_at_the_top_level_and_on_the_agent(self):
        for level in self.denied_shell():
            for cmd in ("git push *", "git stash*", "git clean*", "git reset *--hard*",
                        "git checkout*", "git restore*", "sudo*", "rm -*r*", "rm -*R*",
                        "*.env", "*.env.*"):
                self.assertIn(cmd, level)
            self.assertNotIn("rm *", level)                      # a single-file delete stays allowed

    def test_the_phone_is_off_limits(self):
        """Uninstalling an app or clearing its data deletes everything it has
        stored — the fix an agent reaches for when installDebug fails — so
        the job may do neither, in any of the forms it can be written in.
        Read here as plain globs; that the real binary matches them this
        way was measured with a shim `adb` (2026-12-24). The patterns need
        an `adb` (or Gradle) in the command, so `npm uninstall` and prose
        stay allowed."""
        import fnmatch
        phone = ("*adb*uninstall*", "*gradle*uninstall*", "*adb*shell*pm clear*",
                 "*adb*shell*package clear*", "*adb*shell*rm -*r*", "*adb*shell*rm -*R*",
                 "*adb*reboot*", "*adb*shutdown*", "*adb*shell*wipe*",
                 "*adb*shell*factory*reset*", "*adb*shell*FACTORY*RESET*")
        refused = ("adb uninstall com.x", "adb -s 1.2.3.4:5555 uninstall com.x",
                   "ANDROID_SERIAL=1.2.3.4:5555 adb uninstall com.x",
                   "/sdk/platform-tools/adb uninstall com.x",
                   "adb shell pm uninstall com.x", "adb shell cmd package uninstall com.x",
                   "adb shell pm clear com.x", 'adb shell "pm clear com.x"',
                   "adb shell cmd package clear com.x",
                   "adb shell rm -rf /sdcard/x", "adb shell 'cd /sdcard && rm -rf x'",
                   "./gradlew uninstallDebug", "./gradlew :app:uninstallAll",
                   "echo hi && adb uninstall com.x", "adb reboot", "adb reboot -p",
                   "adb shell svc power shutdown", "adb shell wipe data",
                   "adb shell am start -a android.intent.action.FACTORY_RESET")
        everyday = ("./gradlew installDebug", "./gradlew :app:assembleDebug",
                    "adb install -r app-debug.apk", "adb -s 1.2.3.4:5555 install -r app-debug.apk",
                    "adb devices", "adb logcat -d", "adb shell dumpsys package com.x",
                    "adb shell pm list packages", "npm uninstall left-pad",
                    "pip uninstall requests", "echo the swipe database is kept")
        for level in self.denied_shell():
            for cmd in phone:
                self.assertIn(cmd, level)
            hit = lambda cmd: [r for r in level if fnmatch.fnmatchcase(cmd, r)]
            for cmd in refused:
                self.assertTrue(hit(cmd), cmd)
            for cmd in everyday:
                self.assertEqual(hit(cmd), [], cmd)
            # the exception for `.env.example` must still have the last word
            self.assertEqual([r for r in level if r.startswith("*adb*")][-1], "*adb*shell*FACTORY*RESET*")
            self.assertEqual(level[-1], "*.env.*")

    def test_questions_are_denied_and_the_env_example_stays_readable(self):
        config = json.loads(runner.run_config("build"))
        for level in (config["permissions"], config["agents"]["build"]["permissions"]):
            self.assertIn({"action": "question", "resource": "*", "effect": "deny"}, level)
            # later rules win, so the exception must follow what it excepts
            for action in ("shell", "read"):
                res = [r for r in level if r["action"] == action]
                self.assertEqual([r["resource"] for r in res[-3:]], ["*.env", "*.env.*", "*.env.example"])
                self.assertEqual(res[-1]["effect"], "allow")

    def test_the_config_is_scoped_to_the_agent_actually_run(self):
        config = json.loads(runner.run_config("reviewer"))
        self.assertNotIn("build", config["agents"])
        self.assertIn("reviewer", config["agents"])

    def test_defaults_name_the_stock_agent_and_the_low_model(self):
        self.assertEqual(runner.AGENT, "build")
        self.assertEqual(runner.MODEL, "zai-coding-plan/glm-5.4-low")


class RunTraceTest(unittest.TestCase):
    def _feed(self, *events):
        trace = runner.RunTrace()
        changes = [trace.feed(json.dumps(e)) for e in events]
        return trace, changes

    def test_reply_is_the_text_after_the_last_tool_call(self):
        trace, changes = self._feed(
            {"type": "step_start", "sessionID": "ses_1", "part": {}},
            {"type": "text", "part": {"text": "Let me look."}},
            {"type": "tool_use", "part": {"id": "p1", "tool": "shell",
                                          "state": {"status": "pending", "input": {"command": "./gradlew test"}}}},
            {"type": "tool_use", "part": {"id": "p1", "tool": "shell",
                                          "state": {"status": "completed", "input": {"command": "./gradlew test"}}}},
            {"type": "text", "part": {"text": "**Result** — done."}},
            {"type": "step_finish", "part": {"reason": "stop"}},
        )
        self.assertEqual(trace.session, "ses_1")
        self.assertEqual(trace.tools, 1)                 # one call, two events
        self.assertEqual(trace.last, "shell ./gradlew test")
        self.assertEqual(trace.reply, "**Result** — done.")
        self.assertEqual(trace.reason, "stop")
        self.assertEqual(changes, [False, False, True, True, False, False])

    def test_erroring_tool_and_noise_are_survivable(self):
        trace, _ = self._feed(
            {"type": "tool_use", "part": {"id": "p1", "tool": "edit",
                                          "state": {"status": "error", "input": {"path": "a.kt"}}}},
        )
        trace.feed("this is not json")
        trace.feed("[1, 2, 3]")
        self.assertEqual(trace.tools, 1)
        self.assertEqual(trace.last, "edit a.kt ✗")
        self.assertEqual(trace.reply, "")                # nothing narrated yet

    def test_falls_back_to_the_last_text_when_a_tool_call_ends_the_run(self):
        trace, _ = self._feed(
            {"type": "text", "part": {"text": "Only narration."}},
            {"type": "tool_use", "part": {"id": "p1", "tool": "read",
                                          "state": {"status": "pending", "input": {"path": "a"}}}},
        )
        self.assertEqual(trace.reply, "Only narration.")


class RunOpencodeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        self.project = prompt.Project("tail", root / "proj", "")
        self.project.directory.mkdir()
        self.binary = root / "opencode"
        self.binary.write_text(FAKE_OPENCODE)
        self.binary.chmod(0o755)
        self.report = root / "report.json"
        self.env = {**os.environ, "FAKE_REPORT": str(self.report),
                    "OPENCODE_SESSION_ID": "ses_parent",
                    "OPENCODE_CONFIG_CONTENT": '{"permissions": [{"action": "shell", "resource": "*", "effect": "allow"}]}'}

    def tearDown(self):
        self.tmp.cleanup()

    def _run(self, timeout: float = 20.0, mode: str = "ok", **kw):
        saved = os.environ
        os.environ = {**self.env, "FAKE_MODE": mode}
        try:
            return runner.run_opencode(self.project, "build", "a title", "do the thing",
                                       timeout, binary=self.binary, **kw)
        finally:
            os.environ = saved

    def _argv(self):
        return json.loads(self.report.read_text())["argv"]

    def test_clean_run_returns_session_reply_and_progress(self):
        seen, children, sessions = [], [], []
        out = self._run(on_event=seen.append, set_child=children.append, on_session=sessions.append)
        self.assertEqual(out, {"session": "ses_fake123", "reply": "**Result** — fixed it.",
                               "error": None})
        self.assertEqual(seen[-1], {"tools": 1, "last": "read a.kt"})
        self.assertEqual(sessions, ["ses_fake123"])     # known from the first event, long before the end
        self.assertEqual(len(children), 2)               # the live process, then None

    def test_the_run_is_standalone_on_the_build_agent_with_the_low_model(self):
        self._run()
        argv = self._argv()
        for flag in ("--standalone", "--agent", "--model", "--auto", "--format"):
            self.assertIn(flag, argv)
        self.assertEqual(argv[argv.index("--agent") + 1], "build")
        self.assertEqual(argv[argv.index("--model") + 1], "zai-coding-plan/glm-5.4-low")
        self.assertEqual(argv[argv.index("--format") + 1], "json")
        self.assertEqual(argv[argv.index("--title") + 1], "a title")
        self.assertEqual(argv[-1], "do the thing")       # the prompt is the message

    def test_a_continued_session_keeps_its_title_and_id(self):
        out = self._run(session="ses_earlier")
        argv = self._argv()
        self.assertEqual(argv[argv.index("--session") + 1], "ses_earlier")
        self.assertNotIn("--title", argv)                # the title is the first job's
        self.assertEqual(out["session"], "ses_earlier")

    def test_the_rules_travel_in_the_child_environment_and_nothing_else_does(self):
        self._run()
        report = json.loads(self.report.read_text())
        self.assertEqual(report["opencode_env"], ["OPENCODE_CONFIG_CONTENT"])
        self.assertEqual(report["cwd"], str(self.project.directory))
        config = json.loads(report["config"])            # not the bridge's own, inherited one
        self.assertIn({"action": "shell", "resource": "git push *", "effect": "deny"},
                      config["permissions"])
        self.assertEqual(config["agents"]["build"]["permissions"], config["permissions"])

    def test_a_commit_run_carries_the_allow_list_and_is_asked_for_nothing(self):
        """The run that commits an approved job: its own rules, and no --auto —
        whatever they do not name is refused, not put to the user."""
        self._run(rules=runner.COMMIT_RULES, auto=False)
        argv = self._argv()
        self.assertNotIn("--auto", argv)
        for flag in ("--standalone", "--agent", "--model", "--format"):   # the rest is any other run
            self.assertIn(flag, argv)
        config = json.loads(json.loads(self.report.read_text())["config"])
        self.assertEqual(config["permissions"], runner.COMMIT_RULES)       # at the top level, subagents included
        self.assertEqual(config["agents"]["build"]["permissions"], runner.COMMIT_RULES)
        self.assertNotIn({"action": "shell", "resource": "git stash*", "effect": "deny"}, config["permissions"])

    def test_nonzero_exit_reports_code_and_stderr(self):
        out = self._run(mode="fail")
        self.assertIn("code 2", out["error"])
        self.assertIn("agent not found", out["error"])

    def test_timeout_stops_the_session_and_does_not_stall(self):
        children = []
        started = time.monotonic()
        out = self._run(timeout=1.0, mode="hang", set_child=children.append)
        self.assertLess(time.monotonic() - started, runner.TERMINATE_GRACE_SEC + 5)
        self.assertIn("timed out", out["error"])
        self.assertIsNotNone(children[0].poll())         # the child was really stopped

    def test_stopping_a_run_takes_its_child_processes_too(self):
        """A standalone run spawns its own server; killing only the CLI
        could leave that — or a build the agent started — running."""
        self._run(timeout=1.0, mode="tree")
        grandchild = int(Path(str(self.report) + ".pid").read_text())
        deadline = time.monotonic() + 5
        while time.monotonic() < deadline:
            if subprocess.run(["kill", "-0", str(grandchild)], capture_output=True).returncode != 0:
                break
            time.sleep(0.05)
        self.assertNotEqual(subprocess.run(["kill", "-0", str(grandchild)], capture_output=True).returncode, 0)

    def test_a_leftover_pipe_holder_does_not_stall_a_finished_job(self):
        saved = runner.PIPE_GRACE_SEC
        runner.PIPE_GRACE_SEC = 1
        try:
            started = time.monotonic()
            out = self._run(mode="pipe-holder")
        finally:
            runner.PIPE_GRACE_SEC = saved
        self.assertLess(time.monotonic() - started, 10)
        self.assertIsNone(out["error"])
        self.assertEqual(out["reply"], "**Result** — fixed it.")

    def test_missing_binary_is_an_error_not_an_exception(self):
        out = runner.run_opencode(self.project, "build", "t", "p", 5,
                                  binary=self.binary / "nope")
        self.assertIn("could not start", out["error"])


if __name__ == "__main__":
    unittest.main()
