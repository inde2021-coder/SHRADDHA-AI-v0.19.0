import tempfile
import unittest
from pathlib import Path

from pc_companion.workflow_journal import RemoteWorkflowJournal


class RemoteWorkflowJournalTests(unittest.TestCase):
    def test_restart_never_marks_inflight_step_safe_to_replay(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = RemoteWorkflowJournal(Path(directory) / "workflow.json")
            journal.checkpoint("workflow_1234567890", "phone-1", "running", 1, 3, True)
            recovered = journal.recover()
            record = recovered["workflow_1234567890"]
            self.assertEqual(record["state"], "uncertain")
            self.assertTrue(record["in_flight"])
            self.assertEqual(record["next_index"], 1)

    def test_safe_boundary_is_interrupted_not_auto_resumed(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = RemoteWorkflowJournal(Path(directory) / "workflow.json")
            journal.checkpoint("workflow_1234567890", "phone-1", "paused", 2, 3, False)
            recovered = journal.recover()
            self.assertEqual(recovered["workflow_1234567890"]["state"], "interrupted")

    def test_uncertain_step_requires_explicit_reconciliation(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = RemoteWorkflowJournal(Path(directory) / "workflow.json")
            journal.checkpoint("workflow_1234567890", "phone-1", "running", 1, 3, True)
            journal.recover()
            with self.assertRaises(ValueError):
                journal.reconcile_uncertain("workflow_1234567890", "phone-1", "retry")
            record = journal.reconcile_uncertain("workflow_1234567890", "phone-1", "completed")
            self.assertEqual(record["state"], "paused")
            self.assertEqual(record["next_index"], 2)
            self.assertFalse(record["in_flight"])

    def test_uncertain_step_can_be_marked_not_executed_without_running_it(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = RemoteWorkflowJournal(Path(directory) / "workflow.json")
            journal.checkpoint("workflow_1234567890", "phone-1", "running", 1, 3, True)
            journal.recover()
            record = journal.reconcile_uncertain("workflow_1234567890", "phone-1", "not_executed")
            self.assertEqual(record["state"], "paused")
            self.assertEqual(record["next_index"], 1)

    def test_uncertain_reconciliation_rejects_a_different_paired_device(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = RemoteWorkflowJournal(Path(directory) / "workflow.json")
            journal.checkpoint("workflow_1234567890", "phone-1", "running", 1, 3, True)
            journal.recover()
            with self.assertRaises(ValueError):
                journal.reconcile_uncertain("workflow_1234567890", "phone-2", "completed")
            record = journal.recover()["workflow_1234567890"]
            self.assertEqual(record["state"], "uncertain")
            self.assertEqual(record["peer_id"], "phone-1")

    def test_rejects_non_boolean_in_flight_flag(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = RemoteWorkflowJournal(Path(directory) / "workflow.json")
            with self.assertRaises(ValueError):
                journal.checkpoint("workflow_1234567890", "phone-1", "running", 0, 2, 1)

    def test_corrupt_in_flight_metadata_is_not_treated_as_safe(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "workflow.json"
            path.write_text(
                '{"version":1,"workflows":{"workflow_1234567890":'
                '{"peer_id":"phone-1","state":"running","next_index":0,'
                '"total":2,"in_flight":"false","updated_at":1}}}',
                encoding="utf-8",
            )
            journal = RemoteWorkflowJournal(path)
            with self.assertRaises(RuntimeError):
                journal.recover()
            # A subsequent checkpoint must not silently replace the unreadable
            # journal and erase evidence of a possibly in-flight action.
            with self.assertRaises(RuntimeError):
                journal.checkpoint("workflow_abcdefghij", "phone-2", "paused", 0, 1, False)
            self.assertTrue(path.exists())
            self.assertIn("in_flight", path.read_text(encoding="utf-8"))

    def test_journal_file_is_owner_only_where_supported(self):
        import os
        import stat
        if not hasattr(os, "stat"):
            self.skipTest("File permissions are unavailable.")
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "workflow.json"
            journal = RemoteWorkflowJournal(path)
            journal.checkpoint("workflow_1234567890", "phone-1", "paused", 0, 1, False)
            if os.name == "posix":
                self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600)

    def test_extreme_timestamp_does_not_break_recovery(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "workflow.json"
            path.write_text(
                '{"version":1,"workflows":{"workflow_1234567890":'
                '{"peer_id":"phone-1","state":"paused","next_index":0,'
                '"total":1,"in_flight":false,"updated_at":' + ("9" * 400) + '}}}',
                encoding="utf-8",
            )
            recovered = RemoteWorkflowJournal(path).recover()
            self.assertEqual(recovered["workflow_1234567890"]["state"], "interrupted")
            self.assertEqual(recovered["workflow_1234567890"]["updated_at"] > 0, True)

    def test_rejects_non_string_state_without_type_error(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = RemoteWorkflowJournal(Path(directory) / "workflow.json")
            with self.assertRaises(ValueError):
                journal.checkpoint("workflow_1234567890", "phone-1", [], 0, 1, False)

    def test_rejects_invalid_checkpoint(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = RemoteWorkflowJournal(Path(directory) / "workflow.json")
            with self.assertRaises(ValueError):
                journal.checkpoint("../bad", "phone-1", "running", 0, 2, False)


    def test_clear_removes_only_the_requested_workflow(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = RemoteWorkflowJournal(Path(directory) / "workflow.json")
            journal.checkpoint("workflow_1234567890", "phone-1", "paused", 0, 1, False)
            journal.checkpoint("workflow_abcdefghij", "phone-2", "paused", 0, 1, False)
            journal.clear("workflow_1234567890")
            recovered = journal.recover()
            self.assertNotIn("workflow_1234567890", recovered)
            self.assertIn("workflow_abcdefghij", recovered)

    def test_recovered_restart_requires_exact_remaining_step_count(self):
        from pc_companion.workflow_journal import validate_recovered_workflow_restart

        record = {"state": "interrupted", "next_index": 1, "total": 3}
        self.assertTrue(validate_recovered_workflow_restart(
            record, [{"kind": "back"}, {"kind": "home"}]
        ))
        with self.assertRaises(ValueError):
            validate_recovered_workflow_restart(record, [{"kind": "back"}])
        with self.assertRaises(ValueError):
            validate_recovered_workflow_restart(record, [
                {"kind": "back"}, {"kind": "home"}, {"kind": "extra"}
            ])

    def test_uncertain_workflow_cannot_restart_before_manual_reconciliation(self):
        from pc_companion.workflow_journal import validate_recovered_workflow_restart

        record = {"state": "uncertain", "next_index": 1, "total": 3}
        with self.assertRaises(ValueError):
            validate_recovered_workflow_restart(
                record, [{"kind": "back"}, {"kind": "home"}]
            )

    def test_recovered_restart_rejects_malformed_replacement_actions(self):
        from pc_companion.workflow_journal import validate_recovered_workflow_restart

        record = {"state": "paused", "next_index": 0, "total": 1}
        with self.assertRaises(ValueError):
            validate_recovered_workflow_restart(record, [{"kind": 7}])
