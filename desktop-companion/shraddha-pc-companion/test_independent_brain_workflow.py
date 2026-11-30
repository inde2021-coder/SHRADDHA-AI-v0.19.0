"""State-machine regression tests for Windows workflow chaining and recovery."""
from __future__ import annotations

import hashlib
import unittest

from independent_brain_protocol import BrainEnvelope, BrainStep
from independent_brain_workflow import WindowsBrainWorkflow


class MemoryStore:
    """In-memory stand-in for DPAPI storage; workflow behavior stays platform-neutral."""

    def __init__(self):
        self.data = {"schema": 1, "workflows": {}}

    def read(self):
        import copy
        return copy.deepcopy(self.data)

    def write(self, data):
        import copy
        self.data = copy.deepcopy(data)


def make_envelope(request_id="workflow-1", approvals=("AUTO", "AUTO")):
    steps = []
    previous = ()
    for index, approval in enumerate(approvals, start=1):
        step_id = f"step-{index}"
        steps.append(BrainStep(
            id=step_id,
            capability="office.word.write" if index == 1 else "office.word.read",
            instruction=f"path=doc-{index}.docx",
            depends_on=previous,
            risk="LOW",
            approval=approval,
            expected_outcome="Saved output is available to the next step",
            idempotency_key=hashlib.sha256(f"{request_id}:{index}".encode()).hexdigest(),
        ))
        previous = (step_id,)
    return BrainEnvelope(
        request_id=request_id,
        conversation_id="conversation-1",
        source_platform="ANDROID",
        locale="hi-IN",
        goal="Create a document and verify its saved output",
        intent="OFFICE_WORKFLOW",
        steps=tuple(steps),
        requires_clarification=False,
        clarification=None,
        approval_required=any(value != "AUTO" for value in approvals),
        created_at_epoch_ms=1,
    )


