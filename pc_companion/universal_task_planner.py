"""Training-free, bounded Hindi/English planner for supported user-intent patterns.

This module produces plans only. It never performs UI, network, messaging, or social
actions; a registered platform adapter must provide live observation and verification.
"""
from __future__ import annotations

from dataclasses import asdict, dataclass
import re
import unicodedata


MAX_COMMAND_CHARS = 2000
MAX_STEPS = 20
_ID = re.compile(r"^[A-Za-z0-9_-]{12,64}$")


@dataclass(frozen=True)
class PlannedStep:
    capability: str
    action: str
    target: str
    arguments: dict
    requires_confirmation: bool = False


@dataclass(frozen=True)
class TaskPlan:
    request_id: str
    original_command: str
    steps: tuple[PlannedStep, ...]
    requires_confirmation: bool
    explanation: str

    def to_dict(self):
        return {
            "request_id": self.request_id,
            "original_command": self.original_command,
            "steps": [asdict(step) for step in self.steps],
            "requires_confirmation": self.requires_confirmation,
            "explanation": self.explanation,
        }


def _normalise(value: str) -> str:
    if not isinstance(value, str):
        raise ValueError("command_must_be_text")
    value = "".join(ch for ch in value if unicodedata.category(ch) != "Cf")
    value = unicodedata.normalize("NFKC", value).strip()
    if not value or len(value) > MAX_COMMAND_CHARS:
        raise ValueError("command_empty_or_too_long")
    if any(unicodedata.category(ch) == "Cc" and not ch.isspace() for ch in value):
        raise ValueError("command_contains_control_characters")
    return " ".join(value.split())


def _unquote(value: str) -> str:
    value = value.strip()
    if len(value) >= 2 and value[0] == value[-1] and value[0] in {"'", '"', "“", "”"}:
        value = value[1:-1].strip()
    return value


def _safe_text(value: str, field: str, limit: int) -> str:
    value = _unquote(value)
    if not value or len(value) > limit:
        raise ValueError(f"invalid_{field}")
    if re.search(r"(?i)\b(password|passcode|otp|pin|cvv|secret|token|captcha)\b|पासवर्ड|ओटीपी|पिन|कैप्चा", value):
        raise ValueError(f"sensitive_{field}_blocked")
    return value


def _step(capability, action, target, **arguments):
    requires_confirmation = arguments.pop("requires_confirmation", False)
    if type(requires_confirmation) is not bool:
        raise ValueError("invalid_confirmation_policy")
    return PlannedStep(capability, action, target, arguments, requires_confirmation)


