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

import base64 as _b64
import json
import logging
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

log = logging.getLogger(__name__)

MAX_NOTES = 50               # per job; anything beyond is announced in a synthetic note
MAX_NOTE_CHARS = 4000
MAX_FOLLOWUP_CHARS = 4000
MAX_IMAGES = 6               # per note or follow-up
MAX_IMAGE_B64 = 12_000_000   # one image as sent (a phone screenshot, shrunk, is a few hundred KB)

IMAGE_HELP = ("Images from the phone — screenshots the user took to show you something. "
              "Look at each of them with your read tool before you decide anything: it shows images.")

APPROVAL_TYPE = "APPROVAL"   # noteType of the note filed with an approval (it is optional)
JOB_ASKED_CHARS = 700        # per job, in the prompt of the run that commits it
JOB_DONE_CHARS = 1500
COMMIT_FILE_LINES = 120      # staged files named in that prompt; the rest it reads from git

# The bridge's own commands a job is told about (absolute: a job's working
# directory is its project, not the bridge). dev_deploy.py installs what the
# phone missed; bridge_restart.py restarts the bridge once no job is running.
DEPLOY_CLI = Path(__file__).with_name("dev_deploy.py")
RESTART_CLI = Path(__file__).with_name("bridge_restart.py")

# The definition of done for any Android app: change, test, then put the
# build on the phone. A project can replace it in the registry file.
# `{deploy_cli}` and `{project}` are filled in when a project is loaded.
DEFAULT_DONE = """\
- Fix or implement every note above. For a NOTE that only asks a question or
  records something, answer it in your final summary instead of changing code.
- If you changed no files, stop here: no build, no install — just the summary.
- Run the unit tests that cover what you touched and make sure the project
  compiles.
- Deploy LAST: run `./gradlew installDebug` so the build lands on the phone
  (it is attached over wireless adb). If the project builds more than one
  app, install the one the phone runs (see Context).
- If the phone is not on adb (`adb devices` lists nothing, or `offline`), or
  the install fails or drops part-way: do not retry in a loop. Run
  `./gradlew assembleDebug` so the build is known to work, then hand the
  install to the bridge: `python3 {deploy_cli} queue {project}`. It installs
  the build by itself once the phone is back (it checks on its own as well,
  so nothing is lost if this is forgotten). In your summary say that the
  install is queued, not done."""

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
  changes in the working tree. When this run ends, the bridge commits what
  you changed — on the laptop, nothing pushed — and a follow-up amends that
  commit; it is not yours to do.
- Some commands are denied to unattended jobs (committing and pushing,
  anything that could discard uncommitted work, `sudo`, reading `.env`
  files, and on the phone: uninstalling an app, clearing its data, or
  deleting files on it recursively). When one is refused, do not work around
  it — finish what you can and report it under "Needs attention".
- The bridge's own code (`tail_bridge/` in the Tail checkout) is not live
  until the bridge restarts, and this job runs inside it. Do not restart it
  by hand or with a script of your own: run `python3 {restart_cli} restart
  "what changed"` and the bridge restarts itself once no job is queued or
  running (this one included). In your summary say the restart is pending.
- Check your own work before you finish: compile, run the tests that cover
  what you touched, and re-read your diff.
- Do the "Definition of done" steps at the end. They are not optional.

## Final message

It is read on a phone, so keep it under about 150 words and plain:

