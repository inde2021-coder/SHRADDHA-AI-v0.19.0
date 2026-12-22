import unittest

from pc_companion.capability_registry import CapabilityRegistry
from pc_companion.universal_automation import build_default_registry


class DummyAdapter:
    name = "dummy"
    capabilities = {"browser.navigation", "browser.page", "email.send", "x.publish"}

    def observe(self, step):
        return {"ready": True}

    def execute(self, step, observation):
        return {"done": True}

    def verify(self, step, before, execution):
        return execution.get("done") is True


class WorkspaceProfileTests(unittest.TestCase):
    def setUp(self):
        self.registry = CapabilityRegistry()
        self.registry.register(DummyAdapter())

    def test_general_profile_preserves_existing_registry_behavior(self):
        self.assertEqual(self.registry.workspace_profiles.active_profile.name, "general")
        self.assertIsInstance(self.registry.resolve("email.send"), DummyAdapter)

    def test_research_profile_only_allows_visible_browser_capabilities(self):
        self.registry.set_workspace_profile("research")
        self.assertIsInstance(self.registry.resolve("browser.page"), DummyAdapter)
        with self.assertRaisesRegex(LookupError, "capability_blocked_by_workspace_profile"):
            self.registry.resolve("email.send")

    def test_communications_profile_allows_email_but_blocks_social_publish(self):
        self.registry.set_workspace_profile("communications")
        self.assertIsInstance(self.registry.resolve("email.send"), DummyAdapter)
        with self.assertRaises(LookupError):
            self.registry.resolve("x.publish")

    def test_social_profile_allows_registered_social_adapter_only(self):
        self.registry.set_workspace_profile("social")
        self.assertIsInstance(self.registry.resolve("x.publish"), DummyAdapter)
        with self.assertRaises(LookupError):
            self.registry.resolve("email.send")

    def test_unknown_profile_is_rejected_without_changing_active_profile(self):
        self.registry.set_workspace_profile("research")
        with self.assertRaisesRegex(ValueError, "unknown_workspace_profile"):
            self.registry.set_workspace_profile("gaming")
        self.assertEqual(self.registry.workspace_profiles.active_profile.name, "research")

    def test_public_automation_registry_uses_selected_profile(self):
        class VisiblePage:
            url = "https://mail.google.com"

        research = build_default_registry(VisiblePage(), workspace_profile="research")
        self.assertEqual(research.workspace_profiles.active_profile.name, "research")
        self.assertEqual(research.resolve("browser.page").name, "visible_general_browser")
        with self.assertRaises(LookupError):
            research.resolve("email.send")

        communications = build_default_registry(VisiblePage(), workspace_profile="communications")
        self.assertEqual(communications.resolve("email.send").name, "gmail_web")

    def test_preflight_blocks_entire_plan_before_any_adapter_side_effect(self):
        self.registry.set_workspace_profile("research")

        class Step:
            def __init__(self, capability):
                self.capability = capability

        with self.assertRaisesRegex(LookupError, "capability_blocked_by_workspace_profile"):
            self.registry.preflight([Step("browser.page"), Step("email.send")])


if __name__ == "__main__":
    unittest.main()