def _plan_single_command(command: str, request_id: str) -> TaskPlan:
    """Create a fresh plan without requiring a previously trained workflow profile."""
    if not isinstance(request_id, str) or not _ID.fullmatch(request_id):
        raise ValueError("invalid_request_id")
    text = _normalise(command)
    folded = text.casefold()
    steps = []

    # Read-only local Git inspection requires an explicit absolute repository path.
    git_match = re.match(r"(?is)^(?:inspect|check)\s+(?:the\s+)?git\s+repository\s+(.+)$", text)
    if git_match:
        repo_path = _safe_text(git_match.group(1), "repository_path", 500)
        if not (repo_path.startswith("/") or re.match(r"^[A-Za-z]:[\\/]", repo_path)):
            raise ValueError("absolute_repository_path_required")
        steps.append(_step("git.inspect", "inspect_repository", repo_path))

    # Explicit one-recipient message: final Send is part of the requested action.
    match = re.search(
        r"(?is)(?:whatsapp\s+(?:पर\s+)?|(?:send|भेजो|भेज)\s+(?:a\s+)?whatsapp\s+message\s+to\s+)"
        r"(.+?)\s+(?:को\s+)?(?:को\s+)?(?:['“\"])(.+?)(?:['”\"])\s*(?:भेजो|भेज|send)?$",
        text,
    )
    if match:
        recipient = _safe_text(match.group(1).removesuffix("को").strip(), "recipient", 120)
        message = _safe_text(match.group(2), "message", 1000)
        steps.append(_step("whatsapp.messaging", "send_message", recipient,
                           message=message, require_unique_recipient=True,
                           send_after_compose=True))
    else:
        # English variant: "send WhatsApp to Rahul: hello there".
        match = re.match(r"(?is)^send\s+whatsapp\s+to\s+(.+?)\s*:\s*(.+)$", text)
        if match:
            recipient = _safe_text(match.group(1), "recipient", 120)
            message = _safe_text(match.group(2), "message", 1000)
            steps.append(_step("whatsapp.messaging", "send_message", recipient,
                               message=message, require_unique_recipient=True,
                               send_after_compose=True))

    if not steps:
        match = re.match(
            r"(?is)^(?:instagram\s+)?(?:feed\s+की\s+)?पहली\s+(\d{1,2})\s+(?:reels|रील्स)\s+(?:like|लाइक)\s*(?:करो)?$",
            text,
        )
        if match:
            count = int(match.group(1))
            if not 1 <= count <= 10:
                raise ValueError("requested_reel_count_out_of_range")
            steps.append(_step("instagram.feed", "like_first_items", "reels",
                               count=count, item_type="reel", verify_each=True))
        else:
            match = re.match(
                r"(?is)^like\s+the\s+first\s+(\d{1,2})\s+(?:instagram\s+)?reels?$",
                text,
            )
            if match:
                count = int(match.group(1))
                if not 1 <= count <= 10:
                    raise ValueError("requested_reel_count_out_of_range")
                steps.append(_step("instagram.feed", "like_first_items", "reels",
                                   count=count, item_type="reel", verify_each=True))

    if not steps:
        match = re.match(r"(?is)^(?:instagram\s+)?(?:इस\s+)?पोस्ट\s+पर\s+(.+?)\s+comment\s+करो$", text)
        if match:
            comment = _safe_text(match.group(1), "comment", 1000)
            steps.append(_step("instagram.post", "comment", "currently_selected_post",
                               text=comment, require_unique_target=True))
        else:
            match = re.match(r"(?is)^comment\s+on\s+this\s+post\s*:\s*(.+)$", text)
            if match:
                steps.append(_step("instagram.post", "comment", "currently_selected_post",
                                   text=_safe_text(match.group(1), "comment", 1000),
                                   require_unique_target=True))

    if not steps:
        match = re.match(r"(?is)^follow\s+(.+?)\s+on\s+instagram$", text)
        if match:
            steps.append(_step("instagram.profile", "follow", _safe_text(match.group(1), "target", 120),
                               require_unique_target=True))
        else:
            match = re.match(r"(?is)^instagram\s+पर\s+(.+?)\s+को\s+follow\s+करो$", text)
            if match:
                steps.append(_step("instagram.profile", "follow", _safe_text(match.group(1), "target", 120),
                                   require_unique_target=True))

    if not steps:
        if folded in {"read current page", "पेज पढ़ो", "इस पेज को पढ़ो"}:
            steps.append(_step("browser.page", "read_current", "active_page"))
        else:
            match = re.match(r"(?is)^(?:click|press)\s+(?:the\s+)?(?:exact\s+)?(?:button|link)\s+(.+)$", text)
            if match:
                label = _safe_text(match.group(1), "target_label", 120)
                steps.append(_step("browser.page", "click_exact", label, role="button_or_link", requires_confirmation=True))
            else:
                match = re.match(r"(?is)^(?:fill|enter|type)\s+(?:the\s+)?(?:exact\s+)?field\s+(.+?)\s+(?:with|as)\s+(.+)$", text)
                if match:
                    label = _safe_text(match.group(1), "field_label", 100)
                    value = _safe_text(match.group(2), "field_value", 2000)
                    steps.append(_step("browser.page", "fill_exact", label, value=value, requires_confirmation=True))
                else:
                    match = re.match(r"(?is)^open\s+(https://[^\s]+)$", text)
                    if match:
                        url = match.group(1)
                        if re.search(r"(?i)(token|password|otp|secret|session)=|@", url):
                            raise ValueError("credential_bearing_url_blocked")
                        steps.append(_step("browser.navigation", "open_url", "browser", url=url))

    if not steps:
        match = re.match(r"(?is)^send\s+email\s+to\s+(.+?)\s+subject\s*:\s*(.+?)\s+body\s*:\s*(.+?)\s+attach\s*:\s*(.+)$", text)
        if match:
            recipient = _safe_text(match.group(1), "recipient", 160)
            subject = _safe_text(match.group(2), "subject", 200)
            body = _safe_text(match.group(3), "message", 5000)
            attachment = _safe_text(match.group(4), "attachment", 260)
            steps.append(_step("email.send", "send_email", recipient,
                               subject=subject, body=body, attachment=attachment,
                               require_unique_recipient=True, send_after_compose=True))
    if not steps:
        match = re.match(r"(?is)^send\s+email\s+to\s+(.+?)\s+subject\s*:\s*(.+?)\s+body\s*:\s*(.+)$", text)
        if match:
            recipient = _safe_text(match.group(1), "recipient", 160)
            subject = _safe_text(match.group(2), "subject", 200)
            body = _safe_text(match.group(3), "message", 5000)
            steps.append(_step("email.send", "send_email", recipient,
                               subject=subject, body=body,
                               require_unique_recipient=True, send_after_compose=True))
        else:
            match = re.match(r"(?is)^share\s+(?:this|the)\s+instagram\s+post\s+to\s+(.+)$", text)
            if match:
                recipient = _safe_text(match.group(1), "recipient", 120)
                steps.append(_step("instagram.share", "share", "currently_selected_post",
                                   recipient=recipient, require_unique_target=True))
            else:
                match = re.match(r"(?is)^instagram\s+पर\s+यह\s+पोस्ट\s+(.+?)\s+को\s+share\s+करो$", text)
                if match:
                    recipient = _safe_text(match.group(1), "recipient", 120)
                    steps.append(_step("instagram.post", "share", "currently_selected_post",
                                       recipient=recipient, require_unique_target=True))

    if not steps:
        match = re.match(r"(?is)^publish\s+(?:this\s+)?instagram\s+post\s+with\s+caption\s*:\s*(.+?)\s+media\s*:\s*(.+)$", text)
        if match:
            caption = _safe_text(match.group(1), "caption", 2000)
            media = _safe_text(match.group(2), "media_path", 260)
            steps.append(_step("instagram.publish", "publish_media", "instagram_feed",
                               caption=caption, media_path=media,
                               requires_confirmation=True, public_post=True))
    if not steps:
        match = re.match(r"(?is)^publish\s+instagram\s+story\s+media\s*:\s*(.+)$", text)
        if match:
            media = _safe_text(match.group(1), "media_path", 260)
            steps.append(_step("instagram.publish_story", "publish_media", "instagram_story",
                               media_path=media, caption="", requires_confirmation=True,
                               ephemeral_story=True))
        else:
            match = re.match(r"(?is)^publish\s+instagram\s+reel\s+media\s*:\s*(.+?)\s+caption\s*:\s*(.+)$", text)
            if match:
                media = _safe_text(match.group(1), "media_path", 260)
                caption = _safe_text(match.group(2), "caption", 2000)
                steps.append(_step("instagram.publish_reel", "publish_media", "instagram_reel",
                                   media_path=media, caption=caption,
                                   requires_confirmation=True, public_reel=True))

    if not steps:
        match = re.match(r"(?is)^upload\s+youtube\s+video\s+(.+?)\s+title\s*:\s*(.+?)\s+description\s*:\s*(.+?)\s+audience\s*:\s*(made\s+for\s+kids|not\s+made\s+for\s+kids)\s+visibility\s*:\s*(public|unlisted|private)$", text)
        if match:
            media = _safe_text(match.group(1), "media_path", 260)
            title = _safe_text(match.group(2), "title", 100)
            description = _safe_text(match.group(3), "description", 5000)
            audience = "made_for_kids" if "made for kids" == match.group(4).casefold() else "not_made_for_kids"
            visibility = match.group(5).casefold()
            steps.append(_step("youtube.publish", "upload_video", "youtube_channel",
                               media_path=media, title=title, description=description,
                               audience=audience, visibility=visibility,
                               requires_confirmation=True, public_or_unlisted_publish=True))

    if not steps:
        match = re.match(r"(?is)^upload\s+facebook\s+media\s+(.+?)\s+caption\s*:\s*(.+)$", text)
        if match:
            media = _safe_text(match.group(1), "media_path", 260)
            caption = _safe_text(match.group(2), "caption", 5000)
            steps.append(_step("facebook.publish_media", "publish_media", "facebook_feed",
                               media_path=media, caption=caption,
                               requires_confirmation=True, public_media_post=True))
        else:
            match = re.match(r"(?is)^upload\s+(?:media\s+)?(?:to\s+)?x(?:\s+media)?\s+(.+?)\s+caption\s*:\s*(.+)$", text)
            if match:
                media = _safe_text(match.group(1), "media_path", 260)
                caption = _safe_text(match.group(2), "caption", 5000)
                steps.append(_step("x.publish_media", "publish_media", "x_feed",
                                   media_path=media, caption=caption,
                                   requires_confirmation=True, public_media_post=True))

    if not steps:
        match = re.match(r"(?is)^(?:publish|post)\s+(?:a\s+)?facebook\s+post\s*:\s*(.+)$", text)
        if match:
            content = _safe_text(match.group(1), "post", 5000)
            steps.append(_step("facebook.publish", "publish_post", "facebook_feed",
                               text=content, requires_confirmation=True, public_post=True))
        else:
            match = re.match(r"(?is)^(?:publish|post)\s+(?:on\s+)?(?:x|twitter)\s*:\s*(.+)$", text)
            if match:
                content = _safe_text(match.group(1), "post", 5000)
                steps.append(_step("x.publish", "publish_post", "x_feed",
                                   text=content, requires_confirmation=True, public_post=True))

    if not steps:
        match = re.match(r"(?is)^reply\s+to\s+([^\s<>]+@[^\s<>]+\.[A-Z]{2,})\s+(?:with|:)\s*(.+)$", text)
        if match:
            sender = _safe_text(match.group(1), "sender", 160)
            body = _safe_text(match.group(2), "message", 5000)
            steps.append(_step("email.send", "reply_email", sender,
                               body=body, require_unique_sender=True, send_after_compose=True))
        else:
            match = re.match(r"(?is)^forward\s+(?:this|the)\s+email\s+to\s+([^\s<>]+@[^\s<>]+\.[A-Z]{2,})$", text)
            if match:
                recipient = _safe_text(match.group(1), "recipient", 160)
                steps.append(_step("email.send", "forward_email", recipient,
                                   require_unique_recipient=True, preserve_original_message=True,
                                   send_after_compose=True))

    if not steps:
        raise ValueError("unsupported_or_ambiguous_command: specify a supported action and exact target")

    if len(steps) > MAX_STEPS:
        raise ValueError("workflow_step_limit_exceeded")
    confirmation = any(step.requires_confirmation for step in steps)
    return TaskPlan(
        request_id=request_id,
        original_command=text,
        steps=tuple(steps),
        requires_confirmation=confirmation,
        explanation="Plan created from the new instruction; execution requires a live, verified adapter.",
    )


