#!/usr/bin/env python3
"""What the dev bubble's notes become: the prompt handed to OpenCode, and
the project record the registry is made of. Pure functions — no I/O.

The jobs run the stock ``build`` agent, so everything that makes a run
"unattended" — never ask, never commit, the phone-sized final message — is
written here, into the prompt, instead of into a custom agent definition.

The note shape is the one the phone has always written (``noteType``,
``noteText``, ``sourceFile``, …); see ``data/debug/DevItem.kt``. A note
from one of the user's other apps carries no ``sourceFile`` — Tail cannot
know another app's source — but the activity the user was on, which is
often enough to find the screen.
"""

from __future__ import annotations

import json
import logging
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

log = logging.getLogger(__name__)

MAX_NOTES = 50               # per job; anything beyond is announced in a synthetic note
MAX_NOTE_CHARS = 4000
MAX_FOLLOWUP_CHARS = 4000

APPROVAL_TYPE = "APPROVAL"   # noteType of the note filed with an approval (it is optional)
JOB_ASKED_CHARS = 700        # per job, in the prompt of the run that commits it
JOB_DONE_CHARS = 1500
COMMIT_FILE_LINES = 120      # staged files named in that prompt; the rest it reads from git

# The definition of done for any Android app: change, test, then put the
# build on the phone. A project can replace it in the registry file.
DEFAULT_DONE = """\
- Fix or implement every note above. For a NOTE that only asks a question or
  records something, answer it in your final summary instead of changing code.
- If you changed no files, stop here: no build, no install — just the summary.
- Run the unit tests that cover what you touched and make sure the project
  compiles.
- Deploy LAST: run `./gradlew installDebug` so the build lands on the phone
  (it is attached over wireless adb). If the project builds more than one
  app, install the one the phone runs (see Context). If `adb devices` lists
  nothing, run `./gradlew assembleDebug` instead and say in your summary that
  the APK is built but not installed."""

UNATTENDED = """\
## Running unattended

You are running unattended: this job was filed from a phone and started
headlessly by the Tail Bridge. Nobody is at the keyboard, nothing can be
approved or answered while you work, and the only thing the user will read is
your final message, on a phone.

- You cannot ask questions. When something is ambiguous, choose the most
  reasonable interpretation, proceed, and list the assumption under "Needs
  attention" in the final summary.
- Work directly in the current checkout, on top of whatever is uncommitted
  there. Do not commit, push, stash, reset or switch branches: leave the
  changes in the working tree. The user reviews them on the phone and
  approves them there, and only that approval commits and pushes.
- Some commands are denied to unattended jobs (committing and pushing,
  anything that could discard uncommitted work, `sudo`, reading `.env`
  files, and on the phone: uninstalling an app, clearing its data, or
  deleting files on it recursively). When one is refused, do not work around
  it — finish what you can and report it under "Needs attention".
- Check your own work before you finish: compile, run the tests that cover
  what you touched, and re-read your diff.
- Do the "Definition of done" steps at the end. They are not optional.

## Final message

It is read on a phone, so keep it under about 150 words and plain:

1. **Result** - what was wrong and what you changed (file names, no pasted code).
2. **Build / deploy** - what you ran and whether it succeeded; if not, why.
3. **Needs attention** - assumptions, follow-ups, anything skipped or refused. Omit when there is none.
"""


@dataclass(frozen=True)
class Project:
    name: str
    directory: Path
    done: str            # "definition of done" appended to every job prompt
    packages: Tuple[str, ...] = ()   # Android apps whose dev bubble leads here
    # `remote/branch` this checkout follows — a clone on an always-on server.
    # Before a job it is moved forward to it, when nothing is uncommitted
    # there (dev_host.py). Empty: the user's own checkout, left where it is.
    track: str = ""


def load_projects(raw: Optional[str] = None) -> Dict[str, Project]:
    """The projects this host can run jobs for.

    ``raw`` is ``{"name": {"dir": "...", "done": "...", "packages": [...],
    "track": "origin/main"}}`` — the shape of ``DEV_PROJECTS_JSON`` and of
    the registry file alike (``track`` is optional).
    Without it, only Tail is registered, linked to Tail's own package.
    Malformed JSON is logged and yields no projects rather than taking the
    whole bridge down at import — the endpoint then answers 503.
    """
    if not raw:
        root = Path.home() / "AndroidStudioProjects" / "tail"
        return {"tail": Project("tail", root, DEFAULT_DONE, ("com.example.tail",))}
    try:
        data = json.loads(raw)
        return {
            name: Project(name, Path(str(cfg.get("dir", ""))), str(cfg.get("done", "")),
                          tuple(str(p) for p in cfg.get("packages") or []),
                          track=str(cfg.get("track") or "").strip())
            for name, cfg in data.items()
            if isinstance(cfg, dict) and cfg.get("dir")
        }
    except (ValueError, AttributeError, TypeError) as exc:
        log.error("the project registry is unusable (%s) — no dev projects registered", exc)
        return {}


