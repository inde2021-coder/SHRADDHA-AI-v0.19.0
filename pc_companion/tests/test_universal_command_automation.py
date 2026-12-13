import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from pc_companion.capability_registry import CapabilityRegistry
from pc_companion.universal_task_planner import plan_command
from pc_companion.universal_workflow_engine import UniversalWorkflowEngine
from pc_companion.playwright_browser_adapter import PlaywrightBrowserAdapter
from pc_companion.whatsapp_web_adapter import WhatsAppWebAdapter
from pc_companion.gmail_web_adapter import GmailWebAdapter
from pc_companion.instagram_web_adapter import InstagramWebAdapter
from pc_companion.instagram_format_publisher import InstagramFormatPublisher
from pc_companion.social_text_publishers import FacebookWebAdapter, XWebAdapter
from pc_companion.social_media_publishers import FacebookMediaWebAdapter, XMediaWebAdapter
from pc_companion.youtube_studio_adapter import YouTubeStudioAdapter
from pc_companion.workflow_context import WorkflowContext, WorkflowContextStore
from pc_companion.universal_automation import build_default_registry, preview_universal_command, set_peer_context, clear_peer_context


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

    def test_instagram_publish_command_requires_confirmation_and_uses_workspace_path(self):
        plan = plan_command(
            "publish instagram post with caption: New collection media: Documents/photo.jpg",
            "request_123456789",
        )
        self.assertEqual(plan.steps[0].action, "publish_media")
        self.assertTrue(plan.requires_confirmation)
        self.assertEqual(plan.steps[0].arguments["media_path"], "Documents/photo.jpg")

    def test_instagram_story_upload_is_explicit_and_confirmed(self):
        plan = plan_command(
            "publish instagram story media: Documents/story.jpg",
            "request_123456789",
        )
        self.assertEqual(plan.steps[0].capability, "instagram.publish_story")
        self.assertEqual(plan.steps[0].target, "instagram_story")
        self.assertTrue(plan.requires_confirmation)

    def test_instagram_reel_upload_requires_caption_and_confirmation(self):
        plan = plan_command(
            "publish instagram reel media: Videos/reel.mp4 caption: New collection",
            "request_123456789",
        )
        self.assertEqual(plan.steps[0].capability, "instagram.publish_reel")
        self.assertEqual(plan.steps[0].target, "instagram_reel")
        self.assertEqual(plan.steps[0].arguments["caption"], "New collection")
        self.assertTrue(plan.requires_confirmation)

    def test_facebook_media_upload_is_explicit_and_confirmed(self):
        plan = plan_command(
            "upload facebook media Documents/photo.jpg caption: Store opening",
            "request_123456789",
        )
        self.assertEqual(plan.steps[0].capability, "facebook.publish_media")
        self.assertEqual(plan.steps[0].arguments["media_path"], "Documents/photo.jpg")
        self.assertTrue(plan.requires_confirmation)

    def test_x_media_upload_is_explicit_and_confirmed(self):
        plan = plan_command(
            "upload x media Videos/demo.mp4 caption: Product update",
            "request_123456789",
        )
        self.assertEqual(plan.steps[0].capability, "x.publish_media")
        self.assertEqual(plan.steps[0].arguments["caption"], "Product update")
        self.assertTrue(plan.requires_confirmation)

    def test_gmail_attachment_command_uses_approved_relative_file_path(self):
        plan = plan_command(
            "send email to rahul@example.com subject: Report body: Attached attach: Documents/report.pdf",
            "request_123456789",
        )
        self.assertEqual(plan.steps[0].arguments["attachment"], "Documents/report.pdf")
    def test_youtube_upload_requires_explicit_audience_and_visibility(self):
        plan = plan_command(
            "upload youtube video Videos/demo.mp4 title: Demo description: A demo audience: not made for kids visibility: public",
            "request_123456789",
        )
        self.assertEqual(plan.steps[0].capability, "youtube.publish")
        self.assertEqual(plan.steps[0].arguments["audience"], "not_made_for_kids")
        self.assertEqual(plan.steps[0].arguments["visibility"], "public")
        self.assertTrue(plan.requires_confirmation)

    def test_facebook_publish_command_requires_confirmation(self):
        plan = plan_command("publish facebook post: Store opens tomorrow", "request_123456789")
        self.assertEqual(plan.steps[0].capability, "facebook.publish")
        self.assertTrue(plan.requires_confirmation)

    def test_x_publish_command_requires_confirmation(self):
        plan = plan_command("publish on x: Product update is live", "request_123456789")
        self.assertEqual(plan.steps[0].capability, "x.publish")
        self.assertTrue(plan.requires_confirmation)

    def test_gmail_reply_command_is_understood_without_training(self):
        plan = plan_command(
            "reply to sender@example.com with: Thanks, received",
            "request_123456789",
        )
        self.assertEqual(plan.steps[0].action, "reply_email")
        self.assertEqual(plan.steps[0].target, "sender@example.com")

    def test_gmail_forward_command_is_understood_without_training(self):
        plan = plan_command(
            "forward this email to rahul@example.com",
            "request_123456789",
        )
        self.assertEqual(plan.steps[0].action, "forward_email")
        self.assertTrue(plan.steps[0].arguments["preserve_original_message"])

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
        self.assertEqual(plan.steps[0].capability, "instagram.share")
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
        resolved = context.resolve("WhatsApp पर ${recipient} को hello भेजो")
        self.assertEqual(resolved, "WhatsApp पर Rahul को hello भेजो")

    def test_same_person_follow_up_uses_last_verified_recipient(self):
        context = WorkflowContext()
        context.set("recipient", "Rahul")
        resolved = context.resolve('WhatsApp पर उसी को "I am coming" भेजो')
        self.assertEqual(resolved, 'WhatsApp पर Rahul "I am coming" भेजो')

    def test_follow_up_alias_does_not_rewrite_quoted_message(self):
        context = WorkflowContext()
        context.set("recipient", "Rahul")
        resolved = context.resolve('WhatsApp पर Rahul को "same person" भेजो')
        self.assertEqual(resolved, 'WhatsApp पर Rahul को "same person" भेजो')

    def test_plan_command_resolves_follow_up_context(self):
        context = WorkflowContext()
        context.set("recipient", "Rahul")
        plan = plan_command(
            'WhatsApp पर ${recipient} को "hello" भेजो',
            "request_123456789",
            context=context,
        )
        self.assertEqual(plan.steps[0].target, "Rahul")

    def test_unknown_variable_fails_closed(self):
        context = WorkflowContext()
        with self.assertRaisesRegex(KeyError, "unknown_context_variable"):
            context.resolve("send to \${unknown}")

    def test_secret_context_values_are_rejected(self):
        context = WorkflowContext()
        with self.assertRaisesRegex(ValueError, "invalid_or_sensitive_context_value"):
            context.set("message", "my OTP is 123456")

    def test_context_is_isolated_per_peer_and_can_be_cleared(self):
        store = WorkflowContextStore()
        store.for_peer("peer-A").set("recipient", "Rahul")
        self.assertIsNot(store.for_peer("peer-A"), store.for_peer("peer-B"))
        store.clear_peer("peer-A")
        with self.assertRaises(KeyError):
            store.for_peer("peer-A").get("recipient")

    def test_context_expires_and_can_be_cleared(self):
        now = [100.0]
        context = WorkflowContext(ttl_seconds=10, clock=lambda: now[0])
        context.set("recipient", "Rahul")
        now[0] = 111.0
        with self.assertRaisesRegex(KeyError, "unknown_context_variable"):
            context.get("recipient")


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


