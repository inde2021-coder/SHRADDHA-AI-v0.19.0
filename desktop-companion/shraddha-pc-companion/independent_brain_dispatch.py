"""Typed Windows capability boundary for Independent Brain workflows.

Adapters must be registered explicitly by the PC application. There is deliberately
no shell/eval fallback and no automatic retry after an uncertain external outcome.
"""
from __future__ import annotations
from dataclasses import dataclass
import threading
from typing import Callable, Mapping
from independent_brain_workflow import WindowsBrainWorkflow

@dataclass(frozen=True)
class AdapterResult:
    summary: str
    evidence: str
    verified: bool

class CapabilityNotConfigured(RuntimeError):
    """An adapter exists but its optional local provider/configuration is unavailable."""


class StepDeclined(RuntimeError):
    """The local operator explicitly declined an action before it was performed."""


CapabilityHandler = Callable[[Mapping[str, object]], AdapterResult]

class WindowsCapabilityDispatcher:
    def __init__(self, workflow: WindowsBrainWorkflow):
        self.workflow = workflow
        self._handlers: dict[str, CapabilityHandler] = {}
        self._dispatch_lock = threading.Lock()

    def register(self, capability: str, handler: CapabilityHandler) -> None:
        if not capability or len(capability) > 100:
            raise ValueError("Invalid capability identifier")
        if capability in self._handlers:
            raise ValueError("A Windows adapter is already registered for this capability")
        if not callable(handler):
            raise TypeError("Capability handler must be callable")
        self._handlers[capability] = handler

    def available_capabilities(self) -> tuple[str, ...]:
        return tuple(sorted(self._handlers))

    def dispatch_one(self, workflow_id: str, exact_step_id: str, explicit_local_confirmation: bool) -> dict[str, object]:
        # Serialize side effects in this process: two concurrent requests cannot both
        # observe the same ready step and execute it twice.
        with self._dispatch_lock:
            return self._dispatch_one_locked(workflow_id, exact_step_id, explicit_local_confirmation)

    def _dispatch_one_locked(self, workflow_id: str, exact_step_id: str, explicit_local_confirmation: bool) -> dict[str, object]:
        if not explicit_local_confirmation:
            raise PermissionError("Local Windows confirmation is required before dispatch")
        data = self.workflow.store.read()
        entry = self.workflow._get(data, workflow_id)
        ready = self.workflow.next_ready(entry)
        if ready is None or ready.get("id") != exact_step_id:
            raise RuntimeError("The requested step is not the single currently-ready workflow step")
        capability = str(ready.get("capability", ""))
        handler = self._handlers.get(capability)
        if handler is None:
            return {
                "status": "CAPABILITY_UNAVAILABLE",
                "step_id": exact_step_id,
                "capability": capability,
                "message": "No typed Windows adapter is registered; no action was executed.",
            }
        try:
            result = handler(dict(ready))
            if not isinstance(result, AdapterResult):
                raise TypeError("Windows adapter must return AdapterResult")
            snapshot = self.workflow.record_result(
                workflow_id, exact_step_id, result.summary, result.evidence, result.verified
            )
            return {"status": snapshot["status"], "step_id": exact_step_id,
                    "verified": bool(result.verified), "snapshot": snapshot}
        except CapabilityNotConfigured as exc:
            return {"status": "CAPABILITY_UNAVAILABLE", "step_id": exact_step_id,
                    "message": str(exc)[:300], "automatic_retry": False}
        except StepDeclined as exc:
            return {"status": "STEP_DECLINED", "step_id": exact_step_id,
                    "message": str(exc)[:300], "automatic_retry": False}
        except Exception as exc:
            # Handler outcome may be uncertain after an exception. Never auto-replay it.
            try:
                snapshot = self.workflow.record_result(
                    workflow_id, exact_step_id, "Windows adapter raised an exception.",
                    "", False
                )
                state = snapshot["status"]
            except Exception:
                state = "NEEDS_REVIEW"
            return {"status": state, "step_id": exact_step_id,
                    "message": str(exc)[:300], "automatic_retry": False}
