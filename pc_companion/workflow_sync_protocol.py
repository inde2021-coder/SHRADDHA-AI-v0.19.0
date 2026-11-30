"""Versioned Android/Windows workflow synchronization envelope.

Transport this object only inside the existing mutually verified E2E peer channel.
The envelope deliberately carries no pairing token, credential, or approval secret.
"""
from __future__ import annotations

import json
import re
import uuid
from dataclasses import dataclass
from enum import Enum
from typing import Any

PROTOCOL = "shraddha.workflow.sync"
VERSION = 1
MAX_PAYLOAD_BYTES = 64 * 1024
MAX_ENVELOPE_BYTES = MAX_PAYLOAD_BYTES + 2_048

_ALLOWED_PROGRESS_STATES = {
    "queued", "running", "completed", "interrupted", "cancelled",
    "unavailable", "needs_review", "failed",
}


def safe_progress_snapshot(payload: dict[str, Any]) -> dict[str, Any]:
    """Return a bounded, content-free workflow progress view for local persistence."""
    if not isinstance(payload, dict):
        return {}
    aliases = {
        "status": ("status",),
        "completed_steps": ("completed_steps", "completedSteps"),
        "total_steps": ("total_steps", "totalSteps"),
        "remaining_steps": ("remaining_steps", "remainingSteps"),
        "next_step": ("next_step", "nextStep"),
        "active_step": ("active_step", "activeStep"),
        "recoverable": ("recoverable",),
    }
    snapshot: dict[str, Any] = {}
    for field, names in aliases.items():
        value = next((payload[name] for name in names if name in payload), None)
        if field == "status":
            if isinstance(value, str) and value in _ALLOWED_PROGRESS_STATES:
                snapshot[field] = value
        elif field in {"completed_steps", "total_steps", "remaining_steps", "active_step", "next_step"}:
            if type(value) is int and 0 <= value <= 30:
                snapshot[field] = value
        elif field == "recoverable" and isinstance(value, bool):
            snapshot[field] = value

    raw_outputs = payload.get("outputs", [])
    safe_outputs = []
    if isinstance(raw_outputs, list):
        for item in raw_outputs[:8]:
            if not isinstance(item, dict):
                continue
            step = item.get("step")
            if type(step) is not int or not 1 <= step <= 30:
                continue
            raw_name = item.get("file_name", item.get("fileName", ""))
            if not isinstance(raw_name, str):
                raw_name = ""
            # Treat both Windows and POSIX separators as separators, regardless
            # of which platform receives the checkpoint.
            file_name = raw_name.replace("\\\\", "/").rsplit("/", 1)[-1][:120]
            operation = item.get("operation", "")
            if not isinstance(operation, str):
                operation = ""
            safe_outputs.append({
                "step": step,
                "operation": re.sub(r"[^a-zA-Z0-9_-]", "", operation)[:48],
                "file_name": file_name,
            })
    snapshot["outputs"] = safe_outputs
    return snapshot


class WorkflowSyncEvent(str, Enum):
    PLAN_SNAPSHOT = "PLAN_SNAPSHOT"
    STEP_STARTED = "STEP_STARTED"
    STEP_RESULT = "STEP_RESULT"
    CHECKPOINT = "CHECKPOINT"
    RECOVERY_REQUEST = "RECOVERY_REQUEST"
    RECOVERY_STATE = "RECOVERY_STATE"


@dataclass(frozen=True)
class WorkflowSyncEnvelope:
    message_id: str
    run_id: str
    workflow_id: str
    revision: int
    event: WorkflowSyncEvent
    created_at_millis: int
    payload: dict[str, Any]

    def validate(self) -> None:
        if not isinstance(self.message_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", self.message_id):
            raise ValueError("Workflow sync message ID is invalid.")
        if not isinstance(self.run_id, str) or not re.fullmatch(r"[a-f0-9]{64}", self.run_id):
            raise ValueError("Workflow run ID is invalid.")
        if not isinstance(self.workflow_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,64}", self.workflow_id):
            raise ValueError("Workflow ID is invalid.")
        if isinstance(self.revision, bool) or not isinstance(self.revision, int) or self.revision < 0:
            raise ValueError("Workflow revision cannot be negative.")
        if isinstance(self.created_at_millis, bool) or not isinstance(self.created_at_millis, int) or self.created_at_millis <= 0:
            raise ValueError("Workflow timestamp is invalid.")
        if not isinstance(self.payload, dict):
            raise ValueError("Workflow sync payload must be an object.")
        if not isinstance(self.event, WorkflowSyncEvent):
            raise ValueError("Unknown workflow sync event.")
        payload_bytes = json.dumps(self.payload, ensure_ascii=False, separators=(",", ":"), sort_keys=True).encode("utf-8")
        if len(payload_bytes) > MAX_PAYLOAD_BYTES:
            raise ValueError("Workflow sync payload exceeds 64 KB.")

    def to_dict(self) -> dict[str, Any]:
        self.validate()
        return {
            "protocol": PROTOCOL,
            "version": VERSION,
            "messageId": self.message_id,
            "runId": self.run_id,
            "workflowId": self.workflow_id,
            "revision": self.revision,
            "event": self.event.value,
            "createdAtMillis": self.created_at_millis,
            "payload": self.payload,
        }

    def to_json(self) -> str:
        encoded = json.dumps(self.to_dict(), ensure_ascii=False, separators=(",", ":"), sort_keys=True)
        if len(encoded.encode("utf-8")) > MAX_ENVELOPE_BYTES:
            raise ValueError("Workflow sync message exceeds the size limit.")
        return encoded

    @classmethod
    def create(
        cls, *, run_id: str, workflow_id: str, revision: int,
        event: WorkflowSyncEvent, payload: dict[str, Any], now_millis: int
    ) -> "WorkflowSyncEnvelope":
        envelope = cls(uuid.uuid4().hex, run_id, workflow_id, revision, event, now_millis, payload)
        envelope.validate()
        return envelope

    @classmethod
    def from_json(cls, raw: str) -> "WorkflowSyncEnvelope":
        if not isinstance(raw, str) or len(raw.encode("utf-8")) > MAX_ENVELOPE_BYTES:
            raise ValueError("Workflow sync message exceeds the size limit.")
        try:
            data = json.loads(raw)
        except (json.JSONDecodeError, UnicodeError) as exc:
            raise ValueError("Workflow sync message is not valid JSON.") from exc
        if not isinstance(data, dict) or data.get("protocol") != PROTOCOL:
            raise ValueError("Unknown workflow sync protocol.")
        if type(data.get("version")) is not int or data["version"] != VERSION:
            raise ValueError("Unsupported workflow sync version.")
        try:
            event = WorkflowSyncEvent(data.get("event"))
        except (ValueError, TypeError) as exc:
            raise ValueError("Unknown workflow sync event.") from exc
        envelope = cls(
            data.get("messageId"), data.get("runId"), data.get("workflowId"),
            data.get("revision"), event, data.get("createdAtMillis"), data.get("payload")
        )
        envelope.validate()
        return envelope