class RuntimeContextPreviewTests(unittest.TestCase):
    def test_desktop_preview_resolves_same_recipient_context(self):
        peer = "context-preview-test-peer"
        try:
            set_peer_context(peer, "recipient", "Rahul")
            plan = preview_universal_command(
                'WhatsApp पर उसी को "hello" भेजो',
                "request_123456789",
                peer_id=peer,
            )
            self.assertEqual(plan.steps[0].target, "Rahul")
        finally:
            clear_peer_context(peer)


class RuntimeCapabilityDiscoveryTests(unittest.TestCase):
    def test_whatsapp_capability_is_available_only_on_official_origin(self):
        page = type("Page", (), {"url": "https://web.whatsapp.com/"})()
        registry = build_default_registry(page)
        item = {cap.name: cap for cap in registry.inventory()}["whatsapp.messaging"]
        self.assertTrue(item.available)

    def test_gmail_send_capability_is_registered_on_gmail_origin(self):
        page = type("Page", (), {"url": "https://mail.google.com/mail/u/0/"})()
        registry = build_default_registry(page)
        item = {cap.name: cap for cap in registry.inventory()}["email.send"]
        self.assertTrue(item.available)

    def test_youtube_upload_capability_is_registered_on_studio_origin(self):
        page = type("Page", (), {"url": "https://studio.youtube.com/channel/test"})()
        registry = build_default_registry(page)
        item = {cap.name: cap for cap in registry.inventory()}["youtube.publish"]
        self.assertTrue(item.available)
        self.assertEqual(item.adapter_name, "youtube_studio")

    def test_instagram_share_gap_is_reported_before_dispatch(self):
        page = type("Page", (), {"url": "https://www.instagram.com/"})()
        registry = build_default_registry(page)
        items = {cap.name: cap for cap in registry.inventory()}
        self.assertTrue(items["instagram.feed"].available)
        self.assertTrue(items["instagram.share"].available)
        self.assertTrue(items["instagram.publish"].available)
        self.assertEqual(items["instagram.share"].adapter_name, "instagram_web")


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

