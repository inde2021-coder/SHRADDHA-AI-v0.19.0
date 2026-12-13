"""Visible-session Instagram Story and Reel publishing adapter.

It uses the official HTTPS origin, a user-approved local media file, unique
visible controls and provider-visible completion evidence. UI drift fails closed.
"""
from __future__ import annotations

import re
from urllib.parse import urlsplit

try:
    from .approved_paths import resolve_user_path
except ImportError:
    from approved_paths import resolve_user_path


_SENSITIVE = re.compile(
    r"(?i)\\b(password|passcode|otp|pin|cvv|secret|token|captcha)\\b|पासवर्ड|ओटीपी|पिन|कैप्चा"
)


class InstagramFormatPublisher:
    name = "instagram_format_web"
    capabilities = {"instagram.publish_story", "instagram.publish_reel"}
    allowed_hosts = {"instagram.com", "www.instagram.com"}

    def __init__(self, page):
        if page is None:
            raise ValueError("active_browser_page_required")
        self.page = page

    def _origin(self):
        parsed = urlsplit(self.page.url)
        if parsed.scheme != "https" or parsed.hostname not in self.allowed_hosts:
            raise PermissionError("Instagram must be open on its official HTTPS origin.")

    @staticmethod
    def _unique(locator, reason, visible=True, enabled=True):
        if locator.count() != 1:
            raise LookupError(reason)
        if visible and not locator.is_visible():
            raise LookupError(reason)
        if enabled and not locator.is_enabled():
            raise LookupError(reason)
        return locator

    def _media(self, value):
        if not isinstance(value, str) or not value.strip() or len(value) > 260:
            raise ValueError("invalid_instagram_media_path")
        path = resolve_user_path(value, "file")
        if path.suffix.casefold() not in {".jpg", ".jpeg", ".png", ".mp4", ".mov"}:
            raise ValueError("instagram_media_type_not_supported")
        if path.stat().st_size <= 0 or path.stat().st_size > 100 * 1024 * 1024:
            raise ValueError("instagram_media_size_out_of_range")
        if any(token in str(path).casefold() for token in ("password", "secret", "token", ".env")):
            raise ValueError("sensitive_instagram_media_path_blocked")
        return path

    def _create(self):
        for role, name in (("button", "Create"), ("link", "New post"), ("button", "New post")):
            locator = self.page.get_by_role(role, name=name, exact=True)
            if locator.count() == 1 and locator.is_visible() and locator.is_enabled():
                return locator
        raise LookupError("instagram_create_control_not_unique")

    def _destination(self, kind):
        for role in ("button", "link"):
            locator = self.page.get_by_role(role, name=kind, exact=True)
            if locator.count() == 1 and locator.is_visible() and locator.is_enabled():
                return locator
        raise LookupError(f"instagram_{kind.casefold()}_destination_not_unique")

    @staticmethod
    def _read(locator):
        try:
            return locator.input_value(timeout=5000)
        except Exception:
            return locator.inner_text(timeout=5000)

    def _toast_count(self, kind):
        labels = (
            ("Your story has been added", "Your story was shared", "Story shared")
            if kind == "Story" else
            ("Your reel has been shared", "Reel shared", "Your reel has been published")
        )
        return sum(self.page.get_by_text(label, exact=True).count() for label in labels)

    def observe(self, step):
        self._origin()
        kind = {"instagram.publish_story": "Story", "instagram.publish_reel": "Reel"}.get(step.get("capability"))
        if kind is None or step.get("target") != f"instagram_{kind.casefold()}":
            raise ValueError("unsupported_instagram_format")
        args = step.get("arguments", {})
        media = self._media(args.get("media_path"))
        caption = args.get("caption", "")
        if (not isinstance(caption, str) or len(caption) > 2000 or _SENSITIVE.search(caption)
                or (kind == "Reel" and not caption.strip())):
            raise ValueError("invalid_or_sensitive_instagram_caption")
        self._create()
        return {
            "url": self.page.url, "kind": kind, "media_name": media.name,
            "caption": caption, "toast_before": self._toast_count(kind),
        }

    def execute(self, step, before):
        self._origin()
        kind = before.get("kind")
        if kind not in {"Story", "Reel"}:
            raise ValueError("missing_instagram_format_observation")
        media = self._media(step.get("arguments", {}).get("media_path"))
        self._create().click(timeout=10000)
        self._destination(kind).click(timeout=10000)
        file_input = self.page.locator('input[type="file"]')
        self._unique(file_input, "instagram_format_file_input_not_unique", visible=False, enabled=False)
        file_input.set_input_files(str(media), timeout=30000)
        dialog = self._unique(self.page.get_by_role("dialog"), "instagram_format_dialog_not_unique")
        preview = dialog.locator('img[src^="blob:"],video')
        preview_count = preview.count()
        if preview_count < 1:
            raise RuntimeError("instagram_format_media_preview_not_observed")

        caption = step.get("arguments", {}).get("caption", "")
        if kind == "Reel":
            for _ in range(2):
                next_button = dialog.get_by_role("button", name="Next", exact=True)
                if next_button.count() == 1 and next_button.is_visible() and next_button.is_enabled():
                    next_button.click(timeout=10000)
            caption_box = None
            for label in ("Write a caption...", "Write a caption"):
                candidate = self.page.get_by_role("textbox", name=label, exact=True)
                if candidate.count() == 1 and candidate.is_visible() and candidate.is_enabled():
                    caption_box = candidate
                    break
            if caption_box is None:
                raise LookupError("instagram_reel_caption_box_not_unique")
            caption_box.fill(caption, timeout=10000)
            if self._read(caption_box) != caption:
                raise RuntimeError("instagram_reel_caption_mismatch")
            publish = self._unique(dialog.get_by_role("button", name="Share", exact=True),
                                   "instagram_reel_share_button_not_unique")
        else:
            publish = None
            for label in ("Your story", "Share", "Share to story"):
                candidate = dialog.get_by_role("button", name=label, exact=True)
                if candidate.count() == 1 and candidate.is_visible() and candidate.is_enabled():
                    publish = candidate
                    break
            if publish is None:
                raise LookupError("instagram_story_share_button_not_unique")
        publish.click(timeout=20000)
        return {
            "url": self.page.url, "kind": kind, "media_name": media.name,
            "caption": caption, "preview_count": preview_count,
            "toast_after": self._toast_count(kind),
            "dialog_after": self.page.get_by_role("dialog").count(),
        }

    def verify(self, step, before, execution):
        self._origin()
        return (
            isinstance(execution, dict)
            and execution.get("url") == self.page.url == before.get("url")
            and execution.get("kind") == before.get("kind")
            and execution.get("media_name") == before.get("media_name")
            and execution.get("caption") == before.get("caption")
            and type(execution.get("preview_count")) is int
            and execution["preview_count"] > 0
            and type(execution.get("toast_after")) is int
            and execution["toast_after"] > before.get("toast_before", 0)
            and execution.get("dialog_after") == 0
        )
