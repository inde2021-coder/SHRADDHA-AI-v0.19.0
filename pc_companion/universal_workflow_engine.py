"""Verified, idempotent execution engine for plans produced by universal_task_planner."""
from __future__ import annotations

import json
import sqlite3
from collections import deque
import threading
from contextlib import contextmanager
import time
from pathlib import Path

try:
    from .capability_registry import CapabilityRegistry
except ImportError:
    from capability_registry import CapabilityRegistry


class WorkflowResult:
    def __init__(self, request_id, outcome, completed_steps=0, reason=""):
        self.request_id = request_id
        self.outcome = outcome
        self.completed_steps = completed_steps
        self.reason = reason

    def to_dict(self):
        return {
            "request_id": self.request_id,
            "outcome": self.outcome,
            "completed_steps": self.completed_steps,
            "reason": self.reason,
        }


class UniversalWorkflowEngine:
    """Executes only fully preflighted plans and never retries uncertain mutations."""
    MAX_ACTIONS_PER_MINUTE = 30
    def __init__(self, registry: CapabilityRegistry, journal_path):
        self.registry = registry
        self.path = Path(journal_path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._cancelled = set()
        self._paused = set()
        self._action_times = {}
        self._lock = threading.RLock()
        self._init_db()

    def _connect(self):
        connection = sqlite3.connect(str(self.path), timeout=10)
        connection.execute("PRAGMA journal_mode=WAL")
        connection.execute("PRAGMA synchronous=FULL")
        return connection

    @contextmanager
    def _db(self):
        """Commit/rollback each transaction and always release SQLite handles.

        sqlite3.Connection's context manager does not close the connection. On
        Windows that leaves journal/WAL files locked when TemporaryDirectory
        cleanup runs, so explicitly close after the transaction.
        """
        connection = self._connect()
        try:
            with connection:
                yield connection
        finally:
            connection.close()

    def _init_db(self):
        with self._db() as db:
            db.execute("""CREATE TABLE IF NOT EXISTS workflows (
                request_id TEXT PRIMARY KEY, idempotency_key TEXT UNIQUE NOT NULL,
                plan_json TEXT NOT NULL, state TEXT NOT NULL,
                next_step INTEGER NOT NULL, updated_at REAL NOT NULL, reason TEXT NOT NULL
            )""")
            db.execute("""CREATE TABLE IF NOT EXISTS workflow_steps (
                request_id TEXT NOT NULL, step_index INTEGER NOT NULL,
                state TEXT NOT NULL, result_json TEXT NOT NULL, updated_at REAL NOT NULL,
                PRIMARY KEY(request_id, step_index)
            )""")

    def cancel(self, request_id):
        with self._lock:
            self._cancelled.add(request_id)
            self._paused.discard(request_id)
        return True

    def pause(self, request_id):
        with self._lock:
            if request_id in self._cancelled:
                return False
            self._paused.add(request_id)
        return True

    def resume(self, plan, idempotency_key, confirmed=False):
        with self._lock:
            self._paused.discard(plan.request_id)
        return self.execute(plan, idempotency_key, confirmed=confirmed, resume=True)

    def _allow_action(self, capability):
        """Bound mutation throughput per capability without retrying side effects."""
        now = time.monotonic()
        with self._lock:
            recent = self._action_times.setdefault(capability, deque())
            while recent and now - recent[0] >= 60:
                recent.popleft()
            if len(recent) >= self.MAX_ACTIONS_PER_MINUTE:
                return False
            recent.append(now)
            return True

    def _record(self, request_id, key, plan, state, index, reason=""):
        with self._db() as db:
            db.execute(
                """INSERT INTO workflows(request_id,idempotency_key,plan_json,state,next_step,updated_at,reason)
                VALUES(?,?,?,?,?,?,?)
                ON CONFLICT(request_id) DO UPDATE SET state=excluded.state,
                next_step=excluded.next_step,updated_at=excluded.updated_at,reason=excluded.reason""",
                (request_id, key, json.dumps(plan, ensure_ascii=False, separators=(",", ":")),
                 state, index, time.time(), reason[:300]),
            )

    def execute(self, plan, idempotency_key, confirmed=False, resume=False):
        if not isinstance(idempotency_key, str) or not (12 <= len(idempotency_key) <= 128):
            raise ValueError("invalid_idempotency_key")
        if not plan.steps:
            raise ValueError("empty_workflow")
        # All capabilities must be available before the first action.
        adapters = self.registry.preflight(plan.steps)
        if plan.requires_confirmation and confirmed is not True:
            return WorkflowResult(plan.request_id, "NEEDS_CONFIRMATION", reason="explicit_confirmation_required")
        # Persist only action metadata. Contact names, message bodies, form values,
        # and the original natural-language command stay in memory.
        payload = {
            "request_id": plan.request_id,
            "step_count": len(plan.steps),
            "steps": [
                {"capability": step.capability, "action": step.action}
                for step in plan.steps
            ],
        }
        start_index = 0
        if resume:
            with self._db() as db:
                existing = db.execute(
                    "SELECT request_id,state,next_step FROM workflows WHERE idempotency_key=?",
                    (idempotency_key,),
                ).fetchone()
                if (not existing or existing[0] != plan.request_id or existing[1] != "paused"
                        or type(existing[2]) is not int or not 0 <= existing[2] < len(plan.steps)):
                    return WorkflowResult(plan.request_id, "RESUME_BLOCKED", reason="no_safe_paused_checkpoint")
                start_index = existing[2]
                db.execute(
                    "UPDATE workflows SET state='running',reason='',updated_at=? WHERE request_id=?",
                    (time.time(), plan.request_id),
                )
        else:
            with self._db() as db:
                existing = db.execute(
                    "SELECT request_id,state,next_step FROM workflows WHERE idempotency_key=?",
                    (idempotency_key,),
                ).fetchone()
                if existing:
                    return WorkflowResult(existing[0], "DUPLICATE_BLOCKED",
                                          int(existing[2]), "idempotency_key_already_claimed")
                db.execute(
                    "INSERT INTO workflows VALUES(?,?,?,?,?,?,?)",
                    (plan.request_id, idempotency_key,
                     json.dumps(payload, ensure_ascii=False, separators=(",", ":")),
                     "running", 0, time.time(), ""),
                )

        completed = start_index
        for index in range(start_index, len(plan.steps)):
            step, adapter = plan.steps[index], adapters[index]
            with self._lock:
                if plan.request_id in self._cancelled:
                    self._record(plan.request_id, idempotency_key, payload, "cancelled", index, "cancelled_by_user")
                    return WorkflowResult(plan.request_id, "CANCELLED", completed, "cancelled_by_user")
                if plan.request_id in self._paused:
                    self._record(plan.request_id, idempotency_key, payload, "paused", index, "paused_at_safe_step_boundary")
                    return WorkflowResult(plan.request_id, "PAUSED", completed, "paused_at_safe_step_boundary")
            if not self._allow_action(step.capability):
                self._record(plan.request_id, idempotency_key, payload, "rejected", index,
                             "capability_rate_limit_exceeded")
                return WorkflowResult(plan.request_id, "REJECTED", completed,
                                      "capability_rate_limit_exceeded")
            step_data = {
                "capability": step.capability, "action": step.action,
                "target": step.target, "arguments": dict(step.arguments),
            }
            try:
                # A fresh observation is mandatory immediately before each action.
                before = adapter.observe(step_data)
                if before is None:
                    self._record(plan.request_id, idempotency_key, payload, "uncertain", index,
                                 "adapter_returned_no_observation")
                    return WorkflowResult(plan.request_id, "UNKNOWN", completed, "fresh_observation_unavailable")
                with self._db() as db:
                    db.execute(
                        "INSERT OR REPLACE INTO workflow_steps VALUES(?,?,?,?,?)",
                        (plan.request_id, index, "in_flight", "{}", time.time()),
                    )
                execution = adapter.execute(step_data, before)
                verified = adapter.verify(step_data, before, execution)
                if verified is not True:
                    with self._db() as db:
                        db.execute(
                            "UPDATE workflow_steps SET state=?,result_json=?,updated_at=? WHERE request_id=? AND step_index=?",
                            ("uncertain", json.dumps({"dispatch": "returned"}, default=str)[:2000],
                             time.time(), plan.request_id, index),
                        )
                    self._record(plan.request_id, idempotency_key, payload, "uncertain", index,
                                 "independent_postcondition_not_verified")
                    return WorkflowResult(plan.request_id, "UNKNOWN", completed,
                                          "independent_postcondition_not_verified")
                with self._db() as db:
                    db.execute(
                        "UPDATE workflow_steps SET state=?,result_json=?,updated_at=? WHERE request_id=? AND step_index=?",
                        ("verified", json.dumps({"verified": True}, separators=(",", ":")),
                         time.time(), plan.request_id, index),
                    )
                completed += 1
                self._record(plan.request_id, idempotency_key, payload, "running", index + 1)
            except Exception as exc:
                self._record(plan.request_id, idempotency_key, payload, "uncertain", index,
                             "adapter_error:" + type(exc).__name__)
                return WorkflowResult(plan.request_id, "UNKNOWN", completed,
                                      "adapter_error:" + type(exc).__name__)
        self._record(plan.request_id, idempotency_key, payload, "completed", len(plan.steps))
        return WorkflowResult(plan.request_id, "VERIFIED", completed, "all_steps_independently_verified")

    def recover(self):
        """Mark crash-interrupted workflows uncertain; never replay a mutation."""
        with self._db() as db:
            rows = db.execute(
                "SELECT request_id FROM workflows WHERE state='running'"
            ).fetchall()
            db.execute(
                "UPDATE workflows SET state='uncertain',reason=?,updated_at=? WHERE state='running'",
                ("process_restarted_do_not_replay", time.time()),
            )
        return tuple(row[0] for row in rows)
