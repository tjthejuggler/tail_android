#!/usr/bin/env python3
"""Running one OpenCode session headlessly and reading its output.

``opencode run --format json`` prints newline-delimited events — the same ones
the TUI consumes — and exits when the agent stops::

    {"type":"step_start", "sessionID":"ses_…", "part":{…}}
    {"type":"text",       "sessionID":"ses_…", "part":{"type":"text","text":"…"}}
    {"type":"tool_use",   "sessionID":"ses_…", "part":{"tool":"shell","state":{…}}}
    {"type":"step_finish","sessionID":"ses_…", "part":{"reason":"stop",…}}

Each run is ``--standalone``: it starts a private server for this one run
instead of joining the shared background service the TUI uses. That is what
makes [run_config] apply — a server evaluates permissions from its own
configuration, so rules handed to a mere client of the shared service are
silently ignored (measured 2026-12-22). The session is still written to the
common store, so it shows up in the TUI's session list and can be continued
there by id. Auth, providers and agent definitions are the user's own.
"""

from __future__ import annotations

import json
import os
import queue
import signal
import subprocess
import threading
import time
from collections import deque
from pathlib import Path
from typing import Callable, List, Optional

OPENCODE_BIN = Path(os.environ.get(
    "OPENCODE_BIN", str(Path.home() / ".opencode" / "bin" / "opencode")))
AGENT = os.environ.get("DEV_AGENT", "build")
MODEL = os.environ.get("DEV_MODEL", "zai-coding-plan/glm-5.4-low")
TIMEOUT_SEC = int(os.environ.get("DEV_JOB_TIMEOUT_SEC", 45 * 60))

REPLY_MAX_CHARS = 4000       # kept in the job record and sent to the phone
TERMINATE_GRACE_SEC = 10     # SIGTERM → wait → SIGKILL
PIPE_GRACE_SEC = 5           # after the CLI exits, how long to wait for its pipes to close

# What an unattended job may never do. A shell resource is matched as a whole
# value against every sub-command of a compound command ("git push *" also
# matches a bare "git push"), so `echo hi && git push` is caught as well.
# `rm -*r*` covers -r, -rf, -fr, -R, -rv… in any flag order while a plain
# `rm file` stays allowed; `*.env` covers `cat .env`, `grep KEY .env`,
# `source .env` — anything that ends in the file — at the price of refusing
# `cp .env.example .env`. Every line was checked against the real binary
# under --auto (2026-12-22), subagents included.
DENY_RULES = [
    {"action": "question", "resource": "*", "effect": "deny"},
    {"action": "shell", "resource": "git push *", "effect": "deny"},
    {"action": "shell", "resource": "git stash*", "effect": "deny"},
    {"action": "shell", "resource": "git clean*", "effect": "deny"},
    {"action": "shell", "resource": "git reset *--hard*", "effect": "deny"},
    {"action": "shell", "resource": "git checkout*", "effect": "deny"},
    {"action": "shell", "resource": "git restore*", "effect": "deny"},
    {"action": "shell", "resource": "sudo*", "effect": "deny"},
    {"action": "shell", "resource": "rm -*r*", "effect": "deny"},
    {"action": "shell", "resource": "rm -*R*", "effect": "deny"},
    {"action": "shell", "resource": "*.env", "effect": "deny"},
    {"action": "shell", "resource": "*.env.*", "effect": "deny"},
    {"action": "shell", "resource": "*.env.example", "effect": "allow"},
    {"action": "read", "resource": "*.env", "effect": "deny"},
    {"action": "read", "resource": "*.env.*", "effect": "deny"},
    {"action": "read", "resource": "*.env.example", "effect": "allow"},
]


def run_config(agent: str = AGENT) -> str:
    """The run's permission rules as ``OPENCODE_CONFIG_CONTENT``.

    At the top level, so they bind every agent in the run — subagents
    included, because an agent's own rules do not extend to the children it
    launches — and once more for the agent itself, because its built-in
    "allow" rules are appended after the global ones and would otherwise win
    (``build`` allows questions).
    """
    return json.dumps({"permissions": DENY_RULES,
                       "agents": {agent: {"permissions": DENY_RULES}}})


