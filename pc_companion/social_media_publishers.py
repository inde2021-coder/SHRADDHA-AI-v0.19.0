"""Guarded visible-session media upload adapters for Facebook and X.

These adapters use only an already authenticated official-origin browser page,
approved local media paths, unique visible controls, and provider-visible
postconditions. They never read credentials or bypass platform prompts.
"""
from __future__ import annotations

import re
from pathlib import Path
from urllib.parse import urlsplit

try:
    from .approved_paths import resolve_user_path
except ImportError:
    from approved_paths import resolve_user_path


_SENSITIVE = re.compile(
    r"(?i)\\b(password|passcode|otp|pin|cvv|secret|token|captcha)\\b|पासवर्ड|ओटीपी|पिन|कैप्चा"
)
_MEDIA_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp", ".mp4", ".mov"}


class _VisibleMediaPublisher:
    max_media_bytes = 100 * 1024 * 1024
    max_caption_chars = 5000

    def __init__(self, page):
        if page is None:
            raise ValueError("active_browser_page_required")
        self.page = page

    def _require_origin(self):
        parsed = urlsplit(self.page.url)
        if parsed.scheme != "https" or parsed.hostname not in self.allowed_hosts:
            raise PermissionError("Open and sign in to the official provider HTTPS site manually.")

    @staticmethod
    def _one(locator, reason, enabled=True):
        if locator.count() != 1 or not locator.is_visible():
            raise LookupError(reason)
        if enabled and not locator.is_enabled():
            raise LookupError(reason)
        return locator

    @staticmethod
    def _read(locator):
        try:
            return locator.input_value(timeout=5000)
        except Exception:
            return locator.inner_text(timeout=5000)

    def _media(self, value):
        if not isinstance(value, str) or not value.strip() or len(value) > 260:
            raise ValueError("invalid_media_path")
        path = resolve_user_path(value, "file")
        if path.suffix.casefold() not in _MEDIA_EXTENSIONS:
            raise ValueError("media_type_not_supported")
        if path.stat().st_size <= 0 or path.stat().st_size > self.max_media_bytes:
            raise ValueError("media_file_size_out_of_range")
        if any(part in str(path).casefold() for part in ("password", "secret", "token", ".env")):
            raise ValueError("sensitive_media_path_blocked")
        return path

    def _validate(self, step):
        if step.get("action") != "publish_media":
            raise ValueError("unsupported_social_media_action")
        args = step.get("arguments", {})
        caption = args.get("caption", "")
        if (not isinstance(caption, str) or not caption.strip() or len(caption) > self.max_caption_chars
                or _SENSITIVE.search(caption)):
            raise ValueError("invalid_or_sensitive_media_caption")
        media = self._media(args.get("media_path"))
        return caption, media

    def _post_count(self, caption):
        return self.page.get_by_text(caption, exact=True).count() if caption else 0

    def _preview_count(self, scope):
        return scope.locator('img[src^="blob:"], video').count()


