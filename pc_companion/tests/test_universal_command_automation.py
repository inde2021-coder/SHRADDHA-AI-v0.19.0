import tempfile
import unittest
from pathlib import Path

from pc_companion.capability_registry import CapabilityRegistry
from pc_companion.universal_task_planner import plan_command
from pc_companion.universal_workflow_engine import UniversalWorkflowEngine
from pc_companion.playwright_browser_adapter import PlaywrightBrowserAdapter
from pc_companion.whatsapp_web_adapter import WhatsAppWebAdapter
from pc_companion.workflow_context import WorkflowContext, WorkflowContextStore


class FakeAdapter:
    name = "fake"
    capabilities = {"whatsapp.messaging"}

    def __init__(self, verified=True):
        self.verified = verified
        self.observations = 0
        self.executions = 0
        self.on_verify = None

    def observe(self, step):
        self.observations += 1
        return {"target": step["target"], "fresh": True}

    def execute(self, step, observation):
        self.executions += 1
        return {"sent": True, "message": step["arguments"]["message"]}

    def verify(self, step, before, execution):
        if self.on_verify:
            self.on_verify()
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

    def test_browser_click_plan_requires_local_confirmation(self):
        plan = plan_command("click exact button Continue", "request_123456789")
        self.assertEqual(plan.steps[0].action, "click_exact")
        self.assertTrue(plan.requires_confirmation)

    def test_browser_fill_plan_requires_local_confirmation(self):
        plan = plan_command("fill field Title with Quarterly report", "request_123456789")
        self.assertEqual(plan.steps[0].action, "fill_exact")
        self.assertTrue(plan.requires_confirmation)

    def test_email_send_plan_contains_final_send(self):
        plan = plan_command(
            'send email to rahul@example.com subject: Meeting body: "I will join at 5"',
            "request_123456789",
        )
        self.assertEqual(plan.steps[0].capability, "email.send")
        self.assertEqual(plan.steps[0].action, "send_email")
        self.assertTrue(plan.steps[0].arguments["send_after_compose"])

    def test_multi_step_plan_splits_only_outside_quotes(self):
        plan = plan_command(
            'WhatsApp पर Rahul को "I will call then" भेजो; Instagram feed की पहली 2 Reels Like करो',
            "request_123456789",
        )
        self.assertEqual(len(plan.steps), 2)
        self.assertIn("then", plan.steps[0].arguments["message"])
        self.assertEqual(plan.steps[1].arguments["count"], 2)

    def test_instagram_share_is_understood_without_training(self):
        plan = plan_command("share this instagram post to Rahul", "request_123456789")
        self.assertEqual(plan.steps[0].action, "share")
        self.assertEqual(plan.steps[0].arguments["recipient"], "Rahul")

    def test_unsupported_or_ambiguous_command_fails_closed(self):
        with self.assertRaisesRegex(ValueError, "unsupported_or_ambiguous"):
            plan_command("do whatever is needed", "request_123456789")

    def test_secret_content_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "sensitive_message_blocked"):
            plan_command('WhatsApp पर Rahul को "my OTP is 123456" भेजो', "request_123456789")


class WorkflowContextTests(unittest.TestCase):
    def test_follow_up_variable_is_resolved_without_persisting(self):
        context = WorkflowContext()
        context.set("recipient", "Rahul")
        self.assertEqual(context.resolve("send to \${recipient}"), "send to Rahul")

    def test_unknown_variable_fails_closed(self):
        context = WorkflowContext()
        with self.assertRaisesRegex(ValueError, "unknown_context_variable"):
            context.resolve("send to \${recipient}")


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


class FakeLocator:
    def __init__(self, page, role=None, value="", metadata=None, available=True):
        self.page = page
        self.role = role
        self.value = value
        self.metadata = metadata or {"tag": "input", "type": "text", "readOnly": False,
                                     "disabled": False, "editable": False, "role": ""}
        self.pressed = None
        self.available = available

    def count(self):
        return 1 if self.available else 0

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def get_attribute(self, name):
        return self.pressed if name == "aria-pressed" else self.metadata.get(name)

    def click(self, timeout=0):
        self.page.url = "https://example.com/after"
        self.pressed = "true"

    def evaluate(self, script):
        return self.metadata

    def fill(self, value, timeout=0):
        self.value = value

    def input_value(self, timeout=0):
        return self.value