def _describe_tool(part: dict) -> str:
    """A few words on what a tool call is doing, for the phone's status line."""
    state = part.get("state") or {}
    inp = state.get("input") or {}
    tool = str(part.get("tool") or "tool")
    if tool == "shell":
        detail = " ".join(str(inp.get("command", "")).split())[:70]
    else:
        detail = str(inp.get("path") or inp.get("filePath") or inp.get("file_path") or "")
    text = f"{tool} {detail}".strip()
    if state.get("status") == "error":
        text += " ✗"
    return text[:80]


class RunTrace:
    """Folds the events of one run into what the job record needs.

    The reply is the text written after the last tool call — the agent's
    closing summary. Intermediate narration ("let me look at…") precedes a
    tool call and is dropped. A pending tool call and the same call completing
    can arrive as two events with one part id, so calls are counted once.
    """

    def __init__(self, session: Optional[str] = None) -> None:
        self.session = session
        self.reason: Optional[str] = None
        self.tools = 0
        self.last: Optional[str] = None
        self._calls: set = set()
        self._closing: List[str] = []
        self._any_text: List[str] = []

    def feed(self, line: str) -> bool:
        """Consume one output line; True when the progress fields changed."""
        try:
            event = json.loads(line)
        except ValueError:
            return False  # a stray non-JSON line is noise, never fatal
        if not isinstance(event, dict):
            return False
        if self.session is None and event.get("sessionID"):
            self.session = event["sessionID"]
        part = event.get("part") or {}
        kind = event.get("type")
        if kind == "tool_use":
            call = part.get("id") or (part.get("state") or {}).get("callID") or id(part)
            fresh = call not in self._calls
            self._calls.add(call)
            if not fresh and (part.get("state") or {}).get("status") == "pending":
                return False
            self.tools += 1 if fresh else 0
            self.last = _describe_tool(part)
            if fresh:
                self._closing = []
            return True
        if kind == "text":
            text = part.get("text") or ""
            if text:
                self._closing.append(text)
                self._any_text.append(text)
        elif kind == "step_finish":
            self.reason = part.get("reason")
        return False

    @property
    def reply(self) -> str:
        parts = self._closing or self._any_text[-1:]
        return "\n".join(parts).strip()[:REPLY_MAX_CHARS]

    def progress(self) -> dict:
        return {"tools": self.tools, "last": self.last}


def _child_env(agent: str) -> dict:
    """The bridge's environment, minus anything tying it to another session,
    plus the run's permission rules.

    ``OPENCODE*`` variables are stripped first: a bridge started from inside
    an OpenCode session must not make the child think it is part of that one,
    and an inherited ``OPENCODE_CONFIG_CONTENT`` must not leak into the job.
    """
    env = {k: v for k, v in os.environ.items() if not k.startswith("OPENCODE")}
    env["HOME"] = str(Path.home())
    env["OPENCODE_CONFIG_CONTENT"] = run_config(agent)
    path = [p for p in env.get("PATH", "").split(os.pathsep) if p]
    for d in ("/usr/local/bin", "/usr/bin", "/bin"):
        if d not in path:
            path.append(d)
    env["PATH"] = os.pathsep.join(path)
    return env


def _descendants(pid: int) -> List[int]:
    """PIDs whose parent chain leads to [pid] (Linux's /proc)."""
    children: dict = {}
    try:
        for entry in os.listdir("/proc"):
            if not entry.isdigit():
                continue
            try:
                with open(f"/proc/{entry}/stat", encoding="utf-8", errors="replace") as f:
                    stat = f.read()
            except OSError:
                continue  # it exited between listing and reading
            ppid = stat[stat.rindex(")") + 2:].split()[1]
            children.setdefault(int(ppid), []).append(int(entry))
    except (OSError, ValueError, IndexError):
        return []
    found, stack = [], [pid]
    while stack:
        for child in children.get(stack.pop(), []):
            found.append(child)
            stack.append(child)
    return found


def _kill(pid: int, sig: int) -> None:
    try:
        os.kill(pid, sig)
    except (ProcessLookupError, PermissionError):
        pass  # already gone, or not ours to signal