def clean_notes(raw: Any) -> List[dict]:
    """Keep the usable notes, bounded, in order: a dict with a non-blank text."""
    notes: List[dict] = []
    for item in raw if isinstance(raw, list) else []:
        if not isinstance(item, dict):
            continue
        text = str(item.get("noteText") or "").strip()
        if not text:
            continue
        note = {k: item[k] for k in ("id", "timestamp", "screenRoute", "screenLabel",
                                     "sourceFile", "sourceFunctions", "noteType")
                if item.get(k)}
        note["noteText"] = text[:MAX_NOTE_CHARS]
        notes.append(note)
    if len(notes) > MAX_NOTES:
        dropped = len(notes) - (MAX_NOTES - 1)
        notes = notes[:MAX_NOTES - 1] + [{"noteType": "NOTE", "noteText": (
            f"{dropped} more note(s) were dropped — the limit is {MAX_NOTES} per job. "
            "Tell the user to resubmit them in smaller batches.")}]
    return notes


def clean_followup(raw: Any) -> str:
    """A follow-up message: stripped, blank runs collapsed, bounded; a
    ValueError when it is not text or there is nothing to send."""
    if not isinstance(raw, str):
        raise ValueError("the follow-up message must be a string")
    lines = [line.rstrip() for line in raw.replace("\r\n", "\n").split("\n")]
    while lines and not lines[0]:
        lines.pop(0)
    while lines and not lines[-1]:
        lines.pop()
    if lines:                                 # trim the message, not the code blocks in it
        lines[0] = lines[0].lstrip()
    text: List[str] = []
    for line in lines:
        if not line and text and not text[-1]:
            continue                      # at most one blank line in a row
        text.append(line)
    body = "\n".join(text)
    if not body.strip():
        raise ValueError("the follow-up message is empty")
    return body[:MAX_FOLLOWUP_CHARS]


def format_note(note: dict) -> str:
    """One note with its location hints — the shape the old watcher used.

    A note from an unmapped screen carries ``sourceFile == "Unknown"``; that
    line is dropped rather than sent as a misleading hint.
    """
    parts = [f"[{note.get('noteType') or 'NOTE'}] {note.get('noteText', '')}"]
    source = str(note.get("sourceFile") or "")
    if source and source.lower() != "unknown":
        location = f"Location: {source}"
        if note.get("sourceFunctions"):
            location += f" → {note['sourceFunctions']}"
        parts.append(location)
    label = str(note.get("screenLabel") or "")
    route = str(note.get("screenRoute") or "")
    if label or route:
        screen = f"Screen: {label or route}"
        if route and route.lower() != label.lower():
            screen += f" ({route})"
        parts.append(screen)
    if note.get("timestamp"):
        parts.append(f"Reported: {note['timestamp']}")
    if note.get("added"):
        parts.append(f"Added before the job started: {note['added']}")
    return "\n".join(parts)


def job_title(notes: List[dict]) -> str:
    """The session title: the first note, or a count when notes are batched."""
    first = " ".join(str(notes[0].get("noteText") or "").split())
    head = f"[{notes[0].get('noteType') or 'NOTE'}] {first[:70]}"
    return head if len(notes) == 1 else f"{len(notes)} dev notes: {head}"


def followup_title(text: str) -> str:
    """A follow-up job in the history: its first line, marked as a reply."""
    return "↳ " + " ".join(text.split())[:70]


def approve_title(title: str) -> str:
    """The job that commits and pushes an approved job's work, in the history
    and the TUI's session list: what it does, and to which job."""
    return "Commit and push approved work: " + " ".join(title.split())[:70]


def _clip(text: Any, limit: int) -> str:
    text = " ".join(str(text or "").split())
    return text if len(text) <= limit else text[:limit - 1].rstrip() + "…"


# The run that commits an approved job has nothing but reading and two git
# commands (dev_job_runner.COMMIT_RULES). The message is its one piece of
# judgement, so it is told how the command must be built: measured against
# the real binary (2026-12-23), a message in double quotes goes through a
# shell — a `$` in it is expanded, a backtick makes the command refused —
# while `;`, `&&`, `|`, parentheses and apostrophes pass as written.
COMMIT_RUN = """\
## What this run is

The user approved this work from the phone. The Tail Bridge has already
done the deciding: exactly the approved changes are staged ("Changes to be
committed" in `git status`), and nothing else in the checkout may go into
the commit. Your part is to write the commit message, commit, and push.

You may read (git status / diff / log / show, and files) and run two
commands: `git commit` and `git push`. Everything else is refused —
staging, unstaging or editing a file, `--amend`, `-a`, a forced push, and
questions. If a command is refused, do not try it another way: stop and
report what was refused.
"""

