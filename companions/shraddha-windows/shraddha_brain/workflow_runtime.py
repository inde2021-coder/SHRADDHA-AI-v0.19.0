"""Fail-closed Windows workflow lifecycle; adapters consume ready_step only."""
from __future__ import annotations
import json
import os
import tempfile
import threading
from pathlib import Path
from typing import Any
from .brain_protocol import BrainEnvelope

class DpapiStore:
    """Single-file Windows DPAPI storage. Refuses plaintext fallback on non-Windows."""
    def __init__(self, path: str | Path):
        if os.name != "nt":
            raise RuntimeError("Windows DPAPI is required; encrypted workflow state is unavailable")
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()

    @staticmethod
    def _crypt(data: bytes, protect: bool) -> bytes:
        import ctypes
        from ctypes import wintypes
        class DATA_BLOB(ctypes.Structure):
            _fields_ = [("cbData", wintypes.DWORD), ("pbData", ctypes.POINTER(ctypes.c_byte))]
        crypt32, kernel32 = ctypes.windll.crypt32, ctypes.windll.kernel32
        source_buffer = ctypes.create_string_buffer(data)
        source = DATA_BLOB(len(data), ctypes.cast(source_buffer, ctypes.POINTER(ctypes.c_byte)))
        output = DATA_BLOB()
        if protect:
            ok = crypt32.CryptProtectData(ctypes.byref(source), "Shraddha Brain", None, None, None, 0, ctypes.byref(output))
        else:
            ok = crypt32.CryptUnprotectData(ctypes.byref(source), None, None, None, None, 0, ctypes.byref(output))
        if not ok:
            raise OSError("Windows DPAPI operation failed")
        try:
            return ctypes.string_at(output.pbData, output.cbData)
        finally:
            kernel32.LocalFree(output.pbData)

    def read(self) -> dict[str, Any]:
        with self._lock:
            if not self.path.exists():
                return {"schema": 1, "workflows": {}}
            clear = self._crypt(self.path.read_bytes(), protect=False)
            payload = json.loads(clear.decode("utf-8"))
            if payload.get("schema") != 1 or not isinstance(payload.get("workflows"), dict):
                raise ValueError("Encrypted workflow store schema is invalid")
            return payload

    def write(self, payload: dict[str, Any]) -> None:
        clear = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        encrypted = self._crypt(clear, protect=True)
        with self._lock:
            fd, temp_name = tempfile.mkstemp(prefix="shraddha-brain-", dir=str(self.path.parent))
            try:
                with os.fdopen(fd, "wb") as handle:
                    handle.write(encrypted)
                    handle.flush()
                    os.fsync(handle.fileno())
                os.replace(temp_name, self.path)
            finally:
                if os.path.exists(temp_name):
                    os.unlink(temp_name)