1. **Result** - what was wrong and what you changed (file names, no pasted code).
2. **Build / deploy** - what you ran and whether it succeeded; if not, why.
3. **Needs attention** - assumptions, follow-ups, anything skipped or refused. Omit when there is none.
"""


def with_tools(text: str, project: str = "") -> str:
    """A prompt text with the bridge's commands and the project's name in
    place of their placeholders. A hand-written definition of done with
    other braces is left alone."""
    for name, value in (("{deploy_cli}", DEPLOY_CLI), ("{restart_cli}", RESTART_CLI), ("{project}", project)):
        text = text.replace(name, str(value))
    return text


def default_done(project: str = "") -> str:
    """The definition of done a project gets when its entry has none."""
    return with_tools(DEFAULT_DONE, project)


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
        return {"tail": Project("tail", root, default_done("tail"), ("com.example.tail",))}
    try:
        data = json.loads(raw)
        projects = {}
        for name, cfg in data.items():
            if not isinstance(cfg, dict) or not cfg.get("dir"):
                continue
            # its own definition of done, or the default with this project's name in it
            done = str(cfg.get("done") or "").strip() or DEFAULT_DONE
            projects[name] = Project(name, Path(str(cfg["dir"])), with_tools(done, name),
                                     tuple(str(p) for p in cfg.get("packages") or []),
                                     track=str(cfg.get("track") or "").strip())
        return projects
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
        if isinstance(item.get("images"), list):      # still base64 here: saved, and replaced by paths, in DevJobs
            note["images"] = item["images"]
        notes.append(note)
    if len(notes) > MAX_NOTES:
        dropped = len(notes) - (MAX_NOTES - 1)
        notes = notes[:MAX_NOTES - 1] + [{"noteType": "NOTE", "noteText": (
            f"{dropped} more note(s) were dropped — the limit is {MAX_NOTES} per job. "
            "Tell the user to resubmit them in smaller batches.")}]
    return notes


IMAGE_MAGICS = (b"\xff\xd8\xff", b"\x89PNG\r\n\x1a\n", b"GIF8", b"RIFF")


def clean_images(raw: Any) -> List[Tuple[str, bytes]]:
    """The pictures sent beside a note or a follow-up — the phone's
    ``[{"name": …, "data": <base64>}]`` — as ``(name, bytes)``, bounded.

    Only what decodes to base64 and starts like a JPEG, PNG, GIF or WebP is
    taken: what lands on the machine must be an image and nothing else. A
    ValueError, with the reason, when there is one at all and none is usable.
    """
    images: List[Tuple[str, bytes]] = []
    for item in raw if isinstance(raw, list) else []:
        if not isinstance(item, dict):
            continue
        try:
            data = _b64.b64decode(str(item.get("data") or ""), validate=True)
        except (ValueError, TypeError):
            continue
        if not data or len(data) > MAX_IMAGE_B64 * 3 // 4 or not data.startswith(IMAGE_MAGICS):
            continue
        if data.startswith(b"RIFF") and data[8:12] not in (b"WEBP",):
            continue
        images.append((_image_name(item.get("name"), len(images) + 1), data))
        if len(images) >= MAX_IMAGES:
            break
    if images:
        return images
    sent = [item for item in (raw if isinstance(raw, list) else []) if isinstance(item, dict)]
    if sent:
        raise ValueError("the attached picture(s) could not be read — each is "
                         "{\"name\", \"data\": base64 JPEG, PNG, GIF or WebP}")
    return []


def _image_name(raw: Any, index: int) -> str:
    """A file name to save a picture under: letters, digits and a few marks of what the
    phone sent it as, and always an extension the image viewer guesses from."""
    name = "".join(ch if ch.isalnum() or ch in " .-_" else "_" for ch in str(raw or ""))[:60].strip(" .")
    found = re.search(r"\.(jpe?g|png|gif|webp)$", name, re.IGNORECASE)     # the extension, if it is an image's
    stem = (name[:found.start()] if found else name).rstrip(" .") or f"image-{index}"
    ext = found.group(1).lower() if found else "jpg"
    return stem[:60] + "." + {"jpeg": "jpg"}.get(ext, ext)


def image_block(note: dict) -> List[str]:
    """The lines of a prompt that point the agent at a note's saved pictures. Empty
    for a note with none (every job filed before there were any)."""
    raw = note.get("images")
    paths = [p for p in raw if isinstance(p, str)] if isinstance(raw, list) else []
    if not paths:
        return []
    return ["", IMAGE_HELP] + [f"- `{p}`" for p in paths]


def follow_text(note: dict) -> str:
    """A follow-up's words with its pictures' paths after them, as the run that
    continues the job's session is given them."""
    return (note.get("noteText") or "") + "".join(image_block(note))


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
    return "\n".join(parts + image_block(note))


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