class GmailFakeLocator:
    def __init__(self, page, kind, available=True):
        self.page, self.kind, self.available = page, kind, available

    def count(self):
        if self.kind == "send":
            return int(self.page.compose_open and not self.page.sent)
        if self.kind == "toast":
            return int(self.page.sent)
        if self.kind in {"reply", "forward"}:
            return int(not self.page.compose_open and not self.page.sent)
        return 1 if self.available else 0

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def click(self, timeout=0):
        if self.kind in {"compose", "reply", "forward"}:
            self.page.compose_open = True
            if self.kind == "forward":
                self.page.values["body"] = "Original forwarded message"
        elif self.kind == "send":
            self.page.sent = True
            self.page.compose_open = False

    def fill(self, value, timeout=0):
        self.page.values[self.kind] = value

    def press(self, key, timeout=0):
        pass

    def input_value(self, timeout=0):
        return self.page.values.get(self.kind, "")


class GmailFakeFileInput:
    def __init__(self, page):
        self.page = page

    def count(self):
        return 1

    def set_input_files(self, path, timeout=0):
        self.page.attachment_name = Path(path).name

class GmailFakePage:
    def __init__(self, url="https://mail.google.com/mail/u/0/#inbox"):
        self.url = url
        self.sent = False
        self.compose_open = False
        self.values = {}
        self.attachment_name = None

    def locator(self, selector):
        if selector == 'input[type="file"]':
            return GmailFakeFileInput(self)
        return GmailFakeLocator(self, "missing", available=False)

    def get_by_role(self, role, name, exact):
        mapping = {
            ("button", "Compose"): "compose",
            ("button", "Reply"): "reply",
            ("button", "Forward"): "forward",
            ("textbox", "To recipients"): "to",
            ("textbox", "Subject"): "subject",
            ("textbox", "Message Body"): "body",
            ("button", "Send"): "send",
        }
        kind = mapping.get((role, name))
        return GmailFakeLocator(self, kind or "missing", available=kind is not None)

    def get_by_text(self, text, exact):
        if text == "Message sent":
            return GmailFakeLocator(self, "toast")
        if text in {"rahul@example.com", "sender@example.com"}:
            return GmailFakeLocator(self, "recipient")
        if self.attachment_name and text == self.attachment_name:
            return GmailFakeLocator(self, "attachment")
        return GmailFakeLocator(self, "missing", available=False)


class GmailWebAdapterTests(unittest.TestCase):
    def test_single_recipient_email_sends_and_requires_gmail_toast(self):
        page = GmailFakePage()
        adapter = GmailWebAdapter(page)
        step = {
            "action": "send_email",
            "target": "rahul@example.com",
            "arguments": {"subject": "Meeting", "body": "I will join at 5"},
        }
        before = adapter.observe(step)
        execution = adapter.execute(step, before)
        self.assertTrue(adapter.verify(step, before, execution))
        self.assertEqual(page.values["to"], "rahul@example.com")

    def test_gmail_reply_requires_exact_sender_and_verifies_sent_state(self):
        page = GmailFakePage()
        adapter = GmailWebAdapter(page)
        step = {
            "action": "reply_email", "target": "sender@example.com",
            "arguments": {"body": "Thanks, received"},
        }
        before = adapter.observe(step)
        execution = adapter.execute(step, before)
        self.assertTrue(adapter.verify(step, before, execution))
        self.assertEqual(page.values["body"], "Thanks, received")

    def test_gmail_forward_preserves_original_body_and_verifies_send(self):
        page = GmailFakePage()
        adapter = GmailWebAdapter(page)
        step = {
            "action": "forward_email", "target": "rahul@example.com",
            "arguments": {"preserve_original_message": True},
        }
        before = adapter.observe(step)
        execution = adapter.execute(step, before)
        self.assertTrue(adapter.verify(step, before, execution))
        self.assertEqual(page.values["body"], "Original forwarded message")

    def test_gmail_sends_only_an_approved_file_attachment(self):
        page = GmailFakePage()
        adapter = GmailWebAdapter(page)
        step = {
            "action": "send_email", "target": "rahul@example.com",
            "arguments": {"subject": "Report", "body": "Attached",
                          "attachment": "Documents/report.pdf"},
        }
        with tempfile.NamedTemporaryFile(suffix=".pdf") as attachment:
            path = Path(attachment.name)
            with patch("pc_companion.gmail_web_adapter.resolve_user_path", return_value=path):
                before = adapter.observe(step)
                execution = adapter.execute(step, before)
                self.assertTrue(adapter.verify(step, before, execution))
            self.assertEqual(page.attachment_name, path.name)
    def test_gmail_adapter_rejects_non_gmail_origin(self):
        page = GmailFakePage()
        page.url = "https://evil.example/"
        adapter = GmailWebAdapter(page)
        with self.assertRaises(PermissionError):
            adapter.observe({
                "action": "send_email", "target": "rahul@example.com",
                "arguments": {"subject": "Meeting", "body": "Hello"},
            })

    def test_gmail_adapter_rejects_multiple_recipients(self):
        page = GmailFakePage()
        adapter = GmailWebAdapter(page)
        with self.assertRaisesRegex(ValueError, "one_exact_email_address"):
            adapter.observe({
                "action": "send_email", "target": "rahul@example.com,other@example.com",
                "arguments": {"subject": "Meeting", "body": "Hello"},
            })


