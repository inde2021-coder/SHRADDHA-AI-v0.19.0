"""Official account API adapters for WhatsApp Cloud, Instagram Graph and Microsoft Graph mail.

Secrets are read only from Windows Credential Manager via keyring. The workflow step
must be explicitly approved by the local Windows operator before this adapter runs.
No browser-cookie scraping, password collection, or unofficial endpoint is used.
"""
from __future__ import annotations

import base64
import json
import os
import time
from email.message import EmailMessage
import re
import urllib.error
import urllib.parse
import urllib.request
from typing import Mapping

from independent_brain_dispatch import AdapterResult, CapabilityNotConfigured, WindowsCapabilityDispatcher


def _secret(service: str, account: str) -> str:
    try:
        import keyring
    except ImportError as exc:
        raise CapabilityNotConfigured("Install keyring to use account integrations: pip install keyring") from exc
    value = keyring.get_password(service, account)
    if not value:
        raise CapabilityNotConfigured(f"Account integration is not configured in Windows Credential Manager: {service}/{account}")
    return value


def _fields(instruction: str) -> dict[str, str]:
    result: dict[str, str] = {}
    for line in instruction.splitlines():
        match = re.fullmatch(r"([a-z_]{1,32})=(.*)", line.strip())
        if match:
            result[match.group(1)] = match.group(2).strip()
    return result


def _tail_field(instruction: str, name: str) -> str:
    match = re.search(r"(?im)^\s*" + re.escape(name) + r"\s*[:=]\s*", instruction)
    return instruction[match.end():].strip() if match else ""


def _oauth_access_token(service: str, token_url: str) -> str:
    import time
    try:
        import keyring
    except ImportError as exc:
        raise CapabilityNotConfigured("Install keyring to use account integrations: pip install keyring") from exc

    access = keyring.get_password(service, "access_token") or ""
    refresh = keyring.get_password(service, "refresh_token") or ""
    client_id = keyring.get_password(service, "client_id") or ""
    client_secret = keyring.get_password(service, "client_secret") or ""
    try:
        expires_at = float(keyring.get_password(service, "expires_at") or "0")
    except ValueError as exc:
        raise CapabilityNotConfigured(f"Invalid expires_at value in Credential Manager for {service}") from exc
    if not refresh or not client_id:
        if access:
            return access
        raise CapabilityNotConfigured(f"Missing OAuth access/refresh token for {service}")
    if access and expires_at > time.time() + 60:
        return access
    form = {"grant_type": "refresh_token", "refresh_token": refresh, "client_id": client_id}
    if client_secret:
        form["client_secret"] = client_secret
    if service == "ShraddhaAI-MicrosoftGraph":
        form["scope"] = "offline_access https://graph.microsoft.com/Mail.Send"
    request = urllib.request.Request(
        token_url, data=urllib.parse.urlencode(form).encode("utf-8"),
        headers={"Content-Type": "application/x-www-form-urlencoded"}, method="POST"
    )
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            payload = json.loads(response.read(64_000).decode("utf-8"))
    except Exception as exc:
        raise RuntimeError(f"Official OAuth token refresh failed for {service}; re-authorize the account.") from exc
    new_access = str(payload.get("access_token", ""))
    if not new_access:
        raise RuntimeError(f"OAuth refresh returned no access token for {service}")
    keyring.set_password(service, "access_token", new_access)
    if payload.get("refresh_token"):
        keyring.set_password(service, "refresh_token", str(payload["refresh_token"]))
    keyring.set_password(service, "expires_at", str(time.time() + max(60, int(payload.get("expires_in", 3600)) - 60)))
    return new_access


def _get(url: str, token: str) -> dict:
    request = urllib.request.Request(
        url, headers={"Authorization": "Bearer " + token, "Accept": "application/json"}, method="GET"
    )
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            raw = response.read(256_000).decode("utf-8", "replace")
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as exc:
        detail = exc.read(4000).decode("utf-8", "replace")
        raise CapabilityNotConfigured(f"Official account API lookup failed (HTTP {exc.code}): {detail}") from exc


