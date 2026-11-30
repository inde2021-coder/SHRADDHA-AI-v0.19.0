"""Shraddha Android/Windows Independent Brain protocol v1."""
from __future__ import annotations
from dataclasses import dataclass
from typing import Any
import re

SCHEMA_VERSION = 1
_SHA256 = re.compile(r"^[a-fA-F0-9]{64}$")
_ID = re.compile(r"^[A-Za-z0-9_-]{1,80}$")
_CAP = re.compile(r"^[A-Za-z0-9_.-]{1,100}$")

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
        if not isinstance(raw, dict) or raw.get("schemaVersion") != SCHEMA_VERSION:
            raise ValueError("Unsupported Shraddha Brain protocol")
        steps = tuple(BrainStep(
            id=str(s.get("id", "")), capability=str(s.get("capability", "")),
            instruction=str(s.get("instruction", "")),
            depends_on=tuple(str(x) for x in s.get("dependsOn", [])),
            risk=str(s.get("risk", "")), approval=str(s.get("approval", "")),
            expected_outcome=str(s.get("expectedOutcome", "")),
            idempotency_key=str(s.get("idempotencyKey", "")),
        ) for s in raw.get("steps", []))
        result = cls(
            request_id=str(raw.get("requestId", "")), conversation_id=str(raw.get("conversationId", "")),
            source_platform=str(raw.get("sourcePlatform", "")), locale=str(raw.get("locale", "")),
            goal=str(raw.get("goal", "")), intent=str(raw.get("intent", "")), steps=steps,
            requires_clarification=bool(raw.get("requiresClarification", False)),
            clarification=raw.get("clarification"), approval_required=bool(raw.get("approvalRequired", False)),
            created_at_epoch_ms=int(raw.get("createdAtEpochMs", 0)),
        )
        result.validate()
        return result

    def validate(self) -> None:
        if not _ID.fullmatch(self.request_id):
            raise ValueError("Invalid workflow ID")
        if not self.conversation_id or len(self.conversation_id) > 120:
            raise ValueError("Invalid conversation ID")
        if self.source_platform not in {"ANDROID", "WINDOWS", "DESKTOP"}:
            raise ValueError("Unsupported source platform")
        if not self.locale or len(self.locale) > 32:
            raise ValueError("Invalid locale")
        if not self.goal or len(self.goal) > 4000 or not self.intent or len(self.intent) > 40:
            raise ValueError("Invalid goal or intent")
        if self.created_at_epoch_ms <= 0 or len(self.steps) > 100:
            raise ValueError("Invalid timestamp or excessive step count")
        if not self.steps and not self.requires_clarification:
            raise ValueError("An executable plan must contain at least one step")
        if self.approval_required != any(step.approval != "AUTO" for step in self.steps):
            raise ValueError("Plan-level and step-level approval gates do not agree")
        if self.requires_clarification and not self.clarification:
            raise ValueError("Clarification text is required")
        seen: set[str] = set()
        for step in self.steps:
            if not step.id or step.id in seen or not _CAP.fullmatch(step.capability):
                raise ValueError("Invalid or duplicate step identity")
            if not step.instruction or len(step.instruction) > 2000:
                raise ValueError("Invalid step instruction")
            if step.risk not in {"LOW", "MEDIUM", "HIGH", "CRITICAL"}:
                raise ValueError("Invalid risk")
            if step.approval not in {"AUTO", "ASK_BEFORE_EXECUTION", "ASK_BEFORE_COMMIT", "BLOCK"}:
                raise ValueError("Invalid approval policy")
            if not _SHA256.fullmatch(step.idempotency_key):
                raise ValueError("Invalid idempotency key")
            if any(dep not in seen for dep in step.depends_on):
                raise ValueError("Dependencies must reference earlier steps")
            seen.add(step.id)