def terminate(proc: Optional[subprocess.Popen]) -> None:
    """Stop a run for good: SIGTERM the CLI so it can abort its session, then
    make sure nothing it started for this run outlives it — the private
    server is its child, and so is a build the agent launched. Only the tree
    alive at this moment is touched, so a Gradle daemon that some other build
    has since taken over is left alone.
    """
    if proc is None:
        return
    family = _descendants(proc.pid)
    try:
        proc.terminate()
    except OSError:
        pass
    try:
        proc.wait(timeout=TERMINATE_GRACE_SEC)
    except subprocess.TimeoutExpired:
        pass
    for pid in family:
        _kill(pid, signal.SIGKILL)
    if proc.poll() is None:
        _kill(proc.pid, signal.SIGKILL)
    try:
        proc.wait(timeout=5)
    except (subprocess.TimeoutExpired, OSError):
        pass


def run_opencode(project, agent: str, title: str, prompt: str, timeout: float,
                  session: Optional[str] = None, model: str = MODEL,
                  on_event: Optional[Callable[[dict], None]] = None,
                  on_session: Optional[Callable[[str], None]] = None,
                  set_child: Optional[Callable[[Optional[subprocess.Popen]], None]] = None,
                  binary: Path = OPENCODE_BIN) -> dict:
    """`opencode run` in [project.directory]; blocks until the agent stops.

    Returns ``{"session", "reply", "error"}``: ``error`` is None only for a
    clean exit, so the caller never has to infer failure from the reply.
    With [session] the run continues that conversation (and keeps its title);
    otherwise it starts one titled [title]. [set_child] is told the
    subprocess while it lives, so a bridge shutdown can stop it; [on_event]
    sees each progress change and [on_session] the session id as soon as it
    is known — before the run ends, so a follow-up can target it.
    """
    cmd = [str(binary), "run", "--standalone", "--agent", agent, "--model", model,
           "--auto", "--format", "json"]
    cmd += ["--session", session] if session else ["--title", title]
    cmd.append(prompt)
    try:
        proc = subprocess.Popen(
            cmd, cwd=str(project.directory), stdin=subprocess.DEVNULL,
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
            env=_child_env(agent))
    except OSError as exc:
        return {"session": session, "reply": None, "error": f"could not start {binary}: {exc}"}

    if set_child:
        set_child(proc)
    lines: "queue.Queue[tuple]" = queue.Queue()
    stderr: deque = deque(maxlen=20)
    trace = RunTrace(session)

    def pump(stream, kind: str) -> None:
        # The reading thread closes its own stream: TextIOWrapper.close() waits
        # for a read in progress, so closing from the main thread could block
        # on a pipe some grandchild still holds open.
        try:
            for line in stream:
                if kind == "err":
                    stderr.append(line.rstrip())
                lines.put((kind, line))
        except (OSError, ValueError):
            pass
        finally:
            lines.put((None, None))
            try:
                stream.close()
            except OSError:
                pass

    for stream, kind in ((proc.stdout, "out"), (proc.stderr, "err")):
        threading.Thread(target=pump, args=(stream, kind), daemon=True).start()

    error = None
    open_streams = 2
    exited_at: Optional[float] = None
    deadline = time.monotonic() + timeout
    try:
        while open_streams:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise subprocess.TimeoutExpired(cmd, timeout)
            try:
                kind, line = lines.get(timeout=min(remaining, 1.0))
            except queue.Empty:
                kind, line = "tick", ""
            if kind is None:
                open_streams -= 1
            elif kind == "out" and trace.feed(line) and on_event:
                on_event(trace.progress())
            if session is None and trace.session:
                session = trace.session
                if on_session:
                    on_session(session)
            if exited_at is None and proc.poll() is not None:
                exited_at = time.monotonic()
            if exited_at is not None and time.monotonic() - exited_at > PIPE_GRACE_SEC:
                break  # the CLI is gone; a leftover pipe holder must not stall the job
        code = proc.wait(timeout=30)
        if code != 0:
            error = f"opencode exited with code {code}: {' | '.join(stderr)[-500:]}"
        elif not trace.reply:
            error = "the agent finished without a reply"
    except subprocess.TimeoutExpired:
        terminate(proc)
        error = (f"timed out after {int(timeout // 60)} min — the session was stopped; "
                 "continue it in the TUI")
    finally:
        if set_child:
            set_child(None)
    return {"session": trace.session, "reply": trace.reply or None, "error": error}


Runner = Callable[..., dict]
