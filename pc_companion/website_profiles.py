"""Named, privacy-preserving HTTPS website profiles for the visible browser workspace.

Profiles store only a user label and a safe HTTPS origin/path. Query strings,
fragments, credentials, cookies and form values are never persisted.
"""
from __future__ import annotations

import json
import os
import re
import tempfile
from pathlib import Path

try:
    from .browser_session_recovery import BrowserSessionRecovery
except ImportError:
    from browser_session_recovery import BrowserSessionRecovery


_MAX_PROFILES = 30
_MAX_FILE_BYTES = 24 * 1024
_NAME_CONTROL = re.compile(r"[\\x00-\\x1f\\x7f]")


class WebsiteProfileStore:
    def __init__(self, storage_path=None):
        base = Path(storage_path) if storage_path is not None else (
            Path.home() / "AppData" / "Local" / "ShraddhaAI" / "website-profiles.json"
        )
        self.path = base
        self.path.parent.mkdir(parents=True, exist_ok=True)
        if self.path.parent.is_symlink() or (self.path.exists() and self.path.is_symlink()):
            raise ValueError("Website profile storage cannot be a symbolic link.")

    @staticmethod
    def _valid_name(name):
        if not isinstance(name, str):
            return None
        normalized = name.strip()
        if not 1 <= len(normalized) <= 48 or _NAME_CONTROL.search(normalized):
            return None
        if any(
            ord(char) in set(range(0x200B, 0x2010)) | set(range(0x202A, 0x202F)) |
            set(range(0x2066, 0x206A)) | {0xFEFF}
            for char in normalized
        ):
            return None
        if normalized in {".", ".."} or any(char in normalized for char in ("/", chr(92), ":")):
            return None
        return normalized

    def _read(self):
        if not self.path.exists():
            return []
        if self.path.is_symlink() or not self.path.is_file():
            raise ValueError("Website profile data is not a regular file.")
        if self.path.stat().st_size > _MAX_FILE_BYTES:
            raise ValueError("Website profile data exceeds its size limit.")
        raw = json.loads(self.path.read_text(encoding="utf-8"))
        if not isinstance(raw, dict) or raw.get("version") != 1:
            raise ValueError("Website profile data has an unsupported format.")
        profiles = raw.get("profiles")
        if not isinstance(profiles, list) or len(profiles) > _MAX_PROFILES:
            raise ValueError("Website profile list is invalid.")
        result, seen = [], set()
        for item in profiles:
            if not isinstance(item, dict):
                raise ValueError("Website profile entry is invalid.")
            name = self._valid_name(item.get("name"))
            url = BrowserSessionRecovery.safe_url(item.get("url"))
            if name is None or url is None or url != item.get("url"):
                raise ValueError("Website profile contains an unsafe name or URL.")
            key = name.casefold()
            if key in seen:
                raise ValueError("Website profile names must be unique.")
            seen.add(key)
            result.append({"name": name, "url": url})
        return result

    def _write(self, profiles):
        payload = json.dumps(
            {"version": 1, "profiles": profiles},
            ensure_ascii=False,
            separators=(",", ":"),
        )
        if len(payload.encode("utf-8")) > _MAX_FILE_BYTES:
            raise ValueError("Website profile data exceeds its size limit.")
        fd, temp_name = tempfile.mkstemp(prefix=".website-profiles-", dir=str(self.path.parent))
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

    def save(self, name, url):
        safe_name = self._valid_name(name)
        safe_url = BrowserSessionRecovery.safe_url(url)
        if safe_name is None or safe_url is None:
            return False
        profiles = self._read()
        key = safe_name.casefold()
        updated = [item for item in profiles if item["name"].casefold() != key]
        if len(updated) >= _MAX_PROFILES:
            return False
        updated.append({"name": safe_name, "url": safe_url})
        updated.sort(key=lambda item: item["name"].casefold())
        self._write(updated)
        return True

    def get(self, name):
        safe_name = self._valid_name(name)
        if safe_name is None:
            return None
        key = safe_name.casefold()
        return next((item for item in self._read() if item["name"].casefold() == key), None)

    def all(self):
        return tuple(self._read())

    def remove(self, name):
        safe_name = self._valid_name(name)
        if safe_name is None:
            return False
        key = safe_name.casefold()
        profiles = self._read()
        updated = [item for item in profiles if item["name"].casefold() != key]
        if len(updated) == len(profiles):
            return False
        self._write(updated)
        return True
