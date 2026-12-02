"""Version-1 command protocol client for the Windows/browser side.

The wire keys and outcome names intentionally match
app/.../UniversalServiceCommandProtocol.kt. Transport acknowledgement is never
reported as success: a VERIFIED response requires fresh matched evidence.
"""
from __future__ import annotations

from dataclasses import dataclass, asdict
import re
import time
from typing import Callable, Iterable

PROTOCOL_VERSION = 1
MAX_COMMAND_ID_LENGTH = 128
MAX_EVIDENCE_ITEMS = 64
ACTIONS = {
    "OPEN", "CLICK", "TYPE", "SCROLL", "BACK", "SEND", "LIKE", "FOLLOW",
    "COMMENT", "SHARE", "SELECT_FILE", "CANCEL",
}
OUTCOMES = {
    "ACCEPTED", "EXECUTED_UNVERIFIED", "VERIFIED", "REJECTED", "UNKNOWN",
}
_MUTATIONS = {"SEND", "LIKE", "FOLLOW", "COMMENT", "SHARE", "TYPE", "CLICK", "SELECT_FILE"}
_ID = re.compile(r"^[A-Za-z0-9_-]{1,128}$")


@dataclass(frozen=True)
class CommandRequest:
    commandId: str
    idempotencyKey: str
    target: str
    action: str
    payload: str = ""
    requiresUserConfirmation: bool = False
    protocolVersion: int = PROTOCOL_VERSION

    @classmethod
    def from_wire(cls, value):
        if not isinstance(value, dict):
            raise ValueError("request_must_be_object")
        allowed = {"protocolVersion", "commandId", "idempotencyKey", "target",
                   "action", "payload", "requiresUserConfirmation"}
        if set(value) - allowed:
            raise ValueError("unknown_request_fields")
        request = cls(
            protocolVersion=value.get("protocolVersion", PROTOCOL_VERSION),
            commandId=value.get("commandId"),
            idempotencyKey=value.get("idempotencyKey"),
            target=value.get("target"),
            action=value.get("action"),
            payload=value.get("payload", ""),
            requiresUserConfirmation=value.get("requiresUserConfirmation", False),
        )
        request.validate()
        return request

    def validate(self):
        if type(self.protocolVersion) is not int or self.protocolVersion != PROTOCOL_VERSION:
            raise ValueError("unsupported_protocol_version")
        if not isinstance(self.commandId, str) or not _ID.fullmatch(self.commandId):
            raise ValueError("invalid_command_id")
        if not isinstance(self.idempotencyKey, str) or not _ID.fullmatch(self.idempotencyKey):
            raise ValueError("invalid_idempotency_key")
        if not isinstance(self.target, str) or not self.target.strip() or len(self.target) > 256:
            raise ValueError("invalid_target")
        if not isinstance(self.action, str) or self.action not in ACTIONS:
            raise ValueError("unsupported_action")
        if not isinstance(self.payload, str) or len(self.payload) > 4000:
            raise ValueError("invalid_payload")
        if type(self.requiresUserConfirmation) is not bool:
            raise ValueError("invalid_confirmation_flag")
        return self


@dataclass(frozen=True)
class CommandEvidence:
    source: str
    observedAtEpochMs: int
    packageOrOrigin: str
    postcondition: str
    matched: bool

    def valid(self):
        return (
            isinstance(self.source, str) and bool(self.source.strip()) and len(self.source) <= 80
            and isinstance(self.observedAtEpochMs, int) and not isinstance(self.observedAtEpochMs, bool)
            and self.observedAtEpochMs > 0
            and isinstance(self.packageOrOrigin, str) and bool(self.packageOrOrigin.strip())
            and len(self.packageOrOrigin) <= 512
            and isinstance(self.postcondition, str) and bool(self.postcondition.strip())
            and len(self.postcondition) <= 256
            and type(self.matched) is bool
        )


@dataclass(frozen=True)
class CommandResponse:
    commandId: str
    outcome: str
    reason: str
    evidence: tuple = ()
    protocolVersion: int = PROTOCOL_VERSION

    def may_report_success(self):
        return (
            self.protocolVersion == PROTOCOL_VERSION
            and isinstance(self.commandId, str) and bool(_ID.fullmatch(self.commandId))
            and self.outcome == "VERIFIED"
            and isinstance(self.reason, str) and len(self.reason) <= 256
            and isinstance(self.evidence, (list, tuple))
            and 0 < len(self.evidence) <= MAX_EVIDENCE_ITEMS
            and all(isinstance(item, CommandEvidence) and item.valid() and item.matched
                    for item in self.evidence)
        )

    def to_wire(self):
        return {
            "protocolVersion": self.protocolVersion,
            "commandId": self.commandId,
            "outcome": self.outcome,
            "reason": self.reason[:256] if isinstance(self.reason, str) else "invalid_reason",
            "evidence": [asdict(item) for item in self.evidence[:MAX_EVIDENCE_ITEMS]],
        }


class BrowserProtocolClient:
    """Execute browser requests through supplied dispatch + fresh-state verifier callbacks.

    A callback's return value is only an acknowledgement. Success is emitted only
    when the verifier returns fresh, positive postcondition evidence.
    """
    def __init__(self):
        self._receipts = {}

    def execute(self, wire_request, dispatch: Callable, verify: Callable,
                user_confirmed=False):
        try:
            request = CommandRequest.from_wire(wire_request)
        except (TypeError, ValueError) as exc:
            return CommandResponse(
                commandId=str(wire_request.get("commandId", ""))[:MAX_COMMAND_ID_LENGTH]
                if isinstance(wire_request, dict) else "",
                outcome="REJECTED", reason=str(exc)[:256],
            )

        prior = self._receipts.get(request.idempotencyKey)
        if prior is not None:
            if prior.outcome in {"VERIFIED", "REJECTED"}:
                return prior
            return CommandResponse(request.commandId, "UNKNOWN", "uncertain_prior_attempt_do_not_retry")

        # Claim before invoking an external side effect; no automatic retry on uncertainty.
        self._receipts[request.idempotencyKey] = CommandResponse(
            request.commandId, "ACCEPTED", "claimed_before_dispatch"
        )
        if request.action in _MUTATIONS and (
            request.requiresUserConfirmation is not True or user_confirmed is not True
        ):
            response = CommandResponse(request.commandId, "REJECTED", "explicit_user_confirmation_required")
            self._receipts[request.idempotencyKey] = response
            return response

        try:
            acknowledged = dispatch(request)
            if acknowledged is not True:
                response = CommandResponse(request.commandId, "EXECUTED_UNVERIFIED", "dispatch_not_confirmed")
            else:
                evidence = verify(request)
                if isinstance(evidence, CommandEvidence):
                    evidence = (evidence,)
                elif not isinstance(evidence, (list, tuple)):
                    evidence = ()
                response = CommandResponse(
                    request.commandId, "VERIFIED" if (
                        0 < len(evidence) <= MAX_EVIDENCE_ITEMS
                        and all(isinstance(item, CommandEvidence) and item.valid() and item.matched
                                for item in evidence)
                    ) else "EXECUTED_UNVERIFIED",
                    "fresh_postcondition_matched" if evidence and all(
                        isinstance(item, CommandEvidence) and item.valid() and item.matched
                        for item in evidence
                    ) else "postcondition_not_verified",
                    tuple(evidence[:MAX_EVIDENCE_ITEMS]),
                )
        except Exception as exc:
            response = CommandResponse(request.commandId, "UNKNOWN",
                                       "dispatch_or_verification_uncertain:" + type(exc).__name__)
        self._receipts[request.idempotencyKey] = response
        return response
