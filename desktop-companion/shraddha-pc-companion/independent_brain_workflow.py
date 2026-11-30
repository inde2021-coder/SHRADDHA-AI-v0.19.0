"""DPAPI-backed, fail-closed task journal for the Shraddha Windows companion."""
from __future__ import annotations
import json
import os
import re
import tempfile
import threading
from pathlib import Path
from typing import Any
from independent_brain_protocol import BrainEnvelope

class DpapiStore:
    def __init__(self, path: str | Path):
        if os.name != "nt":
            raise RuntimeError("Windows DPAPI unavailable; refusing plaintext workflow storage")
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.lock = threading.RLock()

    @staticmethod
    def crypt(data: bytes, protect: bool) -> bytes:
        import ctypes
        from ctypes import wintypes

        class Blob(ctypes.Structure):
            _fields_ = [
                ("cbData", wintypes.DWORD),
                ("pbData", ctypes.POINTER(ctypes.c_byte)),
            ]

        crypt32 = ctypes.WinDLL("crypt32", use_last_error=True)
        kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
        crypt32.CryptProtectData.argtypes = [
            ctypes.POINTER(Blob), wintypes.LPCWSTR, ctypes.c_void_p, ctypes.c_void_p,
            ctypes.c_void_p, wintypes.DWORD, ctypes.POINTER(Blob)
        ]
        crypt32.CryptProtectData.restype = wintypes.BOOL
        crypt32.CryptUnprotectData.argtypes = [
            ctypes.POINTER(Blob), ctypes.POINTER(wintypes.LPWSTR), ctypes.c_void_p,
            ctypes.c_void_p, ctypes.c_void_p, wintypes.DWORD, ctypes.POINTER(Blob)
        ]
        crypt32.CryptUnprotectData.restype = wintypes.BOOL
        kernel32.LocalFree.argtypes = [ctypes.c_void_p]
        kernel32.LocalFree.restype = ctypes.c_void_p

        source_buffer = ctypes.create_string_buffer(data)
        source = Blob(len(data), ctypes.cast(source_buffer, ctypes.POINTER(ctypes.c_byte)))
        output = Blob()
        description = wintypes.LPWSTR()
        if protect:
            ok = crypt32.CryptProtectData(
                ctypes.byref(source), "Shraddha Brain", None, None, None, 0, ctypes.byref(output)
            )
        else:
            ok = crypt32.CryptUnprotectData(
                ctypes.byref(source), ctypes.byref(description), None, None, None, 0, ctypes.byref(output)
            )
        if not ok:
            error = ctypes.get_last_error()
            raise OSError(error, "Windows DPAPI operation failed")
        try:
            return ctypes.string_at(output.pbData, output.cbData)
        finally:
            kernel32.LocalFree(ctypes.cast(output.pbData, ctypes.c_void_p))
            if description:
                kernel32.LocalFree(ctypes.cast(description, ctypes.c_void_p))

    def read(self) -> dict[str, Any]:
        with self.lock:
            if not self.path.exists():
                return {"schema": 1, "workflows": {}}
            clear = self.crypt(self.path.read_bytes(), False)
            data = json.loads(clear.decode("utf-8"))
            if data.get("schema") != 1 or not isinstance(data.get("workflows"), dict):
                raise ValueError("Encrypted brain journal schema mismatch")
            return data

    def write(self, data: dict[str, Any]) -> None:
        encrypted = self.crypt(json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode("utf-8"), True)
        with self.lock:
            fd, tmp = tempfile.mkstemp(prefix="shraddha-brain-", dir=str(self.path.parent))
            try:
                with os.fdopen(fd, "wb") as stream:
                    stream.write(encrypted); stream.flush(); os.fsync(stream.fileno())
                os.replace(tmp, self.path)
            finally:
                if os.path.exists(tmp):
                    os.unlink(tmp)

