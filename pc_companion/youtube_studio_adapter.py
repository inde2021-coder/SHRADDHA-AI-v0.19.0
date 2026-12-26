"""Visible YouTube Studio upload adapter with explicit audience/visibility choices."""
from __future__ import annotations

import re
from urllib.parse import urlsplit

try:
    from .approved_paths import resolve_user_path
except ImportError:
    from approved_paths import resolve_user_path


_SENSITIVE = re.compile(r"(?i)\b(password|passcode|otp|pin|cvv|secret|token|captcha)\b|पासवर्ड|ओटीपी|पिन|कैप्चा")
_ALLOWED_VIDEO = {".mp4", ".mov", ".avi", ".mkv", ".webm"}


class YouTubeStudioAdapter:
    name = "youtube_studio"
    capabilities = {"youtube.publish"}

    def __init__(self, page):
        if page is None:
            raise ValueError("active_browser_page_required")
        self.page = page

    def _require_origin(self):
        parsed = urlsplit(self.page.url)
        if parsed.scheme != "https" or parsed.hostname != "studio.youtube.com":
            raise PermissionError("Open YouTube Studio on its official HTTPS origin and sign in manually.")

    @staticmethod
    def _one(locator, reason, enabled=True):
        if locator.count() != 1 or not locator.is_visible():
            raise LookupError(reason)
        if enabled and not locator.is_enabled():
            raise LookupError(reason)
        return locator

    @staticmethod
    def _read_text(locator):
        try:
            return locator.input_value(timeout=5000)
        except Exception:
            return locator.inner_text(timeout=5000)

    @staticmethod
    def _video_path(relative_path):
        if not isinstance(relative_path, str) or not relative_path.strip() or len(relative_path) > 260:
            raise ValueError("invalid_youtube_video_path")
        path = resolve_user_path(relative_path, "file")
        if path.suffix.casefold() not in _ALLOWED_VIDEO or path.stat().st_size <= 0:
            raise ValueError("youtube_video_file_type_or_size_invalid")
        if path.stat().st_size > 256 * 1024 * 1024 * 1024:
            raise ValueError("youtube_video_exceeds_256gb")
        if any(word in str(path).casefold() for word in ("password", "secret", "token", ".env")):
            raise ValueError("sensitive_youtube_video_path_blocked")
        return path

    def _create_button(self):
        return self._one(
            self.page.get_by_role("button", name="Create", exact=True),
            "youtube_create_button_not_unique",
        )

    def _dialog(self):
        return self._one(self.page.get_by_role("dialog"), "youtube_upload_dialog_not_unique")

    def _toast_count(self):
        return (
            self.page.get_by_text("Video published", exact=True).count()
            + self.page.get_by_text("Video uploaded", exact=True).count()
        )

    def observe(self, step):
        self._require_origin()
        if step.get("action") != "upload_video":
            raise ValueError("unsupported_youtube_action")
        args = step.get("arguments", {})
        media = self._video_path(args.get("media_path"))
        title, description = args.get("title"), args.get("description")
        audience, visibility = args.get("audience"), args.get("visibility")
        if (not isinstance(title, str) or not title.strip() or len(title) > 100
                or not isinstance(description, str) or len(description) > 5000
                or _SENSITIVE.search(title) or _SENSITIVE.search(description)):
            raise ValueError("invalid_or_sensitive_youtube_metadata")
        if audience not in {"made_for_kids", "not_made_for_kids"}:
            raise ValueError("youtube_audience_choice_required")
        if visibility not in {"public", "unlisted", "private"}:
            raise ValueError("youtube_visibility_choice_required")
        self._create_button()
        return {
            "url": self.page.url,
            "media_name": media.name,
            "title": title,
            "visibility": visibility,
            "toast_count_before": self._toast_count(),
            "title_count_before": self.page.get_by_text(title, exact=True).count(),
        }

    def execute(self, step, observation):
        self._require_origin()
        args = step["arguments"]
        media = self._video_path(args["media_path"])
        self._create_button().click(timeout=10000)
        upload = self.page.get_by_role("button", name="Upload videos", exact=True)
        self._one(upload, "youtube_upload_videos_menu_not_unique").click(timeout=10000)
        file_input = self.page.locator('input[type="file"]')
        if file_input.count() != 1:
            raise LookupError("youtube_video_file_input_not_unique")
        file_input.set_input_files(str(media), timeout=30000)
        dialog = self._dialog()
        title_field = dialog.get_by_role("textbox", name="Title (required)", exact=True)
        description_field = dialog.get_by_role("textbox", name="Description", exact=True)
        title_field.wait_for(state="visible", timeout=120000)
        self._one(title_field, "youtube_title_field_not_unique")
        self._one(description_field, "youtube_description_field_not_unique")
        title_field.fill(args["title"], timeout=10000)
        description_field.fill(args["description"], timeout=10000)
        if (self._read_text(title_field) != args["title"]
                or self._read_text(description_field) != args["description"]):
            raise RuntimeError("youtube_metadata_did_not_match_exact_request")
        # The upload wizard has Details, Video elements, Checks, and Visibility.
        for _ in range(3):
            next_button = dialog.get_by_role("button", name="Next", exact=True)
            if next_button.count() == 1 and next_button.is_visible() and next_button.is_enabled():
                next_button.click(timeout=15000)
        audience_name = (
            "Yes, it's made for kids"
            if args["audience"] == "made_for_kids"
            else "No, it's not made for kids"
        )
        audience_choice = dialog.get_by_role("radio", name=audience_name, exact=True)
        self._one(audience_choice, "youtube_audience_choice_not_unique").click(timeout=10000)
        visibility_choice = dialog.get_by_role("radio", name=args["visibility"].title(), exact=True)
        self._one(visibility_choice, "youtube_visibility_choice_not_unique").click(timeout=10000)
        final_label = "Publish" if args["visibility"] == "public" else "Save"
        final_button = self._one(
            dialog.get_by_role("button", name=final_label, exact=True),
            "youtube_final_upload_button_not_unique",
        )
        final_button.click(timeout=30000)
        toast = self.page.get_by_text(
            "Video published" if args["visibility"] == "public" else "Video uploaded",
            exact=True,
        )
        toast.wait_for(state="visible", timeout=180000)
        return {
            "url": self.page.url,
            "media_name": media.name,
            "title": args["title"],
            "visibility": args["visibility"],
            "toast_count_after": self._toast_count(),
            "title_count_after": self.page.get_by_text(args["title"], exact=True).count(),
            "dialog_count_after": self.page.get_by_role("dialog").count(),
        }

    def verify(self, step, before, execution):
        self._require_origin()
        expected_toast = execution.get("toast_count_after") if isinstance(execution, dict) else None
        return (
            isinstance(execution, dict)
            and execution.get("url") == self.page.url == before.get("url")
            and execution.get("media_name") == before.get("media_name")
            and execution.get("title") == before.get("title") == step["arguments"].get("title")
            and execution.get("visibility") == before.get("visibility") == step["arguments"].get("visibility")
            and type(expected_toast) is int
            and expected_toast > before.get("toast_count_before", 0)
            and type(execution.get("title_count_after")) is int
            and execution["title_count_after"] > before.get("title_count_before", 0)
            and execution.get("dialog_count_after") == 0
        )
