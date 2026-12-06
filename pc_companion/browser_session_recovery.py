"""Minimal, privacy-preserving browser navigation recovery.

Only HTTPS origin + path are stored. Query strings, fragments, page text,
cookies, form values and authentication material are never persisted.
"""
import json
import os
import re
import tempfile
from pathlib import Path
from urllib.parse import unquote, urlsplit, urlunsplit


_SENSITIVE_PATH = re.compile(
    r"(?i)(password|passwd|secret|token|credential|oauth|authorize|callback|"
    r"reset|recovery|verify|verification|otp|mfa|checkout|payment|bank|upi|"
    r"पासवर्ड|ओटीपी|भुगतान|यूपीआई)"
)
_MAX_ENTRIES = 20
_MAX_FILE_BYTES = 16 * 1024


class BrowserSessionRecovery:
    def __init__(self, storage_path=None):
        base = Path(storage_path) if storage_path is not None else (
            Path.home() / "AppData" / "Local" / "ShraddhaAI" / "browser_session_recovery.json"
        )
        self.path = base
        self.path.parent.mkdir(parents=True, exist_ok=True)
        if self.path.parent.is_symlink() or (self.path.exists() and self.path.is_symlink()):
            raise ValueError("Browser recovery storage cannot be a symbolic link.")

    @staticmethod
    def safe_url(url):
        if not isinstance(url, str) or len(url) > 4096:
            return None
        try:
            parsed = urlsplit(url)
            if (parsed.scheme.lower() != "https" or not parsed.hostname or
                    parsed.username is not None or parsed.password is not None or
                    parsed.port not in (None, 443)):
                return None
            path = parsed.path or "/"
            decoded_path = unquote(path)
            segments = [part for part in decoded_path.split("/") if part]
            if (len(path) > 512 or _SENSITIVE_PATH.search(path) or
                    _SENSITIVE_PATH.search(decoded_path) or
                    any(len(part) > 96 or "@" in part or
                        re.fullmatch(r"[0-9]{5,}", part) or
                        re.fullmatch(r"[a-fA-F0-9]{24,}", part) or
                        re.fullmatch(r"[0-9a-fA-F-]{32,36}", part)
                        for part in segments)):
                return None
            if any(ord(ch) < 32 for ch in path):
                return None
            # Query and fragment are intentionally discarded: they often carry
            # search terms, identifiers, access tokens or one-time state.
            return urlunsplit(("https", parsed.netloc.lower(), path, "", ""))
        except (ValueError, TypeError):
            return None

    def _read(self):
        if not self.path.exists():
            return []
        if self.path.is_symlink() or not self.path.is_file():
            raise ValueError("Browser recovery data is not a regular file.")
        if self.path.stat().st_size > _MAX_FILE_BYTES:
            raise ValueError("Browser recovery data exceeds its size limit.")
        raw = self.path.read_text(encoding="utf-8")
        data = json.loads(raw)
        if not isinstance(data, dict) or data.get("version") != 1:
            raise ValueError("Browser recovery data has an unsupported format.")
        entries = data.get("pages")
        if not isinstance(entries, list) or len(entries) > _MAX_ENTRIES:
            raise ValueError("Browser recovery page list is invalid.")
        result = []
        for item in entries:
            if not isinstance(item, str):
                raise ValueError("Browser recovery contains an invalid page.")
            safe = self.safe_url(item)
            if safe is None or safe != item:
                raise ValueError("Browser recovery contains an unsafe URL.")
            result.append(safe)
        return result

    def record(self, url):
        safe = self.safe_url(url)
        if safe is None:
            return False
        pages = self._read()
        pages = [item for item in pages if item != safe]
        pages.append(safe)
        pages = pages[-_MAX_ENTRIES:]
        payload = json.dumps({"version": 1, "pages": pages}, separators=(",", ":"))
        if len(payload.encode("utf-8")) > _MAX_FILE_BYTES:
            raise ValueError("Browser recovery data exceeds its storage limit.")
        fd, temp_name = tempfile.mkstemp(prefix=".browser-recovery-", dir=str(self.path.parent))
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as stream:
                stream.write(payload)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temp_name, self.path)
        except Exception:
            try:
                os.unlink(temp_name)
            except OSError:
                pass
            raise
        return True

    def previous_page(self, current_url=None):
        pages = self._read()
        current = self.safe_url(current_url) if current_url else None
        return next((item for item in reversed(pages) if item != current), None)

    def recent_pages(self):
        return tuple(reversed(self._read()))
