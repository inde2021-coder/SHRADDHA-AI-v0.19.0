"""Validation for authenticated Android-to-Windows workflow controls."""
import os
import re
import sqlite3
import threading
from pathlib import Path
from contextlib import closing

CONTROL_COMMANDS = frozenset({"pause", "resume", "cancel", "retry"})
_REQUEST_ID = re.compile(r"[A-Za-z0-9_-]{16,64}")
_WORKFLOW_ID = re.compile(r"[A-Za-z0-9_-]{12,64}")


class RemoteWorkflowControlJournal:
    """Durable replay guard for authenticated workflow-control messages."""

    RETENTION_MS = 24 * 60 * 60 * 1000
    _PEER_ID = re.compile(r"[a-f0-9]{24}")

    def __init__(self, path):
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.Lock()
        try:
            if os.name == "posix":
                os.chmod(self.path.parent, 0o700)
        except OSError:
            pass
        with closing(self._connect()) as db:
            db.execute("PRAGMA journal_mode=WAL")
            db.execute("""
                CREATE TABLE IF NOT EXISTS workflow_control_receipts (
                    peer_id TEXT NOT NULL,
                    request_id TEXT NOT NULL,
                    created_at_ms INTEGER NOT NULL,
                    claimed_at_ms INTEGER NOT NULL,
                    PRIMARY KEY (peer_id, request_id)
                )
            """)
        try:
            if os.name == "posix":
                os.chmod(self.path, 0o600)
        except OSError:
            pass

    def _connect(self):
        db = sqlite3.connect(str(self.path), timeout=5, isolation_level=None)
        db.execute("PRAGMA busy_timeout=5000")
        db.execute("PRAGMA synchronous=FULL")
        return db

    def claim(self, peer_id, request_id, created_at_ms, now_ms):
        if (not isinstance(peer_id, str) or self._PEER_ID.fullmatch(peer_id) is None or
                not isinstance(request_id, str) or _REQUEST_ID.fullmatch(request_id) is None or
                type(created_at_ms) is not int or created_at_ms <= 0 or
                type(now_ms) is not int or now_ms <= 0):
            return False
        age = now_ms - created_at_ms
        if age < -60_000 or age > 120_000:
            return False
        with self._lock:
            db = self._connect()
            try:
                db.execute("BEGIN IMMEDIATE")
                db.execute(
                    "DELETE FROM workflow_control_receipts WHERE claimed_at_ms < ?",
                    (now_ms - self.RETENTION_MS,),
                )
                cursor = db.execute(
                    """INSERT OR IGNORE INTO workflow_control_receipts
                       (peer_id, request_id, created_at_ms, claimed_at_ms)
                       VALUES (?, ?, ?, ?)""",
                    (peer_id, request_id, created_at_ms, now_ms),
                )
                db.execute("COMMIT")
                return cursor.rowcount == 1
            except Exception:
                try:
                    db.execute("ROLLBACK")
                except sqlite3.Error:
                    pass
                raise
            finally:
                db.close()


def validate_remote_workflow_control(request_id, payload, now_ms):
    if not isinstance(request_id, str) or _REQUEST_ID.fullmatch(request_id) is None:
        raise ValueError("invalid_request_id")
    if not isinstance(payload, dict) or set(payload) != {"command", "workflowId", "createdAt"}:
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