class InstagramFakeAction:
    def __init__(self, article, action, available):
        self.article, self.action, self.available = article, action, available

    def count(self):
        return 1 if self.available else 0

    def click(self, timeout=0):
        self.article.liked = True


class InstagramFakeLinks:
    def __init__(self, article):
        self.article = article
        self.first = self

    def count(self):
        return 1

    def get_attribute(self, name):
        return self.article.href if name == "href" else None


class InstagramFakeText:
    def __init__(self, article, text):
        self.article, self.text = article, text

    def count(self):
        return self.article.comments.count(self.text)


class InstagramFakeArticle:
    def __init__(self, href, liked=False, page=None):
        self.href, self.liked, self.page = href, liked, page
        self.comments = []

    def locator(self, selector):
        return InstagramFakeLinks(self)

    def get_by_role(self, role, name, exact):
        if role == "button" and name == "Like":
            return InstagramFakeAction(self, name, not self.liked)
        if role == "button" and name == "Unlike":
            return InstagramFakeAction(self, name, self.liked)
        if role == "button" and name == "Share" and self.page is not None:
            return InstagramFakeShareButton(self.page)
        return InstagramFakeAction(self, name, False)

    def get_by_text(self, text, exact):
        return InstagramFakeText(self, text)


class InstagramFakeArticles:
    def __init__(self, items):
        self.items = items

    def filter(self, has):
        return self

    def count(self):
        return len(self.items)

    def nth(self, index):
        return self.items[index]


class InstagramFakeFollowButton:
    def __init__(self, page, desired):
        self.page, self.desired = page, desired

    def count(self):
        return int(self.page.following == self.desired)

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def click(self, timeout=0):
        self.page.following = True


class InstagramFakeTextbox:
    def __init__(self, page):
        self.page = page

    def count(self):
        return 1

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def fill(self, value, timeout=0):
        self.page.comment_text = value

    def input_value(self, timeout=0):
        return self.page.comment_text


class InstagramFakePostButton:
    def __init__(self, page):
        self.page = page

    def count(self):
        return 1

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def click(self, timeout=0):
        self.page.items[0].comments.append(self.page.comment_text)
        self.page.comment_text = ""


class InstagramFakeShareButton:
    def __init__(self, page):
        self.page = page

    def count(self):
        return 1

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def click(self, timeout=0):
        self.page.dialog_open = True


class InstagramFakeSearch:
    def __init__(self, page):
        self.page = page

    def count(self):
        return 1

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def fill(self, value, timeout=0):
        self.page.search_value = value


class InstagramFakeRecipient:
    def __init__(self, page):
        self.page = page

    def count(self):
        return int(self.page.search_value == "Rahul")

    def is_visible(self):
        return self.count() == 1

    def click(self, timeout=0):
        self.page.selected_recipient = self.page.search_value


class InstagramFakeSend:
    def __init__(self, page):
        self.page = page

    def count(self):
        return int(self.page.dialog_open and self.page.selected_recipient == "Rahul")

    def is_visible(self):
        return True

    def is_enabled(self):
        return self.count() == 1

    def click(self, timeout=0):
        self.page.sent_toast = True
        self.page.dialog_open = False


class InstagramFakeMediaPreview:
    def __init__(self, page):
        self.page = page

    def count(self):
        return int(bool(self.page.media_name))


