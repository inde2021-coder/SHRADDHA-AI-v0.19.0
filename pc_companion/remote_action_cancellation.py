"""Bounded, thread-safe cancellation state for authenticated Windows remote actions.

The registry supports cancel-before-dispatch: a cancel arriving on the WebSocket
thread leaves a short-lived tombstone that the Tk/UI thread observes before it
asks for approval or dispatches an action. It never interrupts an action that
has already crossed the dispatch boundary.
"""
from __future__ import annotations

import re
import threading
import time
from collections import OrderedDict
from dataclasses import dataclass, field

_ACTION_ID = re.compile(r"^[A-Za-z0-9_-]{12,64}$")
_PEER_ID = re.compile(r"^[A-Za-z0-9_-]{1,80}$")


@dataclass
class _Entry:
    event: threading.Event = field(default_factory=threading.Event)
    expires_at: float = 0.0
    dispatched: bool = False


class RemoteActionCancellationRegistry:
    """Thread-safe peer/action cancellation registry with bounded TTL state."""

    def __init__(self, max_entries: int = 256, ttl_seconds: float = 120.0,
                 clock=time.monotonic):
        if not isinstance(max_entries, int) or not 1 <= max_entries <= 4096:
            raise ValueError("max_entries must be between 1 and 4096")
        if not isinstance(ttl_seconds, (int, float)) or not 1 <= ttl_seconds <= 900:
            raise ValueError("ttl_seconds must be between 1 and 900")
        self._max_entries = max_entries
        self._ttl = float(ttl_seconds)
        self._clock = clock
        self._lock = threading.RLock()
        self._entries: OrderedDict[tuple[str, str], _Entry] = OrderedDict()

    @staticmethod
    def _valid(peer_id: str, action_id: str) -> bool:
        return (isinstance(peer_id, str) and _PEER_ID.fullmatch(peer_id) is not None
                and isinstance(action_id, str) and _ACTION_ID.fullmatch(action_id) is not None)

    def _prune_locked(self, now: float) -> None:
        for key, entry in list(self._entries.items()):
            if entry.expires_at <= now:
                self._entries.pop(key, None)

    def register(self, peer_id: str, action_id: str) -> bool:
        """Register an incoming action; false means a prior cancel tombstone exists."""
        if not self._valid(peer_id, action_id):
            return False
        key = (peer_id, action_id)
        now = self._clock()
        with self._lock:
            self._prune_locked(now)
            entry = self._entries.get(key)
            if entry is not None:
                return not entry.event.is_set()
            # Never evict an unexpired cancellation tombstone or active action:
            # doing so could allow a delayed action to cross the dispatch boundary.
            if len(self._entries) >= self._max_entries:
                return False
            self._entries[key] = _Entry(expires_at=now + self._ttl)
            return True

    def cancel(self, peer_id: str, action_id: str) -> bool:
        """Set cancellation state, creating a tombstone if action has not arrived yet."""
        if not self._valid(peer_id, action_id):
            return False
        key = (peer_id, action_id)
        now = self._clock()
        with self._lock:
            self._prune_locked(now)
            entry = self._entries.get(key)
            if entry is None:
                # If full, fail closed rather than evicting an earlier cancel
                # tombstone. The sender must treat an undeliverable cancel as
                # an uncertain outcome, never as a confirmed cancellation.
                if len(self._entries) >= self._max_entries:
                    return False
                entry = _Entry(expires_at=now + self._ttl)
                self._entries[key] = entry
            if entry.dispatched:
                return False
            entry.event.set()
            entry.expires_at = now + self._ttl
            self._entries.move_to_end(key)
            return True

    def is_cancelled(self, peer_id: str, action_id: str) -> bool:
        if not self._valid(peer_id, action_id):
            return True
        with self._lock:
            self._prune_locked(self._clock())
            entry = self._entries.get((peer_id, action_id))
            return entry is not None and entry.event.is_set()

    def mark_dispatched(self, peer_id: str, action_id: str) -> bool:
        """Atomically cross the dispatch boundary unless cancellation already won."""
        if not self._valid(peer_id, action_id):
            return False
        with self._lock:
            self._prune_locked(self._clock())
            entry = self._entries.get((peer_id, action_id))
            if entry is None or entry.event.is_set() or entry.dispatched:
                return False
            entry.dispatched = True
            entry.expires_at = self._clock() + self._ttl
            self._entries.move_to_end((peer_id, action_id))
            return True

    def complete(self, peer_id: str, action_id: str) -> None:
        if not self._valid(peer_id, action_id):
            return
        with self._lock:
            self._entries.pop((peer_id, action_id), None)

    def __len__(self) -> int:
        with self._lock:
            self._prune_locked(self._clock())
            return len(self._entries)
