"""Read-only, user-visible browser reader for public HTTPS websites.

The user signs in manually in a visible persistent browser. This module never reads
input values, cookies, local storage, passwords or OTP fields and exposes no click,
form-submit, download or write operation.
"""
from __future__ import annotations

from dataclasses import asdict, dataclass
from ipaddress import ip_address
from pathlib import Path
from typing import Any
from urllib.parse import urlparse
import re
import socket

try:
    from playwright.sync_api import BrowserContext, Page, sync_playwright
except ImportError:  # Keep the rest of the companion importable without the optional browser pack.
    BrowserContext = Any
    Page = Any
    sync_playwright = None


MAX_URL_LENGTH = 2048
MAX_PAGE_TEXT = 40_000
MAX_LINKS = 100
MAX_TABLES = 20
MAX_ROWS_PER_TABLE = 25

_SECRET_PATTERNS = (
    re.compile(r"(?i)\b(?:gh[pousr]_[A-Za-z0-9_]{20,}|github_pat_[A-Za-z0-9_]{20,})\b"),
    re.compile(r"(?i)\b(?:sk-[A-Za-z0-9_-]{20,}|xox[baprs]-[A-Za-z0-9-]{15,})\b"),
    re.compile(r"(?i)\bBearer\s+[A-Za-z0-9._~+/=-]{16,}"),
    re.compile(r"(?i)\b(?:password|passwd|api[_ -]?key|access[_ -]?token|secret)\s*[:=]\s*\S+"),
)
_EMAIL = re.compile(r"\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}\b", re.I)


@dataclass(frozen=True)
class WebsitePageReport:
    url: str
    title: str
    headings: list[str]
    text: str
    links: list[dict[str, str]]
    tables: list[dict[str, Any]]
    buttons: list[str]
    truncated: bool
    warning: str = (
        "Read-only inspection. No buttons were clicked and no form values, "
        "passwords, OTPs, cookies or browser storage were collected."
    )


def _public_host(host: str) -> bool:
    """Fail closed for local names and any DNS answer that is not globally routable."""
    value = (host or "").rstrip(".").casefold()
    if not value or value in {"localhost", "localhost.localdomain"}:
        return False
    if value.endswith((".local", ".internal", ".test", ".localhost")):
        return False
    try:
        addresses = {ip_address(value)}
    except ValueError:
        try:
            answers = socket.getaddrinfo(value, None, type=socket.SOCK_STREAM)
            addresses = {ip_address(item[4][0].split("%", 1)[0]) for item in answers}
        except (OSError, ValueError):
            return False
    return bool(addresses) and all(
        address.is_global and not address.is_multicast and not address.is_unspecified
        for address in addresses
    )


def validate_public_https_url(raw_url: str) -> str:
    value = str(raw_url or "").strip()
    if not value or len(value) > MAX_URL_LENGTH or any(ch.isspace() for ch in value):
        raise ValueError("Enter one valid HTTPS website URL (maximum 2,048 characters).")
    try:
        parsed = urlparse(value)
        port = parsed.port
    except ValueError as exc:
        raise ValueError("The website URL has an invalid port.") from exc
    if parsed.scheme.casefold() != "https" or not parsed.hostname:
        raise ValueError("Only public HTTPS websites can be opened.")
    if port not in (None, 443) or parsed.username or parsed.password:
        raise ValueError("Custom ports and credentials embedded in URLs are blocked.")
    if not _public_host(parsed.hostname):
        raise ValueError("Local, private-network and non-public website addresses are blocked.")
    return value


def _redact_visible_text(value: str) -> str:
    text = str(value or "")
    for pattern in _SECRET_PATTERNS:
        text = pattern.sub("[REDACTED]", text)
    # Do not redact ordinary GitHub/Vercel usernames; redact email addresses only.
    return _EMAIL.sub("[EMAIL]", text)[:MAX_PAGE_TEXT]