class InstagramFakeDialog:
    def __init__(self, page):
        self.page = page

    def count(self):
        return int(self.page.dialog_open)

    def is_visible(self):
        return self.page.dialog_open

    def locator(self, selector):
        return InstagramFakeMediaPreview(self.page)

    def get_by_role(self, role, name, exact):
        if role == "textbox" and name in {"Search", "Search people", "Search..."}:
            return InstagramFakeSearch(self.page)
        if role == "button" and name == "Send":
            return InstagramFakeSend(self.page)
        if role == "button" and name == "Next":
            return InstagramFakeNext()
        if role == "button" and name == "Share":
            return InstagramFakePublishButton(self.page)
        return InstagramFakeAction(self.page.items[0], name, False)

    def get_by_text(self, text, exact):
        return InstagramFakeRecipient(self.page)


class InstagramFakeSentToast:
    def __init__(self, page):
        self.page = page

    def count(self):
        return int(self.page.sent_toast)


class InstagramFakeCreateButton:
    def __init__(self, page):
        self.page = page

    def count(self):
        return 1

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def click(self, timeout=0):
        self.page.dialog_open = True


class InstagramFakeFileInput:
    def __init__(self, page):
        self.page = page

    def count(self):
        return 1

    def set_input_files(self, path, timeout=0):
        self.page.media_name = Path(path).name


class InstagramFakeCaptionBox:
    def __init__(self, page):
        self.page = page

    def count(self):
        return 1

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def fill(self, value, timeout=0):
        self.page.caption_text = value

    def input_value(self, timeout=0):
        return self.page.caption_text


class InstagramFakeNext:
    def count(self):
        return 1

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def click(self, timeout=0):
        pass


class InstagramFakePublishButton:
    def __init__(self, page):
        self.page = page

    def count(self):
        return int(self.page.dialog_open and bool(self.page.media_name))

    def is_visible(self):
        return self.page.dialog_open

    def is_enabled(self):
        return self.count() == 1

    def click(self, timeout=0):
        self.page.published_captions.append(self.page.caption_text)
        self.page.publish_toast = True
        self.page.dialog_open = False


class InstagramFakeCaptionText:
    def __init__(self, page, text):
        self.page, self.text = page, text

    def count(self):
        return self.page.published_captions.count(self.text)


class InstagramFakePublishToast:
    def __init__(self, page):
        self.page = page

    def count(self):
        return int(self.page.publish_toast)


class InstagramFakePage:
    def __init__(self, count=3, url="https://www.instagram.com/"):
        self.url = url
        self.items = [
            InstagramFakeArticle(f"/reel/reel{index}/", page=self)
            for index in range(count)
        ]
        self.following = False
        self.comment_text = ""
        self.dialog_open = False
        self.sent_toast = False
        self.search_value = ""
        self.selected_recipient = ""
        self.caption_text = ""
        self.published_captions = []
        self.publish_toast = False
        self.media_name = None

    def locator(self, selector):
        if selector == "article":
            return InstagramFakeArticles(self.items)
        if selector == 'input[type="file"]':
            return InstagramFakeFileInput(self)
        return InstagramFakeLinks(self.items[0])

    def get_by_text(self, text, exact):
        if text == "Sent":
            return InstagramFakeSentToast(self)
        if text == "Your post has been shared":
            return InstagramFakePublishToast(self)
        if text == "Post shared":
            return InstagramFakeAction(self.items[0], text, False)
        return InstagramFakeCaptionText(self, text)

    def get_by_role(self, role, name=None, exact=None):
        if role == "dialog":
            return InstagramFakeDialog(self)
        if role == "button" and name in {"Create", "New post"}:
            return InstagramFakeCreateButton(self)
        if role == "textbox" and name in {"Write a caption...", "Write a caption"}:
            return InstagramFakeCaptionBox(self)
        if role == "button" and name == "Follow":
            return InstagramFakeFollowButton(self, False)
        if role == "button" and name == "Following":
            return InstagramFakeFollowButton(self, True)
        if role == "textbox" and name in {"Add a comment...", "Write a comment..."}:
            return InstagramFakeTextbox(self)
        if role == "button" and name == "Post":
            return InstagramFakePostButton(self)
        return InstagramFakeAction(self.items[0], name or "", False)


