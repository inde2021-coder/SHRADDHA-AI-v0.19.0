"""Named, allowlisted desktop workspaces adapted for Shraddha's capability registry.

Profiles never create adapters or grant OS access. They only narrow capabilities
that the running application has already registered and independently approved.
"""
from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class WorkspaceProfile:
    name: str
    description: str
    allowed_capabilities: frozenset[str] | None

    def allows(self, capability: str) -> bool:
        return self.allowed_capabilities is None or capability in self.allowed_capabilities


_BROWSER = frozenset({"browser.navigation", "browser.page"})
_COMMUNICATIONS = _BROWSER | frozenset({"whatsapp.messaging", "email.send"})
_SOCIAL = _BROWSER | frozenset({
    "instagram.feed", "instagram.post", "instagram.profile", "instagram.share", "instagram.publish",
    "instagram.publish_story", "instagram.publish_reel",
    "facebook.publish", "facebook.publish_media",
    "x.publish", "x.publish_media", "youtube.publish",
})

_PROFILES = {
    "general": WorkspaceProfile(
        "general", "All capabilities already registered by the active application.", None
    ),
    "research": WorkspaceProfile(
        "research", "Visible browser reading and navigation plus read-only local Git inspection.", _BROWSER | frozenset({"git.inspect"})
    ),
    "communications": WorkspaceProfile(
        "communications", "Visible browser, one-recipient messaging and email adapters.", _COMMUNICATIONS
    ),
    "social": WorkspaceProfile(
        "social", "Visible browser and explicitly supported social publishing adapters.", _SOCIAL
    ),
    "creative": WorkspaceProfile(
        "creative", "Visible browser plus supported media publishing adapters; no local code execution.",
        _BROWSER | frozenset({
            "instagram.publish_story", "instagram.publish_reel",
            "facebook.publish_media", "x.publish_media", "youtube.publish",
        }),
    ),
}


class WorkspaceProfilePolicy:
    """Process-local profile selection; no persistence and no background monitoring."""

    def __init__(self, initial_profile: str = "general"):
        self._active = "general"
        self.activate(initial_profile)

    @property
    def active_profile(self) -> WorkspaceProfile:
        return _PROFILES[self._active]

    def activate(self, name: str) -> WorkspaceProfile:
        if not isinstance(name, str) or name not in _PROFILES:
            raise ValueError("unknown_workspace_profile")
        self._active = name
        return self.active_profile

    def allows(self, capability: str) -> bool:
        return self.active_profile.allows(capability)

    @staticmethod
    def available_profiles() -> tuple[WorkspaceProfile, ...]:
        return tuple(_PROFILES[name] for name in sorted(_PROFILES))
