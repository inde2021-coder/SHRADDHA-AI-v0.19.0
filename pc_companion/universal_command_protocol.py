"""Version-1 command protocol client for the Windows/browser side.

The wire keys and outcome names intentionally match
app/.../UniversalServiceCommandProtocol.kt. Transport acknowledgement is never
reported as success: a VERIFIED response requires fresh matched evidence.
"""
from __future__ import annotations

from dataclasses import dataclass, asdict
from contextlib import closing
from pathlib import Path
import json
import os
import re
import sqlite3
from typing import Callable
from urllib.parse import urlsplit
import time

try:
    from .protocol import remote_action_requires_local_approval
except ImportError:  # Running agent.py directly from the companion folder.
    from protocol import remote_action_requires_local_approval

PROTOCOL_VERSION = 1
MAX_COMMAND_ID_LENGTH = 128
MAX_EVIDENCE_ITEMS = 64
ACTIONS = {
    "OPEN", "CLICK", "TYPE", "SCROLL", "BACK", "HOME", "SWIPE", "KEY_PRESS",
    "READ", "CREATE", "DESKTOP_ACTION", "SEND", "LIKE", "FOLLOW", "COMMENT",
    "SHARE", "SELECT_FILE", "CANCEL",
}
OUTCOMES = {
    "ACCEPTED", "EXECUTED_UNVERIFIED", "VERIFIED", "REJECTED", "UNKNOWN",
}
_MUTATIONS = {"SEND", "LIKE", "FOLLOW", "COMMENT", "SHARE", "TYPE", "CLICK",
              "SELECT_FILE", "SWIPE", "KEY_PRESS", "CREATE", "DESKTOP_ACTION"}

def send_is_explicitly_authorized(request):
    """Permit a no-prompt SEND only for a user-dictated one-to-one message.

    This is a second, platform-independent guard; the Android planner's policy is
    not treated as a substitute for validating the wire payload at the receiver.
    """
    if request.action != "SEND" or request.requiresUserConfirmation is not False:
        return False
    try:
        payload = json.loads(request.payload)
    except (TypeError, ValueError, json.JSONDecodeError):
        return False
    if not isinstance(payload, dict):
        return False
    recipient = payload.get("recipient")
    message = payload.get("message")
    return (
        payload.get("explicitlyAuthorizedByUser") is True
        and payload.get("recipientUnique") is True
        and isinstance(recipient, str) and bool(recipient.strip()) and len(recipient) <= 256
        and isinstance(message, str) and bool(message.strip()) and len(message) <= 4000
        and payload.get("broadcast") is not True
        and payload.get("group") is not True
        and type(payload.get("recipientCount", 1)) is int
        and payload.get("recipientCount", 1) == 1
    )


def request_confirmation_is_satisfied(request, user_confirmed):
    # The authenticated caller's flag is not enough for high-impact actions:
    # independently classify the semantic payload at the receiving PC.
    if request.requiresUserConfirmation is True:
        return user_confirmed is True
    if request.action in {"SEND", "CREATE", "DESKTOP_ACTION", "LIKE", "FOLLOW", "COMMENT", "SHARE"}:
        # The generic Windows/browser endpoint has no pre-dispatch recipient
        # verifier. A one-to-one SEND may bypass prompts only in a platform
        # adapter that performs its own fresh unique-recipient check (Android's
        # OperatorEngine does); this generic receiver stays fail-closed.
        return user_confirmed is True
    if request.action == "CLICK":
        try:
            payload = json.loads(request.payload)
        except (TypeError, ValueError, json.JSONDecodeError):
            return user_confirmed is True
        if not isinstance(payload, dict):
            return user_confirmed is True
        kind = payload.get("kind")
        if kind == "click_text":
            label = str(payload.get("text", "")).strip().casefold()
            if re.fullmatch(
                r"(?iu)(?:send(?:\s+(?:the\s+)?message)?(?:\s+now)?|"
                r"send\s+to\s+.+|भेज(?:ें|ो|िए|ना| दो| दीजिए| देना)?|सेंड(?:\s+मैसेज)?)",
                label,
            ):
                return user_confirmed is True
            if remote_action_requires_local_approval(payload, False):
                return user_confirmed is True
            return True
        # Coordinate clicks and unknown click payloads have no semantic label
        # to prove that the target is harmless, so require local approval.
        return user_confirmed is True
    return True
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


