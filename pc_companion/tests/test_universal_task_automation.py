import tempfile
import unittest
from pathlib import Path

from pc_companion.capability_registry import CapabilityRegistry
from pc_companion.universal_task_planner import plan_command
from pc_companion.universal_workflow_engine import UniversalWorkflowEngine


class FakeAdapter:
    name = "fake"
    capabilities = {"whatsapp.messaging"}

    def __init__(self, verified=True):
        self.verified = verified
        self.observations = 0
        self.executions = 0

    def observe(self, step):
        self.observations += 1
        return {"target": step["target"], "fresh": True}

    def execute(self, step, observation):
        self.executions += 1
        return {"sent": True, "message": step["arguments"]["message"]}

    def verify(self, step, before, execution):
        return self.verified and before["fresh"] and execution["sent"]


class UniversalTaskPlannerTests(unittest.TestCase):
    def test_hindi_whatsapp_command_creates_send_not_draft(self):
        plan = plan_command(
            'WhatsApp पर Rahul को "मैं 10 मिनट में पहुँच रहा हूँ" भेजो',
            "request_123456789",
        )
        step = plan.steps[0]
        self.assertEqual(step.capability, "whatsapp.messaging")
        self.assertEqual(step.action, "send_message")
        self.assertEqual(step.target, "Rahul")
        self.assertTrue(step.arguments["send_after_compose"])
        self.assertEqual(step.arguments["message"], "मैं 10 मिनट में पहुँच रहा हूँ")

    def test_english_whatsapp_command_creates_send(self):
        plan = plan_command("send WhatsApp to Rahul: I am on my way", "request_123456789")
        self.assertEqual(plan.steps[0].action, "send_message")
        self.assertEqual(plan.steps[0].arguments["message"], "I am on my way")

    def test_instagram_exact_count_is_bounded(self):
        plan = plan_command("Instagram feed की पहली 3 Reels Like करो", "request_123456789")
        self.assertEqual(plan.steps[0].arguments["count"], 3)
        self.assertTrue(plan.steps[0].arguments["verify_each"])

    def test_unsupported_or_ambiguous_command_fails_closed(self):
        with self.assertRaisesRegex(ValueError, "unsupported_or_ambiguous"):
            plan_command("do whatever is needed", "request_123456789")

    def test_secret_content_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "sensitive_message_blocked"):
            plan_command('WhatsApp पर Rahul को "my OTP is 123456" भेजो', "request_123456789")


class CapabilityRegistryTests(unittest.TestCase):
    def test_preflight_resolves_all_capabilities_before_execution(self):
        registry = CapabilityRegistry()
        adapter = FakeAdapter()
        registry.register(adapter)
        self.assertEqual(registry.preflight([
            plan_command('WhatsApp पर Rahul को "hello" भेजो', "request_123456789").steps[0]
        ]), (adapter,))
        with self.assertRaisesRegex(LookupError, "unsupported_capability"):
            registry.preflight([type("Step", (), {"capability": "email.send"})()])


class UniversalWorkflowEngineTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.registry = CapabilityRegistry()
        self.adapter = FakeAdapter()
        self.registry.register(self.adapter)
        self.engine = UniversalWorkflowEngine(
            self.registry, Path(self.temp.name) / "journal.sqlite3"
        )
        self.plan = plan_command(
            'WhatsApp पर Rahul को "hello" भेजो', "request_123456789"
        )

    def test_verified_result_requires_independent_verification(self):
        result = self.engine.execute(self.plan, "idempotency_123456")
        self.assertEqual(result.outcome, "VERIFIED")
        self.assertEqual(result.completed_steps, 1)
        self.assertEqual(self.adapter.observations, 1)
        self.assertEqual(self.adapter.executions, 1)

    def test_duplicate_idempotency_key_never_reexecutes(self):
        self.engine.execute(self.plan, "idempotency_123456")
        result = self.engine.execute(self.plan, "idempotency_123456")
        self.assertEqual(result.outcome, "DUPLICATE_BLOCKED")
        self.assertEqual(self.adapter.executions, 1)

    def test_unverified_dispatch_is_unknown_not_success(self):
        self.adapter.verified = False
        result = self.engine.execute(self.plan, "idempotency_123456")
        self.assertEqual(result.outcome, "UNKNOWN")
        self.assertEqual(result.completed_steps, 0)

    def test_missing_capability_blocks_before_any_action(self):
        registry = CapabilityRegistry()
        engine = UniversalWorkflowEngine(registry, Path(self.temp.name) / "empty.sqlite3")
        with self.assertRaisesRegex(LookupError, "unsupported_capability"):
            engine.execute(self.plan, "idempotency_123456")
        self.assertEqual(self.adapter.executions, 0)

    def test_restart_marks_running_workflow_uncertain_without_replay(self):
        with self.engine._connect() as db:
            db.execute(
                "INSERT INTO workflows VALUES(?,?,?,?,?,?,?)",
                (self.plan.request_id, "idempotency_123456",
                 "{}", "running", 0, 1.0, ""),
            )
        self.assertEqual(self.engine.recover(), (self.plan.request_id,))
        with self.engine._connect() as db:
            state = db.execute(
                "SELECT state FROM workflows WHERE request_id=?",
                (self.plan.request_id,),
            ).fetchone()[0]
        self.assertEqual(state, "uncertain")
        self.assertEqual(self.adapter.executions, 0)


if __name__ == "__main__":
    unittest.main()
