"""Strict metadata-only contract for selected Office recovery previews."""
from __future__ import annotations

import re


def safe_recovery_preview(item, prepared):
    if not isinstance(item, dict) or not isinstance(prepared, dict):
        raise ValueError("Recovery preview metadata must be objects.")
    recovery_id = prepared.get("recovery_id")
    completed = prepared.get("completed_steps")
    total = prepared.get("total_steps", item.get("total_steps", 0))
    if not isinstance(recovery_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", recovery_id):
        raise ValueError("Invalid recovery identifier.")
    if type(completed) is not int or type(total) is not int or not 0 <= completed <= total <= 30:
        raise ValueError("Invalid recovery step counts.")
    operation = item.get("next_operation") or ""
    if not isinstance(operation, str) or (operation and not re.fullmatch(r"[a-z0-9_]{1,48}", operation)):
        operation = ""
    state = item.get("state", "")
    if not isinstance(state, str):
        state = ""
    return {
        "recovery_id": recovery_id,
        "state": state[:24],
        "completed_steps": completed,
        "total_steps": total,
        "remaining_steps": total - completed,
        "next_operation": operation,
        "requires_inspection": item.get("requires_inspection") is True,
        "execution_approved": False,
    }