class FakePage:
    def __init__(self):
        self.url = "https://example.com/"
        self.locator_available = True
        self.button = FakeLocator(self, role="button")
        self.field = FakeLocator(self)

    def get_by_role(self, role, name, exact):
        return self.button if role == "button" and name == "Open report" else FakeLocator(self, role=role, available=False)

    def get_by_label(self, label, exact):
        return self.field if label == "Title" else FakeLocator(self, available=False)


class PlaywrightBrowserAdapterTests(unittest.TestCase):
    def setUp(self):
        self.page = FakePage()
        self.adapter = PlaywrightBrowserAdapter(self.page)

    def test_exact_click_requires_unique_safe_target_and_verifies_transition(self):
        step = {"action": "click_exact", "target": "Open report", "arguments": {}}
        before = self.adapter.observe(step)
        result = self.adapter.execute(step, before)
        self.assertTrue(self.adapter.verify(step, before, result))

    def test_sensitive_or_high_impact_click_is_blocked(self):
        step = {"action": "click_exact", "target": "Send", "arguments": {}}
        with self.assertRaises(PermissionError):
            self.adapter.observe(step)

    def test_fill_exact_reads_back_value_without_submitting(self):
        step = {"action": "fill_exact", "target": "Title",
                "arguments": {"value": "Quarterly report"}}
        before = self.adapter.observe(step)
        result = self.adapter.execute(step, before)
        self.assertTrue(self.adapter.verify(step, before, result))

    def test_password_field_is_rejected(self):
        self.page.field.metadata["type"] = "password"
        step = {"action": "fill_exact", "target": "Title",
                "arguments": {"value": "secret"}}
        with self.assertRaises(PermissionError):
            self.adapter.observe(step)



class WhatsAppFakeElement:
    def __init__(self, page, kind, count=1):
        self.page, self.kind, self._count = page, kind, count
        self.last = self

    def count(self):
        return self._count

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def click(self, timeout=0):
        if self.kind == "chat":
            self.page.active = True
        elif self.kind == "send":
            self.page.message_count += 1
            self.page.composer_value = ""

    def fill(self, value, timeout=0):
        self.page.composer_value = value

    def inner_text(self, timeout=0):
        return self.page.composer_value

    def locator(self, selector):
        if "ancestor" in selector:
            return WhatsAppFakeElement(self.page, "container", 1)
        if "msg-check" in selector:
            return WhatsAppFakeElement(self.page, "sent", self.page.sent_indicator_count)
        return WhatsAppFakeElement(self.page, "missing", 0)


class WhatsAppFakePage:
    url = "https://web.whatsapp.com/"

    def __init__(self):
        self.active = True
        self.message_count = 0
        self.sent_indicator_count = 1
        self.composer_value = ""

    def get_by_role(self, role, name, exact):
        if role == "gridcell" and name == "Rahul":
            return WhatsAppFakeElement(self, "chat", 1)
        if role == "heading" and name == "Rahul":
            return WhatsAppFakeElement(self, "heading", 1 if self.active else 0)
        if role == "textbox" and name == "Type a message":
            return WhatsAppFakeElement(self, "composer", 1)
        if role == "button" and name == "Send":
            return WhatsAppFakeElement(self, "send", 1)
        return WhatsAppFakeElement(self, "missing", 0)

    def get_by_text(self, text, exact):
        return WhatsAppFakeElement(self, "message", self.message_count)


