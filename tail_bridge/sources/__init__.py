"""
Source registry for the Tail Bridge.

To register a new source, add it to get_all_sources():
    from .my_thing import MyThingSource
    sources.append(MyThingSource())
"""

from __future__ import annotations

from typing import List

from .base import BridgeSource
from .movies import MovieSource
from .garmin import GarminSource
from .tailcue import TailCueSource


def get_all_sources() -> List[BridgeSource]:
    """Return all registered bridge data sources.

    Both roles register every source. What differs is where each source's
    data comes from:

    * `garmin`, `tailcue` — each bridge has its own pipeline (the remote
      server runs its own Garmin fetch and hosts TailCue).
    * `movies` — the watch history originates on the laptop (the KDE
      Activity watcher). The laptop bridge replicates `movie_cache.json` to
      the remote bridge (peer_sync.py), which serves the replica so the
      phone keeps getting movie data while the laptop is off. Before the
      first snapshot arrives the remote source simply reports `no_data`.
    """
    return [
        MovieSource(),
        GarminSource(),
        TailCueSource(),
        # ── Future sources go here ──────────────────────────────────────
        # MusicSource(),
        # BookSource(),
    ]

__all__ = ["BridgeSource", "get_all_sources"]
