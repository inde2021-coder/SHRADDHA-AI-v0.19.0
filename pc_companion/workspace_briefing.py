"""User-invoked, read-only Chronos-lite workstation briefing.

Unlike ULTRON's watchdog, this adapter never polls in the background, reads
clipboard contents, stores activity history, or changes power/performance state.
"""
from __future__ import annotations

from datetime import datetime, timezone
import time
from typing import Callable

try:
    from .workspace_profiles import WorkspaceProfilePolicy
    from .windows_hardware import get_hardware_status
except ImportError:
    from workspace_profiles import WorkspaceProfilePolicy
    from windows_hardware import get_hardware_status


class WorkspaceBriefing:
    def __init__(
        self,
        hardware_reader: Callable[[], dict] | None = None,
        clock: Callable[[], float] = time.time,
    ):
        self._hardware_reader = hardware_reader or get_hardware_status
        self._clock = clock

    def capture(
        self,
        *,
        user_approved: bool = False,
        profile: str = "general",
        include_hardware: bool = True,
    ) -> dict:
        if user_approved is not True:
            raise PermissionError("explicit_user_approval_required")
        if type(include_hardware) is not bool:
            raise ValueError("invalid_hardware_consent")
        policy = WorkspaceProfilePolicy(profile)
        result = {
            "captured_at": datetime.fromtimestamp(self._clock(), timezone.utc).isoformat(),
            "workspace_profile": policy.active_profile.name,
            "capture_mode": "one_shot_read_only",
            "background_monitoring": False,
            "activity_history_saved": False,
        }
        if include_hardware:
            status = self._hardware_reader()
            if not isinstance(status, dict):
                raise RuntimeError("hardware_status_unavailable")
            # Expose only aggregate telemetry; no process list, window title,
            # clipboard, file paths, or device identifiers are returned.
            gpu = status.get("gpu")
            temperature = status.get("temperature")
            result["hardware"] = {
                "platform": status.get("platform"),
                "cpu": status.get("cpu") if isinstance(status.get("cpu"), dict) else {},
                "memory": status.get("memory") if isinstance(status.get("memory"), dict) else {},
                "battery": status.get("battery") if isinstance(status.get("battery"), dict) else None,
                "gpu": {"available": isinstance(gpu, dict) and gpu.get("available") is True},
                "temperature": {
                    "available": isinstance(temperature, dict) and temperature.get("available") is True
                },
            }
        return result
