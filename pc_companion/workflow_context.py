"""Short-lived, in-memory context for explicit multi-turn task variables.

Values are never written to disk or included in workflow journals. The caller must
still review the resolved plan before dispatch when its action policy requires it.
"""
from __future__ import annotations

import re
import time


_KEY = re.compile(r"^[a-z][a-z0-9_]{0,31}$")
_REFERENCE = re.compile(r"\$\{([a-z][a-z0-9_]{0,31})\}")
_SENSITIVE = re.compile(
    r"(?i)\b(password|passcode|otp|pin|cvv|secret|token|captcha|recovery|"
    r"authorization|credential|private\s+key)\b|पासवर्ड|ओटीपी|पिन|कैप्चा|गुप्त\s+कोड"
)


class WorkflowContext:
    """Bounded ephemeral key/value context; no persistence or secret storage."""

    MAX_ITEMS = 24
    MAX_VALUE_CHARS = 500
    DEFAULT_TTL_SECONDS = 1800

    def __init__(self, ttl_seconds: int = DEFAULT_TTL_SECONDS, clock=time.monotonic):
        if type(ttl_seconds) is not int or not 1 <= ttl_seconds <= 86400:
            raise ValueError("invalid_context_ttl")
        self._ttl = ttl_seconds
        self._clock = clock
        self._values: dict[str, tuple[str, float]] = {}

    def _purge(self):
        now = self._clock()
        expired = [key for key, (_, deadline) in self._values.items() if deadline <= now]
        for key in expired:
            self._values.pop(key, None)

    def set(self, key: str, value: str):
        if not isinstance(key, str) or not _KEY.fullmatch(key):
            raise ValueError("invalid_context_key")
        if not isinstance(value, str):
            raise ValueError("invalid_or_sensitive_context_value")
        value = value.strip()
        if not value or len(value) > self.MAX_VALUE_CHARS:
            raise ValueError("invalid_or_sensitive_context_value")
        if _SENSITIVE.search(key) or _SENSITIVE.search(value):
            raise ValueError("invalid_or_sensitive_context_value")
        self._purge()
        if key not in self._values and len(self._values) >= self.MAX_ITEMS:
            raise ValueError("context_capacity_exceeded")
        self._values[key] = (value, self._clock() + self._ttl)

    def get(self, key: str) -> str:
        if not isinstance(key, str) or not _KEY.fullmatch(key):
            raise ValueError("invalid_context_key")
        self._purge()
        item = self._values.get(key)
        if item is None:
            raise KeyError(f"unknown_context_variable:{key}")
        return item[0]

    def resolve(self, template: str) -> str:
        if not isinstance(template, str) or len(template) > 2000:
            raise ValueError("invalid_context_template")
        self._purge()

        # Resolve conversational references only in the instruction prefix, never
        # inside quoted message/comment/form text.
        quote_positions = [position for position in (
            template.find('"'), template.find("'"), template.find("“")
        ) if position >= 0]
        prefix_end = min(quote_positions) if quote_positions else len(template)
        prefix, quoted_tail = template[:prefix_end], template[prefix_end:]
        if "recipient" in self.inventory():
            recipient = self.get("recipient")
            prefix = re.sub(
                r"(?i)\b(?:same\s+(?:person|contact)|that\s+person|same\s+recipient)\b|"
                r"उसी\s+(?:व्यक्ति|इंसान|contact|कॉन्टैक्ट)\s+को|उसी\s+को",
                recipient,
                prefix,
            )
        template = prefix + quoted_tail

        def replace(match):
            return self.get(match.group(1))

        resolved = _REFERENCE.sub(replace, template)
        if "${" in resolved:
            raise ValueError("malformed_context_variable")
        if _SENSITIVE.search(resolved):
            raise ValueError("sensitive_resolved_command_blocked")
        return resolved

    def clear(self):
        self._values.clear()

    def inventory(self):
        self._purge()
        return tuple(sorted(self._values.keys()))



class WorkflowContextStore:
    """Isolated in-memory contexts for authenticated peer/session identifiers."""

    MAX_PEERS = 64

    def __init__(self, ttl_seconds: int = WorkflowContext.DEFAULT_TTL_SECONDS):
        self._ttl_seconds = ttl_seconds
        self._peers: dict[str, WorkflowContext] = {}

    def for_peer(self, peer_id: str) -> WorkflowContext:
        if not isinstance(peer_id, str) or not peer_id.strip() or len(peer_id) > 128:
            raise ValueError("invalid_context_peer")
        if peer_id not in self._peers:
            if len(self._peers) >= self.MAX_PEERS:
                raise ValueError("context_peer_capacity_exceeded")
            self._peers[peer_id] = WorkflowContext(self._ttl_seconds)
        return self._peers[peer_id]

    def clear_peer(self, peer_id: str):
        context = self._peers.pop(peer_id, None)
        if context is not None:
            context.clear()
