"""Read-only browser page inspection for the Windows companion.

The caller supplies an already-open Playwright page. This module never clicks,
submits forms, reads input values, accesses cookies, or extracts credentials.
"""
import re
import ipaddress
import socket
from urllib.parse import urlsplit, parse_qsl, unquote_plus, unquote

_SECRET = re.compile(
    r"(?i)password|passcode|otp|one[- ]time|verification|security code|"
    r"captcha|recovery phrase|secret key|access[_ -]?token|refresh[_ -]?token|"
    r"api[_ -]?key|client secret|authorization|bearer|पासवर्ड|ओटीपी|सत्यापन|गुप्त कुंजी"
)
_MAX_TEXT = 14000
_TOKEN = re.compile(r"(?i)\b(?:gh[pousr]_[A-Za-z0-9_]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk_(?:live|test)_[A-Za-z0-9]{16,}|xox[baprs]-[A-Za-z0-9-]{16,})\b")
_ALLOWED_SCHEMES = {"https"}


def resolve_public_ipv4(host, port=443):
    """Resolve a hostname once and return a public IPv4 address for browser pinning.

    All A/AAAA answers must be globally routable. Chromium is then configured
    to use the returned address for this hostname, preventing a second DNS
    lookup from rebinding the connection to a private address.
    """
    try:
        answers = socket.getaddrinfo(host, port, type=socket.SOCK_STREAM)
        addresses = {
            ipaddress.ip_address(answer[4][0].split("%", 1)[0])
            for answer in answers
        }
    except (OSError, ValueError):
        raise ValueError("Website host could not be verified as publicly routable.")
    if not addresses or any(not address.is_global for address in addresses):
        raise ValueError("Website host resolves to a private or non-public network address.")
    ipv4 = sorted((address for address in addresses if address.version == 4), key=int)
    if not ipv4:
        raise ValueError("Website host has no public IPv4 address that can be safely pinned.")
    return str(ipv4[0])


def validate_page_url(url, resolve_host=True):
    parsed = urlsplit(str(url or ""))
    if (parsed.scheme not in _ALLOWED_SCHEMES or not parsed.hostname
            or parsed.username or parsed.password):
        raise ValueError("Page reading is limited to public HTTPS pages.")
    host = parsed.hostname.casefold()
    if host in {"localhost"} or host.endswith((".local", ".internal")):
        raise ValueError("Private/local website pages cannot be inspected.")
    sensitive_query_keys = {
        "token", "access_token", "refresh_token", "id_token", "api_key", "apikey",
        "client_secret", "secret", "password", "passcode", "otp", "code", "auth",
        "authorization", "session", "sessionid", "signature", "sig"
    }
    if any(key.casefold() in sensitive_query_keys
           for key, _value in parse_qsl(parsed.query, keep_blank_values=True) + parse_qsl(parsed.fragment, keep_blank_values=True)):
        raise ValueError("Credential/session URL parameters cannot be inspected.")
    decoded_query = unquote_plus(parsed.query)
    decoded_fragment = unquote(parsed.fragment)
    if _SECRET.search(decoded_query) or _TOKEN.search(decoded_query) or _SECRET.search(decoded_fragment) or _TOKEN.search(decoded_fragment):
        raise ValueError("Credential-like URL values cannot be inspected.")
    try:
        address = ipaddress.ip_address(host)
    except ValueError:
        address = None
    if address is not None and not address.is_global:
        raise ValueError("Private/local IP addresses cannot be inspected.")
    if address is None and resolve_host:
        resolve_public_ipv4(host, parsed.port or 443)
    return parsed


def _clean_text(value, limit=4000):
    text = re.sub(r"[\t\r ]+", " ", str(value or ""))
    text = re.sub(r"\n{3,}", "\n\n", text).strip()
    lines = []
    for line in text.splitlines():
        if _SECRET.search(line):
            lines.append("[sensitive page text omitted]")
        else:
            lines.append(line[:1000])
    return _TOKEN.sub("[sensitive token omitted]", "\n".join(lines))[:limit]