# The same run where the bridge pushes (a checkout that follows a branch of
# its remote — dev_host.land): the commit is its whole part.
COMMIT_RUN_NO_PUSH = """\
## What this run is

The user approved this work from the phone. The Tail Bridge has already
done the deciding: exactly the approved changes are staged ("Changes to be
committed" in `git status`), and nothing else in the checkout may go into
the commit. Your part is to write the commit message and commit. The Tail
Bridge pushes: this checkout follows a branch of its remote, and the commit
may have to be moved onto a newer tip first.

You may read (git status / diff / log / show, and files) and run one
command: `git commit`. Everything else is refused — pushing, staging,
unstaging or editing a file, `--amend`, `-a`, and questions. If a command
is refused, do not try it another way: stop and report what was refused.
"""

COMMIT_MESSAGE = """\
## The commit message

- See the change first: `git status`, `git diff --cached --stat`, and
  `git diff --cached` where you need the detail.
- Write it in this repository's own style, as its recent history shows it
  (`git log --oneline -15`, and `git log -3 --format=%B` for the bodies):
  the same form of subject line, about the same length, a body when the
  recent commits have one.
- Say what the change does in the code and why. It is an ordinary commit:
  no mention of phones, notes, jobs, approvals or the bridge, and no
  trailers.
- Build the command as `git commit -m "<subject>" -m "<body>"`. Inside the
  double quotes use plain text only — no `$`, no backticks, no double
  quotes and no backslashes. A `$` or a backtick would be changed by the
  shell, so the command is refused when it has one: write the words out
  instead (for example `HOME`, not `$HOME`).
"""

COMMIT_REPLY = """\
## Final message

Two lines, nothing else: the commit (`<short sha> <subject>`, or "no
commit" with git's reason), and the push (`pushed to <upstream>`, or "not
pushed" with git's reason).
"""

COMMIT_REPLY_NO_PUSH = """\
## Final message

One line, nothing else: the commit (`<short sha> <subject>`, or "no
commit" with git's reason). Say nothing about pushing: that is not this
run's to do.
"""


def _push_step(plan: dict) -> str:
    """How the approved work reaches the remote, in the terms git needs."""
    branch, upstream, remote = plan.get("branch"), plan.get("upstream"), plan.get("remote")
    if upstream:
        return f"`git push` — with no arguments: it pushes `{branch}` to its upstream, `{upstream}`."
    if remote and branch:
        return (f"`git push -u {remote} {branch}` — the branch has no upstream yet, "
                "and this push sets it.")
    return "Nothing: this repository has no remote, so there is nothing to push."


def _covered_block(covered: List[dict]) -> List[str]:
    lines: List[str] = ["## What was asked, and what was done", ""]
    for i, job in enumerate(covered, 1):
        asked = "; ".join(str(n.get("noteText") or "") for n in (job.get("notes") or [])[:5])
        done = job.get("reply") or job.get("error") or "(it ended without a message)"
        lines += [f"### {i}. {_clip(job.get('title'), 160)}",
                  f"- Asked: {_clip(asked, JOB_ASKED_CHARS)}",
                  f"- Done: {_clip(done, JOB_DONE_CHARS)}", ""]
    return lines


def _staged_block(files: List[dict]) -> List[str]:
    """The staged files as the prompt names them: a status letter and a path."""
    lines = [f"## Staged files ({len(files)})", ""]
    for entry in files[:COMMIT_FILE_LINES]:
        plus = f"+{entry['add']}" if entry.get("add") else ""
        minus = f"-{entry['del']}" if entry.get("del") else ""
        count = " (" + " ".join(c for c in (plus, minus) if c) + ")" if (plus or minus) else ""
        lines.append(f"- [{entry.get('status')}] `{entry['path']}`{count}")
    if len(files) > COMMIT_FILE_LINES:
        lines.append(f"- … and {len(files) - COMMIT_FILE_LINES} more, all staged — `git status` lists them")
    return lines + [""]


