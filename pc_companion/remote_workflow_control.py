"""Validation for authenticated Android-to-Windows workflow controls."""
import re

CONTROL_COMMANDS = frozenset({"pause", "resume", "cancel", "retry"})
_REQUEST_ID = re.compile(r"[A-Za-z0-9_-]{16,64}")
_WORKFLOW_ID = re.compile(r"[A-Za-z0-9_-]{12,64}")


def validate_remote_workflow_control(request_id, payload, now_ms):
    if not isinstance(request_id, str) or _REQUEST_ID.fullmatch(request_id) is None:
        raise ValueError("invalid_request_id")
    if not isinstance(payload, dict):
        raise ValueError("invalid_payload")
    command = payload.get("command")
    workflow_id = payload.get("workflowId", "")
    created_at = payload.get("createdAt")
    if not isinstance(command, str) or command not in CONTROL_COMMANDS:
        raise ValueError("unsupported_control")
    if not isinstance(workflow_id, str) or (
        workflow_id and _WORKFLOW_ID.fullmatch(workflow_id) is None
    ):
        raise ValueError("invalid_workflow_id")
    if isinstance(created_at, bool) or not isinstance(created_at, int) or created_at <= 0:
        raise ValueError("invalid_timestamp")
    age = now_ms - created_at
    if age < -60_000 or age > 120_000:
        raise ValueError("expired_control")
    return command, workflow_id