def _request(url: str, token: str, payload: dict) -> dict:
    body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    request = urllib.request.Request(
        url, data=body,
        headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"},
        method="POST"
    )
    try:
        with urllib.request.urlopen(request, timeout=25) as response:
            raw = response.read(256_000).decode("utf-8", "replace")
            return json.loads(raw) if raw else {"http_status": response.status}
    except urllib.error.HTTPError as exc:
        detail = exc.read(4000).decode("utf-8", "replace")
        raise RuntimeError(f"Official account API returned HTTP {exc.code}: {detail}") from exc



def _validate_email_fields(recipient: str, subject: str, body: str, provider: str) -> None:
    if (not re.fullmatch(r"[^\s@]+@[^\s@]+\.[^\s@]+", recipient) or not subject or
            len(subject) > 255 or "\r" in subject or "\n" in subject or
            not body or len(body) > 100_000):
        raise ValueError(f"{provider} instruction requires a valid to=, single-line subject= and body= fields")


def _instagram_image_url_is_safe(image_url: str) -> bool:
    parsed = urllib.parse.urlparse(image_url)
    try:
        return bool(
            parsed.scheme == "https" and parsed.hostname and
            parsed.username is None and parsed.password is None and
            parsed.port in (None, 443) and not parsed.fragment
        )
    except ValueError:
        return False


def _wait_for_instagram_container(creation_id: str, token: str, graph_root: str,
                                  attempts: int = 15, poll_interval: float = 2.0) -> None:
    for attempt in range(attempts):
        state_data = _get(
            f"{graph_root}/{urllib.parse.quote(str(creation_id), safe='')}?{urllib.parse.urlencode({'fields': 'status_code,status'})}",
            token
        )
        state = str(state_data.get("status_code", "")).upper()
        if state == "FINISHED":
            return
        if state in {"ERROR", "EXPIRED"}:
            detail = str(state_data.get("status", ""))[:240]
            raise RuntimeError(f"Instagram media container processing ended as {state}: {detail}")
        if state != "IN_PROGRESS":
            raise RuntimeError("Instagram media container returned an unknown processing state; inspect it before retrying")
        if attempt < attempts - 1:
            time.sleep(poll_interval)
    raise RuntimeError(f"Instagram media container did not reach FINISHED within {attempts * poll_interval:g} seconds; inspect it before retrying")