def commit_prompt(project: Project, covered: List[dict], plan: dict, note: str = "",
                  pushed_by_bridge: bool = False) -> str:
    """What the run that commits an approved job receives: what is staged and
    why, how to write the message and build the command, where to push — and
    that it can do nothing else. With nothing left to stage it is a push
    only, of commits that were made some other way.

    With [pushed_by_bridge] (a checkout that follows a branch, where the
    bridge lands the commit — dev_host.land) the run only commits, and is
    not offered a push.
    """
    to_commit = bool(plan.get("pending"))
    push = _push_step(plan)
    lines = [
        f"The user approved work on `{project.name}` from the Tail dev bubble on the phone, "
        "and this run finishes it: " + ("the commit, then the push." if to_commit and not pushed_by_bridge
                                         else "the commit." if to_commit
                                         else "the push of commits that are already made."),
        "",
        COMMIT_RUN_NO_PUSH if pushed_by_bridge else COMMIT_RUN,
    ]
    steps: List[str] = []
    if to_commit:
        lines += [COMMIT_MESSAGE] + _staged_block(plan["files"])
        steps.append("Commit the staged files with the message you wrote (the command form above).")
    lines += _covered_block(covered)
    if note:
        lines += ["## The user's note with the approval", note, ""]
    if not pushed_by_bridge:
        steps.append(f"Push: {push}")
    lines += ["## Steps", ""] + [f"{i}. {step}" for i, step in enumerate(steps, 1)]
    lines += ["", COMMIT_REPLY_NO_PUSH if pushed_by_bridge else COMMIT_REPLY]
    return "\n".join(lines)


def _notes_block(notes: List[dict]) -> List[str]:
    lines: List[str] = []
    for i, note in enumerate(notes, 1):
        lines += [f"--- Issue {i} (id: {note.get('id', 'unknown')}) ---",
                  format_note(note), ""]
    return lines


def _context(project: Project, meta: dict) -> List[str]:
    lines = ["## Context", f"- Filed: {meta['filed']}"]
    app = " ".join(str(x) for x in (meta.get("app_package"), meta.get("app_version")) if x)
    if app:
        lines.append(f"- App on the phone: {app}")
    return lines + [f"- Checkout: `{project.directory}`"]


def build_prompt(project: Project, notes: List[dict], meta: dict) -> str:
    """The whole message OpenCode receives for a new job: how to behave
    unattended, what was asked, and the project's definition of done."""
    lines = [
        f"Job from the Tail dev bubble on the phone: {len(notes)} note(s) about "
        f"`{project.name}`, filed unattended.",
        "",
        UNATTENDED,
        "## Notes",
        "",
    ]
    lines += _notes_block(notes)
    lines += [
        "(Location and Screen lines are hints from the phone and may be stale —",
        "search before you edit. A Screen line naming an Android activity class is",
        "the screen the user was on when the note was written.)",
        "",
    ]
    lines += _context(project, meta)
    lines += ["", "## Definition of done", project.done, ""]
    return "\n".join(lines)


def followup_prompt(project: Project, text: str, meta: dict) -> str:
    """A follow-up that continues the job's session: the agent still has the
    whole earlier conversation, so this only restates what must not change."""
    lines = [
        "Follow-up from the phone: the user read your last summary and replied.",
        "",
        "You are still running unattended — nobody can answer questions and nothing",
        "can be approved — and the same rules as before apply: no commits, pushes,",
        "stashes or branch switches; leave the changes in the working tree; when a",
        "command is refused, do not work around it but report it.",
        "",
        "Do what the follow-up asks. The same final-message format applies (Result /",
        "Build-deploy / Needs attention, under about 150 words), and so does the",
        "definition of done:",
        "",
        project.done,
        "",
        "## Follow-up",
        f"- Sent: {meta['filed']}",
        "",
        text,
        "",
    ]
    return "\n".join(lines)


def restart_prompt(project: Project, parent: dict, text: str, meta: dict) -> str:
    """A follow-up that could not continue the earlier session (the run left
    none to continue): a new session, given everything it needs to know."""
    notes = parent.get("notes") or []
    outcome = parent.get("reply") or parent.get("error") or "(it ended without a message)"
    lines = [
        f"Job from the Tail dev bubble on the phone: a follow-up to an earlier job "
        f"about `{project.name}`, filed unattended. You do not have that earlier "
        f"conversation — it could not be continued — so everything from it is below.",
        "",
        UNATTENDED,
        "## Earlier request",
        "",
    ]
    lines += _notes_block(notes)
    lines += [
        f"## How it ended",
        f"The earlier run ended as `{parent.get('state')}`. Its final message was:",
        "",
        outcome,
        "",
        "## Follow-up",
        f"- Sent: {meta['filed']}",
        "",
        text,
        "",
    ]
    lines += _context(project, meta)
    lines += ["", "## Definition of done", project.done, ""]
    return "\n".join(lines)
