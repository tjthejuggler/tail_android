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
  changes in the working tree for the user to review.
- Some commands are denied to unattended jobs (pushing, anything that could
  discard uncommitted work, `sudo`, reading `.env` files). When one is
  refused, do not work around it — finish what you can and report it under
  "Needs attention".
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


def load_projects(raw: Optional[str] = None) -> Dict[str, Project]:
    """The projects this host can run jobs for.

    ``raw`` is ``{"name": {"dir": "...", "done": "...", "packages": [...]}}``
    — the shape of ``DEV_PROJECTS_JSON`` and of the registry file alike.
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
                          tuple(str(p) for p in cfg.get("packages") or []))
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