class WindowsBrainWorkflow:
    def __init__(self, store: DpapiStore):
        self.store, self._lock = store, threading.RLock()
        self.recover_after_restart()

    def submit(self, envelope: BrainEnvelope) -> dict[str, Any]:
        envelope.validate()
        if envelope.requires_clarification:
            return {"status": "NEEDS_CLARIFICATION", "question": envelope.clarification}
        with self._lock:
            data = self.store.read()
            workflows = data["workflows"]
            if envelope.request_id in workflows:
                return self.snapshot(workflows[envelope.request_id])
            incoming = {s.idempotency_key for s in envelope.steps}
            for saved in workflows.values():
                if incoming.intersection(s["idempotency_key"] for s in saved["steps"]):
                    return {"status": "DUPLICATE_BLOCKED", "message": "Matching action is already journaled"}
            workflow = {
                "request_id": envelope.request_id,
                "status": "WAITING_APPROVAL" if envelope.approval_required else "PLANNED",
                "goal": envelope.goal, "stop_requested": False,
                "steps": [{
                    "id": s.id, "capability": s.capability, "instruction": s.instruction,
                    "depends_on": list(s.depends_on), "risk": s.risk, "approval": s.approval,
                    "expected_outcome": s.expected_outcome, "idempotency_key": s.idempotency_key,
                    "receipt": None, "approved": False,
                } for s in envelope.steps],
            }
            workflows[envelope.request_id] = workflow
            self.store.write(data)
            return self.snapshot(workflow)

    def approve(self, request_id: str, step_ids: set[str], explicit: bool) -> dict[str, Any]:
        if not explicit or not step_ids:
            raise PermissionError("Explicit confirmation and exact step IDs are required")
        with self._lock:
            data = self.store.read()
            workflow = self._get(data, request_id)
            if workflow["status"] not in {"PLANNED", "WAITING_APPROVAL", "RUNNING"}:
                raise RuntimeError("Workflow cannot receive approval in its current state")
            known = {s["id"]: s for s in workflow["steps"]}
            if not step_ids.issubset(known) or any(known[s]["approval"] == "BLOCK" for s in step_ids):
                raise PermissionError("Approval contains a blocked or unknown step")
            for step_id in step_ids:
                known[step_id]["approved"] = True
            workflow["status"] = "RUNNING"
            self.store.write(data)
            return self.snapshot(workflow)

    def start(self, request_id: str) -> dict[str, Any]:
        return self._set_status(request_id, "PLANNED", "RUNNING")

    def pause(self, request_id: str) -> dict[str, Any]:
        return self._set_status(request_id, "RUNNING", "PAUSED")

    def resume(self, request_id: str) -> dict[str, Any]:
        return self._set_status(request_id, "PAUSED", "RUNNING")

    def stop(self, request_id: str) -> dict[str, Any]:
        with self._lock:
            data = self.store.read()
            workflow = self._get(data, request_id)
            workflow["status"], workflow["stop_requested"] = "CANCELLED", True
            for step in workflow["steps"]:
                step["approved"] = False
            self.store.write(data)
            return self.snapshot(workflow)

    def record_result(self, request_id: str, step_id: str, summary: str, evidence: str, verified: bool) -> dict[str, Any]:
        with self._lock:
            data = self.store.read()
            workflow = self._get(data, request_id)
            if workflow["status"] != "RUNNING" or workflow["stop_requested"]:
                raise RuntimeError("Workflow is not dispatchable")
            ready = self._ready_step(workflow)
            if ready is None or ready["id"] != step_id or ready["receipt"] is not None:
                raise RuntimeError("Step is not ready or was already recorded")
            verified = bool(verified and evidence.strip())
            ready["receipt"] = {"status": "COMPLETED" if verified else "NEEDS_REVIEW",
                                "summary": summary[:1000], "evidence": evidence[:2000] if verified else ""}
            if not verified:
                workflow["status"] = "NEEDS_REVIEW"
            elif all(s["receipt"] and s["receipt"]["status"] == "COMPLETED" for s in workflow["steps"]):
                workflow["status"] = "COMPLETED"
            self.store.write(data)
            return self.snapshot(workflow)

    def snapshot(self, workflow: dict[str, Any]) -> dict[str, Any]:
        return {"request_id": workflow["request_id"], "status": workflow["status"],
                "ready_step": self._ready_step(workflow),
                "pending_approval": [s["id"] for s in workflow["steps"] if s["approval"] == "BLOCK" or
                    (s["approval"] != "AUTO" and not s["approved"])],
                "stop_requested": workflow["stop_requested"]}

    def _ready_step(self, workflow: dict[str, Any]) -> dict[str, Any] | None:
        if workflow["status"] != "RUNNING" or workflow["stop_requested"]:
            return None
        receipts = {s["id"]: s["receipt"] for s in workflow["steps"]}
        for step in workflow["steps"]:
            if step["receipt"] is not None:
                continue
            if not all(receipts.get(dep) and receipts[dep]["status"] == "COMPLETED" for dep in step["depends_on"]):
                continue
            if step["approval"] == "BLOCK" or (step["approval"] != "AUTO" and not step["approved"]):
                continue
            return step
        return None

    def _set_status(self, request_id: str, expected: str, target: str) -> dict[str, Any]:
        with self._lock:
            data = self.store.read()
            workflow = self._get(data, request_id)
            if workflow["status"] != expected or workflow["stop_requested"]:
                raise RuntimeError("Workflow cannot change to requested state")
            workflow["status"] = target
            self.store.write(data)
            return self.snapshot(workflow)

    def recover_after_restart(self) -> None:
        with self._lock:
            data = self.store.read()
            changed = False
            for workflow in data["workflows"].values():
                if workflow["status"] == "RUNNING":
                    workflow["status"] = "NEEDS_REVIEW"
                    for step in workflow["steps"]:
                        if step["receipt"] is None:
                            step["approved"] = False
                    changed = True
            if changed:
                self.store.write(data)

    @staticmethod
    def _get(data: dict[str, Any], request_id: str) -> dict[str, Any]:
        try:
            return data["workflows"][request_id]
        except KeyError as exc:
            raise KeyError("Unknown Shraddha workflow") from exc
