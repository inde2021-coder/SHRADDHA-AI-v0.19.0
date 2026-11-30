"""Read-only visible browser helper for public HTTPS pages.

Navigation and extraction are user initiated. The reader never fills forms,
clicks page controls, submits records, reads input values or executes scripts
provided by the user. Private-network destinations are blocked.
"""
from __future__ import annotations

from functools import lru_cache
from pathlib import Path
from urllib.parse import urlparse, urlencode
import ipaddress
import re
import socket

SENSITIVE_LINE = re.compile(
    r"(?i)\b(password|passcode|otp|one[- ]time|pin|cvv|cvc|captcha|verification code|security code|secret key|recovery phrase)\b|"
    r"पासवर्ड|ओटीपी|पिन|कैप्चा|सुरक्षा कोड|सत्यापन कोड|गुप्त कुंजी"
)
LONG_NUMBER = re.compile(r"(?<!\d)(?:\d[ -]?){4,}(?!\d)")


@lru_cache(maxsize=256)
def _host_resolves_publicly(host: str) -> bool:
    try:
        addresses = socket.getaddrinfo(host, 443, type=socket.SOCK_STREAM)
    except OSError:
        return False
    resolved = set()
    for item in addresses:
        try:
            resolved.add(ipaddress.ip_address(item[4][0]))
        except (ValueError, IndexError, TypeError):
            return False
    return bool(resolved) and all(address.is_global for address in resolved)


def validate_public_https_url(raw: str) -> str:
    value = str(raw or "").strip()
    if not value or len(value) > 2048 or any(ch.isspace() for ch in value):
        raise ValueError("URL खाली, बहुत लंबा या whitespace वाला है।")
    try:
        parsed = urlparse(value)
        port = parsed.port
    except ValueError as exc:
        raise ValueError("URL का port मान्य नहीं है।") from exc
    host = (parsed.hostname or "").rstrip(".").casefold()
    if parsed.scheme != "https" or not host or parsed.username or parsed.password:
        raise ValueError("केवल public HTTPS URL स्वीकार है; URL में credentials न डालें।")
    if port not in (None, 443) or host in {"localhost"} or host.endswith((".localhost", ".local", ".internal", ".lan")):
        raise ValueError("Local/private network या non-standard port वाले URL ब्लॉक हैं।")
    if not _host_resolves_publicly(host):
        raise ValueError("यह hostname public internet address पर resolve नहीं होता; navigation रोक दी गई।")
    return value


def redact_page_text(raw: str) -> str:
    output = []
    for line in str(raw or "")[:60000].splitlines()[:600]:
        value = line.strip()[:500]
        if not value:
            continue
        if SENSITIVE_LINE.search(value):
            output.append("[संवेदनशील पंक्ति छिपाई गई]")
        else:
            output.append(LONG_NUMBER.sub("[अंक छिपाए गए]", value))
    return "\n".join(output)[:30000]


class ReadOnlyBrowserReader:
    def __init__(self, profile_dir: str | Path):
        self.profile_dir = Path(profile_dir).expanduser().resolve()
        self._playwright = None
        self._context = None
        self._page = None

    @property
    def page(self):
        if self._page is None:
            raise RuntimeError("Browser अभी खुला नहीं है। पहले public HTTPS page खोलें।")
        return self._page

    def _guard_request(self, route):
        try:
            validate_public_https_url(route.request.url)
        except Exception:
            route.abort("blockedbyclient")
            return
        route.continue_()

    def open(self, url: str):
        target = validate_public_https_url(url)
        if self._page is None:
            try:
                from playwright.sync_api import sync_playwright
            except ImportError as exc:
                raise RuntimeError(
                    "Playwright उपलब्ध नहीं है। requirements.txt install करें और Microsoft Edge रखें।"
                ) from exc
            self.profile_dir.mkdir(parents=True, exist_ok=True)
            try:
                self._playwright = sync_playwright().start()
                self._context = self._playwright.chromium.launch_persistent_context(
                    user_data_dir=str(self.profile_dir),
                    headless=False,
                    channel="msedge",
                    accept_downloads=False,
                    service_workers="block",
                    viewport={"width": 1440, "height": 900},
                )
                self._context.route("**/*", self._guard_request)
                self._page = self._context.pages[0] if self._context.pages else self._context.new_page()
            except Exception:
                self.close()
                raise
        self._page.goto(target, wait_until="domcontentloaded", timeout=45000)
        return self.read_page()

    def search(self, query: str):
        text = str(query or "").strip()
        if not text or len(text) > 300 or any(ord(ch) < 32 for ch in text):
            raise ValueError("Search query 1–300 अक्षरों का सामान्य text होना चाहिए।")
        return self.open("https://www.google.com/search?" + urlencode({"q": text}))

    def read_page(self) -> dict:
        # Revalidate the live tab too; users can manually navigate the visible browser.
        validate_public_https_url(self.page.url)
        data = self.page.evaluate("""() => {
          const visible = e => !!(e && (e.offsetWidth || e.offsetHeight || e.getClientRects().length));
          const clean = s => (s || '').replace(/\\s+/g, ' ').trim().slice(0, 500);
          const passwordFields = [...document.querySelectorAll('input[type=password],input[autocomplete*=one-time-code]')].filter(visible);
          if (passwordFields.length) return {blocked: true, reason: 'Login/security input दिखाई दे रहा है। इस पेज का text extraction रोका गया।'};
          const root = document.querySelector('main') || document.querySelector('article') || document.body;
          const headings = [...root.querySelectorAll('h1,h2,h3')].filter(visible).slice(0, 80).map(e => clean(e.innerText)).filter(Boolean);
          const links = [...root.querySelectorAll('a[href]')].filter(visible).slice(0, 100).map(a => ({
            text: clean(a.innerText || a.getAttribute('aria-label') || a.title),
            url: a.href
          })).filter(x => x.text && x.url.startsWith('https://'));
          return {
            blocked: false,
            title: clean(document.title),
            url: location.href,
            headings,
            links,
            text: (root.innerText || '').slice(0, 60000)
          };
        }""")
        if data.get("blocked"):
            raise RuntimeError(str(data.get("reason") or "सुरक्षा के कारण पेज पढ़ना रोका गया।"))
        return {
            "title": str(data.get("title") or "")[:500],
            "url": str(data.get("url") or "")[:2048],
            "headings": [str(item)[:300] for item in data.get("headings", [])[:80]],
            "links": [
                {"text": str(item.get("text") or "")[:300], "url": str(item.get("url") or "")[:2048]}
                for item in data.get("links", [])[:100] if isinstance(item, dict)
            ],
            "text": redact_page_text(data.get("text", "")),
            "mode": "read_only",
        }

    def close(self):
        try:
            if self._context:
                self._context.close()
        finally:
            try:
                if self._playwright:
                    self._playwright.stop()
            finally:
                self._context = self._playwright = self._page = None