def has_fresh_matched_evidence(evidence, dispatched_at_ms, now_ms=None):
    """Accept only bounded, correctly ordered timestamps for matched observations."""
    if (not isinstance(dispatched_at_ms, int) or isinstance(dispatched_at_ms, bool)
            or dispatched_at_ms <= 0):
        return False
    if now_ms is not None and (
            not isinstance(now_ms, int) or isinstance(now_ms, bool) or now_ms <= 0):
        return False
    if isinstance(evidence, CommandEvidence):
        items = (evidence,)
    elif isinstance(evidence, (list, tuple)):
        items = evidence
    else:
        return False
    if not 0 < len(items) <= MAX_EVIDENCE_ITEMS:
        return False
    now = time.time_ns() // 1_000_000 if now_ms is None else now_ms
    # Reject an impossible dispatch clock and observations outside the bounded
    # post-dispatch window. A small future allowance accommodates clock skew.
    if dispatched_at_ms > now + 5_000:
        return False
    return all(
        isinstance(item, CommandEvidence)
        and item.valid()
        and item.matched
        and item.observedAtEpochMs >= dispatched_at_ms
        and item.observedAtEpochMs <= now + 5_000
        for item in items
    )


@dataclass(frozen=True)
class CommandResponse:
    commandId: str
    outcome: str
    reason: str
    evidence: tuple = ()
    protocolVersion: int = PROTOCOL_VERSION

    @classmethod
    def from_wire(cls, value):
        if not isinstance(value, dict):
            raise ValueError("response_must_be_object")
        allowed = {"protocolVersion", "commandId", "outcome", "reason", "evidence"}
        if set(value) - allowed:
            raise ValueError("unknown_response_fields")
        version = value.get("protocolVersion")
        command_id = value.get("commandId")
        outcome = value.get("outcome")
        reason = value.get("reason")
        raw_evidence = value.get("evidence", [])
        if type(version) is not int or version != PROTOCOL_VERSION:
            raise ValueError("unsupported_protocol_version")
        if not isinstance(command_id, str) or not _ID.fullmatch(command_id):
            raise ValueError("invalid_command_id")
        if not isinstance(outcome, str) or outcome not in OUTCOMES:
            raise ValueError("invalid_outcome")
        if not isinstance(reason, str) or len(reason) > 256:
            raise ValueError("invalid_reason")
        if not isinstance(raw_evidence, list) or len(raw_evidence) > MAX_EVIDENCE_ITEMS:
            raise ValueError("invalid_evidence")
        evidence = []
        for item in raw_evidence:
            if not isinstance(item, dict) or set(item) != {
                "source", "observedAtEpochMs", "packageOrOrigin", "postcondition", "matched"
            }:
                raise ValueError("invalid_evidence_item")
            evidence_item = CommandEvidence(**item)
            if not evidence_item.valid():
                raise ValueError("invalid_evidence_item")
            evidence.append(evidence_item)
        return cls(command_id, outcome, reason, tuple(evidence), version)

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


def browser_click_postcondition(role, before_url, after_url, before_pressed=None, after_pressed=None):
    """Return evidence only for a semantic browser state transition."""
    if role == "link" and after_url != before_url:
        return "browser navigated after exact link activation"
    if role == "button" and after_url != before_url:
        return "browser navigated after exact button activation"
    if role == "button" and after_pressed == "true" and before_pressed != "true":
        return "button aria-pressed changed to true after activation"
    return None



