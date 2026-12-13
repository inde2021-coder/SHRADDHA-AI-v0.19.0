"""Public Python entry point for planning, capability discovery and execution."""
from __future__ import annotations

from pathlib import Path

try:
    from .capability_registry import CapabilityRegistry
    from .playwright_browser_adapter import PlaywrightBrowserAdapter
    from .universal_task_planner import plan_command
    from .universal_workflow_engine import UniversalWorkflowEngine
except ImportError:
    from capability_registry import CapabilityRegistry
    from playwright_browser_adapter import PlaywrightBrowserAdapter
    from universal_task_planner import plan_command
    from universal_workflow_engine import UniversalWorkflowEngine


def build_default_registry(browser_page=None):
    """Register only adapters actually supplied by the running application."""
    registry = CapabilityRegistry()
    if browser_page is not None:
        registry.register(PlaywrightBrowserAdapter(browser_page))
    else:
        registry.mark_unavailable("browser.navigation", "Open the visible General Website Workspace first.")
        registry.mark_unavailable("browser.page", "Open the visible General Website Workspace first.")
    # These are explicit gaps, not silent fallbacks to generic unsafe clicking.
    for capability, reason in {
        "whatsapp.messaging": "No approved WhatsApp provider/UI adapter is connected in this runtime.",
        "instagram.feed": "No approved Instagram feed adapter is connected in this runtime.",
        "instagram.post": "No approved Instagram post adapter is connected in this runtime.",
        "instagram.profile": "No approved Instagram profile adapter is connected in this runtime.",
        "email.send": "No approved email provider adapter is connected in this runtime.",
    }.items():
        registry.mark_unavailable(capability, reason)
    return registry


def run_universal_command(command, request_id, idempotency_key, journal_path,
                          browser_page=None, confirmed=False):
    """Plan and execute one instruction; missing integrations fail before side effects."""
    plan = plan_command(command, request_id)
    registry = build_default_registry(browser_page)
    engine = UniversalWorkflowEngine(registry, Path(journal_path))
    return engine.execute(plan, idempotency_key, confirmed=confirmed)