class InstagramWebAdapterTests(unittest.TestCase):
    def test_likes_exact_requested_reels_and_verifies_each(self):
        page = InstagramFakePage(4)
        adapter = InstagramWebAdapter(page)
        step = {"action": "like_first_items", "arguments": {"count": 3}}
        before = adapter.observe(step)
        result = adapter.execute(step, before)
        self.assertEqual(len(result["items"]), 3)
        self.assertTrue(adapter.verify(step, before, result))
        self.assertTrue(all(item.liked for item in page.items[:3]))
        self.assertFalse(page.items[3].liked)

    def test_already_liked_reels_are_not_toggled_off(self):
        page = InstagramFakePage(2)
        page.items[0].liked = True
        adapter = InstagramWebAdapter(page)
        step = {"action": "like_first_items", "arguments": {"count": 2}}
        before = adapter.observe(step)
        result = adapter.execute(step, before)
        self.assertTrue(adapter.verify(step, before, result))
        self.assertTrue(all(item.liked for item in page.items))

    def test_publish_media_requires_confirmation_and_verifies_public_post(self):
        page = InstagramFakePage(1, "https://www.instagram.com/")
        adapter = InstagramWebAdapter(page)
        step = {
            "action": "publish_media", "target": "instagram_feed",
            "arguments": {"caption": "New collection", "media_path": "Documents/photo.jpg"},
        }
        with tempfile.NamedTemporaryFile(suffix=".jpg") as media:
            path = Path(media.name)
            with patch("pc_companion.instagram_web_adapter.resolve_user_path", return_value=path):
                before = adapter.observe(step)
                result = adapter.execute(step, before)
                self.assertTrue(adapter.verify(step, before, result))
            self.assertEqual(page.media_name, path.name)
            self.assertEqual(page.published_captions, ["New collection"])

    def test_share_current_post_to_one_exact_recipient_and_verify_sent_toast(self):
        page = InstagramFakePage(1, "https://www.instagram.com/p/post123/")
        adapter = InstagramWebAdapter(page)
        step = {
            "action": "share", "target": "currently_selected_post",
            "arguments": {"recipient": "Rahul"},
        }
        before = adapter.observe(step)
        result = adapter.execute(step, before)
        self.assertTrue(adapter.verify(step, before, result))
        self.assertEqual(page.selected_recipient, "Rahul")

    def test_follow_exact_profile_and_verify_following_state(self):
        page = InstagramFakePage(1, "https://www.instagram.com/rahul/")
        adapter = InstagramWebAdapter(page)
        step = {"action": "follow", "target": "rahul", "arguments": {}}
        before = adapter.observe(step)
        result = adapter.execute(step, before)
        self.assertTrue(adapter.verify(step, before, result))
        self.assertTrue(page.following)

    def test_follow_rejects_profile_url_that_does_not_match_target(self):
        page = InstagramFakePage(1, "https://www.instagram.com/someone-else/")
        adapter = InstagramWebAdapter(page)
        with self.assertRaisesRegex(LookupError, "does_not_match_exact_target"):
            adapter.observe({"action": "follow", "target": "rahul", "arguments": {}})

    def test_sensitive_instagram_comment_is_blocked_before_action(self):
        page = InstagramFakePage(1, "https://www.instagram.com/p/post123/")
        adapter = InstagramWebAdapter(page)
        with self.assertRaisesRegex(ValueError, "sensitive_instagram_comment"):
            adapter.observe({
                "action": "comment", "target": "currently_selected_post",
                "arguments": {"text": "my OTP is 123456"},
            })

    def test_comment_posts_exact_text_and_verifies_new_comment(self):
        page = InstagramFakePage(1, "https://www.instagram.com/p/post123/")
        adapter = InstagramWebAdapter(page)
        step = {"action": "comment", "target": "currently_selected_post",
                "arguments": {"text": "Great work"}}
        before = adapter.observe(step)
        result = adapter.execute(step, before)
        self.assertTrue(adapter.verify(step, before, result))
        self.assertEqual(page.items[0].comments, ["Great work"])

    def test_exact_count_fails_when_not_enough_reels_are_visible(self):
        adapter = InstagramWebAdapter(InstagramFakePage(1))
        with self.assertRaisesRegex(LookupError, "not_enough_visible_reels"):
            adapter.observe({"action": "like_first_items", "arguments": {"count": 2}})


class SocialPublisherLocator:
    def __init__(self, page, kind):
        self.page, self.kind = page, kind

    def count(self):
        if self.kind == "dialog":
            return int(self.page.dialog_open)
        if self.kind == "toast":
            return int(self.page.toast)
        if self.kind == "post_button":
            return int(self.page.dialog_open if isinstance(self.page, FacebookFakePage) else True)
        return 1

    def is_visible(self):
        return True

    def is_enabled(self):
        return True

    def click(self, timeout=0):
        if self.kind == "composer":
            self.page.dialog_open = True
        elif self.kind == "post_button":
            self.page.posts.append(self.page.content)
            self.page.toast = True
            self.page.dialog_open = False
            if isinstance(self.page, XFakePage):
                self.page.content = ""

    def fill(self, value, timeout=0):
        self.page.content = value

    def input_value(self, timeout=0):
        return self.page.content