def commit_title(title: str) -> str:
    """The job that commits a finished job's work as it is (dev_autocommit.py)."""
    return "Commit: " + " ".join(title.split())[:70]


def _clip(text: Any, limit: int) -> str:
    text = " ".join(str(text or "").split())
    return text if len(text) <= limit else text[:limit - 1].rstrip() + "…"


# The run that commits an approved job has nothing but reading and two git
# commands (dev_job_runner.COMMIT_RULES). The message is its one piece of
# judgement, so it is told how the command must be built: measured against
# the real binary (2026-12-23), a message in double quotes goes through a
# shell — a `$` in it is expanded, a backtick makes the command refused —
# while `;`, `&&`, `|`, parentheses and apostrophes pass as written.
# Every commit run's rules are checked command by command, a pipe included
# (dev_job_runner.COMMIT_RULES): only `head`, `tail` and `wc` may follow a
# `|`. A run that takes a refused read for a reason to stop commits nothing
# — one did, on 2026-12-25, over three `git diff … | head`.
READ_NOTE = """\
A command in a pipe is checked on its own: after a `|`, only `head`, `tail`
and `wc` are allowed. If a command is refused, do not try it another way —
with one exception: a refused read (a `git … | something` that was cut
short) is no reason to stop; read with the plain command, without the pipe.
"""

COMMIT_RUN = """\
## What this run is

The user approved this work from the phone. The Tail Bridge has already
done the deciding: exactly the approved changes are staged ("Changes to be
committed" in `git status`), and nothing else in the checkout may go into
the commit. Your part is to write the commit message, commit, and push.

You may read (git status / diff / log / show, and files) and run two
commands: `git commit` and `git push`. Everything else is refused —
staging, unstaging or editing a file, `--amend`, `-a`, a forced push, and
questions. 

{READ_NOTE}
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
unstaging or editing a file, `--amend`, `-a`, and questions. 

{READ_NOTE}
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

# The runs that commit a finished job's work as it is, or fold a follow-up
# into the commit before it (dev_autocommit.py). No approval was asked for,
# and nothing is pushed: the commit stays on the machine until the user
# pushes it.
COMMIT_RUN_LOCAL = """\
## What this run is

The job is finished, and its work is committed as it is, without waiting to
be approved: the Tail Bridge has already staged exactly the job's changes
("Changes to be committed" in `git status`), and nothing else in the
checkout may go into the commit. Your part is to write the commit message
and commit. Nothing is pushed — the commit stays on this machine until the
user pushes it.

You may read (git status / diff / log / show, and files) and run one
command: `git commit`. Everything else is refused — pushing, staging,
unstaging or editing a file, `--amend`, `-a`, and questions. 

{READ_NOTE}
"""

COMMIT_RUN_AMEND = """\
## What this run is

A follow-up changed the work of an earlier job, and the two belong in one
commit: as if the follow-up had been part of the job from the start. That
commit — `{sha}` "{subject}" — is the branch's tip, it is on no remote, and
the follow-up's changes are staged on top of it ("Changes to be committed"
in `git status`); the Tail Bridge staged exactly those, and nothing else in
the checkout may go into the commit. Your part is to bring the commit's
message up to date and amend the commit with them. Nothing is pushed.

You may read (git status / diff / log / show, and files) and run one
command: `git commit --amend`, carrying its message:
`git commit --amend -m "<subject>" -m "<body>"`. Refused: `--no-edit`, an
editor, `-a`, a push, staging, unstaging or editing a file, and questions.

{READ_NOTE}
"""

COMMIT_REPLY_LOCAL = """\
## Final message