class FacebookMediaWebAdapter(_VisibleMediaPublisher):
    name = "facebook_media_web"
    capabilities = {"facebook.publish_media"}
    allowed_hosts = {"facebook.com", "www.facebook.com"}

    def _composer(self):
        for label in ("What's on your mind?", "What's on your mind", "Create post"):
            locator = self.page.get_by_role("button", name=label, exact=True)
            if locator.count() == 1 and locator.is_visible() and locator.is_enabled():
                return locator
        raise LookupError("facebook_media_composer_not_unique")

    def observe(self, step):
        self._require_origin()
        caption, media = self._validate(step)
        self._composer()
        return {
            "url": self.page.url, "caption": caption, "media_name": media.name,
            "post_count_before": self._post_count(caption),
            "toast_before": self.page.get_by_text("Your post has been published", exact=True).count(),
        }

    def execute(self, step, before):
        self._require_origin()
        caption, media = self._validate(step)
        self._composer().click(timeout=10000)
        dialog = self._one(self.page.get_by_role("dialog"), "facebook_media_dialog_not_unique")
        media_button = None
        for label in ("Photo/video", "Photo/Video", "Add photos/videos"):
            candidate = dialog.get_by_role("button", name=label, exact=True)
            if candidate.count() == 1 and candidate.is_visible() and candidate.is_enabled():
                media_button = candidate
                break
        if media_button is not None:
            media_button.click(timeout=10000)
        file_input = self.page.locator('input[type="file"]')
        if file_input.count() != 1:
            raise LookupError("facebook_media_file_input_not_unique")
        file_input.set_input_files(str(media), timeout=30000)
        if self._preview_count(dialog) < 1:
            raise RuntimeError("facebook_media_preview_not_observed")
        textbox = None
        for label in ("What's on your mind?", "Write something...", "Write something"):
            candidate = dialog.get_by_role("textbox", name=label, exact=True)
            if candidate.count() == 1 and candidate.is_visible() and candidate.is_enabled():
                textbox = candidate
                break
        if caption:
            if textbox is None:
                raise LookupError("facebook_media_caption_box_not_unique")
            textbox.fill(caption, timeout=10000)
            if self._read(textbox) != caption:
                raise RuntimeError("facebook_media_caption_mismatch")
        post = self._one(dialog.get_by_role("button", name="Post", exact=True),
                         "facebook_media_publish_button_not_unique")
        post.click(timeout=20000)
        return {
            "url": self.page.url, "caption": caption, "media_name": media.name,
            "preview_after": self._preview_count(dialog),
            "post_count_after": self._post_count(caption),
            "toast_after": self.page.get_by_text("Your post has been published", exact=True).count(),
            "dialog_after": self.page.get_by_role("dialog").count(),
        }

    def verify(self, step, before, execution):
        self._require_origin()
        return (
            isinstance(execution, dict)
            and execution.get("url") == self.page.url == before.get("url")
            and execution.get("caption") == before.get("caption") == step.get("arguments", {}).get("caption", "")
            and execution.get("media_name") == before.get("media_name")
            and type(execution.get("post_count_after")) is int
            and execution["post_count_after"] > before.get("post_count_before", 0)
            and type(execution.get("toast_after")) is int
            and execution["toast_after"] > before.get("toast_before", 0)
            and execution.get("dialog_after") == 0
        )


class XMediaWebAdapter(_VisibleMediaPublisher):
    name = "x_media_web"
    capabilities = {"x.publish_media"}
    allowed_hosts = {"x.com", "www.x.com", "twitter.com", "www.twitter.com"}

    def _composer(self):
        for label in ("What's happening?", "Post text", "Write a post"):
            locator = self.page.get_by_role("textbox", name=label, exact=True)
            if locator.count() == 1 and locator.is_visible() and locator.is_enabled():
                return locator
        raise LookupError("x_media_composer_not_unique")

    def observe(self, step):
        self._require_origin()
        caption, media = self._validate(step)
        self._composer()
        return {
            "url": self.page.url, "caption": caption, "media_name": media.name,
            "post_count_before": self._post_count(caption),
        }

    def execute(self, step, before):
        self._require_origin()
        caption, media = self._validate(step)
        composer = self._composer()
        attach = None
        for label in ("Add photos or video", "Add photos and video", "Media"):
            candidate = self.page.get_by_role("button", name=label, exact=True)
            if candidate.count() == 1 and candidate.is_visible() and candidate.is_enabled():
                attach = candidate
                break
        if attach is not None:
            attach.click(timeout=10000)
        file_input = self.page.locator('input[type="file"]')
        if file_input.count() != 1:
            raise LookupError("x_media_file_input_not_unique")
        file_input.set_input_files(str(media), timeout=30000)
        if self._preview_count(self.page) < 1:
            raise RuntimeError("x_media_preview_not_observed")
        if caption:
            composer.fill(caption, timeout=10000)
            if self._read(composer) != caption:
                raise RuntimeError("x_media_caption_mismatch")
        post = self._one(self.page.get_by_role("button", name="Post", exact=True),
                         "x_media_publish_button_not_unique")
        post.click(timeout=20000)
        return {
            "url": self.page.url, "caption": caption, "media_name": media.name,
            "preview_after": self._preview_count(self.page),
            "post_count_after": self._post_count(caption),
            "composer_empty": self._read(composer).strip() == "",
        }

    def verify(self, step, before, execution):
        self._require_origin()
        return (
            isinstance(execution, dict)
            and execution.get("url") == self.page.url == before.get("url")
            and execution.get("caption") == before.get("caption") == step.get("arguments", {}).get("caption", "")
            and execution.get("media_name") == before.get("media_name")
            and type(execution.get("post_count_after")) is int
            and execution["post_count_after"] > before.get("post_count_before", 0)
            and execution.get("composer_empty") is True
        )
