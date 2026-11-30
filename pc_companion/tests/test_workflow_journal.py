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

    def test_rejects_invalid_checkpoint(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = RemoteWorkflowJournal(Path(directory) / "workflow.json")
            with self.assertRaises(ValueError):
                journal.checkpoint("../bad", "phone-1", "running", 0, 2, False)