One line, nothing else: the commit (`<short sha> <subject>`, or "no
commit" with git's reason). Say nothing about pushing: nothing is pushed.
"""

AMEND_MESSAGE = """\
## The commit message

- See the commit as it will be: `git log -1 --format=%B` is its message
  now, and `git diff --cached HEAD~1` is everything it changes, the
  follow-up's work with it (`git diff --cached` alone is only the
  follow-up's part).
- Keep what is still true of the subject and the body, and change what the
  follow-up changed: the result reads as one piece of work, with no mention
  of a follow-up, a round, a phone, notes, approvals or the bridge.
- Follow this repository's own style, as its recent history shows it
  (`git log --oneline -15`, and `git log -3 --format=%B` for the bodies).
- Build the command as `git commit --amend -m "<subject>" -m "<body>"`.
  Inside the double quotes use plain text only — no `$`, no backticks, no
  double quotes and no backslashes: a `$` or a backtick would be changed by
  the shell, so the command is refused when it has one.
"""

COMMIT_REPLY_AMEND = """\
## Final message

One line, nothing else: the commit as it is now (`<short sha> <subject>`,
or "not amended" with git's reason). Say nothing about pushing: nothing is
pushed.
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
                  pushed_by_bridge: bool = False, local_only: bool = False) -> str:
    """What the run that commits an approved job receives: what is staged and
    why, how to write the message and build the command, where to push — and
    that it can do nothing else. With nothing left to stage it is a push
    only, of commits that were made some other way.

    With [pushed_by_bridge] (a checkout that follows a branch, where the
    bridge lands the commit — dev_host.land) the run only commits, and is
    not offered a push. With [local_only] (a finished job committing its own
    work, dev_autocommit.py) nothing pushes at all.
    """
    to_commit = bool(plan.get("pending"))
    if local_only:
        steps: List[str] = []
        lines = [
            f"A job on `{project.name}`, filed from the Tail dev popup on the phone, has finished, "
            "and this run commits its work. Nothing is pushed.",
            "",
            COMMIT_RUN_LOCAL.format(READ_NOTE=READ_NOTE),
        ]
        if to_commit:
            lines += [COMMIT_MESSAGE] + _staged_block(plan["files"])
            steps.append("Commit the staged files with the message you wrote (the command form above).")
        lines += _covered_block(covered)
        if note:
            lines += ["## The note with it", note, ""]
        lines += ["## Steps", ""] + [f"{i}. {step}" for i, step in enumerate(steps, 1)]
        return "\n".join(lines + ["", COMMIT_REPLY_LOCAL])
    push = _push_step(plan)
    lines = [
        f"The user approved work on `{project.name}` from the Tail dev bubble on the phone, "
        "and this run finishes it: " + ("the commit, then the push." if to_commit and not pushed_by_bridge
                                         else "the commit." if to_commit
                                         else "the push of commits that are already made."),
        "",
        (COMMIT_RUN_NO_PUSH if pushed_by_bridge else COMMIT_RUN).format(READ_NOTE=READ_NOTE),
    ]
    steps = []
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


def amend_prompt(project: Project, covered: List[dict], plan: dict, sha: str, subject: Optional[str]) -> str:
    """What the run that folds a follow-up into the commit before it receives
    (dev_autocommit.py): which commit, what is staged on top of it, how the
    message is brought up to date — and that it can do nothing else."""
    lines = [
        f"A follow-up on `{project.name}`, filed from the Tail dev popup on the phone, has finished, "
        "and this run folds its work into the commit of the round before it.",
        "",
        COMMIT_RUN_AMEND.format(sha=sha, subject=subject or "", READ_NOTE=READ_NOTE),
        "",
        AMEND_MESSAGE,
    ]
    lines += _staged_block(plan["files"])
    lines += _covered_block(covered)
    lines += ["## Steps", "",
              "1. Amend the commit with the staged files and the message you brought up to date.",
              "",
              COMMIT_REPLY_AMEND]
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
        with_tools(UNATTENDED),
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
        with_tools(UNATTENDED),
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
