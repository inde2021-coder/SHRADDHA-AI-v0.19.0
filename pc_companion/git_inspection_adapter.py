"""Universal workflow adapter for explicitly requested local Git inspection."""
from __future__ import annotations

from pathlib import Path

try:
    from .git_sentinel import inspect_git_workspace
except ImportError:
    from git_sentinel import inspect_git_workspace


class GitInspectionAdapter:
    name = "git_inspection"
    capabilities = {"git.inspect"}

    def __init__(self, inspector=inspect_git_workspace):
        self._inspect = inspector

    def observe(self, step: dict):
        if step.get("action") != "inspect_repository":
            raise ValueError("unsupported_git_inspection_action")
        path = step.get("target")
        if not isinstance(path, str) or not path.strip():
            raise ValueError("explicit_repository_path_required")
        root = Path(path).expanduser().resolve(strict=True)
        if not root.is_dir():
            raise ValueError("repository_path_not_directory")
        return {"repository": str(root), "read_only": True}

    def execute(self, step: dict, observation):
        if not isinstance(observation, dict) or observation.get("read_only") is not True:
            raise ValueError("invalid_git_inspection_observation")
        return self._inspect(observation["repository"])

    def verify(self, step: dict, before, execution):
        return (
            isinstance(execution, dict)
            and execution.get("mode") == "read_only_local_git_inspection"
            and execution.get("repository") == before.get("repository")
            and execution.get("mutations_performed") is False
            and execution.get("network_access") is False
        )
