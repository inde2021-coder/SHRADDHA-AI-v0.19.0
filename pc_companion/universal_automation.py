"""Public Python entry point for planning, capability discovery and execution."""
from __future__ import annotations

from pathlib import Path
from urllib.parse import urlsplit

try:
    from .capability_registry import CapabilityRegistry
    from .playwright_browser_adapter import PlaywrightBrowserAdapter
    from .whatsapp_web_adapter import WhatsAppWebAdapter
    from .gmail_web_adapter import GmailWebAdapter
    from .instagram_web_adapter import InstagramWebAdapter
    from .instagram_format_publisher import InstagramFormatPublisher
    from .social_text_publishers import FacebookWebAdapter, XWebAdapter
    from .social_media_publishers import FacebookMediaWebAdapter, XMediaWebAdapter
    from .youtube_studio_adapter import YouTubeStudioAdapter
    from .universal_task_planner import plan_command
    from .universal_workflow_engine import UniversalWorkflowEngine
    from .workflow_context import WorkflowContextStore
    from .workspace_briefing import WorkspaceBriefing
    from .git_sentinel import inspect_git_workspace
    from .git_inspection_adapter import GitInspectionAdapter
except ImportError:
    from capability_registry import CapabilityRegistry
    from playwright_browser_adapter import PlaywrightBrowserAdapter
    from whatsapp_web_adapter import WhatsAppWebAdapter
    from gmail_web_adapter import GmailWebAdapter
    from instagram_web_adapter import InstagramWebAdapter
    from instagram_format_publisher import InstagramFormatPublisher
    from social_text_publishers import FacebookWebAdapter, XWebAdapter
    from social_media_publishers import FacebookMediaWebAdapter, XMediaWebAdapter
    from youtube_studio_adapter import YouTubeStudioAdapter
    from universal_task_planner import plan_command
    from universal_workflow_engine import UniversalWorkflowEngine
    from workflow_context import WorkflowContextStore
    from workspace_briefing import WorkspaceBriefing
    from git_sentinel import inspect_git_workspace
    from git_inspection_adapter import GitInspectionAdapter


def build_default_registry(browser_page=None, workspace_profile="general"):
    """Register only adapters actually supplied by the running application."""
    registry = CapabilityRegistry()
    registry.set_workspace_profile(workspace_profile)
    registry.register(GitInspectionAdapter())
    if browser_page is not None:
        registry.register(PlaywrightBrowserAdapter(browser_page))
        host = urlsplit(str(getattr(browser_page, "url", ""))).hostname
        if host == "web.whatsapp.com":
            registry.register(WhatsAppWebAdapter(browser_page))
        if host == "mail.google.com":
            registry.register(GmailWebAdapter(browser_page))
        if host in {"www.instagram.com", "instagram.com"}:
            registry.register(InstagramWebAdapter(browser_page))
            registry.register(InstagramFormatPublisher(browser_page))
        if host in {"facebook.com", "www.facebook.com"}:
            registry.register(FacebookWebAdapter(browser_page))
            registry.register(FacebookMediaWebAdapter(browser_page))
        if host in {"x.com", "www.x.com", "twitter.com", "www.twitter.com"}:
            registry.register(XWebAdapter(browser_page))
            registry.register(XMediaWebAdapter(browser_page))
        if host == "studio.youtube.com":
            registry.register(YouTubeStudioAdapter(browser_page))
    else:
        registry.mark_unavailable("browser.navigation", "Open the visible General Website Workspace first.")
        registry.mark_unavailable("browser.page", "Open the visible General Website Workspace first.")
    # These are explicit gaps, not silent fallbacks to generic unsafe clicking.
    unavailable = {
        "whatsapp.messaging": "Open the official WhatsApp Web site and sign in manually in the visible workspace.",
        "instagram.feed": "Open Instagram in the visible workspace and sign in manually; only exact-count Reel likes are currently supported.",
        "instagram.post": "No approved Instagram post adapter is connected in this runtime.",
        "instagram.profile": "Open Instagram in the visible workspace and sign in manually; profile follow is supported on a unique profile page.",
        "instagram.publish_story": "Open Instagram in the visible workspace and sign in manually.",
        "instagram.publish_reel": "Open Instagram in the visible workspace and sign in manually.",
        "facebook.publish": "Open Facebook in the visible workspace and sign in manually.",
        "facebook.publish_media": "Open Facebook in the visible workspace and sign in manually.",
        "x.publish": "Open X in the visible workspace and sign in manually.",
        "x.publish_media": "Open X in the visible workspace and sign in manually.",
        "youtube.publish": "Open YouTube Studio in the visible workspace and sign in manually.",
        "email.send": "Open Gmail in the visible workspace and sign in manually.",
    }
    for capability, reason in unavailable.items():
        if capability not in {item.name for item in registry.inventory()}:
            registry.mark_unavailable(capability, reason)
    return registry


_CONTEXT_STORE = WorkflowContextStore()


def preview_universal_command(command, request_id, peer_id="local-desktop"):
    """Preview with the same short-lived context used by the local runner."""
    context = _CONTEXT_STORE.for_peer(peer_id) if peer_id is not None else None
    return plan_command(command, request_id, context=context)


def set_peer_context(peer_id, key, value):
    """Remember a non-sensitive follow-up variable in this process only."""
    _CONTEXT_STORE.for_peer(peer_id).set(key, value)


def clear_peer_context(peer_id):
    """Forget all in-memory follow-up variables for one authenticated peer."""
    _CONTEXT_STORE.clear_peer(peer_id)


def run_universal_command(command, request_id, idempotency_key, journal_path,
                          browser_page=None, confirmed=False, peer_id="local-desktop",
                          workspace_profile="general"):
    """Plan and execute one instruction; remember only verified follow-up recipients."""
    context = _CONTEXT_STORE.for_peer(peer_id) if peer_id is not None else None
    plan = plan_command(command, request_id, context=context)
    registry = build_default_registry(browser_page, workspace_profile=workspace_profile)
    engine = UniversalWorkflowEngine(registry, Path(journal_path))
    result = engine.execute(plan, idempotency_key, confirmed=confirmed)
    if result.outcome == "VERIFIED" and context is not None:
        for step in plan.steps:
            if step.capability in {"whatsapp.messaging", "email.send", "instagram.profile"}:
                context.set("recipient", step.target)
    return result


def get_workspace_briefing(user_approved=False, profile="general", include_hardware=True):
    """Return one user-approved, read-only workstation snapshot; never starts a watchdog."""
    return WorkspaceBriefing().capture(
        user_approved=user_approved,
        profile=profile,
        include_hardware=include_hardware,
    )


def inspect_local_git_workspace(repo_path, timeout=5):
    """Inspect a caller-selected local repository using read-only Git commands only."""
    return inspect_git_workspace(repo_path, timeout=timeout)
