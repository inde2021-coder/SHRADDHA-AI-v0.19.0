"""Shared v1 command endpoint used by paired Windows and browser transports.

The endpoint accepts the same camelCase wire schema as Android's
UniversalCommandProtocol. It persists idempotency claims before dispatch and
never upgrades a transport acknowledgement to VERIFIED without fresh evidence.
"""
from __future__ import annotations

from pathlib import Path
from typing import Callable
import json
import os

from pc_companion.universal_command_protocol import (
    BrowserProtocolClient, CommandEvidence, CommandRequest, CommandResponse,
)

class UniversalCommandEndpoint:
    """Durable endpoint boundary; callers provide platform dispatch and verifier."""

    def __init__(self, journal_path=None):
        if journal_path is None:
            base = Path(os.environ.get("APPDATA") or (Path.home() / ".local" / "share"))
            folder = base / "ShraddhaAI"
            folder.mkdir(parents=True, exist_ok=True)
            journal_path = folder / "universal_command_endpoint.sqlite3"
        self._client = BrowserProtocolClient(journal_path)

    def handle(self, wire_request: dict, dispatch: Callable,
               verify: Callable, user_confirmed: bool = False) -> dict:
        """Return a v1 wire response. Evidence must be fresh and platform-specific."""
        response = self._client.execute(
            wire_request, dispatch=dispatch, verify=verify,
            user_confirmed=user_confirmed,
        )
        return response.to_wire()


def legacy_pc_action_to_request(action_id: str, action: dict) -> dict:
    """Normalize a paired-PC action into the common v1 request envelope."""
    if not isinstance(action, dict):
        raise ValueError("action_must_be_object")
    kind = action.get("kind")
    mapping = {
        "open_app": "OPEN", "click_text": "CLICK", "tap": "CLICK",
        "key_press": "CLICK", "type": "TYPE", "scroll": "SCROLL",
        "back": "BACK", "home": "BACK",
    }
    protocol_action = mapping.get(kind)
    if protocol_action is None:
        raise ValueError("unsupported_pc_action_for_shared_protocol")
    payload = json.dumps(action, ensure_ascii=False, separators=(",", ":"))
    request = {
        "protocolVersion": 1,
        "commandId": action_id,
        "idempotencyKey": action_id,
        "target": "windows.desktop",
        "action": protocol_action,
        "payload": payload,
        "requiresUserConfirmation": True,
    }
    CommandRequest.from_wire(request)
    return request
