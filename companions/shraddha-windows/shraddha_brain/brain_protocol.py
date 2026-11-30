"""Versioned wire contract shared with Android IndependentBrainWorkflowController."""
from __future__ import annotations
from dataclasses import dataclass
from typing import Any
import re

SCHEMA_VERSION = 1
SUPPORTED_PLATFORMS = {"ANDROID", "WINDOWS", "DESKTOP"}
_SHA256 = re.compile(r"^[a-fA-F0-9]{64}$")
_CAPABILITY = re.compile(r"^[A-Za-z0-9_.-]{1,100}$")
_ID = re.compile(r"^[A-Za-z0-9_-]{1,80}$")

@dataclass(frozen=True)
class BrainStep:
    id: str
    capability: str
    instruction: str
    depends_on: tuple[str, ...]
    risk: str
    approval: str
    expected_outcome: str
    idempotency_key: str

@dataclass(frozen=True)
class BrainEnvelope:
    schema_version: int
    request_id: str
    conversation_id: str
    source_platform: str
    locale: str
    goal: str
    intent: str
    steps: tuple[BrainStep, ...]
    requires_clarification: bool
    clarification: str | None
    approval_required: bool
    created_at_epoch_ms: int

    @classmethod
    def from_dict(cls, raw: dict[str, Any]) -> "BrainEnvelope":
        if not isinstance(raw, dict):
            raise ValueError("Brain request must be a JSON object")
        steps = []
        for item in raw.get("steps", []):
            if not isinstance(item, dict):
                raise ValueError("Each step must be an object")
            steps.append(BrainStep(
                id=str(item.get("id", "")), capability=str(item.get("capability", "")),
                instruction=str(item.get("instruction", "")),
                depends_on=tuple(str(x) for x in item.get("dependsOn", [])),
                risk=str(item.get("risk", "")), approval=str(item.get("approval", "")),
                expected_outcome=str(item.get("expectedOutcome", "")),
                idempotency_key=str(item.get("idempotencyKey", "")),
            ))
        envelope = cls(
            schema_version=int(raw.get("schemaVersion", 0)), request_id=str(raw.get("requestId", "")),
            conversation_id=str(raw.get("conversationId", "")), source_platform=str(raw.get("sourcePlatform", "")),
            locale=str(raw.get("locale", "")), goal=str(raw.get("goal", "")), intent=str(raw.get("intent", "")),
            steps=tuple(steps), requires_clarification=bool(raw.get("requiresClarification", False)),
            clarification=raw.get("clarification"), approval_required=bool(raw.get("approvalRequired", False)),
            created_at_epoch_ms=int(raw.get("createdAtEpochMs", 0)),
        )
        envelope.validate()
        return envelope

    def validate(self) -> None:
        if self.schema_version != SCHEMA_VERSION:
            raise ValueError("Unsupported Shraddha Brain protocol version")
        if not _ID.fullmatch(self.request_id):
            raise ValueError("Invalid request ID")
        if not self.conversation_id or len(self.conversation_id) > 120:
            raise ValueError("Invalid conversation ID")
        if self.source_platform not in SUPPORTED_PLATFORMS:
            raise ValueError("Unsupported source platform")
        if not self.locale or len(self.locale) > 32:
            raise ValueError("Invalid locale")
        if not self.goal or len(self.goal) > 4000 or not self.intent or len(self.intent) > 40:
            raise ValueError("Invalid goal or intent")
        if self.created_at_epoch_ms <= 0:
            raise ValueError("Invalid creation timestamp")
        if self.requires_clarification and not self.clarification:
            raise ValueError("Clarification text is required")
        if len(self.steps) > 100:
            raise ValueError("Too many workflow steps")
        seen: set[str] = set()
        for step in self.steps:
            if not step.id or step.id in seen:
                raise ValueError("Step IDs must be non-empty and unique")
            if not _CAPABILITY.fullmatch(step.capability):
                raise ValueError("Invalid capability identifier")
            if not step.instruction or len(step.instruction) > 2000:
                raise ValueError("Invalid step instruction")
            if step.risk not in {"LOW", "MEDIUM", "HIGH", "CRITICAL"}:
                raise ValueError("Invalid risk level")
            if step.approval not in {"AUTO", "ASK_BEFORE_EXECUTION", "ASK_BEFORE_COMMIT", "BLOCK"}:
                raise ValueError("Invalid approval policy")
            if not _SHA256.fullmatch(step.idempotency_key):
                raise ValueError("Invalid idempotency key")
            if any(dep not in seen for dep in step.depends_on):
                raise ValueError("Dependencies must refer to earlier steps")
            seen.add(step.id)
