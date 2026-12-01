import json
import unittest

from pc_companion.workflow_sync_protocol import (
    WorkflowSyncEnvelope, WorkflowSyncEvent, PROTOCOL, VERSION, safe_progress_snapshot,
)


class WorkflowSyncProtocolTests(unittest.TestCase):
    def setUp(self):
        self.run_id = "a" * 64


    def test_progress_snapshot_accepts_android_camel_case_and_bounds_values(self):
        snapshot = safe_progress_snapshot({
            "status": "interrupted", "completedSteps": 3, "totalSteps": 7,
            "remainingSteps": 4, "nextStep": 4, "activeStep": 4,
            "recoverable": True,
            "outputs": [
                {"step": 1, "operation": "docx_create", "fileName": r"C:\Users\Demo\Documents\report.docx"},
                {"step": True, "operation": "unsafe", "file_name": "ignored"},
                {"step": 31, "operation": "ignored", "file_name": "ignored"},
            ],
            "document_text": "must never be persisted",
            "formula": "=SUM(A1:A9)",
        })
        self.assertEqual("interrupted", snapshot["status"])
        self.assertEqual(3, snapshot["completed_steps"])
        self.assertEqual(7, snapshot["total_steps"])
        self.assertEqual(4, snapshot["remaining_steps"])
        self.assertEqual(4, snapshot["next_step"])
        self.assertEqual("report.docx", snapshot["outputs"][0]["file_name"])
        self.assertNotIn("document_text", snapshot)
        self.assertNotIn("formula", snapshot)
        self.assertEqual(1, len(snapshot["outputs"]))

    def test_progress_snapshot_rejects_unknown_states_and_bool_counters(self):
        snapshot = safe_progress_snapshot({
            "status": "delete_everything", "completed_steps": True,
            "total_steps": 99, "recoverable": "yes",
            "outputs": [{"step": 1, "operation": "bad/op", "file_name": "x"}],
        })
        self.assertNotIn("status", snapshot)
        self.assertNotIn("completed_steps", snapshot)
        self.assertNotIn("total_steps", snapshot)
        self.assertNotIn("recoverable", snapshot)
        self.assertEqual("badop", snapshot["outputs"][0]["operation"])

    def test_round_trip_checkpoint(self):
        envelope = WorkflowSyncEnvelope.create(
            run_id=self.run_id, workflow_id="workflow_123", revision=7,
            event=WorkflowSyncEvent.CHECKPOINT,
            payload={"completedSteps": 2, "nextStep": 3},
            now_millis=1_800_000_000_000,
        )
        decoded = WorkflowSyncEnvelope.from_json(envelope.to_json())
        self.assertEqual(envelope.message_id, decoded.message_id)
        self.assertEqual(7, decoded.revision)
        self.assertEqual(WorkflowSyncEvent.CHECKPOINT, decoded.event)
        self.assertEqual(2, decoded.payload["completedSteps"])

    def test_rejects_unknown_version_protocol_and_event(self):
        base = {
            "protocol": PROTOCOL, "version": VERSION, "messageId": "b" * 32,
            "runId": self.run_id, "workflowId": "workflow_123", "revision": 0,
            "event": "PLAN_SNAPSHOT", "createdAtMillis": 1_800_000_000_000,
            "payload": {},
        }
        for change in (
            {"version": 2}, {"protocol": "other"}, {"event": "EXECUTE_ANYTHING"}
        ):
            with self.subTest(change=change):
                with self.assertRaises(ValueError):
                    WorkflowSyncEnvelope.from_json(json.dumps({**base, **change}))

    def test_rejects_invalid_identity_revision_and_oversize_payload(self):
        envelope = WorkflowSyncEnvelope.create(
            run_id=self.run_id, workflow_id="workflow_123", revision=0,
            event=WorkflowSyncEvent.PLAN_SNAPSHOT, payload={},
            now_millis=1_800_000_000_000,
        )
        with self.assertRaises(ValueError):
            WorkflowSyncEnvelope.from_json(envelope.to_json().replace(self.run_id, "bad"))
        with self.assertRaises(ValueError):
            WorkflowSyncEnvelope(**{**envelope.__dict__, "revision": -1}).validate()
        with self.assertRaises(ValueError):
            WorkflowSyncEnvelope(**{**envelope.__dict__, "payload": {"blob": "x" * 70_000}}).validate()

    def test_missing_identity_fields_are_rejected_as_validation_errors(self):
        base = {
            "protocol": PROTOCOL, "version": VERSION, "messageId": "b" * 32,
            "runId": self.run_id, "workflowId": "workflow_123", "revision": 0,
            "event": "PLAN_SNAPSHOT", "createdAtMillis": 1_800_000_000_000, "payload": {},
        }
        for field in ("messageId", "runId", "workflowId"):
            with self.subTest(field=field):
                malformed = dict(base)
                malformed[field] = None
                with self.assertRaises(ValueError):
                    WorkflowSyncEnvelope.from_json(json.dumps(malformed))

    def test_boolean_revision_is_not_an_integer(self):
        raw = json.loads(WorkflowSyncEnvelope.create(
            run_id=self.run_id, workflow_id="workflow_123", revision=0,
            event=WorkflowSyncEvent.PLAN_SNAPSHOT, payload={},
            now_millis=1_800_000_000_000,
        ).to_json())
        raw["revision"] = True
        with self.assertRaises(ValueError):
            WorkflowSyncEnvelope.from_json(json.dumps(raw))


if __name__ == "__main__":
    unittest.main()
