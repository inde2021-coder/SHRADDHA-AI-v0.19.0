"""Visible-session text publishing adapters for Facebook and X.

Each adapter requires a manually authenticated official-origin browser session,
a single unambiguous composer, a user-confirmed publish action, and a new
provider-visible post confirmation. Media uploads are handled separately.
"""
from __future__ import annotations

import re
from urllib.parse import urlsplit


_SENSITIVE = re.compile(r"(?i)\b(password|passcode|otp|pin|cvv|secret|token|captcha)\b|पासवर्ड|ओटीपी|पिन|कैप्चा")


class _VisibleTextPublisher:
    action = "publish_post"
    max_chars = 5000

    def __init__(self, page):
        if page is None:
            raise ValueError("active_browser_page_required")
        self.page = page

    def _require_origin(self):
        parsed = urlsplit(self.page.url)
        if parsed.scheme != "https" or parsed.hostname not in self.allowed_hosts:
            raise PermissionError("Open the official provider HTTPS site and sign in manually.")

    @staticmethod
    def _one(locator, reason, require_enabled=True):
        if locator.count() != 1 or not locator.is_visible():
            raise LookupError(reason)
        if require_enabled and not locator.is_enabled():
            raise LookupError(reason)
        return locator

    @staticmethod
    def _read_text(locator):
        try:
            return locator.input_value(timeout=5000)
        except Exception:
            return locator.inner_text(timeout=5000)

    def _validate_content(self, step):
        if step.get("action") != self.action:
            raise ValueError("unsupported_social_publish_action")
        content = step.get("arguments", {}).get("text")
        if (not isinstance(content, str) or not content.strip()
                or len(content) > self.max_chars or _SENSITIVE.search(content)):
            raise ValueError("invalid_or_sensitive_social_post")
        return content

    def _post_count(self, content):
        return self.page.get_by_text(content, exact=True).count()


class FacebookWebAdapter(_VisibleTextPublisher):
    name = "facebook_web"
    capabilities = {"facebook.publish"}
    allowed_hosts = {"facebook.com", "www.facebook.com"}

    def _composer_button(self):
        for name in ("What's on your mind?", "What's on your mind", "Create post"):
            locator = self.page.get_by_role("button", name=name, exact=True)
            if locator.count() == 1 and locator.is_visible() and locator.is_enabled():
                return locator
        raise LookupError("facebook_post_composer_not_unique")

    def observe(self, step):
        self._require_origin()
        content = self._validate_content(step)
        self._composer_button()
        return {
            "url": self.page.url,
            "text": content,
            "post_count_before": self._post_count(content),
            "toast_count_before": self.page.get_by_text("Your post has been published", exact=True).count(),
        }

    def execute(self, step, observation):
        self._require_origin()
        content = step["arguments"]["text"]
        self._composer_button().click(timeout=10000)
        dialog = self.page.get_by_role("dialog")
        self._one(dialog, "facebook_create_post_dialog_not_unique")
        textbox = None
        for name in ("What's on your mind?", "Write something...", "Write something"):
            candidate = dialog.get_by_role("textbox", name=name, exact=True)
            if candidate.count() == 1 and candidate.is_visible() and candidate.is_enabled():
                textbox = candidate
                break
        if textbox is None:
            raise LookupError("facebook_post_textbox_not_unique")
        textbox.fill(content, timeout=10000)
        if self._read_text(textbox) != content:
            raise RuntimeError("facebook_post_text_did_not_match")
        post = self._one(
            dialog.get_by_role("button", name="Post", exact=True),
            "facebook_post_button_not_unique",
        )
        post.click(timeout=15000)
        return {
            "url": self.page.url,
            "text": content,
            "post_count_after": self._post_count(content),
            "toast_count_after": self.page.get_by_text("Your post has been published", exact=True).count(),
            "dialog_count_after": self.page.get_by_role("dialog").count(),
        }

    def verify(self, step, before, execution):
        self._require_origin()
        return (
            isinstance(execution, dict)
            and execution.get("url") == self.page.url == before.get("url")
            and execution.get("text") == before.get("text") == step["arguments"].get("text")
            and type(execution.get("post_count_after")) is int
            and execution["post_count_after"] > before.get("post_count_before", 0)
            and type(execution.get("toast_count_after")) is int
            and execution["toast_count_after"] > before.get("toast_count_before", 0)
            and execution.get("dialog_count_after") == 0
        )


class XWebAdapter(_VisibleTextPublisher):
    name = "x_web"
    capabilities = {"x.publish"}
    allowed_hosts = {"x.com", "www.x.com", "twitter.com", "www.twitter.com"}

    def _composer(self):
        for name in ("What's happening?", "Post text", "Write a post"):
            locator = self.page.get_by_role("textbox", name=name, exact=True)
            if locator.count() == 1 and locator.is_visible() and locator.is_enabled():
                return locator
        raise LookupError("x_post_composer_not_unique")

    def observe(self, step):
        self._require_origin()
        content = self._validate_content(step)
        self._composer()
        return {
            "url": self.page.url,
            "text": content,
            "post_count_before": self._post_count(content),
        }

    def execute(self, step, observation):
        self._require_origin()
        content = step["arguments"]["text"]
        composer = self._composer()
        composer.fill(content, timeout=10000)
        if self._read_text(composer) != content:
            raise RuntimeError("x_post_text_did_not_match")
        post = self._one(
            self.page.get_by_role("button", name="Post", exact=True),
            "x_post_button_not_unique",
        )
        post.click(timeout=15000)
        return {
            "url": self.page.url,
            "text": content,
            "post_count_after": self._post_count(content),
            "composer_empty": self._read_text(composer).strip() == "",
        }

    def verify(self, step, before, execution):
        self._require_origin()
        return (
            isinstance(execution, dict)
            and execution.get("url") == self.page.url == before.get("url")
            and execution.get("text") == before.get("text") == step["arguments"].get("text")
            and type(execution.get("post_count_after")) is int
            and execution["post_count_after"] > before.get("post_count_before", 0)
            and execution.get("composer_empty") is True
        )
