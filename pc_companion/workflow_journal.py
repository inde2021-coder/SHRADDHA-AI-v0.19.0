"""Crash-safe metadata journal for PC Companion remote workflows.

Only execution metadata is persisted. Action payloads (which may contain user text)
are deliberately kept in memory and never written to this journal.
"""
import json
import math
import os
import re
import tempfile
import time
from pathlib import Path


class RemoteWorkflowJournal:
    VERSION = 1
    MAX_RECORDS = 40

    def __init__(self, path):
        self.path = Path(path)

    def _read(self):
        try:
            raw = json.loads(self.path.read_text(encoding="utf-8"))
        except FileNotFoundError:
            return {}
        except (OSError, ValueError, TypeError) as exc:
            raise RuntimeError("Workflow journal is unreadable; refusing recovery or new actions.") from exc
        if not isinstance(raw, dict) or raw.get("version") != self.VERSION:
            raise RuntimeError("Workflow journal version or root is invalid; refusing recovery.")
        records = raw.get("workflows")
        if not isinstance(records, dict):
            raise RuntimeError("Workflow journal records are invalid; refusing recovery.")
        clean = {}
        for workflow_id, item in records.items():
            if (not isinstance(workflow_id, str) or
                    re.fullmatch(r"[A-Za-z0-9_-]{12,64}", workflow_id) is None or
                    not isinstance(item, dict)):
                raise RuntimeError("Workflow journal contains an invalid record; refusing recovery.")
            peer = item.get("peer_id")
            state = item.get("state")
            index = item.get("next_index")
            total = item.get("total")
            if (not isinstance(peer, str) or
                    re.fullmatch(r"[A-Za-z0-9_-]{1,100}", peer) is None or
                    not isinstance(state, str) or
                    state not in {"running", "paused", "cancelled", "completed", "interrupted", "uncertain"} or
                    type(index) is not int or type(total) is not int or
                    not 0 <= index <= total <= 5):
                raise RuntimeError("Workflow journal checkpoint is invalid; refusing recovery.")
            in_flight = item.get("in_flight")
            if type(in_flight) is not bool:
                raise RuntimeError("Workflow journal in-flight marker is invalid; refusing recovery.")
            timestamp = item.get("updated_at", 0)
            try:
                timestamp_value = float(timestamp)
            except (OverflowError, TypeError, ValueError):
                timestamp_value = 0.0
            if (isinstance(timestamp, bool) or
                    not isinstance(timestamp, (int, float)) or
                    not math.isfinite(timestamp_value) or timestamp_value < 0):
                timestamp_value = 0.0
            clean[workflow_id] = {
                "peer_id": peer, "state": state, "next_index": index,
                "total": total, "in_flight": in_flight,
                "updated_at": timestamp_value,
            }
        return clean

    def _write(self, records):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        payload = json.dumps(
            {"version": self.VERSION, "workflows": records},
            ensure_ascii=False, separators=(",", ":")
        )
        fd, temporary = tempfile.mkstemp(prefix=self.path.name + ".", dir=str(self.path.parent))
        try:
            # Journal metadata can reveal workflow timing and paired-device IDs.
            # Keep it owner-only where the platform supports POSIX permissions.
            try:
                os.fchmod(fd, 0o600)
            except (AttributeError, OSError):
                pass
            with os.fdopen(fd, "w", encoding="utf-8") as stream:
                stream.write(payload)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temporary, self.path)
            # Persist the directory entry update as well as the file contents.
            if hasattr(os, "O_DIRECTORY"):
                try:
                    directory_fd = os.open(str(self.path.parent), os.O_RDONLY | os.O_DIRECTORY)
                    try:
                        os.fsync(directory_fd)
                    finally:
                        os.close(directory_fd)
                except OSError:
                    # Some filesystems do not support directory fsync.
                    pass
        finally:
            try:
                if os.path.exists(temporary):
                    os.unlink(temporary)
            except OSError:
                pass

    def checkpoint(self, workflow_id, peer_id, state, next_index, total, in_flight=False):
        if (not isinstance(workflow_id, str) or
                re.fullmatch(r"[A-Za-z0-9_-]{12,64}", workflow_id) is None):
            raise ValueError("Invalid workflow journal ID.")
        if (not isinstance(state, str) or
                state not in {"running", "paused", "cancelled", "completed", "interrupted", "uncertain"}):
            raise ValueError("Invalid workflow journal state.")
        if (not isinstance(peer_id, str) or
                re.fullmatch(r"[A-Za-z0-9_-]{1,100}", peer_id) is None or
                type(in_flight) is not bool or
                type(next_index) is not int or type(total) is not int or
                not 0 <= next_index <= total <= 5):
            raise ValueError("Invalid workflow journal checkpoint.")
        records = self._read()
        records[workflow_id] = {
            "peer_id": peer_id, "state": state, "next_index": next_index,
            "total": total, "in_flight": in_flight, "updated_at": time.time()
        }
        records = dict(sorted(records.items(), key=lambda pair: pair[1]["updated_at"], reverse=True)[:self.MAX_RECORDS])
        self._write(records)

    def recover(self):
        """Never auto-replay an in-flight action after restart; mark it uncertain."""
        records = self._read()
        changed = False
        for item in records.values():
            if item["state"] in {"running", "paused"}:
                item["state"] = "uncertain" if item["in_flight"] else "interrupted"
                item["updated_at"] = time.time()
                changed = True
        if changed:
            self._write(records)
        return records

    def reconcile_uncertain(self, workflow_id, peer_id, resolution):
        """Resolve a crash-ambiguous step only after a human inspected the target device.

        `completed` advances past the uncertain step; `not_executed` leaves the
        same step eligible for a deliberate manual restart. Neither path executes it.
        """
        if (not isinstance(resolution, str) or
                resolution not in {"completed", "not_executed"}):
            raise ValueError("Uncertain steps require completed or not_executed reconciliation.")
        if (not isinstance(workflow_id, str) or
                re.fullmatch(r"[A-Za-z0-9_-]{12,64}", workflow_id) is None or
                not isinstance(peer_id, str) or
                re.fullmatch(r"[A-Za-z0-9_-]{1,100}", peer_id) is None):
            raise ValueError("Invalid workflow journal identity.")
        records = self._read()
        item = records.get(workflow_id)
        if not item or item["peer_id"] != peer_id or item["state"] != "uncertain":
            raise ValueError("No matching uncertain workflow is available for reconciliation.")
        next_index = item["next_index"] + (1 if resolution == "completed" else 0)
        state = "paused" if next_index < item["total"] else "completed"
        item.update(state=state, next_index=next_index, in_flight=False, updated_at=time.time())
        self._write(records)
        return dict(item)

    def clear(self, workflow_id):
        records = self._read()
        if workflow_id in records:
            del records[workflow_id]
            self._write(records)


def validate_recovered_workflow_restart(record, actions):
    """Require a human-supplied replacement plan with the exact remaining step count.

    Action payloads are intentionally not persisted. A restart therefore creates
    a new workflow from freshly reviewed commands instead of replaying old text.
    """
    if not isinstance(record, dict) or record.get("state") not in {"interrupted", "paused"}:
        raise ValueError("Workflow must be interrupted at a safe boundary or manually reconciled first.")
    total = record.get("total")
    next_index = record.get("next_index")
    if type(total) is not int or type(next_index) is not int or not 0 <= next_index < total <= 5:
        raise ValueError("Recovered workflow checkpoint is invalid or has no remaining steps.")
    if not isinstance(actions, list) or len(actions) != total - next_index:
        raise ValueError("Re-enter exactly the number of remaining workflow steps.")
    if any(not isinstance(action, dict) or not isinstance(action.get("kind"), str) for action in actions):
        raise ValueError("Replacement workflow contains an invalid action.")
    return True