class UniversalWebsiteReader:
    """Persistent visible browser session with bounded, read-only page inspection."""

    def __init__(self, profile_dir: str | Path):
        if sync_playwright is None:
            raise RuntimeError("Install the optional browser dependencies: pip install playwright && playwright install chromium")
        self.profile_dir = Path(profile_dir).expanduser().resolve()
        self.profile_dir.mkdir(parents=True, exist_ok=True)
        self._playwright = None
        self._context: BrowserContext | None = None
        self._page: Page | None = None

    def start(self) -> dict[str, str]:
        if self._context is not None:
            return {"status": "already_open", "message": "The visible browser session is already running."}
        self._playwright = sync_playwright().start()
        try:
            self._context = self._playwright.chromium.launch_persistent_context(
                user_data_dir=str(self.profile_dir),
                headless=False,
                viewport={"width": 1440, "height": 900},
                accept_downloads=False,
                service_workers="block",
                args=["--disable-sync", "--no-first-run"],
            )
            self._context.set_default_timeout(12_000)
            self._context.route("**/*", self._guard_request)
            self._page = self._context.pages[0] if self._context.pages else self._context.new_page()
            return {"status": "started", "message": "Browser opened. Sign in manually if needed; Shraddha AI does not read credentials."}
        except Exception:
            self.close()
            raise

    def _guard_request(self, route) -> None:
        request_url = route.request.url
        try:
            parsed = urlparse(request_url)
            if parsed.scheme not in {"https", "about", "blob"}:
                route.abort()
                return
            if parsed.scheme == "https" and (
                parsed.port not in (None, 443) or not parsed.hostname or not _public_host(parsed.hostname)
            ):
                route.abort()
                return
            route.continue_()
        except Exception:
            route.abort()

    def open(self, url: str) -> dict[str, str]:
        if self._page is None:
            self.start()
        target = validate_public_https_url(url)
        self._page.goto(target, wait_until="domcontentloaded", timeout=30_000)
        self._page.wait_for_timeout(250)
        return {"status": "opened", "url": _redact_visible_text(self._page.url)[:2048], "title": _redact_visible_text(self._page.title())[:240]}

    def inspect(self) -> WebsitePageReport:
        if self._page is None:
            raise RuntimeError("Open the visible browser and a website first.")
        current_url = validate_public_https_url(self._page.url)
        raw = self._page.evaluate(
            """() => {
              const visible = e => !!(e && e.getClientRects().length &&
                getComputedStyle(e).display !== 'none' &&
                getComputedStyle(e).visibility !== 'hidden');
              const clean = (s, n=500) => String(s || '').replace(/\\\\s+/g, ' ').trim().slice(0, n);
              const headings = [...document.querySelectorAll('h1,h2,h3,[role=heading]')]
                .filter(visible).map(e => clean(e.innerText, 240)).filter(Boolean).slice(0, 80);
              const links = [...document.querySelectorAll('a[href]')].filter(visible).slice(0, 100)
                .map(e => ({text: clean(e.innerText || e.getAttribute('aria-label') || e.title, 180),
                  href: e.href || ''})).filter(x => x.text && /^https:\\/\\//i.test(x.href));
              const tables = [...document.querySelectorAll('table')].filter(visible).slice(0, 20).map(table => ({
                headers: [...table.querySelectorAll('thead th')].slice(0, 20).map(e => clean(e.innerText, 120)),
                rows: [...table.querySelectorAll('tr')].slice(0, 25).map(row =>
                  [...row.querySelectorAll('th,td')].slice(0, 20).map(cell => clean(cell.innerText, 240))
                ).filter(row => row.length)
              }));
              const buttons = [...document.querySelectorAll('button,[role=button]')].filter(visible)
                .map(e => clean(e.innerText || e.getAttribute('aria-label') || e.title, 120))
                .filter(Boolean).slice(0, 80);
              const body = document.body ? clean(document.body.innerText, 40000) : '';
              return {title: clean(document.title, 240), headings, links, tables, buttons, body};
            }"""
        )
        body = _redact_visible_text(raw.get("body", ""))
        return WebsitePageReport(
            url=_redact_visible_text(current_url)[:2048],
            title=_redact_visible_text(raw.get("title", ""))[:240],
            headings=[_redact_visible_text(x)[:240] for x in raw.get("headings", [])[:80]],
            text=body,
            links=[
                {"text": _redact_visible_text(x.get("text", ""))[:180],
                 "url": _redact_visible_text(x.get("href", ""))[:2048]}
                for x in raw.get("links", [])[:MAX_LINKS]
                if isinstance(x, dict) and x.get("href", "").startswith("https://")
            ],
            tables=[
                {
                    "headers": [_redact_visible_text(value)[:120] for value in table.get("headers", [])[:20]],
                    "rows": [
                        [_redact_visible_text(value)[:240] for value in row[:20]]
                        for row in table.get("rows", [])[:MAX_ROWS_PER_TABLE]
                    ],
                }
                for table in raw.get("tables", [])[:MAX_TABLES]
                if isinstance(table, dict)
            ],
            buttons=[_redact_visible_text(x)[:120] for x in raw.get("buttons", [])[:80]],
            truncated=len(str(raw.get("body", ""))) > MAX_PAGE_TEXT,
        )

    def close(self) -> None:
        try:
            if self._context is not None:
                self._context.close()
        finally:
            self._context = None
            self._page = None
            if self._playwright is not None:
                self._playwright.stop()
                self._playwright = None