class WhatsAppWebAdapterTests(unittest.TestCase):
    def test_explicit_recipient_message_requires_new_sent_state(self):
        page = WhatsAppFakePage()
        adapter = WhatsAppWebAdapter(page)
        step = {
            "action": "send_message", "target": "Rahul",
            "arguments": {"message": "I am on my way"},
        }
        before = adapter.observe(step)
        execution = adapter.execute(step, before)
        self.assertTrue(adapter.verify(step, before, execution))

    def test_missing_sent_indicator_never_reports_success(self):
        page = WhatsAppFakePage()
        page.sent_indicator_count = 0
        adapter = WhatsAppWebAdapter(page)
        step = {
            "action": "send_message", "target": "Rahul",
            "arguments": {"message": "I am on my way"},
        }
        before = adapter.observe(step)
        execution = adapter.execute(step, before)
        self.assertFalse(adapter.verify(step, before, execution))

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

    def test_sensitive_message_text_is_not_written_to_sqlite_journal(self):
        self.engine.execute(self.plan, "idempotency_123456")
        with self.engine._connect() as db:
            saved = db.execute(
                "SELECT plan_json FROM workflows WHERE request_id=?",
                (self.plan.request_id,),
            ).fetchone()[0]
        self.assertNotIn("hello", saved)
        self.assertNotIn("Rahul", saved)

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

    def test_pause_and_resume_continue_only_at_safe_step_boundary(self):
        plan = plan_command(
            'WhatsApp पर Rahul को "first" भेजो; WhatsApp पर Rahul को "second" भेजो',
            "request_123456789",
        )
        self.adapter.on_verify = lambda: self.engine.pause(plan.request_id)
        paused = self.engine.execute(plan, "idempotency_123456")
        self.assertEqual(paused.outcome, "PAUSED")
        self.assertEqual(paused.completed_steps, 1)
        self.assertEqual(self.adapter.executions, 1)
        self.adapter.on_verify = None
        resumed = self.engine.resume(plan, "idempotency_123456")
        self.assertEqual(resumed.outcome, "VERIFIED")
        self.assertEqual(resumed.completed_steps, 2)
        self.assertEqual(self.adapter.executions, 2)

    def test_capability_rate_limit_blocks_excess_mutations(self):
        for _ in range(self.engine.MAX_ACTIONS_PER_MINUTE):
            self.assertTrue(self.engine._allow_action("whatsapp.messaging"))
        self.assertFalse(self.engine._allow_action("whatsapp.messaging"))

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
 + '{recipient} को "hello" भेजो',
                            "request_123456789", context=context)
        self.assertEqual(plan.steps[0].target, "Rahul")

    def test_unknown_variable_fails_closed(self):
        context = WorkflowContext()
        with self.assertRaisesRegex(KeyError, "unknown_context_variable"):
            context.resolve("send to $" + "{unknown}")

    def test_secret_context_values_are_rejected(self):
        context = WorkflowContext()
        with self.assertRaisesRegex(ValueError, "invalid_or_sensitive_context_value"):
            context.set("message", "my OTP is 123456")

    def test_context_is_isolated_per_peer_and_can_be_cleared(self):
        store = WorkflowContextStore()
        store.for_peer("peer-A").set("recipient", "Rahul")
        self.assertNotEqual(store.for_peer("peer-A"), store.for_peer("peer-B"))
        store.clear_peer("peer-A")
        with self.assertRaises(KeyError):
            store.for_peer("peer-A").get("recipient")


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


class FakeLocator:
    def __init__(self, page, role=None, value="", metadata=None, available=True):
        self.page = page
        self.role = role
        self.value = value
        self.metadata = metadata or {"tag": "input", "type": "text", "readOnly": False,
                                     "disabled": False, "editable": False, "role": ""}
        self.pressed = None
        self.available = available

    def count(self):
        return 1 if self.available else 0

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def get_attribute(self, name):
        return self.pressed if name == "aria-pressed" else self.metadata.get(name)

    def click(self, timeout=0):
        self.page.url = "https://example.com/after"
        self.pressed = "true"

    def evaluate(self, script):
        return self.metadata

    def fill(self, value, timeout=0):
        self.value = value

    def input_value(self, timeout=0):
        return self.value


class FakePage:
    def __init__(self):
        self.url = "https://example.com/"
        self.locator_available = True
        self.button = FakeLocator(self, role="button")
        self.field = FakeLocator(self)

    def get_by_role(self, role, name, exact):
        return self.button if role == "button" and name == "Open report" else FakeLocator(self, role=role, available=False)

    def get_by_label(self, label, exact):
        return self.field if label == "Title" else FakeLocator(self, available=False)


class PlaywrightBrowserAdapterTests(unittest.TestCase):
    def setUp(self):
        self.page = FakePage()
        self.adapter = PlaywrightBrowserAdapter(self.page)

    def test_exact_click_requires_unique_safe_target_and_verifies_transition(self):
        step = {"action": "click_exact", "target": "Open report", "arguments": {}}
        before = self.adapter.observe(step)
        result = self.adapter.execute(step, before)
        self.assertTrue(self.adapter.verify(step, before, result))

    def test_sensitive_or_high_impact_click_is_blocked(self):
        step = {"action": "click_exact", "target": "Send", "arguments": {}}
        with self.assertRaises(PermissionError):
            self.adapter.observe(step)

    def test_fill_exact_reads_back_value_without_submitting(self):
        step = {"action": "fill_exact", "target": "Title",
                "arguments": {"value": "Quarterly report"}}
        before = self.adapter.observe(step)
        result = self.adapter.execute(step, before)
        self.assertTrue(self.adapter.verify(step, before, result))

    def test_password_field_is_rejected(self):
        self.page.field.metadata["type"] = "password"
        step = {"action": "fill_exact", "target": "Title",
                "arguments": {"value": "secret"}}
        with self.assertRaises(PermissionError):
            self.adapter.observe(step)



