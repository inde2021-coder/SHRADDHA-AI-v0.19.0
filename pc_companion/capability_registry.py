"""Runtime capability registry for official APIs and guarded UI adapters."""
from __future__ import annotations

from dataclasses import dataclass
from typing import Protocol, Any

try:
    from .workspace_profiles import WorkspaceProfilePolicy
except ImportError:
    from workspace_profiles import WorkspaceProfilePolicy


class TaskAdapter(Protocol):
    """Adapters must observe current state and independently verify side effects."""
    name: str
    capabilities: set[str]

    def observe(self, step: dict) -> Any: ...
    def execute(self, step: dict, observation: Any) -> Any: ...
    def verify(self, step: dict, before: Any, execution: Any) -> bool: ...


@dataclass(frozen=True)
class Capability:
    name: str
    adapter_name: str
    available: bool
    reason: str = ""


class CapabilityRegistry:
    """No implicit fallback: every capability must be explicitly registered."""
    def __init__(self):
        self._adapters: dict[str, TaskAdapter] = {}
        self._capabilities: dict[str, Capability] = {}
        self.workspace_profiles = WorkspaceProfilePolicy()

    def register(self, adapter: TaskAdapter):
        name = getattr(adapter, "name", None)
        capabilities = getattr(adapter, "capabilities", None)
        if not isinstance(name, str) or not name.strip() or not isinstance(capabilities, (set, frozenset)):
            raise ValueError("invalid_adapter_registration")
        if name in self._adapters:
            raise ValueError("duplicate_adapter_name")
        clean = set()
        for capability in capabilities:
            if not isinstance(capability, str) or not capability.strip() or len(capability) > 100:
                raise ValueError("invalid_capability_name")
            if capability in self._capabilities:
                raise ValueError("duplicate_capability")
            clean.add(capability)
        for capability in clean:
            self._capabilities[capability] = Capability(capability, name, True)
        self._adapters[name] = adapter

    def mark_unavailable(self, capability: str, reason: str):
        if not isinstance(capability, str) or not capability.strip():
            raise ValueError("invalid_capability_name")
        if not isinstance(reason, str) or not reason.strip() or len(reason) > 300:
            raise ValueError("invalid_capability_reason")
        self._capabilities[capability] = Capability(capability, "", False, reason)

    def set_workspace_profile(self, name: str):
        """Select a local allowlist; this never registers or grants new capabilities."""
        return self.workspace_profiles.activate(name)

    def resolve(self, capability: str):
        if not self.workspace_profiles.allows(capability):
            raise LookupError(
                f"capability_blocked_by_workspace_profile:{self.workspace_profiles.active_profile.name}:{capability}"
            )
        item = self._capabilities.get(capability)
        if item is None:
            raise LookupError(f"unsupported_capability:{capability}")
        if not item.available:
            raise LookupError(f"capability_unavailable:{capability}:{item.reason}")
        adapter = self._adapters.get(item.adapter_name)
        if adapter is None:
            raise LookupError(f"adapter_not_loaded:{capability}")
        return adapter

    def preflight(self, steps):
        """Resolve every step before any side effect, preventing partial surprise."""
        resolved = []
        missing = []
        for step in steps:
            try:
                resolved.append(self.resolve(step.capability))
            except LookupError as exc:
                missing.append(str(exc))
        if missing:
            raise LookupError(";".join(missing))
        return tuple(resolved)

    def inventory(self):
        return tuple(self._capabilities[key] for key in sorted(self._capabilities))