class FacebookFakeDialog:
    def __init__(self, page):
        self.page = page

    def count(self):
        return int(self.page.dialog_open)

    def is_visible(self):
        return self.page.dialog_open

    def is_enabled(self):
        return self.page.dialog_open

    def get_by_role(self, role, name, exact):
        if role == "textbox":
            return SocialPublisherLocator(self.page, "textbox")
        if role == "button" and name == "Post":
            return SocialPublisherLocator(self.page, "post_button")
        return SocialPublisherLocator(self.page, "missing")


class FacebookFakePage:
    url = "https://www.facebook.com/"

    def __init__(self):
        self.dialog_open = False
        self.toast = False
        self.content = ""
        self.posts = []

    def get_by_role(self, role, name=None, exact=None):
        if role == "dialog":
            return FacebookFakeDialog(self)
        if role == "button" and name in {"What's on your mind?", "What's on your mind", "Create post"}:
            return SocialPublisherLocator(self, "composer")
        return SocialPublisherLocator(self, "missing")

    def get_by_text(self, text, exact):
        if text == "Your post has been published":
            return SocialPublisherLocator(self, "toast")
        return type("TextCount", (), {"count": lambda self_: self.posts.count(text)})()


class XFakePage:
    url = "https://x.com/home"

    def __init__(self):
        self.content = ""
        self.posts = []
        self.toast = False

    def get_by_role(self, role, name, exact):
        if role == "textbox" and name in {"What's happening?", "Post text", "Write a post"}:
            return SocialPublisherLocator(self, "textbox")
        if role == "button" and name == "Post":
            return SocialPublisherLocator(self, "post_button")
        return SocialPublisherLocator(self, "missing")

    def get_by_text(self, text, exact):
        return type("TextCount", (), {"count": lambda self_: self.posts.count(text)})()


class SocialTextPublisherTests(unittest.TestCase):
    def test_facebook_post_requires_fresh_publish_confirmation(self):
        page = FacebookFakePage()
        adapter = FacebookWebAdapter(page)
        step = {"action": "publish_post", "target": "facebook_feed",
                "arguments": {"text": "Opening soon"}}
        before = adapter.observe(step)
        result = adapter.execute(step, before)
        self.assertTrue(adapter.verify(step, before, result))
        self.assertEqual(page.posts, ["Opening soon"])

    def test_x_post_requires_new_visible_post_and_cleared_composer(self):
        page = XFakePage()
        adapter = XWebAdapter(page)
        step = {"action": "publish_post", "target": "x_feed",
                "arguments": {"text": "Hello X"}}
        before = adapter.observe(step)
        result = adapter.execute(step, before)
        self.assertTrue(adapter.verify(step, before, result))
        self.assertEqual(page.posts, ["Hello X"])

    def test_facebook_adapter_rejects_wrong_origin(self):
        page = FacebookFakePage()
        page.url = "https://evil.example/"
        adapter = FacebookWebAdapter(page)
        with self.assertRaises(PermissionError):
            adapter.observe({"action": "publish_post", "arguments": {"text": "Hello"}})


class YouTubeFakeLocator:
    def __init__(self, page, kind):
        self.page, self.kind = page, kind

    def count(self):
        if self.kind == "dialog":
            return int(self.page.dialog_open)
        if self.kind in {"toast_published", "toast_uploaded"}:
            return int(self.page.toast == self.kind)
        if self.kind == "title_text":
            return self.page.titles.count(self.page.title)
        return 1

    def is_visible(self):
        return self.kind != "dialog" or self.page.dialog_open

    def is_enabled(self):
        return True

    def click(self, timeout=0):
        if self.kind in {"create", "upload_menu"}:
            self.page.dialog_open = True
        elif self.kind.startswith("audience_"):
            self.page.audience = self.kind.removeprefix("audience_")
        elif self.kind.startswith("visibility_"):
            self.page.visibility = self.kind.removeprefix("visibility_")
        elif self.kind in {"publish", "save"}:
            self.page.titles.append(self.page.title)
            self.page.toast = "toast_published" if self.page.visibility == "public" else "toast_uploaded"
            self.page.dialog_open = False

    def fill(self, value, timeout=0):
        if self.kind == "title":
            self.page.title = value
        elif self.kind == "description":
            self.page.description = value

    def input_value(self, timeout=0):
        return self.page.title if self.kind == "title" else self.page.description

    def wait_for(self, state, timeout=0):
        return None


class YouTubeFakeFileInput:
    def __init__(self, page):
        self.page = page

    def count(self):
        return 1

    def set_input_files(self, path, timeout=0):
        self.page.media_name = Path(path).name