class WindowsBrainWorkflow:
    def __init__(self, store: DpapiStore):
        self.store, self.lock = store, threading.RLock()
        self.recover_after_restart()

    def submit(self, envelope: BrainEnvelope) -> dict[str, Any]:
        envelope.validate()
        if envelope.requires_clarification:
            return {"status": "NEEDS_CLARIFICATION", "question": envelope.clarification}
        with self.lock:
            data = self.store.read()
            saved = data["workflows"]
            if envelope.request_id in saved:
                return self.snapshot(saved[envelope.request_id])
            keys = {s.idempotency_key for s in envelope.steps}
            for old in saved.values():
                if keys.intersection(s["idempotency_key"] for s in old["steps"]):
                    return {"status": "DUPLICATE_BLOCKED"}
            entry = {"request_id": envelope.request_id,
                "status": "WAITING_APPROVAL" if envelope.approval_required else "PLANNED",
                "goal": envelope.goal, "stop_requested": False,
                "steps": [{"id": s.id, "capability": s.capability, "instruction": s.instruction,
                    "depends_on": list(s.depends_on), "risk": s.risk, "approval": s.approval,
                    "expected_outcome": s.expected_outcome, "idempotency_key": s.idempotency_key,
                    "approved": False, "receipt": None} for s in envelope.steps]}
            saved[envelope.request_id] = entry
            self.store.write(data)
            return self.snapshot(entry)

    def start(self, workflow_id: str) -> dict[str, Any]:
        return self._transition(workflow_id, "PLANNED", "RUNNING")

    def approve(self, workflow_id: str, exact_step_ids: set[str], explicit: bool) -> dict[str, Any]:
        if not explicit or not exact_step_ids:
            raise PermissionError("Explicit confirmation for exact step IDs is required")
        with self.lock:
            data = self.store.read(); entry = self._get(data, workflow_id)
            known = {s["id"]: s for s in entry["steps"]}
            if entry["status"] not in {"PLANNED", "WAITING_APPROVAL", "RUNNING"} or not exact_step_ids.issubset(known):
                raise PermissionError("Workflow or approval scope is invalid")
            if any(known[s]["approval"] == "BLOCK" for s in exact_step_ids):
                raise PermissionError("BLOCK steps cannot be approved")
            for step_id in exact_step_ids: known[step_id]["approved"] = True
            entry["status"] = "RUNNING"; self.store.write(data)
            return self.snapshot(entry)

    def pause(self, workflow_id: str) -> dict[str, Any]:
        return self._transition(workflow_id, "RUNNING", "PAUSED")

    def resume(self, workflow_id: str) -> dict[str, Any]:
        return self._transition(workflow_id, "PAUSED", "RUNNING")

    def stop(self, workflow_id: str) -> dict[str, Any]:
        with self.lock:
            data = self.store.read(); entry = self._get(data, workflow_id)
            if entry["status"] not in {"PLANNED", "WAITING_APPROVAL", "RUNNING", "PAUSED", "NEEDS_REVIEW"}:
                raise RuntimeError("A terminal workflow cannot be stopped or rewritten")
            entry["status"], entry["stop_requested"] = "CANCELLED", True
            for step in entry["steps"]: step["approved"] = False
            self.store.write(data); return self.snapshot(entry)

    def next_ready(self, entry: dict[str, Any]) -> dict[str, Any] | None:
        if entry["status"] != "RUNNING" or entry["stop_requested"]: return None
        receipts = {s["id"]: s["receipt"] for s in entry["steps"]}
        for step in entry["steps"]:
            if step["receipt"] is not None: continue
            if not all(receipts.get(dep) and receipts[dep]["status"] == "COMPLETED" for dep in step["depends_on"]): continue
            if step["approval"] == "BLOCK" or (step["approval"] != "AUTO" and not step["approved"]): continue
            return step
        return None

    def record_result(self, workflow_id: str, step_id: str, summary: str, evidence: str, verified: bool) -> dict[str, Any]:
        with self.lock:
            data = self.store.read(); entry = self._get(data, workflow_id)
            ready = self.next_ready(entry)
            if entry["status"] != "RUNNING" or ready is None or ready["id"] != step_id:
                raise RuntimeError("Step is not currently dispatchable")
            verified = bool(verified and evidence.strip())
            ready["receipt"] = {"status": "COMPLETED" if verified else "NEEDS_REVIEW",
                "summary": summary[:1000], "evidence": evidence[:2000] if verified else ""}
            if not verified: entry["status"] = "NEEDS_REVIEW"
            elif all(s["receipt"] and s["receipt"]["status"] == "COMPLETED" for s in entry["steps"]):
                entry["status"] = "COMPLETED"
            self.store.write(data); return self.snapshot(entry)

    def snapshot(self, entry: dict[str, Any]) -> dict[str, Any]:
        results = []
        whatsapp_message_ids = []
        for step in entry["steps"]:
            receipt = step.get("receipt")
            if receipt is None:
                continue
            evidence = str(receipt.get("evidence", ""))
            wamid_match = re.search(r"wamid=([^;\s]+)", evidence)
            if wamid_match:
                whatsapp_message_ids.append(wamid_match.group(1)[:220])
            results.append({
                "step_id": step["id"],
                "capability": step["capability"],
                "status": receipt.get("status", "UNKNOWN"),
                "summary": str(receipt.get("summary", ""))[:500],
                "evidence": str(receipt.get("evidence", ""))[:500],
            })
        return {"request_id": entry["request_id"], "status": entry["status"],
            "ready_step": self.next_ready(entry),
            "pending_approval": [s["id"] for s in entry["steps"]
                if s["approval"] not in {"AUTO", "BLOCK"} and not s["approved"]],
            "blocked_steps": [s["id"] for s in entry["steps"] if s["approval"] == "BLOCK"],
            "review_steps": [s["id"] for s in entry["steps"]
                if s["receipt"] is not None and s["receipt"]["status"] == "NEEDS_REVIEW"],
            "not_executed_steps": [s["id"] for s in entry["steps"]
                if s["receipt"] is not None and s["receipt"]["status"] == "NOT_EXECUTED"],
            "step_results": results[-10:],
            "whatsapp_message_ids": whatsapp_message_ids[-10:],
            "stop_requested": entry["stop_requested"]}

    def list_recoverable(self, limit: int = 20) -> list[dict[str, Any]]:
        """List paused/interrupted workflows without mutating or dispatching them."""
        if type(limit) is not int or not 1 <= limit <= 100:
            raise ValueError("Recoverable workflow list limit must be between 1 and 100")
        with self.lock:
            records = self.store.read()["workflows"]
            result = []
            for entry in reversed(list(records.values())):
                if entry.get("status") not in {"NEEDS_REVIEW", "PAUSED"} or entry.get("stop_requested"):
                    continue
                snapshot = self.snapshot(entry)
                result.append({
                    "request_id": snapshot["request_id"],
                    "status": snapshot["status"],
                    "goal": str(entry.get("goal", ""))[:300],
                    "review_steps": snapshot["review_steps"],
                    "not_executed_steps": snapshot["not_executed_steps"],
                    "pending_approval": snapshot["pending_approval"],
                })
                if len(result) >= limit:
                    break
            return result

    def preview_resume(self, workflow_id: str) -> dict[str, Any]:
        """Return a read-only recovery preview; never changes workflow state or runs a step."""
        with self.lock:
            entry = self._get(self.store.read(), workflow_id)
            snapshot = self.snapshot(entry)
            status = entry["status"]
            safe = False
            message = "This workflow is not in a resumable state."
            pending_approval: list[str] = []
            next_step: str | None = None

            if entry["stop_requested"] or status in {"CANCELLED", "COMPLETED"}:
                message = "Stopped or completed workflows cannot be resumed."
            elif status == "PAUSED":
                safe = True
                message = "Paused workflow can be resumed after local confirmation."
                completed = {
                    step["id"] for step in entry["steps"]
                    if step["receipt"] is not None and step["receipt"]["status"] == "COMPLETED"
                }
                pending_approval = list(snapshot.get("pending_approval", []))
                for step in entry["steps"]:
                    if step["receipt"] is not None or step["approval"] == "BLOCK":
                        continue
                    if not all(dependency in completed for dependency in step["depends_on"]):
                        continue
                    if step["approval"] == "AUTO" or step["approved"]:
                        next_step = step["id"]
                        break
            elif status == "NEEDS_REVIEW":
                receipts = [step["receipt"] for step in entry["steps"] if step["receipt"] is not None]
                safe = bool(receipts) and all(
                    receipt["status"] in {"COMPLETED", "NOT_EXECUTED"} for receipt in receipts
                )
                if safe:
                    message = "All interrupted actions are reconciled. Non-automatic steps require fresh approval; automatic steps may run after local resume confirmation."
                    completed = {
                        step["id"] for step in entry["steps"]
                        if step["receipt"] is not None and step["receipt"]["status"] == "COMPLETED"
                    }
                    for step in entry["steps"]:
                        receipt = step["receipt"]
                        will_be_unexecuted = receipt is None or receipt["status"] == "NOT_EXECUTED"
                        if will_be_unexecuted and step["approval"] not in {"AUTO", "BLOCK"}:
                            pending_approval.append(step["id"])
                        if next_step is None and will_be_unexecuted and step["approval"] == "AUTO" and all(
                            dependency in completed for dependency in step["depends_on"]
                        ):
                            next_step = step["id"]
                else:
                    message = "At least one interrupted action still needs target-side reconciliation."
            return {
                "request_id": workflow_id,
                "workflow_id": workflow_id,
                "status": status,
                "ready_step": snapshot["ready_step"],
                "step_results": snapshot["step_results"],
                "whatsapp_message_ids": snapshot["whatsapp_message_ids"],
                "review_steps": snapshot["review_steps"],
                "not_executed_steps": snapshot["not_executed_steps"],
                "pending_approval": pending_approval,
                "blocked_steps": snapshot["blocked_steps"],
                "resume_preview": {
                    "safe_to_resume": safe,
                    "next_step": next_step,
                    "message": message,
                },
            }

    def reconcile_interrupted(self, workflow_id: str, step_id: str, observed_completed: bool,
                              evidence: str, explicit: bool) -> dict[str, Any]:
        if not explicit or not evidence.strip() or len(evidence) > 2000:
            raise PermissionError("Explicit confirmation and target-side evidence are required")
        with self.lock:
            data = self.store.read(); entry = self._get(data, workflow_id)
            if entry["status"] != "NEEDS_REVIEW" or entry["stop_requested"]:
                raise RuntimeError("Only an interrupted workflow awaiting review can be reconciled")
            step = next((s for s in entry["steps"] if s["id"] == step_id), None)
            if step is None or step["receipt"] is None or step["receipt"]["status"] != "NEEDS_REVIEW":
                raise ValueError("Only the exact interrupted step can be reconciled; unstarted steps cannot be marked complete")
            if observed_completed:
                step["receipt"] = {"status": "COMPLETED", "summary": "Manually inspected and confirmed complete",
                                   "evidence": evidence[:2000]}
                if all(s["receipt"] and s["receipt"]["status"] == "COMPLETED" for s in entry["steps"]):
                    entry["status"] = "COMPLETED"
            else:
                # The local operator inspected the target and supplied evidence that the
                # side effect did not occur. Keep this distinct from an unknown outcome.
                step["receipt"] = {"status": "NOT_EXECUTED", "summary": "Manually inspected; action did not occur",
                                   "evidence": evidence[:2000]}
            self.store.write(data)
            return self.snapshot(entry)

    def resume_after_review(self, workflow_id: str, explicit: bool) -> dict[str, Any]:
        if not explicit:
            raise PermissionError("Explicit user confirmation is required")
        with self.lock:
            data = self.store.read(); entry = self._get(data, workflow_id)
            if entry["status"] != "NEEDS_REVIEW" or entry["stop_requested"]:
                raise RuntimeError("Workflow is not awaiting manual recovery")
            receipts = [s["receipt"] for s in entry["steps"] if s["receipt"] is not None]
            if any(receipt["status"] not in {"COMPLETED", "NOT_EXECUTED"} for receipt in receipts):
                raise RuntimeError("Every uncertain side effect must be reconciled before continuation")
            for step in entry["steps"]:
                if step["receipt"] and step["receipt"]["status"] == "NOT_EXECUTED":
                    step["receipt"] = None
                if step["receipt"] is None:
                    # Every action that has not yet run must receive fresh approval.
                    step["approved"] = False
            entry["status"] = "COMPLETED" if all(
                s["receipt"] and s["receipt"]["status"] == "COMPLETED" for s in entry["steps"]
            ) else "RUNNING"
            self.store.write(data)
            return self.snapshot(entry)

    def recover_after_restart(self) -> None:
        with self.lock:
            data = self.store.read(); changed = False
            for entry in data["workflows"].values():
                if entry["status"] != "RUNNING":
                    continue
                completed = {
                    s["id"] for s in entry["steps"]
                    if s["receipt"] and s["receipt"]["status"] == "COMPLETED"
                }
                # Only a step that was actually eligible for dispatch can have
                # an uncertain side effect. A merely pending approval is not
                # evidence that an action was in flight.
                interrupted = next((s for s in entry["steps"] if s["receipt"] is None and
                    all(dep in completed for dep in s["depends_on"]) and
                    (s["approval"] == "AUTO" or s["approved"])), None)
                all_completed = all(
                    s["receipt"] is not None and s["receipt"]["status"] == "COMPLETED"
                    for s in entry["steps"]
                )
                if all_completed:
                    entry["status"] = "COMPLETED"
                elif interrupted is not None:
                    interrupted["receipt"] = {
                        "status": "NEEDS_REVIEW",
                        "summary": "Process stopped while this eligible step may have been in flight",
                        "evidence": "",
                    }
                    entry["status"] = "NEEDS_REVIEW"
                else:
                    # No step was eligible to run. Preserve completed receipts
                    # and expose the workflow as paused instead of fabricating
                    # an interrupted side effect for a step awaiting approval.
                    entry["status"] = "PAUSED"
                for step in entry["steps"]:
                    if step["receipt"] is None:
                        step["approved"] = False
                changed = True
            if changed:
                self.store.write(data)

    def _transition(self, workflow_id: str, expected: str, target: str) -> dict[str, Any]:
        with self.lock:
            data = self.store.read(); entry = self._get(data, workflow_id)
            if entry["status"] != expected or entry["stop_requested"]:
                raise RuntimeError("Invalid workflow state transition")
            entry["status"] = target; self.store.write(data); return self.snapshot(entry)

    @staticmethod
    def _get(data: dict[str, Any], workflow_id: str) -> dict[str, Any]:
        try: return data["workflows"][workflow_id]
        except KeyError as exc: raise KeyError("Unknown Shraddha workflow") from exc
