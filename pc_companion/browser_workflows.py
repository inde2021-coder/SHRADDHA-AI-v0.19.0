"""User-reviewed, resumable multi-site browser workflows for Windows.

This module deliberately supports a small typed action set instead of arbitrary
JavaScript. It is a reusable execution core; callers must obtain local approval
before invoking mutating steps and must never pass credentials or OTPs.
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urljoin, urlparse
import ipaddress
import hashlib
import json
import os
import re
import socket
import tempfile
import time
import uuid

_SECRET_LABEL = re.compile(
    r"(?i)(password|passcode|otp|one.?time|pin|cvv|cvc|captcha|"
    r"verification|security.?code|secret.?key|recovery.?phrase)|"
    r"पासवर्ड|ओटीपी|पिन|कैप्चा|सुरक्षा कोड|गुप्त कुंजी|सत्यापन"
)
_ALLOWED_OPS = {"navigate", "inspect", "click", "fill", "extract", "extract_link", "select", "wait_for"}
_STEP_REFERENCE = re.compile(r"^@step:([1-9][0-9]?)$")
_MAX_STEPS = 30
_MAX_TEXT = 12000
_MAX_PLAN_BYTES = 40000


def _public_https_url(value: str, allowed_hosts: set[str]) -> str:
    if not isinstance(value, str) or not value or len(value) > 2048 or any(c.isspace() for c in value):
        raise ValueError("URL must be non-empty, bounded and contain no whitespace.")
    parsed = urlparse(value)
    try:
        port = parsed.port
    except ValueError as exc:
        raise ValueError("Invalid URL port.") from exc
    host = (parsed.hostname or "").casefold().rstrip(".")
    if parsed.scheme != "https" or not host or parsed.username or parsed.password or port not in (None, 443):
        raise ValueError("Only credential-free HTTPS URLs on port 443 are allowed.")
    if host not in allowed_hosts:
        raise ValueError("URL host is not in the user-approved host list.")
    try:
        addresses = {item[4][0] for item in socket.getaddrinfo(host, 443, type=socket.SOCK_STREAM)}
    except OSError as exc:
        raise ValueError("Could not resolve the approved website host.") from exc
    if not addresses:
        raise ValueError("Website host did not resolve to an address.")
    for address in addresses:
        ip = ipaddress.ip_address(address.split("%", 1)[0])
        if not ip.is_global:
            raise ValueError("Private, loopback, link-local and reserved network targets are blocked.")
    return value


def _redact_visible_text(value: str) -> str:
    """Remove credential-labelled lines and long digit sequences from page output."""
    result = []
    hide_next = False
    for line in str(value or "")[:_MAX_TEXT].splitlines()[:240]:
        line = line[:800]
        if _SECRET_LABEL.search(line):
            result.append("[sensitive page content redacted]")
            hide_next = True
            continue
        if hide_next:
            result.append("[sensitive value redacted]")
            hide_next = False
            continue
        line = re.sub(r"(?<!\d)(?:\d[ -]?){5,}(?!\d)", "[number redacted]", line)
        result.append(line)
    return "\n".join(result)[:_MAX_TEXT]


def validate_browser_plan(plan: dict) -> dict:
    """Validate a bounded plan and return a canonical copy safe for persistence."""
    if not isinstance(plan, dict) or set(plan) != {"hosts", "steps"}:
        raise ValueError("Plan must contain exactly hosts and steps.")
    hosts = plan["hosts"]
    steps = plan["steps"]
    if not isinstance(hosts, list) or not 1 <= len(hosts) <= 12:
        raise ValueError("Approve between 1 and 12 website hosts.")
    normalized_hosts = []
    for host in hosts:
        if not isinstance(host, str) or len(host) > 253:
            raise ValueError("Website hosts must be plain DNS names.")
        host = host.casefold().rstrip(".")
        if (not re.fullmatch(r"(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}", host)
                or host in normalized_hosts):
            raise ValueError("Website host list contains a duplicate or invalid DNS name.")
        normalized_hosts.append(host)
    if not isinstance(steps, list) or not 1 <= len(steps) <= _MAX_STEPS:
        raise ValueError("A browser workflow must contain 1–30 steps.")
    clean_steps = []
    for index, step in enumerate(steps):
        if not isinstance(step, dict) or step.get("op") not in _ALLOWED_OPS:
            raise ValueError(f"Step {index + 1} has an unsupported operation.")
        op = step["op"]
        expected = {
            "navigate": {"op", "url"},
            "inspect": {"op"},
            "click": {"op", "text"},
            "fill": {"op", "label", "value"},
            "extract": {"op", "label"},
            "extract_link": {"op", "text"},
            "select": {"op", "label", "option"},
            "wait_for": {"op", "text", "timeout_ms"},
        }[op]
        if set(step) != expected:
            raise ValueError(f"Step {index + 1} contains missing or unexpected fields.")
        item = {"op": op}
        if op == "navigate":
            raw_url = step["url"] if isinstance(step["url"], str) else ""
            reference = _STEP_REFERENCE.fullmatch(raw_url)
            if reference:
                if int(reference.group(1)) > index:
                    raise ValueError("A browser navigation may only consume a URL extracted by an earlier step.")
            else:
                try:
                    parsed = urlparse(raw_url)
                    port = parsed.port
                except ValueError as exc:
                    raise ValueError(f"Step {index + 1} has an invalid URL port.") from exc
                host = (parsed.hostname or "").casefold().rstrip(".")
                if (parsed.scheme != "https" or host not in normalized_hosts or
                        port not in (None, 443) or parsed.username or parsed.password):
                    raise ValueError(f"Step {index + 1} must use credential-free HTTPS on an approved host and port.")
            item["url"] = raw_url
        elif op in {"click", "extract", "extract_link", "wait_for"}:
            key = "text" if op in {"click", "extract_link", "wait_for"} else "label"
            value = step[key]
            if not isinstance(value, str) or not value.strip() or len(value) > 160:
                raise ValueError(f"Step {index + 1} needs an exact visible label.")
            if _SECRET_LABEL.search(value):
                raise ValueError("Sensitive authentication and payment labels cannot be read or automated.")
            item[key] = value.strip()
            if op == "wait_for":
                timeout_ms = step["timeout_ms"]
                if type(timeout_ms) is not int or not 250 <= timeout_ms <= 15000:
                    raise ValueError("Wait timeout must be an integer from 250 to 15,000 ms.")
                item["timeout_ms"] = timeout_ms
        elif op == "select":
            label, option = step["label"], step["option"]
            if (not isinstance(label, str) or not label.strip() or len(label) > 160 or
                    not isinstance(option, str) or not option.strip() or len(option) > 160):
                raise ValueError(f"Step {index + 1} needs an exact select label and option.")
            if _SECRET_LABEL.search(label) or _SECRET_LABEL.search(option):
                raise ValueError("Sensitive authentication and payment options cannot be automated.")
            item.update(label=label.strip(), option=option.strip())
        elif op == "fill":
            label, value = step["label"], step["value"]
            if not isinstance(label, str) or not label.strip() or len(label) > 160:
                raise ValueError(f"Step {index + 1} needs an exact field label.")
            if _SECRET_LABEL.search(label):
                raise ValueError("Password, OTP, PIN, CAPTCHA and security fields require human entry.")
            if not isinstance(value, str) or len(value) > 2000 or any(ord(c) < 32 and c not in "\t\n" for c in value):
                raise ValueError(f"Step {index + 1} has invalid field text.")
            if _SECRET_LABEL.search(value) or re.search(r"(?<!\\d)(?:\\d[ -]?){5,}(?!\\d)", value):
                raise ValueError("Credential-like text and long numeric secrets must be entered manually.")
            reference = _STEP_REFERENCE.fullmatch(value)
            if reference and int(reference.group(1)) > index:
                raise ValueError("A browser step may only consume output from an earlier step.")
            item.update(label=label.strip(), value=value)
        clean_steps.append(item)
    if clean_steps[0]["op"] != "navigate":
        raise ValueError("The first browser workflow step must navigate to an explicitly approved HTTPS URL.")
    encoded = json.dumps({"hosts": normalized_hosts, "steps": clean_steps}, ensure_ascii=False)
    if len(encoded.encode("utf-8")) > _MAX_PLAN_BYTES:
        raise ValueError("Browser workflow plan exceeds its size limit.")
    return {"hosts": normalized_hosts, "steps": clean_steps}


@dataclass(frozen=True)
class WorkflowCheckpoint:
    run_id: str
    revision: int
    next_step: int
    status: str
    outputs: dict
    updated_at: float
    current_url: str = ""


class BrowserWorkflowJournal:
    """Atomic, content-bounded checkpoint journal; output values are bounded text only."""
    def __init__(self, path: str | Path):
        self.path = Path(path)

    def save(self, checkpoint: WorkflowCheckpoint) -> None:
        if not re.fullmatch(r"[a-f0-9]{64}", checkpoint.run_id):
            raise ValueError("Invalid browser workflow run ID.")
        if type(checkpoint.revision) is not int or checkpoint.revision < 0:
            raise ValueError("Invalid workflow revision.")
        if type(checkpoint.next_step) is not int or not 0 <= checkpoint.next_step <= _MAX_STEPS:
            raise ValueError("Invalid next step.")
        if checkpoint.status not in {"running", "paused", "completed", "failed"}:
            raise ValueError("Invalid workflow status.")
        outputs = {}
        if not isinstance(checkpoint.outputs, dict) or len(checkpoint.outputs) > _MAX_STEPS:
            raise ValueError("Invalid workflow outputs.")
        for key, value in checkpoint.outputs.items():
            if not isinstance(key, str) or not re.fullmatch(r"step_[0-9]{1,2}", key):
                raise ValueError("Invalid workflow output key.")
            if not isinstance(value, str) or len(value) > _MAX_TEXT:
                raise ValueError("Invalid workflow output value.")
            outputs[key] = value
        payload = {
            "version": 1, "run_id": checkpoint.run_id, "revision": checkpoint.revision,
            "next_step": checkpoint.next_step, "status": checkpoint.status,
            "outputs": outputs, "updated_at": checkpoint.updated_at,
            "current_url": checkpoint.current_url,
        }
        self.path.parent.mkdir(parents=True, exist_ok=True)
        fd, temp_name = tempfile.mkstemp(prefix=self.path.name + ".", dir=str(self.path.parent))
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as handle:
                json.dump(payload, handle, ensure_ascii=False, separators=(",", ":"))
                handle.flush()
                os.fsync(handle.fileno())
            os.replace(temp_name, self.path)
        finally:
            if os.path.exists(temp_name):
                os.unlink(temp_name)

    def load(self) -> WorkflowCheckpoint | None:
        try:
            payload = json.loads(self.path.read_text(encoding="utf-8"))
        except FileNotFoundError:
            return None
        if not isinstance(payload, dict) or payload.get("version") != 1:
            raise ValueError("Unsupported or malformed workflow journal.")
        checkpoint = WorkflowCheckpoint(
            payload.get("run_id"), payload.get("revision"), payload.get("next_step"),
            payload.get("status"), payload.get("outputs"), payload.get("updated_at"),
            payload.get("current_url", "")
        )
        # Reuse save validation without modifying the on-disk file.
        if not isinstance(checkpoint.updated_at, (int, float)) or isinstance(checkpoint.updated_at, bool):
            raise ValueError("Invalid workflow timestamp.")
        if not isinstance(checkpoint.current_url, str) or len(checkpoint.current_url) > 2048:
            raise ValueError("Invalid workflow resume URL.")
        if not isinstance(checkpoint.outputs, dict):
            raise ValueError("Invalid workflow outputs.")
        probe = BrowserWorkflowJournal(self.path.with_name(self.path.name + ".validate"))
        probe.save(checkpoint)
        probe.path.unlink(missing_ok=True)
        return checkpoint


class MultiSiteBrowserWorkflow:
    """Visible Playwright browser runner with exact-label actions and per-step checkpoints."""
    def __init__(self, profile_dir: str | Path, journal: BrowserWorkflowJournal, approval, on_progress=None):
        self.profile_dir = Path(profile_dir)
        self.journal = journal
        self.approval = approval
        self.on_progress = on_progress
        self._playwright = None
        self._context = None
        self._page = None

    def start(self):
        try:
            from playwright.sync_api import sync_playwright
        except ImportError as exc:
            raise RuntimeError("Install the optional Playwright browser runtime first.") from exc
        self._playwright = sync_playwright().start()
        self._context = self._playwright.chromium.launch_persistent_context(
            str(self.profile_dir), channel="msedge", headless=False,
            accept_downloads=False, service_workers="block"
        )
        self._context.set_default_timeout(12000)
        self._page = self._context.pages[0] if self._context.pages else self._context.new_page()
        self._context.route("**/*", self._guard_request)
        return self._page

    def _guard_request(self, route):
        try:
            request_url = route.request.url
            parsed = urlparse(request_url)
            host = (parsed.hostname or "").casefold().rstrip(".")
            allowed = getattr(self, "_approved_hosts", set())
            _public_https_url(request_url, allowed)
            route.continue_()
        except Exception:
            route.abort()

    def close(self):
        try:
            if self._context:
                self._context.close()
        finally:
            if self._playwright:
                self._playwright.stop()
            self._context = self._playwright = self._page = None

    def _safe_current_url(self):
        parsed = urlparse(self._page.url)
        return parsed.scheme + "://" + parsed.netloc + parsed.path[:1800]

    def _emit_progress(self, event, checkpoint, total_steps, active_step=None):
        if not self.on_progress:
            return
        status = {
            "running": "running", "paused": "needs_review",
            "failed": "failed", "completed": "completed",
        }.get(checkpoint.status, "failed")
        payload = {
            "run_id": checkpoint.run_id,
            "revision": checkpoint.revision,
            "status": status,
            "completed_steps": min(checkpoint.next_step, total_steps),
            "total_steps": total_steps,
            "remaining_steps": max(0, total_steps - checkpoint.next_step),
            "next_step": checkpoint.next_step + 1 if checkpoint.next_step < total_steps else None,
            "active_step": active_step,
            "recoverable": checkpoint.status in {"paused", "failed", "running"},
            "outputs": [],
        }
        try:
            self.on_progress(event, payload)
        except Exception:
            # A phone/relay failure must never stop a locally approved browser step.
            pass

    def run(self, plan: dict, resume: WorkflowCheckpoint | None = None):
        plan = validate_browser_plan(plan)
        if self._page is None:
            self.start()
        self._approved_hosts = set(plan["hosts"])
        checkpoint = resume or WorkflowCheckpoint(
            hashlib.sha256(uuid.uuid4().bytes).hexdigest(), 0, 0, "running", {}, time.time()
        )
        if checkpoint.status == "completed":
            raise ValueError("Completed workflows cannot be resumed.")
        outputs = dict(checkpoint.outputs)
        start_at = checkpoint.next_step
        if not resume:
            self.journal.save(checkpoint)
            self._emit_progress("PLAN_SNAPSHOT", checkpoint, len(plan["steps"]))
        if resume and checkpoint.current_url:
            _public_https_url(checkpoint.current_url, self._approved_hosts)
            self._page.goto(checkpoint.current_url, wait_until="domcontentloaded", timeout=45000)
        for index in range(start_at, len(plan["steps"])):
            step = plan["steps"][index]
            op = step["op"]
            checkpoint = WorkflowCheckpoint(checkpoint.run_id, checkpoint.revision + 1,
                index, "running", outputs, time.time(), self._safe_current_url())
            self.journal.save(checkpoint)
            self._emit_progress("STEP_STARTED", checkpoint, len(plan["steps"]), index + 1)
            if op in {"click", "fill", "select"}:
                target = step.get("text", step.get("label"))
                if op == "select":
                    target = f"{step['label']} → {step['option']}"
                summary = f"{op.upper()} exact target on {urlparse(self._page.url).hostname}: {target}"
                if not self.approval(summary):
                    checkpoint = WorkflowCheckpoint(checkpoint.run_id, checkpoint.revision + 1,
                        index, "paused", outputs, time.time(), self._safe_current_url())
                    self.journal.save(checkpoint)
                    self._emit_progress("CHECKPOINT", checkpoint, len(plan["steps"]))
                    return checkpoint
            try:
                if op == "navigate":
                    target_url = step["url"]
                    reference = _STEP_REFERENCE.fullmatch(target_url)
                    if reference:
                        source_step = int(reference.group(1))
                        target_url = outputs.get(f"step_{source_step}")
                        if not isinstance(target_url, str) or len(target_url) > 2048:
                            raise RuntimeError("Referenced browser navigation URL is unavailable or oversized.")
                    _public_https_url(target_url, self._approved_hosts)
                    self._page.goto(target_url, wait_until="domcontentloaded", timeout=45000)
                    # Redirects must stay on a host the user explicitly approved.
                    _public_https_url(self._page.url, self._approved_hosts)
                    result = f"Navigated to {urlparse(self._page.url).hostname}{urlparse(self._page.url).path[:160]}"
                elif op == "inspect":
                    result = _redact_visible_text(self._page.locator("body").inner_text(timeout=10000))
                elif op == "click":
                    matches = self._page.get_by_text(step["text"], exact=True)
                    if matches.count() != 1:
                        raise RuntimeError("Exact text did not identify one unique visible element.")
                    matches.click()
                    _public_https_url(self._page.url, self._approved_hosts)
                    result = "Clicked exact visible text; downstream state must be inspected."
                elif op == "wait_for":
                    matches = self._page.get_by_text(step["text"], exact=True)
                    matches.wait_for(state="visible", timeout=step["timeout_ms"])
                    if matches.count() != 1:
                        raise RuntimeError("Exact text did not identify one unique visible element.")
                    result = f"Exact text became visible: {step['text']}"
                elif op == "select":
                    matches = self._page.get_by_label(step["label"], exact=True)
                    if matches.count() != 1:
                        raise RuntimeError("Exact label did not identify one unique select field.")
                    matches.select_option(label=step["option"])
                    result = f"Selected reviewed option for: {step['label']}"
                elif op == "extract_link":
                    matches = self._page.get_by_role("link", name=step["text"], exact=True)
                    if matches.count() != 1:
                        raise RuntimeError("Exact link text did not identify one unique link.")
                    href = matches.get_attribute("href")
                    if not isinstance(href, str) or not href:
                        raise RuntimeError("The selected link has no destination URL.")
                    target_url = urljoin(self._page.url, href)
                    _public_https_url(target_url, self._approved_hosts)
                    result = target_url
                elif op == "fill":
                    matches = self._page.get_by_label(step["label"], exact=True)
                    if matches.count() != 1:
                        raise RuntimeError("Exact label did not identify one unique form field.")
                    value = step["value"]
                    reference = _STEP_REFERENCE.fullmatch(value)
                    if reference:
                        source_step = int(reference.group(1))
                        value = outputs.get(f"step_{source_step}")
                        if not isinstance(value, str) or len(value) > 2000:
                            raise RuntimeError("Referenced browser step output is unavailable or exceeds the 2,000-character fill limit.")
                    matches.fill(value)
                    result = f"Filled reviewed field: {step['label']}"
                else:
                    matches = self._page.get_by_label(step["label"], exact=True)
                    if matches.count() == 1:
                        result = _redact_visible_text(matches.input_value())
                    else:
                        text_matches = self._page.get_by_text(step["label"], exact=True)
                        if text_matches.count() != 1:
                            raise RuntimeError("Exact label did not identify one unique readable value.")
                        result = _redact_visible_text(text_matches.inner_text())
                outputs[f"step_{index + 1}"] = result
                checkpoint = WorkflowCheckpoint(checkpoint.run_id, checkpoint.revision + 1,
                    index + 1, "running", outputs, time.time(), self._safe_current_url())
                self.journal.save(checkpoint)
                self._emit_progress("STEP_RESULT", checkpoint, len(plan["steps"]))
            except Exception:
                checkpoint = WorkflowCheckpoint(checkpoint.run_id, checkpoint.revision + 1,
                    index, "failed", outputs, time.time(), self._safe_current_url())
                self.journal.save(checkpoint)
                self._emit_progress("CHECKPOINT", checkpoint, len(plan["steps"]), index + 1)
                raise
        completed = WorkflowCheckpoint(checkpoint.run_id, checkpoint.revision + 1,
            len(plan["steps"]), "completed", outputs, time.time(), self._safe_current_url())
        self.journal.save(completed)
        self._emit_progress("CHECKPOINT", completed, len(plan["steps"]))
        return completed