class YouTubeFakeDialog:
    def __init__(self, page):
        self.page = page

    def count(self):
        return int(self.page.dialog_open)

    def is_visible(self):
        return self.page.dialog_open

    def is_enabled(self):
        return self.page.dialog_open

    def get_by_role(self, role, name, exact):
        if role == "textbox" and name == "Title (required)":
            return YouTubeFakeLocator(self.page, "title")
        if role == "textbox" and name == "Description":
            return YouTubeFakeLocator(self.page, "description")
        if role == "button" and name == "Next":
            return YouTubeFakeLocator(self.page, "next")
        if role == "radio" and name == "Yes, it's made for kids":
            return YouTubeFakeLocator(self.page, "audience_made_for_kids")
        if role == "radio" and name == "No, it's not made for kids":
            return YouTubeFakeLocator(self.page, "audience_not_made_for_kids")
        if role == "radio" and name in {"Public", "Unlisted", "Private"}:
            return YouTubeFakeLocator(self.page, "visibility_" + name.casefold())
        if role == "button" and name == "Publish":
            return YouTubeFakeLocator(self.page, "publish")
        if role == "button" and name == "Save":
            return YouTubeFakeLocator(self.page, "save")
        return YouTubeFakeLocator(self.page, "missing")


class YouTubeFakePage:
    url = "https://studio.youtube.com/channel/test"

    def __init__(self):
        self.dialog_open = False
        self.title = ""
        self.description = ""
        self.media_name = None
        self.audience = None
        self.visibility = None
        self.toast = None
        self.titles = []

    def get_by_role(self, role, name=None, exact=None):
        if role == "dialog":
            return YouTubeFakeDialog(self)
        if role == "button" and name == "Create":
            return YouTubeFakeLocator(self, "create")
        if role == "button" and name == "Upload videos":
            return YouTubeFakeLocator(self, "upload_menu")
        if role == "textbox" and name == "Title (required)":
            return YouTubeFakeLocator(self, "title")
        if role == "textbox" and name == "Description":
            return YouTubeFakeLocator(self, "description")
        return YouTubeFakeLocator(self, "missing")

    def locator(self, selector):
        if selector == 'input[type="file"]':
            return YouTubeFakeFileInput(self)
        return YouTubeFakeLocator(self, "missing")

    def get_by_text(self, text, exact):
        if text == "Video published":
            return YouTubeFakeLocator(self, "toast_published")
        if text == "Video uploaded":
            return YouTubeFakeLocator(self, "toast_uploaded")
        return YouTubeFakeLocator(self, "title_text")


class YouTubeStudioAdapterTests(unittest.TestCase):
    def test_upload_requires_explicit_audience_visibility_and_postcondition(self):
        page = YouTubeFakePage()
        adapter = YouTubeStudioAdapter(page)
        step = {
            "action": "upload_video", "target": "youtube_channel",
            "arguments": {
                "media_path": "Videos/demo.mp4", "title": "Demo video",
                "description": "A demo", "audience": "not_made_for_kids",
                "visibility": "public",
            },
        }
        with tempfile.NamedTemporaryFile(suffix=".mp4") as media:
            media.write(b"video-data")
            media.flush()
            with patch("pc_companion.youtube_studio_adapter.resolve_user_path", return_value=Path(media.name)):
                before = adapter.observe(step)
                result = adapter.execute(step, before)
                self.assertTrue(adapter.verify(step, before, result))
            self.assertEqual(page.audience, "not_made_for_kids")
            self.assertEqual(page.visibility, "public")
            self.assertEqual(page.titles, ["Demo video"])

    def test_youtube_upload_rejects_wrong_origin(self):
        page = YouTubeFakePage()
        page.url = "https://youtube.com/"
        adapter = YouTubeStudioAdapter(page)
        with self.assertRaises(PermissionError):
            adapter.observe({"action": "upload_video", "arguments": {}})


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
        with self.engine._db() as db:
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
        with self.engine._db() as db:
            db.execute(
                "INSERT INTO workflows VALUES(?,?,?,?,?,?,?)",
                (self.plan.request_id, "idempotency_123456",
                 "{}", "running", 0, 1.0, ""),
            )
        self.assertEqual(self.engine.recover(), (self.plan.request_id,))
        with self.engine._db() as db:
            state = db.execute(
                "SELECT state FROM workflows WHERE request_id=?",
                (self.plan.request_id,),
            ).fetchone()[0]
        self.assertEqual(state, "uncertain")
        self.assertEqual(self.adapter.executions, 0)



if __name__ == "__main__":
    unittest.main()