def browser_social_postcondition(action, before, after):
    """Verify a social mutation on one unique target at an approved provider origin.

    Snapshots must be fresh, same-target observations from Facebook or Instagram.
    Generic click acknowledgements and success toasts are never sufficient.
    """
    if action not in {"LIKE", "FOLLOW", "COMMENT", "SHARE"}:
        return None
    if not isinstance(before, dict) or not isinstance(after, dict):
        return None

    target_before = before.get("target_id")
    target_after = after.get("target_id")
    origin_before = before.get("provider_origin")
    origin_after = after.get("provider_origin")
    if not isinstance(target_before, str) or not target_before.strip() or target_after != target_before:
        return None
    if before.get("unique_context") is not True or after.get("unique_context") is not True:
        return None
    if not isinstance(origin_before, str) or origin_after != origin_before:
        return None
    try:
        parsed_origin = urlsplit(origin_before)
        host = (parsed_origin.hostname or "").casefold()
        if (
            parsed_origin.scheme != "https"
            or parsed_origin.username
            or parsed_origin.password
            or parsed_origin.port not in {None, 443}
            or parsed_origin.path not in {"", "/"}
            or parsed_origin.query
            or parsed_origin.fragment
        ):
            return None
        if host in {"facebook.com", "www.facebook.com", "m.facebook.com"}:
            provider_prefix = "facebook:"
        elif host in {"instagram.com", "www.instagram.com"}:
            provider_prefix = "instagram:"
        else:
            return None
    except (TypeError, ValueError):
        return None
    if not target_before.startswith(provider_prefix):
        return None

    before_at = before.get("observed_at_ms")
    after_at = after.get("observed_at_ms")
    if (not isinstance(before_at, int) or isinstance(before_at, bool) or
            not isinstance(after_at, int) or isinstance(after_at, bool) or after_at <= before_at):
        return None

    if action == "LIKE":
        if before.get("liked") is False and after.get("liked") is True:
            return "target post changed from not-liked to liked"
        return None
    if action == "FOLLOW":
        if before.get("following") is False and after.get("following") is True:
            return "target profile changed from not-following to following"
        return None
    if action == "COMMENT":
        expected = before.get("expected_comment")
        before_comments = before.get("own_comments")
        after_comments = after.get("own_comments")
        if (isinstance(expected, str) and expected.strip() and
                isinstance(before_comments, list) and isinstance(after_comments, list) and
                expected not in before_comments and after_comments.count(expected) == 1):
            return "exact new comment is visible once on the same target"
        return None
    if action == "SHARE":
        receipt_before = before.get("share_receipt_id")
        receipt_after = after.get("share_receipt_id")
        if (isinstance(receipt_after, str) and receipt_after.strip() and
                receipt_after != receipt_before and after.get("share_target_id") == target_before and
                after.get("share_confirmed") is True):
            return "new share receipt confirms the same target"
        return None
    return None


def browser_social_evidence(action, before, after):
    """Build protocol evidence only after the provider-specific social policy matches."""
    postcondition = browser_social_postcondition(action, before, after)
    if postcondition is None:
        return None
    target = after.get("target_id")
    observed_at = after.get("observed_at_ms")
    evidence = CommandEvidence(
        source="browser.dom_snapshot",
        observedAtEpochMs=observed_at,
        packageOrOrigin=target,
        postcondition=postcondition,
        matched=True,
    )
    return evidence if evidence.valid() else None