def _split_sequence(command: str):
    """Split only explicit separators outside quoted message/form content."""
    parts, current = [], []
    quote = None
    i = 0
    while i < len(command):
        ch = command[i]
        if quote:
            current.append(ch)
            if ch == quote:
                quote = None
            i += 1
            continue
        if ch in {"'", '"', "“"}:
            quote = "”" if ch == "“" else ch
            current.append(ch)
            i += 1
            continue
        if ch == ";":
            segment = "".join(current).strip()
            if not segment:
                raise ValueError("empty_workflow_step")
            parts.append(segment)
            current = []
            i += 1
            continue
        match = re.match(r"(?i)\s+(?:then|फिर|उसके बाद)\s+", command[i:])
        if match:
            segment = "".join(current).strip()
            if not segment:
                raise ValueError("empty_workflow_step")
            parts.append(segment)
            current = []
            i += len(match.group(0))
            continue
        current.append(ch)
        i += 1
    final = "".join(current).strip()
    if not final:
        raise ValueError("empty_workflow_step")
    parts.append(final)
    return parts


def plan_command(command: str, request_id: str, context=None) -> TaskPlan:
    """Plan one or explicitly sequenced new Hindi/English instructions.

    Optional follow-up variables are resolved from short-lived in-memory context
    before parsing; the original template is not copied into workflow journals.
    """
    if context is not None:
        command = context.resolve(command)
    normalized = _normalise(command)
    parts = _split_sequence(normalized)
    if len(parts) > MAX_STEPS:
        raise ValueError("workflow_step_limit_exceeded")
    plans = [_plan_single_command(part, request_id) for part in parts]
    steps = tuple(step for item in plans for step in item.steps)
    if not steps or len(steps) > MAX_STEPS:
        raise ValueError("workflow_step_limit_exceeded")
    return TaskPlan(
        request_id=request_id,
        original_command=normalized,
        steps=steps,
        requires_confirmation=any(step.requires_confirmation for step in steps),
        explanation="Plan created from the new instruction; all capabilities are preflighted before execution.",
    )