def inspect_page(page):
    """Return a bounded, redacted summary of the current visible page."""
    validate_page_url(page.url)
    # Read only visible DOM text and safe structural metadata. Never evaluate
    # input values, storage, cookies, hidden elements, or script contents.
    data = page.evaluate("""() => {
      const visible = (el) => {
        const s = getComputedStyle(el), r = el.getBoundingClientRect();
        return s && s.visibility !== 'hidden' && s.display !== 'none' &&
          r.width > 0 && r.height > 0;
      };
      const text = document.body ? document.body.innerText : '';
      const headings = [...document.querySelectorAll('h1,h2,h3')]
        .filter(visible).slice(0, 30).map(e => e.innerText || e.getAttribute('aria-label') || '');
      const links = [...document.querySelectorAll('a[href]')]
        .filter(visible).slice(0, 60).map(a => ({
          text: a.innerText || a.getAttribute('aria-label') || '',
          href: a.href
        }));
      const controls = [...document.querySelectorAll('button,[role=button],input,textarea,select')]
        .filter(visible).slice(0, 60).map(e => ({
          type: e.tagName.toLowerCase() === 'input' ? (e.type || 'text') : e.tagName.toLowerCase(),
          label: e.getAttribute('aria-label') || e.labels?.[0]?.innerText ||
            e.getAttribute('placeholder') || e.innerText || ''
        }));
      return {title: document.title || '', text, headings, links, controls};
    }""")
    safe_links = []
    for link in data.get("links", []):
        try:
            parsed = validate_page_url(link.get("href", ""), resolve_host=False)
            safe_links.append({
                "text": _clean_text(link.get("text", ""), 180),
                "url": parsed._replace(query="", fragment="").geturl()[:1000],
            })
        except ValueError:
            continue
    safe_controls = []
    for item in data.get("controls", []):
        label = _clean_text(item.get("label", ""), 160)
        if _SECRET.search(label):
            continue
        safe_controls.append({"type": str(item.get("type", ""))[:20], "label": label})
    return {
        "url": urlsplit(str(page.url))._replace(query="", fragment="").geturl()[:1500],
        "title": _clean_text(data.get("title", ""), 300),
        "headings": [_clean_text(x, 200) for x in data.get("headings", [])[:30]],
        "text": _clean_text(data.get("text", ""), _MAX_TEXT),
        "links": safe_links,
        "controls": safe_controls,
        "notice": "Read-only inspection. No form values, cookies, passwords, or hidden content were read.",
    }


def extract_page_facts(page_data, topics):
    """Extract allow-listed facts from an already-redacted visible page snapshot."""
    if not isinstance(page_data, dict) or not isinstance(topics, list):
        raise ValueError("A valid inspected page and topic list are required.")
    allowed = {"price", "date", "contact", "links", "headings", "summary"}
    if not 1 <= len(topics) <= 6 or len(set(topics)) != len(topics) or any(topic not in allowed for topic in topics):
        raise ValueError("Requested extraction topics are not supported.")
    lines = [line.strip() for line in str(page_data.get("text", ""))[:_MAX_TEXT].splitlines() if line.strip()]
    result = {"title": _clean_text(page_data.get("title", ""), 300),
              "url": str(page_data.get("url", "")), "extracted": {}}
    if "price" in topics:
        pattern = re.compile(r"(?i)(?:₹|INR\s?)[\s]*[0-9][0-9,]*(?:\.[0-9]{1,2})?|(?:USD|\$|EUR|€|GBP|£)\s?[0-9][0-9,]*(?:\.[0-9]{1,2})?|[0-9][0-9,]*(?:\.[0-9]{1,2})?\s?(?:INR|USD|EUR|GBP)")
        result["extracted"]["price"] = list(dict.fromkeys(_clean_text(m.group(0), 80) for line in lines for m in pattern.finditer(line)))[:30]
    if "date" in topics:
        pattern = re.compile(r"(?i)\b(?:[0-3]?\d[./-][01]?\d[./-](?:19|20)?\d{2}|(?:19|20)\d{2}[./-][01]?\d[./-][0-3]?\d|(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\s+[0-3]?\d,?\s+(?:19|20)\d{2})\b|[0-3]?\d\s+(?:जनवरी|फरवरी|मार्च|अप्रैल|मई|जून|जुलाई|अगस्त|सितंबर|अक्टूबर|नवंबर|दिसंबर)\s+(?:19|20)?\d{2}")
        result["extracted"]["date"] = list(dict.fromkeys(_clean_text(m.group(0), 80) for line in lines for m in pattern.finditer(line)))[:30]
    if "contact" in topics:
        email = re.compile(r"(?i)\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}\b")
        phone = re.compile(r"(?<!\d)(?:\+?\d[\d ()-]{7,}\d)(?!\d)")
        result["extracted"]["contact"] = list(dict.fromkeys(
            [_clean_text(m.group(0), 120) for line in lines for m in email.finditer(line)] +
            [_clean_text(m.group(0), 40) for line in lines for m in phone.finditer(line)]
        ))[:30]
    if "links" in topics:
        result["extracted"]["links"] = page_data.get("links", [])[:60]
    if "headings" in topics:
        result["extracted"]["headings"] = page_data.get("headings", [])[:30]
    if "summary" in topics:
        summary_lines = lines[:8]
        result["extracted"]["summary"] = " ".join(summary_lines)[:1600]
    result["notice"] = "Extracted only from visible, redacted page text; verify important dates and prices at the source."
    return result