class BrowserProtocolClient:
    """Browser-side protocol adapter with durable, content-free replay receipts.

    Only IDs, action outcome and bounded verification evidence are stored. Payloads,
    visible text, form values and credentials are never journaled.
    """
    def __init__(self, journal_path=None):
        if journal_path is None:
            base = Path(os.environ.get("APPDATA") or (Path.home() / ".local" / "share"))
            folder = base / "ShraddhaAI"
            folder.mkdir(parents=True, exist_ok=True)
            journal_path = folder / "browser_command_journal.sqlite3"
        self.journal_path = str(journal_path)
        Path(self.journal_path).parent.mkdir(parents=True, exist_ok=True)
        with closing(self._connect()) as db, db:
            db.execute("""
                CREATE TABLE IF NOT EXISTS browser_command_receipts (
                    idempotency_key TEXT PRIMARY KEY,
                    command_id TEXT NOT NULL,
                    outcome TEXT NOT NULL,
                    reason TEXT NOT NULL,
                    evidence_json TEXT NOT NULL DEFAULT '[]'
                )
            """)

    def _connect(self):
        db = sqlite3.connect(self.journal_path, timeout=5)
        db.execute("PRAGMA busy_timeout=5000")
        return db

    @staticmethod
    def _decode_receipt(row):
        command_id, outcome, reason, raw_evidence = row
        try:
            evidence_data = json.loads(raw_evidence)
            # Validate persisted receipts through the same strict wire decoder
            # used for remote responses. SQLite contents may be truncated,
            # manually edited, or left incompatible by a future schema change.
            response = CommandResponse.from_wire({
                "protocolVersion": PROTOCOL_VERSION,
                "commandId": command_id,
                "outcome": outcome,
                "reason": reason,
                "evidence": evidence_data,
            })
            # A persisted VERIFIED receipt is trusted for idempotent replay only
            # when it still carries the complete, valid matched evidence contract.
            if response.outcome == "VERIFIED" and not response.may_report_success():
                raise ValueError("verified_receipt_missing_valid_evidence")
            return response
        except (TypeError, ValueError, json.JSONDecodeError):
            return CommandResponse(command_id, "UNKNOWN", "journal_receipt_corrupt")

    def _claim(self, request):
        with closing(self._connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute(
                "SELECT command_id, outcome, reason, evidence_json "
                "FROM browser_command_receipts WHERE idempotency_key = ?",
                (request.idempotencyKey,),
            ).fetchone()
            if row is not None:
                return False, self._decode_receipt(row)
            count = db.execute("SELECT COUNT(*) FROM browser_command_receipts").fetchone()[0]
            if count >= 8192:
                return False, None
            db.execute(
                "INSERT INTO browser_command_receipts "
                "(idempotency_key, command_id, outcome, reason, evidence_json) "
                "VALUES (?, ?, 'ACCEPTED', 'claimed_before_dispatch', '[]')",
                (request.idempotencyKey, request.commandId),
            )
        return True, None

    def _finish(self, request, response):
        evidence = [asdict(item) for item in response.evidence[:MAX_EVIDENCE_ITEMS]]
        with closing(self._connect()) as db, db:
            cursor = db.execute(
                "UPDATE browser_command_receipts SET outcome = ?, reason = ?, evidence_json = ? "
                "WHERE idempotency_key = ? AND command_id = ? AND outcome = 'ACCEPTED'",
                (response.outcome, response.reason[:256],
                 json.dumps(evidence, separators=(",", ":")),
                 request.idempotencyKey, request.commandId),
            )
        return cursor.rowcount == 1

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

        try:
            claimed, prior = self._claim(request)
        except (OSError, sqlite3.Error):
            return CommandResponse(request.commandId, "REJECTED",
                                   "durable_journal_unavailable_do_not_execute")
        if not claimed:
            if prior is not None and prior.commandId != request.commandId:
                return CommandResponse(request.commandId, "REJECTED",
                                       "idempotency_key_command_id_mismatch")
            if prior is not None and prior.outcome in {"VERIFIED", "REJECTED"}:
                return prior
            if prior is not None and prior.reason == "journal_receipt_corrupt":
                return CommandResponse(request.commandId, "UNKNOWN", "journal_receipt_corrupt")
            return CommandResponse(request.commandId, "UNKNOWN",
                                   "uncertain_prior_attempt_do_not_retry")

        # Claim is committed before invoking any external browser side effect.
        # SEND has an additional receiver-side one-to-one authorization check;
        # a caller cannot bypass it merely by clearing the confirmation flag.
        if not request_confirmation_is_satisfied(request, user_confirmed):
            response = CommandResponse(request.commandId, "REJECTED",
                                       "explicit_user_confirmation_required")
        else:
            try:
                dispatched_at_ms = time.time_ns() // 1_000_000
                acknowledged = dispatch(request)
                if acknowledged is not True:
                    # A false acknowledgement can happen after a side effect was
                    # already issued. Preserve the idempotency claim as uncertain.
                    response = CommandResponse(request.commandId, "UNKNOWN",
                                               "dispatch_result_uncertain_do_not_retry")
                else:
                    evidence = verify(request)
                    if isinstance(evidence, CommandEvidence):
                        evidence = (evidence,)
                    elif not isinstance(evidence, (list, tuple)):
                        evidence = ()
                    matched = has_fresh_matched_evidence(evidence, dispatched_at_ms)
                    response = CommandResponse(
                        request.commandId, "VERIFIED" if matched else "EXECUTED_UNVERIFIED",
                        "fresh_postcondition_matched" if matched else "postcondition_not_verified",
                        tuple(evidence[:MAX_EVIDENCE_ITEMS]),
                    )
            except Exception as exc:
                response = CommandResponse(request.commandId, "UNKNOWN",
                                           "dispatch_or_verification_uncertain:" + type(exc).__name__)

        try:
            if not self._finish(request, response):
                return CommandResponse(request.commandId, "UNKNOWN",
                                       "outcome_uncertain_journal_write_failed_do_not_retry")
        except (OSError, sqlite3.Error):
            return CommandResponse(request.commandId, "UNKNOWN",
                                   "outcome_uncertain_journal_write_failed_do_not_retry")
        return response