class WindowsBrainWorkflowTests(unittest.TestCase):
    def setUp(self):
        self.store = MemoryStore()
        self.workflow = WindowsBrainWorkflow(self.store)

    def test_chained_step_is_not_ready_until_dependency_receipt_is_verified(self):
        self.workflow.submit(make_envelope())
        self.workflow.start("workflow-1")

        ready = self.workflow.next_ready(self.workflow._get(self.store.read(), "workflow-1"))
        self.assertEqual(ready["id"], "step-1")

        self.workflow.record_result("workflow-1", "step-1", "Saved", "sha256=abc", True)
        ready = self.workflow.next_ready(self.workflow._get(self.store.read(), "workflow-1"))
        self.assertEqual(ready["id"], "step-2")

    def test_recoverable_list_contains_only_paused_or_interrupted_workflows(self):
        self.workflow.submit(make_envelope("paused-workflow", approvals=("AUTO",)))
        self.workflow.start("paused-workflow")
        self.workflow.pause("paused-workflow")

        self.workflow.submit(make_envelope("review-workflow", approvals=("AUTO",)))
        self.workflow.start("review-workflow")
        self.workflow.record_result("review-workflow", "step-1", "Uncertain", "", False)

        self.workflow.submit(make_envelope("planned-workflow", approvals=("AUTO",)))
        paused_preview = self.workflow.preview_resume("paused-workflow")
        self.assertTrue(paused_preview["safe_to_resume"])
        self.assertEqual(paused_preview["next_step"], "step-1")

        listed = self.workflow.list_recoverable()
        self.assertEqual(
            {item["request_id"] for item in listed},
            {"paused-workflow", "review-workflow"},
        )
        self.assertEqual(self.store.read()["workflows"]["paused-workflow"]["status"], "PAUSED")
        self.assertEqual(self.store.read()["workflows"]["review-workflow"]["status"], "NEEDS_REVIEW")

        with self.assertRaises(ValueError):
            self.workflow.list_recoverable(limit=0)

    def test_unverified_result_enters_review_and_blocks_dependent_step(self):
        self.workflow.submit(make_envelope())
        self.workflow.start("workflow-1")
        snapshot = self.workflow.record_result("workflow-1", "step-1", "Uncertain", "", False)

        self.assertEqual(snapshot["status"], "NEEDS_REVIEW")
        self.assertEqual(snapshot["review_steps"], ["step-1"])
        self.assertIsNone(snapshot["ready_step"])

    def test_restart_marks_only_potentially_in_flight_step_and_revokes_later_approvals(self):
        self.workflow.submit(make_envelope(approvals=("AUTO", "ASK_BEFORE_EXECUTION")))
        self.workflow.approve("workflow-1", {"step-2"}, explicit=True)

        recovered = WindowsBrainWorkflow(self.store).snapshot(
            WindowsBrainWorkflow._get(self.store.read(), "workflow-1")
        )
        self.assertEqual(recovered["status"], "NEEDS_REVIEW")
        self.assertEqual(recovered["review_steps"], ["step-1"])
        self.assertEqual(recovered["pending_approval"], ["step-2"])

    def test_restart_does_not_mark_a_step_waiting_for_approval_as_interrupted(self):
        self.workflow.submit(make_envelope(approvals=("AUTO", "ASK_BEFORE_EXECUTION")))
        self.workflow.start("workflow-1")
        self.workflow.record_result("workflow-1", "step-1", "Saved", "sha256=abc", True)

        recovered_workflow = WindowsBrainWorkflow(self.store)
        entry = WindowsBrainWorkflow._get(self.store.read(), "workflow-1")
        snapshot = recovered_workflow.snapshot(entry)

        self.assertEqual(snapshot["status"], "PAUSED")
        self.assertEqual(snapshot["review_steps"], [])
        self.assertEqual(snapshot["pending_approval"], ["step-2"])
        self.assertIsNone(entry["steps"][1]["receipt"])
        self.assertFalse(entry["steps"][1]["approved"])
        preview = recovered_workflow.preview_resume("workflow-1")
        self.assertTrue(preview["resume_preview"]["safe_to_resume"])
        self.assertIsNone(preview["resume_preview"]["next_step"])

    def test_paused_restart_requires_fresh_approval_before_dependent_dispatch(self):
        self.workflow.submit(make_envelope(approvals=("AUTO", "ASK_BEFORE_EXECUTION")))
        self.workflow.start("workflow-1")
        self.workflow.record_result("workflow-1", "step-1", "Saved", "sha256=abc", True)

        recovered = WindowsBrainWorkflow(self.store)
        recovered.resume("workflow-1")
        entry = WindowsBrainWorkflow._get(self.store.read(), "workflow-1")
        self.assertIsNone(recovered.next_ready(entry))

        approved = recovered.approve("workflow-1", {"step-2"}, explicit=True)
        self.assertEqual(approved["ready_step"]["id"], "step-2")

    def test_confirmed_not_executed_step_requires_fresh_approval_after_recovery(self):
        self.workflow.submit(make_envelope(approvals=("ASK_BEFORE_EXECUTION", "ASK_BEFORE_EXECUTION")))
        self.workflow.approve("workflow-1", {"step-1", "step-2"}, explicit=True)
        self.workflow.record_result("workflow-1", "step-1", "Interrupted", "", False)
        blocked_preview = self.workflow.preview_resume("workflow-1")
        self.assertFalse(blocked_preview["safe_to_resume"])
        self.assertEqual(blocked_preview["review_steps"], ["step-1"])
        self.assertEqual(self.store.read()["workflows"]["workflow-1"]["status"], "NEEDS_REVIEW")

        self.workflow.reconcile_interrupted(
            "workflow-1", "step-1", False,
            "Inspected destination; no document change exists.", explicit=True,
        )
        preview = self.workflow.preview_resume("workflow-1")
        self.assertTrue(preview["safe_to_resume"])
        self.assertEqual(preview["not_executed_steps"], ["step-1"])
        self.assertEqual(preview["pending_approval"], ["step-1", "step-2"])
        self.assertEqual(self.store.read()["workflows"]["workflow-1"]["status"], "NEEDS_REVIEW")

        snapshot = self.workflow.resume_after_review("workflow-1", explicit=True)

        self.assertEqual(snapshot["status"], "RUNNING")
        self.assertEqual(snapshot["pending_approval"], ["step-1", "step-2"])
        self.assertIsNone(snapshot["ready_step"])

    def test_confirmed_completed_interrupted_step_is_never_replayed(self):
        self.workflow.submit(make_envelope())
        self.workflow.start("workflow-1")
        self.workflow.record_result("workflow-1", "step-1", "Interrupted", "", False)
        self.workflow.reconcile_interrupted(
            "workflow-1", "step-1", True,
            "Inspected output file and verified expected content.", explicit=True,
        )
        snapshot = self.workflow.resume_after_review("workflow-1", explicit=True)

        self.assertEqual(snapshot["status"], "RUNNING")
        self.assertEqual(snapshot["ready_step"]["id"], "step-2")
        self.assertEqual(
            [item["step_id"] for item in snapshot["step_results"]],
            ["step-1"],
        )

    def test_resume_refuses_to_continue_while_any_uncertain_step_remains(self):
        self.workflow.submit(make_envelope())
        self.workflow.start("workflow-1")
        self.workflow.record_result("workflow-1", "step-1", "Interrupted", "", False)

        with self.assertRaises(RuntimeError):
            self.workflow.resume_after_review("workflow-1", explicit=True)

    def test_reconciliation_cannot_mark_a_never_started_dependent_step_complete(self):
        self.workflow.submit(make_envelope())
        self.workflow.start("workflow-1")
        self.workflow.record_result("workflow-1", "step-1", "Interrupted", "", False)

        with self.assertRaises(ValueError):
            self.workflow.reconcile_interrupted(
                "workflow-1", "step-2", True,
                "This step was never dispatched.", explicit=True
            )

    def test_completed_workflow_cannot_be_rewritten_as_cancelled(self):
        self.workflow.submit(make_envelope(approvals=("AUTO",)))
        self.workflow.start("workflow-1")
        snapshot = self.workflow.record_result("workflow-1", "step-1", "Saved", "sha256=abc", True)
        self.assertEqual(snapshot["status"], "COMPLETED")

        with self.assertRaises(RuntimeError):
            self.workflow.stop("workflow-1")
        self.assertEqual(
            self.store.read()["workflows"]["workflow-1"]["status"],
            "COMPLETED",
        )

    def test_cancelled_workflow_cannot_be_reconciled_or_resumed(self):
        self.workflow.submit(make_envelope())
        self.workflow.start("workflow-1")
        self.workflow.record_result("workflow-1", "step-1", "Interrupted", "", False)
        self.workflow.stop("workflow-1")

        with self.assertRaises(RuntimeError):
            self.workflow.reconcile_interrupted(
                "workflow-1", "step-1", False, "No side effect observed.", explicit=True
            )
        with self.assertRaises(RuntimeError):
            self.workflow.resume_after_review("workflow-1", explicit=True)


if __name__ == "__main__":
    unittest.main()