def register_official_account_adapters(dispatcher: WindowsCapabilityDispatcher) -> None:
    graph_version = os.environ.get("SHRADDHA_META_GRAPH_VERSION", "v23.0")
    if not re.fullmatch(r"v[0-9]{1,2}\.[0-9]{1,2}", graph_version):
        raise ValueError("SHRADDHA_META_GRAPH_VERSION must look like v23.0")
    graph_root = "https://graph.facebook.com/" + graph_version

    def whatsapp_send(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        recipient, message = fields.get("to", ""), _tail_field(str(step.get("instruction", "")), "text") or fields.get("text", "")
        if not re.fullmatch(r"\+?[1-9][0-9]{7,14}", recipient) or not message or len(message) > 4096:
            raise ValueError("WhatsApp instruction requires to=E.164-number and text=message")
        phone_id = _secret("ShraddhaAI-WhatsApp", "phone_number_id")
        token = _secret("ShraddhaAI-WhatsApp", "access_token")
        result = _request(
            f"{graph_root}/{urllib.parse.quote(phone_id, safe='')}/messages", token,
            {"messaging_product": "whatsapp", "recipient_type": "individual",
             "to": recipient.lstrip("+"), "type": "text", "text": {"preview_url": False, "body": message}}
        )
        messages = result.get("messages")
        if not isinstance(messages, list) or not messages or not messages[0].get("id"):
            raise RuntimeError("WhatsApp API did not return a message ID; delivery is not verified")
        return AdapterResult("WhatsApp Cloud API accepted the message",
                             "wamid=" + str(messages[0]["id"]), True)

    def whatsapp_template(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        recipient, template = fields.get("to", ""), fields.get("template", "")
        language = fields.get("language", "en_US")
        if (not re.fullmatch(r"\+?[1-9][0-9]{7,14}", recipient) or
                not re.fullmatch(r"[a-zA-Z0-9_]{1,128}", template) or
                not re.fullmatch(r"[a-z]{2}_[A-Z]{2}", language)):
            raise ValueError("WhatsApp template requires to=E.164, template=approved_name and language=en_US")
        raw_params = fields.get("params", "")
        params = [item.strip() for item in raw_params.split("|")] if raw_params else []
        if len(params) > 10 or any(not item or len(item) > 1024 for item in params):
            raise ValueError("WhatsApp template accepts up to 10 non-empty text parameters (separate with |)")
        phone_id = _secret("ShraddhaAI-WhatsApp", "phone_number_id")
        token = _secret("ShraddhaAI-WhatsApp", "access_token")
        components = []
        if params:
            components.append({"type": "body", "parameters": [
                {"type": "text", "text": item} for item in params
            ]})
        template_payload = {"name": template, "language": {"code": language}}
        if components:
            template_payload["components"] = components
        result = _request(
            f"{graph_root}/{urllib.parse.quote(phone_id, safe='')}/messages", token,
            {"messaging_product": "whatsapp", "recipient_type": "individual",
             "to": recipient.lstrip("+"), "type": "template", "template": template_payload}
        )
        messages = result.get("messages")
        if not isinstance(messages, list) or not messages or not messages[0].get("id"):
            raise RuntimeError("WhatsApp API did not return a template message ID")
        return AdapterResult("WhatsApp Cloud API accepted the approved template",
                             "wamid=" + str(messages[0]["id"]) + "; template=" + template, True)

    def instagram_comment(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        media_id, message = fields.get("media_id", ""), _tail_field(str(step.get("instruction", "")), "text") or fields.get("text", "")
        if not re.fullmatch(r"[0-9]{5,40}", media_id) or not message or len(message) > 2200:
            raise ValueError("Instagram comment requires media_id=owned-media-id and text=comment")
        user_id = _secret("ShraddhaAI-Instagram", "ig_user_id")
        token = _secret("ShraddhaAI-Instagram", "access_token")
        result = _request(f"{graph_root}/{urllib.parse.quote(media_id, safe='')}/comments", token,
                          {"message": message})
        comment_id = result.get("id")
        if not comment_id:
            raise RuntimeError("Instagram API did not return a comment ID")
        return AdapterResult("Instagram Graph API created a comment",
                             f"ig_user_id={user_id}; media_id={media_id}; comment_id={comment_id}", True)

    def instagram_comment_on_owned_url(step: Mapping[str, object]) -> AdapterResult:
        instruction = str(step.get("instruction", ""))
        fields = _fields(instruction)
        post_url = fields.get("url", "")
        comment = _tail_field(instruction, "text") or fields.get("text", "")
        parsed = urllib.parse.urlparse(post_url)
        if (parsed.scheme != "https" or parsed.hostname not in {"instagram.com", "www.instagram.com"} or
                not re.fullmatch(r"/(?:p|reel)/[A-Za-z0-9_-]+/?", parsed.path) or not comment or len(comment) > 2200):
            raise ValueError("Instagram URL comment requires one explicit post/reel URL and 1-2,200 character text")
        user_id = _secret("ShraddhaAI-Instagram", "ig_user_id")
        token = _secret("ShraddhaAI-Instagram", "access_token")
        cursor = ""
        media_id = ""
        for _ in range(5):
            query = urllib.parse.urlencode({"fields": "id,permalink", "limit": "100", **({"after": cursor} if cursor else {})})
            page = _get(f"{graph_root}/{urllib.parse.quote(user_id, safe='')}/media?{query}", token)
            for item in page.get("data", []):
                if str(item.get("permalink", "")).rstrip("/") == post_url.rstrip("/"):
                    media_id = str(item.get("id", ""))
                    break
            if media_id:
                break
            cursor = str(page.get("paging", {}).get("cursors", {}).get("after", ""))
            if not cursor:
                break
        if not media_id:
            raise CapabilityNotConfigured("The explicit Instagram URL was not found among media owned by the connected professional account; no comment was sent.")
        result = _request(f"{graph_root}/{urllib.parse.quote(media_id, safe='')}/comments", token,
                          {"message": comment})
        comment_id = result.get("id")
        if not comment_id:
            raise RuntimeError("Instagram Graph API did not return a comment ID; inspect the post before retrying")
        return AdapterResult("Instagram Graph API commented on the connected account's owned media",
                             f"media_id={media_id}; comment_id={comment_id}; permalink={post_url}", True)

    def instagram_publish(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        image_url, caption = fields.get("image_url", ""), fields.get("caption", "")
        media_type = fields.get("media_type", "FEED").upper()
        safe_image_url = _instagram_image_url_is_safe(image_url)
        if not safe_image_url or len(caption) > 2200 or media_type not in {"FEED", "STORIES"}:
            raise ValueError("Instagram publish requires a public HTTPS image_url without credentials, custom ports or fragments, optional caption, and media_type=FEED or STORIES")
        user_id = _secret("ShraddhaAI-Instagram", "ig_user_id")
        token = _secret("ShraddhaAI-Instagram", "access_token")
        media_payload = {"image_url": image_url, "caption": caption}
        if media_type == "STORIES":
            media_payload = {"image_url": image_url, "media_type": "STORIES"}
        created = _request(f"{graph_root}/{urllib.parse.quote(user_id, safe='')}/media", token,
                           media_payload)
        creation_id = created.get("id")
        if not creation_id:
            raise RuntimeError("Instagram media container creation failed")
        # Meta processes image containers asynchronously; publish only after FINISHED.
        _wait_for_instagram_container(str(creation_id), token, graph_root)
        published = _request(f"{graph_root}/{urllib.parse.quote(user_id, safe='')}/media_publish",
                             token, {"creation_id": creation_id})
        media_id = published.get("id")
        if not media_id:
            raise RuntimeError("Instagram publish call returned no media ID")
        return AdapterResult("Instagram Graph API published " + media_type.lower(),
                             f"ig_user_id={user_id}; media_id={media_id}; media_type={media_type}", True)

    def email_send(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        recipient, subject = fields.get("to", ""), fields.get("subject", "")
        body = _tail_field(str(step.get("instruction", "")), "body") or fields.get("body", "")
        _validate_email_fields(recipient, subject, body, "Email")
        tenant = os.environ.get("SHRADDHA_GRAPH_TENANT", "common")
        if not re.fullmatch(r"[A-Za-z0-9.-]{1,80}", tenant):
            raise ValueError("Invalid Microsoft Graph tenant configuration")
        token = _oauth_access_token("ShraddhaAI-MicrosoftGraph",
            f"https://login.microsoftonline.com/{tenant}/oauth2/v2.0/token")
        result = _request("https://graph.microsoft.com/v1.0/me/sendMail", token, {
            "message": {"subject": subject, "body": {"contentType": "Text", "content": body},
                        "toRecipients": [{"emailAddress": {"address": recipient}}]},
            "saveToSentItems": True
        })
        # Graph sendMail normally returns 202 with an empty body. HTTP acceptance is the receipt.
        return AdapterResult("Microsoft Graph accepted the email send request",
                             "recipient=" + recipient + "; subject=" + subject[:120] + "; graph_sendMail=202-or-success", True)

    def email_send_gmail(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        recipient, subject = fields.get("to", ""), fields.get("subject", "")
        body = _tail_field(str(step.get("instruction", "")), "body") or fields.get("body", "")
        _validate_email_fields(recipient, subject, body, "Gmail")
        token = _oauth_access_token("ShraddhaAI-Gmail", "https://oauth2.googleapis.com/token")
        mail = EmailMessage()
        mail["To"] = recipient
        mail["Subject"] = subject
        mail.set_content(body)
        raw = base64.urlsafe_b64encode(mail.as_bytes()).decode("ascii").rstrip("=")
        result = _request("https://gmail.googleapis.com/gmail/v1/users/me/messages/send", token, {"raw": raw})
        message_id = result.get("id")
        if not message_id:
            raise RuntimeError("Gmail API did not return a message ID")
        return AdapterResult("Gmail API accepted the email send request",
                             "recipient=" + recipient + "; message_id=" + str(message_id), True)

    dispatcher.register("whatsapp.send_text", whatsapp_send)
    dispatcher.register("whatsapp.send_template", whatsapp_template)
    dispatcher.register("instagram.comment_on_media", instagram_comment)
    dispatcher.register("instagram.comment_on_owned_url", instagram_comment_on_owned_url)
    dispatcher.register("instagram.publish_image", instagram_publish)
    dispatcher.register("email.send_graph", email_send)
    dispatcher.register("email.send_gmail", email_send_gmail)
