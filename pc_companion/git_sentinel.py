"""Read-only local Git inspection; no Git writes, hooks, or network commands."""
from __future__ import annotations

import os
import shutil
import subprocess
from pathlib import Path
from typing import Callable

MAX_OUTPUT_CHARS = 12_000
DEFAULT_TIMEOUT_SECONDS = 5
ALLOWED_COMMANDS = (
    ("status", "--short", "--branch", "--untracked-files=no"),
    ("diff", "--stat", "--no-ext-diff", "--no-textconv"),
    ("log", "-8", "--oneline", "--decorate=short", "--no-color"),
)


class GitInspectionError(RuntimeError):
    pass


def _run_git(git: str, args: tuple[str, ...], cwd: Path, timeout: float,
             runner: Callable = subprocess.run) -> str:
    env = {
        "PATH": os.environ.get("PATH", ""),
        "SYSTEMROOT": os.environ.get("SYSTEMROOT", ""),
        "WINDIR": os.environ.get("WINDIR", ""),
        "TEMP": os.environ.get("TEMP", ""),
        "TMP": os.environ.get("TMP", ""),
        "LANG": "C",
        "LC_ALL": "C",
        "GIT_OPTIONAL_LOCKS": "0",
        "GIT_TERMINAL_PROMPT": "0",
        "GIT_CONFIG_NOSYSTEM": "1",
        "GIT_CONFIG_GLOBAL": os.devnull,
    }
    command = [git, "-c", "core.fsmonitor=false", "-c", "core.pager=cat",
               "-c", "diff.external=", *args]
    try:
        result = runner(command, cwd=str(cwd), env=env, capture_output=True,
                        text=True, timeout=timeout, check=False)
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise GitInspectionError("git_inspection_command_failed") from exc
    if result.returncode != 0:
        raise GitInspectionError("git_inspection_command_rejected")
    output = result.stdout or ""
    if len(output) > MAX_OUTPUT_CHARS:
        output = output[:MAX_OUTPUT_CHARS] + "\n[output truncated]"
    return output.strip()


def inspect_git_workspace(repo_path: str | os.PathLike, *,
                          timeout: float = DEFAULT_TIMEOUT_SECONDS,
                          runner: Callable = subprocess.run) -> dict:
    """Return bounded status/diff/log summaries for one explicitly selected repo."""
    if (not isinstance(timeout, (int, float)) or isinstance(timeout, bool)
            or not 0 < timeout <= 15):
        raise ValueError("invalid_git_inspection_timeout")
    try:
        root = Path(repo_path).expanduser().resolve(strict=True)
    except (OSError, RuntimeError, TypeError) as exc:
        raise GitInspectionError("repository_path_unavailable") from exc
    if not root.is_dir():
        raise GitInspectionError("repository_path_not_directory")
    git = shutil.which("git")
    if not git:
        raise GitInspectionError("git_not_installed")
    top = _run_git(git, ("rev-parse", "--show-toplevel"), root, timeout, runner)
    if not top:
        raise GitInspectionError("not_a_git_repository")
    canonical_top = Path(top).resolve()
    if canonical_top != root:
        raise GitInspectionError("repository_root_must_be_selected_explicitly")
    status, diff, history = (_run_git(git, command, root, timeout, runner)
                             for command in ALLOWED_COMMANDS)
    return {
        "mode": "read_only_local_git_inspection",
        "network_access": False,
        "mutations_performed": False,
        "repository": str(canonical_top),
        "status": status,
        "diff_summary": diff,
        "recent_commits": history,
    }