class WhatsAppFakeElement:
    def __init__(self, page, kind, count=1):
        self.page, self.kind, self._count = page, kind, count
        self.last = self

    def count(self):
        return self._count

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def click(self, timeout=0):
        if self.kind == "chat":
            self.page.active = True
        elif self.kind == "send":
            self.page.message_count += 1
            self.page.composer_value = ""

    def fill(self, value, timeout=0):
        self.page.composer_value = value

    def inner_text(self, timeout=0):
        return self.page.composer_value

    def locator(self, selector):
        if "ancestor" in selector:
            return WhatsAppFakeElement(self.page, "container", 1)
        if "msg-check" in selector:
            return WhatsAppFakeElement(self.page, "sent", self.page.sent_indicator_count)
        return WhatsAppFakeElement(self.page, "missing", 0)


class WhatsAppFakePage:
    url = "https://web.whatsapp.com/"

    def __init__(self):
        self.active = True
        self.message_count = 0
        self.sent_indicator_count = 1
        self.composer_value = ""

    def get_by_role(self, role, name, exact):
        if role == "gridcell" and name == "Rahul":
            return WhatsAppFakeElement(self, "chat", 1)
        if role == "heading" and name == "Rahul":
            return WhatsAppFakeElement(self, "heading", 1 if self.active else 0)
        if role == "textbox" and name == "Type a message":
            return WhatsAppFakeElement(self, "composer", 1)
        if role == "button" and name == "Send":
            return WhatsAppFakeElement(self, "send", 1)
        return WhatsAppFakeElement(self, "missing", 0)

    def get_by_text(self, text, exact):
        return WhatsAppFakeElement(self, "message", self.message_count)


class WhatsAppWebAdapterTests(unittest.TestCase):
    def test_explicit_recipient_message_requires_new_sent_state(self):
        page = WhatsAppFakePage()
        adapter = WhatsAppWebAdapter(page)
        step = {
            "action": "send_message", "target": "Rahul",
            "arguments": {"message": "I am on my way"},
        }
        before = adapter.observe(step)
        execution = adapter.execute(step, before)
        self.assertTrue(adapter.verify(step, before, execution))

    def test_missing_sent_indicator_never_reports_success(self):
        page = WhatsAppFakePage()
        page.sent_indicator_count = 0
        adapter = WhatsAppWebAdapter(page)
        step = {
            "action": "send_message", "target": "Rahul",
            "arguments": {"message": "I am on my way"},
        }
        before = adapter.observe(step)
        execution = adapter.execute(step, before)
        self.assertFalse(adapter.verify(step, before, execution))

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

    def test_sensitive_message_text_is_not_written_to_sqlite_journal(self):
        self.engine.execute(self.plan, "idempotency_123456")
        with self.engine._connect() as db:
            saved = db.execute(
                "SELECT plan_json FROM workflows WHERE request_id=?",
                (self.plan.request_id,),
            ).fetchone()[0]
        self.assertNotIn("hello", saved)
        self.assertNotIn("Rahul", saved)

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

    def test_pause_and_resume_continue_only_at_safe_step_boundary(self):
        plan = plan_command(
            'WhatsApp पर Rahul को "first" भेजो; WhatsApp पर Rahul को "second" भेजो',
            "request_123456789",
        )
        self.adapter.on_verify = lambda: self.engine.pause(plan.request_id)
        paused = self.engine.execute(plan, "idempotency_123456")
        self.assertEqual(paused.outcome, "PAUSED")
        self.assertEqual(paused.completed_steps, 1)
        self.assertEqual(self.adapter.executions, 1)
        self.adapter.on_verify = None
        resumed = self.engine.resume(plan, "idempotency_123456")
        self.assertEqual(resumed.outcome, "VERIFIED")
        self.assertEqual(resumed.completed_steps, 2)
        self.assertEqual(self.adapter.executions, 2)

    def test_capability_rate_limit_blocks_excess_mutations(self):
        for _ in range(self.engine.MAX_ACTIONS_PER_MINUTE):
            self.assertTrue(self.engine._allow_action("whatsapp.messaging"))
        self.assertFalse(self.engine._allow_action("whatsapp.messaging"))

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
