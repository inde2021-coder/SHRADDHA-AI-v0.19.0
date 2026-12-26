"""User-authorized AKKPS browser operator for the Shraddha AI Windows companion.

The operator uses a visible Microsoft Edge window and a persistent local browser profile.
Credentials and OTPs are entered by the human in the website itself; this module
never accepts, stores, logs, or transmits them. Form submission is a separate,
explicitly confirmed operation.
"""
from __future__ import annotations

from dataclasses import asdict, dataclass
from contextlib import closing
from pathlib import Path
from urllib.parse import unquote, urlparse, urljoin
import os
import json
import re
import sqlite3
import hashlib
import time

ALLOWED_HOSTS = {"www.akkps.ngo", "akkps.ngo"}
DEFAULT_HOME = "https://www.akkps.ngo"
RUNNER_PATH = "/runner"
RUNNER_MODULES = {
    "dashboard": "/runner",
    "farmers": "/runner/farmers",
    "plots": "/runner/plots",
    "awd reports": "/runner/awd-reports",
    "profile": "/runner/profile",
    "data sync": "/runner/sync",
}
SENSITIVE_TYPES = {"password", "hidden", "file"}
UNFILLABLE_TYPES = {"button", "submit", "reset", "image"}
SENSITIVE_LABEL = re.compile(
    r"\b(password|passcode|otp|one.?time|pin|cvv|cvc|captcha|verification|security.?code|secret.?key|recovery.?phrase|bank|payment|upi|account|card|wallet)\b|"
    r"पासवर्ड|ओटीपी|पिन|कैप्चा|सुरक्षा कोड|गुप्त कुंजी|सत्यापन कोड|"
    r"बैंक|बँक|भुगतान|पेमेंट|यूपीआई|खाता|खाते|कार्ड|वॉलेट|सुरक्षित", re.I
)


def _repeater_row_shape_unchanged(actual_count: int, expected_count: int) -> bool:
    """Only fill the row if the section still has exactly the post-add field count."""
    return type(actual_count) is int and type(expected_count) is int and expected_count > 0 and actual_count == expected_count



def _visible_state_evidence_observation(page, before_state, after_state, summary, kind="VISIBLE_STATE_CHANGED"):
    """Hash only bounded action-local visible state; never return raw field values."""
    before_bytes = json.dumps(before_state, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")
    after_bytes = json.dumps(after_state, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")
    before_fingerprint = hashlib.sha256(before_bytes).hexdigest()
    after_fingerprint = hashlib.sha256(after_bytes).hexdigest()
    if before_fingerprint == after_fingerprint:
        return None
    return {
        "before_fingerprint": before_fingerprint,
        "after_fingerprint": after_fingerprint,
        "kind": str(kind or "VISIBLE_STATE_CHANGED"),
        "target_application": f"{urlparse(page.url).scheme}://{urlparse(page.url).netloc}{urlparse(page.url).path}",
        "target_window": str(page.title() or "")[:240],
        "state_summary": str(summary or "Visible target form state changed.")[:1000]
    }

def _validate_reviewed_field_payload(values: dict[str, str]) -> None:
    """Bound user-reviewed form data before it reaches Playwright or audit output."""
    if not isinstance(values, dict) or not values or len(values) > 100:
        raise ValueError("Provide 1–100 field-label/value pairs.")
    total = 0
    for label, value in values.items():
        if not isinstance(label, str) or not isinstance(value, str):
            raise ValueError("Every field label and value must be text.")
        if not label.strip() or len(label) > 120 or len(value) > 2000:
            raise ValueError("Field labels are limited to 120 characters and values to 2,000 characters.")
        if any(ord(ch) < 32 and ch != "\t" for ch in label + value) or any(ord(ch) == 127 for ch in label + value):
            raise ValueError("Control characters are not allowed in reviewed form fields.")
        if SENSITIVE_LABEL.search(label):
            raise ValueError("Password, OTP, PIN, CAPTCHA and other security fields cannot be auto-filled.")
        total += len(label) + len(value)
    if total > 20000:
        raise ValueError("The reviewed form batch exceeds the 20,000-character safety limit.")


def validate_akkps_url(url: str) -> str:
    """Allow only HTTPS pages on the two explicitly configured AKKPS domains."""
    raw = str(url or "").strip()
    if not raw or len(raw) > 2048 or any(ch.isspace() for ch in raw):
        raise ValueError("AKKPS URL is empty, oversized or contains whitespace.")
    try:
        parsed = urlparse(raw)
        port = parsed.port
    except ValueError as exc:
        raise ValueError("AKKPS URL has an invalid port.") from exc
    if parsed.scheme != "https" or parsed.hostname not in ALLOWED_HOSTS or port not in (None, 443):
        raise ValueError("Only HTTPS pages on the approved AKKPS domains are allowed.")
    if parsed.username or parsed.password:
        raise ValueError("Credentials must not be embedded in a URL.")
    return raw


def _is_explicit_submit_label(label: str) -> bool:
    normalized = " ".join(re.sub(r"[^\w\u0900-\u097f]+", " ", str(label or "").casefold()).split())
    return normalized in {
        "submit", "submit report", "submit plot", "submit registration",
        "submit farmer", "submit farmer registration", "submit awd", "submit awd report",
        "जमा करें", "जमा करो", "सबमिट", "सबमिट करें", "भेजें", "भेजो"
    }


def _is_approved_akkps_api_url(url: str) -> bool:
    """Accept HTTPS API responses only from the AKKPS root domain or its true subdomains."""
    try:
        parsed = urlparse(str(url or ""))
        host = (parsed.hostname or "").casefold()
        return (
            parsed.scheme == "https" and
            (host == "akkps.ngo" or host.endswith(".akkps.ngo")) and
            parsed.port in (None, 443) and
            not parsed.username and not parsed.password
        )
    except ValueError:
        return False


def verified_record_response(method: str, url: str, status: int, payload):
    """Return a record ID only for a successful, approved-origin Runner write response."""
    if not _is_approved_akkps_api_url(url):
        return None
    if str(method or "").upper() not in {"POST", "PUT", "PATCH"}:
        return None
    if not isinstance(status, int) or isinstance(status, bool) or not 200 <= status < 300:
        return None
    path = urlparse(url).path.casefold()
    if not re.search(r"(farmer|plot|awd|report|record|boundary)", path):
        return None
    if not isinstance(payload, dict):
        return None
    data = payload.get("data") if isinstance(payload.get("data"), dict) else {}
    record_id = next((payload.get(key) or data.get(key) for key in
                      ("recordId", "boundaryId", "geometryId", "mapId",
                       "farmerId", "reportId", "id")
                      if payload.get(key) or data.get(key)), None)
    if not record_id:
        for parent in (payload.get("boundary"), payload.get("geometry"), payload.get("map"),
                       data.get("boundary"), data.get("geometry"), data.get("map")):
            if isinstance(parent, dict) and parent.get("id"):
                record_id = parent["id"]
                break
    state = str(payload.get("status") or data.get("status") or "").casefold()
    message = str(payload.get("message") or data.get("message") or "").casefold()
    success = (payload.get("success") is True or payload.get("ok") is True or
               data.get("success") is True or state in {"success", "created", "saved", "ok"} or
               any(term in message for term in
                   ("saved successfully", "submitted successfully", "record created")))
    if not success or record_id is None:
        return None
    value = str(record_id).strip()
    return value[:100] if value and len(value) <= 100 else None


def _is_distinct_boundary_record_id(record_id: str | None, plot_id: str | None) -> bool:
    """A boundary Record ID must be present and must not merely echo its parent Plot ID."""
    record = str(record_id or "").strip().casefold()
    plot = str(plot_id or "").strip().casefold()
    return bool(record and plot and record != plot)


def boundary_reopen_persistence_verified(result) -> bool:
    """Only explicit server-backed polygon persistence evidence can complete a boundary workflow."""
    if not isinstance(result, dict):
        return False
    return (
        result.get("polygon_persistence_verified") is True and
        result.get("reopened") is True and
        result.get("same_plot_route") is True and
        isinstance(result.get("map_count_after_reload"), int) and
        not isinstance(result.get("map_count_after_reload"), bool) and
        result.get("map_count_after_reload", 0) > 0
    )


def _pending_boundary_reopen_matches(pending, record_id: str, plot_id: str, page_url: str, now: float | None = None) -> bool:
    """Bind a reopen request to the exact recent upload and unchanged Plot URL."""
    if not isinstance(pending, dict) or not record_id or not plot_id or not page_url:
        return False
    created_at = pending.get("created_at")
    current = time.monotonic() if now is None else now
    return (
        isinstance(created_at, (int, float)) and
        0 <= current - created_at <= 600 and
        pending.get("record_id") == record_id and
        pending.get("plot_id") == plot_id and
        pending.get("page_url") == page_url
    )


def _pending_document_upload_is_fresh(pending, page_url: str, now: float | None = None) -> bool:
    """Require a recent document attachment on the unchanged authenticated page."""
    if not isinstance(pending, dict) or not page_url:
        return False
    current = time.monotonic() if now is None else now
    created_at = pending.get("created_at")
    return (
        isinstance(created_at, (int, float)) and
        0 <= current - created_at <= 600 and
        pending.get("page_url") == page_url
    )


def _pending_boundary_upload_matches(pending, field_label: str, file_metadata: list, page_url: str, plot_id: str, now: float | None = None) -> bool:
    """Require the same reviewed KML field/file/Plot/page within a short confirmation window."""
    if not isinstance(pending, dict):
        return False
    current = time.monotonic() if now is None else now
    created_at = pending.get("created_at")
    expected = [{
        "name": pending.get("file_name"),
        "size": pending.get("file_size"),
        "last_modified": pending.get("file_mtime_ms")
    }]
    return (
        isinstance(created_at, (int, float)) and
        0 <= current - created_at <= 600 and
        pending.get("field_label") == field_label and
        pending.get("page_url") == page_url and
        pending.get("plot_id") == plot_id and
        file_metadata == expected
    )


def boundary_response_matches_plot(payload, response_url: str, expected_plot_id: str) -> tuple[bool, str]:
    """Require explicit response Plot identity or an exact Plot ID endpoint path segment."""
    expected = str(expected_plot_id or "").strip().casefold()
    if not expected:
        return False, "missing_expected_plot_id"
    if not isinstance(payload, dict):
        payload = {}
    data = payload.get("data") if isinstance(payload.get("data"), dict) else {}
    boundary = payload.get("boundary") if isinstance(payload.get("boundary"), dict) else {}
    data_boundary = data.get("boundary") if isinstance(data.get("boundary"), dict) else {}
    plot = payload.get("plot") if isinstance(payload.get("plot"), dict) else {}
    data_plot = data.get("plot") if isinstance(data.get("plot"), dict) else {}
    returned = next((str(value).strip().casefold() for value in (
        payload.get("plotId"), data.get("plotId"),
        boundary.get("plotId"), data_boundary.get("plotId"),
        plot.get("id"), data_plot.get("id")
    ) if value is not None and str(value).strip()), "")
    if returned:
        return returned == expected, "response_plot_id" if returned == expected else "response_plot_id_mismatch"
    segments = []
    try:
        segments = [unquote(part).casefold() for part in urlparse(response_url).path.split("/") if part]
    except Exception:
        pass
    if expected in segments:
        return True, "exact_endpoint_path_segment"
    return False, "plot_identity_not_returned_or_in_endpoint"


def _simple_polygon_ring(ring: list[tuple[float, float]]) -> bool:
    """Reject zero-area and self-intersecting closed longitude/latitude rings."""
    if len(ring) < 4 or ring[0] != ring[-1]:
        return False
    points = ring[:-1]
    area_twice = sum(
        points[i][0] * points[(i + 1) % len(points)][1] -
        points[(i + 1) % len(points)][0] * points[i][1]
        for i in range(len(points))
    )
    if abs(area_twice) < 1e-12:
        return False

    def orientation(a, b, c):
        return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])

    def on_segment(a, b, p):
        return (min(a[0], b[0]) - 1e-12 <= p[0] <= max(a[0], b[0]) + 1e-12 and
                min(a[1], b[1]) - 1e-12 <= p[1] <= max(a[1], b[1]) + 1e-12)

    def intersects(a, b, c, d):
        o1, o2 = orientation(a, b, c), orientation(a, b, d)
        o3, o4 = orientation(c, d, a), orientation(c, d, b)
        if (
            ((o1 > 1e-12 and o2 < -1e-12) or (o1 < -1e-12 and o2 > 1e-12)) and
            ((o3 > 1e-12 and o4 < -1e-12) or (o3 < -1e-12 and o4 > 1e-12))
        ):
            return True
        return ((abs(o1) <= 1e-12 and on_segment(a, b, c)) or
                (abs(o2) <= 1e-12 and on_segment(a, b, d)) or
                (abs(o3) <= 1e-12 and on_segment(c, d, a)) or
                (abs(o4) <= 1e-12 and on_segment(c, d, b)))

    count = len(points)
    for i in range(count):
        a, b = points[i], points[(i + 1) % count]
        for j in range(i + 1, count):
            if j == i or j == (i + 1) % count or i == (j + 1) % count:
                continue
            c, d = points[j], points[(j + 1) % count]
            if intersects(a, b, c, d):
                return False
    return True


def validate_runner_url(url: str) -> str:
    """Allow only login/root and Runner routes; reject encoded traversal and admin areas."""
    validate_akkps_url(url)
    parsed = urlparse(url)
    raw_path = parsed.path or "/"
    if (len(raw_path) > 1024 or "\\" in raw_path or "//" in raw_path or "%" in raw_path):
        raise ValueError("Unsafe AKKPS route path was rejected.")
    path = raw_path
    if any(segment in {".", ".."} for segment in path.split("/")):
        raise ValueError("AKKPS path traversal was rejected.")
    normalized = path.rstrip("/") or "/"
    segments = [part.casefold() for part in normalized.split("/") if part]
    if any(part in {"admin", "coordinator"} for part in segments):
        raise ValueError("AKKPS Admin and Coordinator routes are not available to Runner automation.")
    # Discover authenticated Runner modules from the live dashboard rather than
    # assuming the current hard-coded module catalog is complete. Admin/Coordinator
    # paths remain blocked above; only same-origin /runner UI routes are accepted.
    allowed_runner = normalized == "/runner" or normalized.startswith("/runner/") or normalized in {
        "/plots/new", "/awd-reports/new"
    }
    allowed_login = normalized in {"/", "/login", "/auth/login", "/signin", "/sign-in", "/auth/signin", "/otp", "/verify", "/two-factor"} or normalized.startswith("/auth/") or normalized.startswith("/login/")
    if not allowed_login and not allowed_runner:
        raise ValueError("Only AKKPS login/verification and allow-listed Runner modules are allowed.")
    return url


@dataclass(frozen=True)
class FieldInfo:
    label: str
    name: str
    input_type: str
    required: bool
    disabled: bool
    read_only: bool = False
    multiple: bool = False
    option_count: int = 0


@dataclass(frozen=True)
class PageInventory:
    url: str
    title: str
    links: tuple[str, ...]
    fields: tuple[FieldInfo, ...]
    buttons: tuple[str, ...]
    table_headers: tuple[tuple[str, ...], ...]
    sections: tuple[str, ...] = ()
    forms: tuple[tuple[str, ...], ...] = ()
    navigation: tuple[tuple[str, str], ...] = ()
    downloads: tuple[str, ...] = ()
    exports: tuple[str, ...] = ()


def _safe_file_action_label(value: str) -> str | None:
    """Keep only a bounded, non-sensitive exact label for a same-origin file control."""
    text = " ".join(str(value or "").split())
    if not text or len(text) > 120 or SENSITIVE_LABEL.search(text):
        return None
    if any(ord(ch) < 32 or ord(ch) == 127 for ch in text):
        return None
    return text



def _safe_action_label(value: str) -> str | None:
    text = " ".join(str(value or "").casefold().split())
    patterns = (
        (r"^(create|add|new|register|बनाएं|बनाओ|नया|नई|जोड़ें|जोड़ो)(?:\s|$)", "Create"),
        (r"^(edit|update|संपादित|बदलें|बदलना)(?:\s|$)", "Edit"),
        (r"^(save|submit|सहेजें|जमा|सबमिट)(?:\s|$)", "Submit"),
        (r"^(search|find|filter|खोज|ढूंढ|ढूँढ)(?:\s|$)", "Search"),
        (r"^(view|open|details|देखें|खोलें)(?:\s|$)", "View"),
        (r"^(upload|attach|अपलोड|संलग्न)(?:\s|$)", "Upload"),
        (r"^(delete|remove|हटाएं|मिटाएं|डिलीट)(?:\s|$)", "Delete"),
        (r"^(sync|सिंक)(?:\s|$)", "Sync"),
        (r"^(cancel|back|रद्द|वापस)(?:\s|$)", "Cancel"),
    )
    for pattern, safe in patterns:
        if re.search(pattern, text, re.I):
            return safe
    return None


def _safe_runner_navigation_entry(label: str, href: str, page_url: str) -> tuple[str, str] | None:
    """Keep a visible, labelled same-origin Runner navigation item without assuming a route catalog."""
    text = " ".join(str(label or "").split())[:100]
    if not text or SENSITIVE_LABEL.search(text):
        return None
    try:
        current = urlparse(validate_runner_url(page_url))
        target = urlparse(validate_runner_url(href))
    except (TypeError, ValueError):
        return None
    if (target.hostname != current.hostname or target.path == "/runner" or
            not target.path.startswith("/runner/") or target.query or target.fragment):
        return None
    if any(part in {".", ".."} for part in target.path.split("/")):
        return None
    return text, f"https://{target.hostname}{target.path.rstrip('/')}"


def _runner_plot_route_id(url: str) -> str | None:
    path = urlparse(url).path.casefold().rstrip("/")
    parts = path.strip("/").split("/")
    if (len(parts) >= 3 and parts[0] == "runner" and parts[1] == "plots" and
            parts[2] not in {"new", "create-boundary", "create-land-map"}):
        return parts[2]
    return None


def _safe_runner_location(url: str) -> tuple[str, str]:
    parsed = urlparse(url)
    path = parsed.path.rstrip("/") or "/"
    for label, base in sorted(RUNNER_MODULES.items(), key=lambda item: len(item[1]), reverse=True):
        if path == base or path.startswith(base + "/"):
            safe_path = path if path == base or path == base + "/new" else base
            return f"https://{parsed.hostname}{safe_path}", label.upper()
    if path == "/plots/new":
        return f"https://{parsed.hostname}/plots/new", "PLOTS"
    if path == "/awd-reports/new":
        return f"https://{parsed.hostname}/awd-reports/new", "AWD REPORTS"
    return f"https://{parsed.hostname}{path}", "AKKPS LOGIN"


class AkkpsSubmitAttemptJournal:
    """Content-free durable lock preventing duplicate AKKPS record submissions."""

    def __init__(self, path: str | Path):
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        with closing(sqlite3.connect(self.path, timeout=5)) as db, db:
            db.execute("PRAGMA busy_timeout=5000")
            db.execute("""
                CREATE TABLE IF NOT EXISTS submit_attempts (
                    route_key TEXT PRIMARY KEY,
                    state TEXT NOT NULL CHECK(state IN ('in_progress','uncertain','verified')),
                    updated_at INTEGER NOT NULL,
                    owner_pid INTEGER NOT NULL DEFAULT 0
                )
            """)
            columns = {row[1] for row in db.execute("PRAGMA table_info(submit_attempts)")}
            if "owner_pid" not in columns:
                db.execute("ALTER TABLE submit_attempts ADD COLUMN owner_pid INTEGER NOT NULL DEFAULT 0")

    def claim(self, route_key: str) -> bool:
        if not isinstance(route_key, str) or not route_key or len(route_key) > 512:
            raise ValueError("invalid_submit_route_key")
        with closing(sqlite3.connect(self.path, timeout=5)) as db, db:
            db.execute("PRAGMA busy_timeout=5000")
            db.execute("BEGIN IMMEDIATE")
            if db.execute(
                "SELECT 1 FROM submit_attempts WHERE route_key = ?", (route_key,)
            ).fetchone():
                return False
            db.execute(
                "INSERT INTO submit_attempts(route_key,state,updated_at,owner_pid) VALUES(?,?,?,?)",
                (route_key, "in_progress", int(time.time()), os.getpid()),
            )
        return True

    def finish(self, route_key: str, state: str) -> bool:
        if state not in {"uncertain", "verified"}:
            raise ValueError("invalid_submit_terminal_state")
        with closing(sqlite3.connect(self.path, timeout=5)) as db, db:
            cursor = db.execute(
                "UPDATE submit_attempts SET state=?,updated_at=? "
                "WHERE route_key=? AND state='in_progress'",
                (state, int(time.time()), route_key),
            )
        return cursor.rowcount == 1

    def release_before_dispatch(self, route_key: str) -> bool:
        with closing(sqlite3.connect(self.path, timeout=5)) as db, db:
            cursor = db.execute(
                "DELETE FROM submit_attempts WHERE route_key=? AND state='in_progress'",
                (route_key,),
            )
        return cursor.rowcount == 1

    def acknowledge_manual_review(self, route_key: str) -> bool:
        with closing(sqlite3.connect(self.path, timeout=5)) as db, db:
            row = db.execute(
                "SELECT state,owner_pid FROM submit_attempts WHERE route_key=?",
                (route_key,),
            ).fetchone()
            if row is None:
                return False
            # An active submit in this process cannot be unlocked from the UI.
            # A prior-process in_progress row is crash recovery and needs manual review.
            if row[0] == "in_progress" and row[1] == os.getpid():
                return False
            cursor = db.execute(
                "DELETE FROM submit_attempts WHERE route_key=?",
                (route_key,),
            )
        return cursor.rowcount == 1

class AkkpsBrowserOperator:
    """Visible, human-in-the-loop browser session for AKKPS/TerraMark."""

    def __init__(self, profile_dir: str | Path):
        self.profile_dir = Path(profile_dir).expanduser().resolve()
        self._playwright = None
        self._context = None
        self._page = None
        self._last_repeater_snapshot = None
        self._boundary_pre_save_signature = None
        self._boundary_pre_save_plot_id = None
        self._pending_boundary_reopen = None
        self._boundary_reopen_in_progress = False
        self._pending_document_upload = None
        self._pending_boundary_upload = None
        self._submit_journal = AkkpsSubmitAttemptJournal(
            self.profile_dir / "akkps_submit_journal.sqlite3"
        )

    @property
    def page(self):
        if self._page is None:
            raise RuntimeError("Browser is not open. Start it and sign in manually first.")
        return self._page

    def _on_main_frame_navigated(self, frame):
        """Invalidate page-scoped pending form actions whenever the user changes page."""
        if self._page is None or frame != self._page.main_frame:
            return
        self._last_repeater_snapshot = None
        self._pending_document_upload = None
        self._pending_boundary_upload = None
        if not self._boundary_reopen_in_progress:
            self._pending_boundary_reopen = None
            self._boundary_pre_save_signature = None
            self._boundary_pre_save_plot_id = None

    def start(self, start_url: str = DEFAULT_HOME):
        validate_runner_url(start_url)
        if self._page is not None:
            return self.inventory()
        try:
            from playwright.sync_api import sync_playwright
        except ImportError as exc:
            raise RuntimeError(
                "Browser automation is optional. Install Playwright with `python -m pip install playwright==1.55.0` and install Microsoft Edge."
            ) from exc
        self.profile_dir.mkdir(parents=True, exist_ok=True)
        try:
            self._playwright = sync_playwright().start()
            self._context = self._playwright.chromium.launch_persistent_context(
                user_data_dir=str(self.profile_dir),
                headless=False,
                channel="msedge",
                accept_downloads=True,
                viewport={"width": 1440, "height": 900},
            )
            self._page = self._context.pages[0] if self._context.pages else self._context.new_page()
            self._page.on("framenavigated", self._on_main_frame_navigated)
            self._page.goto(start_url, wait_until="domcontentloaded", timeout=45000)
            return self.inventory()
        except Exception:
            self.close()
            raise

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
                self._pending_document_upload = None
                self._pending_boundary_upload = None
                self._pending_boundary_reopen = None
                self._last_repeater_snapshot = None
                self._boundary_pre_save_signature = None
                self._boundary_pre_save_plot_id = None
                self._boundary_reopen_in_progress = False

    def navigate(self, url: str):
        validate_runner_url(url)
        self._pending_document_upload = None
        self._pending_boundary_upload = None
        self._pending_boundary_reopen = None
        self._last_repeater_snapshot = None
        self.page.goto(url, wait_until="domcontentloaded", timeout=45000)
        return self.inventory()

    def open_runner(self):
        current = urlparse(self.page.url)
        if current.hostname not in ALLOWED_HOSTS:
            raise RuntimeError("Sign in on the approved AKKPS portal before opening Runner.")
        target = f"https://{current.hostname}{RUNNER_PATH}"
        return self.navigate(target)

    def open_module(self, module: str):
        """Navigate only to an observed, allow-listed Runner module route."""
        key = " ".join(str(module or "").casefold().split())
        route = RUNNER_MODULES.get(key)
        if route is None:
            raise ValueError("Unknown AKKPS Runner module.")
        current = urlparse(self.page.url)
        if current.hostname not in ALLOWED_HOSTS:
            raise RuntimeError("Open the AKKPS portal and sign in before choosing a Runner module.")
        return self.navigate(f"https://{current.hostname}{route}")

    def inventory(self) -> PageInventory:
        """Read visible page structure only; never collect input values or row contents."""
        data = self.page.evaluate("""() => {
          const visible = e => !!(e && (e.offsetWidth || e.offsetHeight || e.getClientRects().length));
          const clean = s => (s || '').replace(/\s+/g, ' ').trim().slice(0, 160);
          const labelFor = e => {
            const labels = [...(e.labels || [])].map(x => clean(x.innerText)).filter(Boolean);
            const labelledBy = (e.getAttribute('aria-labelledby') || '').split(/\s+/).filter(Boolean)
              .map(id => clean(document.getElementById(id)?.innerText)).filter(Boolean);
            const fieldset = e.closest('fieldset');
            const legend = fieldset?.querySelector('legend');
            return clean(
              labels[0] || labelledBy[0] || e.getAttribute('aria-label') ||
              e.closest('label')?.innerText || legend?.innerText ||
              e.getAttribute('placeholder') || e.name || e.id
            );
          };
          const visibleForms = [...document.querySelectorAll('form')].filter(visible);
          const fieldScope = visibleForms.length === 1 ? visibleForms[0] : document;
          const fields = [...fieldScope.querySelectorAll('input,select,textarea')]
            .filter(visible).map(e => ({
              label: labelFor(e), name: clean(e.name || e.id),
              type: clean(e.tagName.toLowerCase() === "select" ? "select" : (e.type || e.tagName.toLowerCase())).toLowerCase(),
              required: !!e.required, disabled: !!e.disabled, readOnly: !!e.readOnly, multiple: !!e.multiple,
              optionCount: e.tagName === 'SELECT' ? e.options.length : 0
            }));
          const navItems = [...document.querySelectorAll('nav a, header a, aside a, [role=navigation] a')]
            .filter(visible).slice(0, 100).map(a => ({
              label: clean(a.innerText || a.getAttribute('aria-label') || a.title),
              href: a.href
            })).filter(x => x.label && x.href.startsWith(location.origin));
          const buttons = [...document.querySelectorAll('button,input[type=submit],[role=button]')]
            .filter(visible).map(e => clean(e.innerText || e.value || e.getAttribute('aria-label'))).filter(Boolean).slice(0, 100);
          const tables = [...document.querySelectorAll('table')].filter(visible).slice(0, 30)
            .map(t => [...t.querySelectorAll('thead th')].map(th => clean(th.innerText)).filter(Boolean));
          const sections = [...document.querySelectorAll('h1,h2,h3,[role=heading],nav a,aside a')]
            .filter(visible).map(e => clean(e.innerText)).filter(Boolean).slice(0, 120);
          const forms = [...document.querySelectorAll('form')].filter(visible).slice(0, 30)
            .map((f, index) => ({
              index,
              fieldCount: [...f.querySelectorAll('input,select,textarea')].filter(visible).length,
              submitLabels: [...f.querySelectorAll('button[type=submit],input[type=submit]')]
                .filter(visible).map(e => clean(e.innerText || e.value || e.getAttribute('aria-label'))).filter(Boolean)
            }));
          const fileControls = [...document.querySelectorAll('a[href],button,[role=button],input[type=button]')]
            .filter(visible).map(e => ({
              label: clean(e.innerText || e.value || e.getAttribute('aria-label') || e.title),
              href: e.tagName === 'A' ? e.href : '',
              type: clean(e.getAttribute('type') || '').toLowerCase(),
              download: e.hasAttribute('download'),
              fileLike: /\.(pdf|csv|xlsx?|docx?|kml|zip)(?:$|[?#])/i.test(e.href || '')
            })).filter(x => x.label && x.type !== 'submit' && x.type !== 'reset' &&
              (!x.href || new URL(x.href, location.href).origin === location.origin));
          const downloads = fileControls.filter(x =>
            /download|डाउनलोड/i.test(x.label) || x.download || x.fileLike
          ).map(x => x.label).slice(0, 50);
          const exports = fileControls.filter(x =>
            /export|generate report|download report|निर्यात/i.test(x.label)
          ).map(x => x.label).slice(0, 50);
          return {url: location.href, title: document.title, navItems, fields, buttons, tables, sections, forms, downloads, exports};
        }""")
        validate_runner_url(data["url"])
        safe_fields = []
        for item in data["fields"]:
            kind = (item.get("type") or "").lower()
            label = item.get("label") or ""
            # Never expose credential, OTP, hidden, file or CAPTCHA controls.
            if kind in SENSITIVE_TYPES or kind in UNFILLABLE_TYPES or SENSITIVE_LABEL.search(label):
                continue
            safe_fields.append(FieldInfo(
                label=label, name=item.get("name", ""), input_type=kind,
                required=bool(item.get("required")), disabled=bool(item.get("disabled")),
                read_only=bool(item.get("readOnly")), multiple=bool(item.get("multiple")),
                option_count=max(0, min(int(item.get("optionCount", 0) or 0), 200)),
            ))
        safe_url, safe_title = _safe_runner_location(data["url"])
        safe_links = []
        safe_navigation = []
        for item in data.get("navItems", ())[:100]:
            if not isinstance(item, dict):
                continue
            entry = _safe_runner_navigation_entry(item.get("label", ""), item.get("href", ""), data["url"])
            if entry is None:
                continue
            safe_navigation.append(entry)
            safe_links.append(entry[1])
        # Keep known module routes visible even when the dashboard renders them outside nav.
        for href in data.get("links", ()):
            try:
                parsed_link = urlparse(validate_runner_url(href))
                if parsed_link.hostname == urlparse(data["url"]).hostname and parsed_link.path.rstrip("/") in set(RUNNER_MODULES.values()):
                    safe_links.append(f"https://{parsed_link.hostname}{parsed_link.path.rstrip('/')}")
            except ValueError:
                continue
        safe_links = list(dict.fromkeys(safe_links))
        safe_navigation = list(dict.fromkeys(safe_navigation))
        safe_buttons = tuple(dict.fromkeys(
            label for label in (_safe_action_label(x) for x in data["buttons"]) if label
        ))
        safe_sections = tuple(dict.fromkeys(
            label for label in (
                _safe_action_label(x) or (
                    " ".join(str(x).casefold().split()).upper()
                    if " ".join(str(x).casefold().split()) in RUNNER_MODULES else None
                ) for x in data.get("sections", ())
            ) if label
        ))
        safe_forms = tuple(
            (f"Form {max(0, min(int(form.get('index', index)), 29)) + 1} "
             f"({max(0, min(int(form.get('fieldCount', 0)), 200))} fields)",
             *tuple(_safe_action_label(x) for x in form.get("submitLabels", ())
                    if _safe_action_label(x)))
            for index, form in enumerate(data.get("forms", ())[:20])
            if isinstance(form, dict)
        )
        safe_downloads = tuple(dict.fromkeys(
            label for label in (_safe_file_action_label(x) for x in data.get("downloads", ())[:50]) if label
        ))
        safe_exports = tuple(dict.fromkeys(
            label for label in (_safe_file_action_label(x) for x in data.get("exports", ())[:50]) if label
        ))
        return PageInventory(
            url=safe_url, title=safe_title,
            links=tuple(safe_links), fields=tuple(safe_fields),
            buttons=safe_buttons, table_headers=tuple(tuple(x) for x in data["tables"]),
            sections=safe_sections, forms=safe_forms,
            navigation=tuple(safe_navigation),
            downloads=safe_downloads, exports=safe_exports,
        )

    def fill_exact_label(self, label: str, value: str):
        """Fill one unique, visible, enabled non-sensitive field by exact accessible label."""
        wanted = " ".join(str(label).casefold().split())
        if not wanted or not isinstance(value, str):
            raise ValueError("A field label and text value are required.")
        visible_forms = self.page.locator("form:visible")
        if visible_forms.count() != 1:
            raise RuntimeError(f"Expected exactly one visible form; found {visible_forms.count()}.")
        form = visible_forms.first
        matches = form.get_by_label(label, exact=True)
        count = matches.count()
        if count == 0:
            # Inventory labels may fall back to placeholder or the DOM name/id
            # when the site omits a real <label for=...> association.
            matches = form.get_by_placeholder(label, exact=True)
            count = matches.count()
        if count == 0:
            all_fields = form.locator("input,select,textarea")
            indices = all_fields.evaluate_all(
                "(elements, exact) => elements.map((e, i) => ({i, match: e.name === exact || e.id === exact || e.placeholder === exact}))"
                ".filter(x => x.match).map(x => x.i)",
                label,
            )
            count = len(indices)
            if count == 1:
                matches = all_fields.nth(indices[0])
        if count != 1:
            raise RuntimeError(f"Expected exactly one field labelled {label!r}; found {count}.")
        field = matches.first
        if not field.is_visible() or not field.is_enabled() or field.get_attribute("readonly") is not None:
            raise RuntimeError("The target field is hidden, disabled or read-only.")
        field_type = (field.get_attribute("type") or "").lower()
        if field_type in SENSITIVE_TYPES or field_type in UNFILLABLE_TYPES or SENSITIVE_LABEL.search(label):
            raise RuntimeError("Credential, OTP, hidden and file fields cannot be auto-filled.")
        tag = field.evaluate("(e) => e.tagName.toLowerCase()")
        if tag == "select":
            if field.get_attribute("multiple") is not None:
                raise RuntimeError("Multi-select fields require a dedicated reviewed action.")
            options = [" ".join(text.split()) for text in field.locator("option").all_text_contents()]
            if value not in options:
                raise RuntimeError("Dropdown value must exactly match a visible option.")
            field.select_option(label=value)
        elif field_type in {"checkbox", "radio"}:
            raise RuntimeError("Checkbox/radio choices require a dedicated reviewed action.")
        else:
            field.fill(value)
        return {"field": label, "filled": True, "submitted": False}

    def preview(self, values: dict[str, str]):
        """Validate proposed fields and return a preview without changing the website."""
        _validate_reviewed_field_payload(values)
        inventory = self.inventory()
        grouped = {}
        for field in inventory.fields:
            grouped.setdefault(" ".join(field.label.casefold().split()), []).append(field)
        preview = []
        for label, value in values.items():
            matches = grouped.get(" ".join(str(label).casefold().split()), [])
            if len(matches) != 1:
                raise RuntimeError(f"Field {label!r} is missing or ambiguous in the current page inventory.")
            field = matches[0]
            if field.disabled or field.read_only:
                raise RuntimeError(f"Field {label!r} is disabled or read-only.")
            if field.multiple or field.input_type in SENSITIVE_TYPES or field.input_type in UNFILLABLE_TYPES or field.input_type in {"checkbox", "radio"}:
                raise RuntimeError(f"Field {label!r} is not an auto-fillable text/select field.")
            if field.input_type == "select":
                forms = self.page.locator("form:visible")
                if forms.count() != 1:
                    raise RuntimeError("The page form changed during dropdown validation.")
                option_field = forms.first.get_by_label(field.label, exact=True)
                if option_field.count() == 0:
                    option_field = forms.first.get_by_placeholder(field.label, exact=True)
                if option_field.count() == 0:
                    selects = forms.first.locator("select")
                    indexes = selects.evaluate_all(
                        "(elements, exact) => elements.map((e, i) => ({i, match: e.name === exact || e.id === exact})).filter(x => x.match).map(x => x.i)",
                        field.label,
                    )
                    if len(indexes) == 1:
                        option_field = selects.nth(indexes[0])
                if option_field.count() != 1:
                    raise RuntimeError(f"Dropdown {label!r} is missing or ambiguous.")
                options = [" ".join(text.split()) for text in option_field.locator("option").all_text_contents()]
                if str(value) not in options:
                    raise RuntimeError(f"Value {value!r} is not an exact visible option for {label!r}.")
            preview.append({"field": field.label, "value": str(value), "required": field.required,
                            "option_count": field.option_count if field.input_type == "select" else 0})
        return {"page": inventory.title, "url": inventory.url, "changes": preview,
                "requires_user_confirmation": True, "submitted": False}

    def fill_reviewed_fields(self, values: dict[str, str]):
        """Pre-validate every exact label, then fill a reviewed batch without submitting."""
        _validate_reviewed_field_payload(values)
        preview = self.preview(values)
        forms = self.page.locator("form:visible")
        if forms.count() != 1:
            raise RuntimeError("The page form changed after preview; no fields were filled.")
        form = forms.first
        planned = []
        for label, value in values.items():
            matches = form.get_by_label(label, exact=True)
            if matches.count() == 0:
                matches = form.get_by_placeholder(label, exact=True)
            if matches.count() == 0:
                all_fields = form.locator("input,select,textarea")
                indexes = all_fields.evaluate_all(
                    "(elements, exact) => elements.map((e, i) => ({i, match: e.name === exact || e.id === exact || e.placeholder === exact})).filter(x => x.match).map(x => x.i)",
                    label,
                )
                if len(indexes) == 1:
                    matches = all_fields.nth(indexes[0])
            if matches.count() != 1:
                raise RuntimeError(f"Field {label!r} changed or became ambiguous; no fields were filled.")
            field = matches.first
            field_type = (field.get_attribute("type") or "").lower()
            if not field.is_visible() or not field.is_enabled() or field.get_attribute("readonly") is not None:
                raise RuntimeError(f"Field {label!r} is no longer editable; no fields were filled.")
            if field_type in SENSITIVE_TYPES | UNFILLABLE_TYPES or SENSITIVE_LABEL.search(label):
                raise RuntimeError(f"Field {label!r} is sensitive or not fillable.")
            if field_type in {"checkbox", "radio"} or field.get_attribute("multiple") is not None:
                raise RuntimeError(f"Field {label!r} requires a dedicated choice handler.")
            planned.append((label, str(value), field))
        # Recheck the page URL and form identity immediately before any write.
        validate_runner_url(self.page.url)
        if self.page.locator("form:visible").count() != 1:
            raise RuntimeError("The form changed before field entry; no fields were filled.")
        snapshots = []
        for label, _value, field in planned:
            is_select = field.evaluate("(e) => e.tagName.toLowerCase()") == "select"
            old_value = (field.locator("option:checked").first.inner_text().strip() if is_select else field.input_value())
            snapshots.append((label, field, is_select, old_value))
        filled = []
        try:
            for label, value, field in planned:
                is_select = field.evaluate("(e) => e.tagName.toLowerCase()") == "select"
                if is_select:
                    field.select_option(label=value)
                    actual = field.locator("option:checked").first.inner_text().strip()
                else:
                    field.fill(value)
                    actual = field.input_value()
                if actual != value:
                    raise RuntimeError(f"Field {label!r} did not retain the reviewed value.")
                filled.append(label)
        except Exception as exc:
            rollback_errors = []
            for label, field, is_select, old_value in reversed(snapshots):
                try:
                    if is_select:
                        field.select_option(label=old_value)
                        restored = field.locator('option:checked').first.inner_text().strip()
                    else:
                        field.fill(old_value)
                        restored = field.input_value()
                    if restored != old_value:
                        raise RuntimeError("restored value mismatch")
                except Exception:
                    rollback_errors.append(label)
            if rollback_errors:
                raise RuntimeError("AKKPS batch entry failed and rollback could not be verified for: " + ", ".join(rollback_errors) + ". Review the visible form before continuing.") from exc
            raise RuntimeError("AKKPS batch entry failed; previously changed fields were restored and verified. " + str(exc)) from exc

        return {"page": preview["page"], "filled_fields": filled,
                "submitted": False, "requires_separate_submit_confirmation": True}

    def submit_after_confirmation(self, confirmation: str):
        """Submit only after exact confirmation; verify a record ID or leave outcome uncertain."""
        if confirmation != "SUBMIT AKKPS RECORD":
            raise PermissionError("Explicit confirmation phrase is required before submission.")
        page = self.page
        before_url = page.url
        validate_runner_url(before_url)
        parsed_before = urlparse(before_url)
        route_key = f"{parsed_before.hostname}{parsed_before.path}"
        forms = page.locator("form:visible")
        if forms.count() != 1:
            raise RuntimeError(f"Expected exactly one visible form; found {forms.count()}. Refusing submission.")
        form = forms.first
        action_url = form.get_attribute("action") or before_url
        from urllib.parse import urljoin
        action_url = urljoin(before_url, action_url)
        validate_akkps_url(action_url)
        if urlparse(action_url).netloc.casefold() != urlparse(before_url).netloc.casefold():
            raise RuntimeError("Cross-origin form submission is blocked.")
        action_path = urlparse(action_url).path.casefold()
        if re.search(r"/(admin|coordinator)(/|$)", action_path):
            raise RuntimeError("Admin/Coordinator submissions are outside the Runner scope.")
        candidates = form.locator('button, input[type="submit"], [role="button"]')
        matched = []
        for index in range(candidates.count()):
            candidate = candidates.nth(index)
            if not candidate.is_visible() or not candidate.is_enabled():
                continue
            is_input = candidate.evaluate("(e) => e.tagName === 'INPUT'")
            label = (candidate.get_attribute("aria-label") or candidate.get_attribute("title") or
                     (candidate.input_value() if is_input else candidate.inner_text()))
            if _is_explicit_submit_label(label):
                matched.append(candidate)
        if len(matched) != 1:
            raise RuntimeError(f"Expected one explicit final Submit control; found {len(matched)}. Refusing submission.")
        button = matched[0]
        # A previous verified, uncertain, or interrupted submit on this route
        # remains locked across app restarts until the operator checks the record list.
        if not self._submit_journal.claim(route_key):
            raise RuntimeError(
                "A previous AKKPS submit on this route is still locked. "
                "Check the AKKPS record list, then explicitly acknowledge the review before a new submit."
            )
        response = None
        clicked = False
        click_attempted = False
        try:
            with page.expect_response(
                lambda item: (
                    item.request.method.upper() in {"POST", "PUT", "PATCH"} and
                    _is_approved_akkps_api_url(item.url) and
                    bool(re.search(r"(farmer|plot|awd|report|record|boundary)",
                                   urlparse(item.url).path, re.I))
                ),
                timeout=15000
            ) as response_info:
                click_attempted = True
                button.click()
                clicked = True
            response = response_info.value
        except Exception:
            # Once a click is attempted, the server may have accepted the write
            # even if Playwright raises before returning from button.click().
            if click_attempted:
                self._submit_journal.finish(route_key, "uncertain")
            else:
                self._submit_journal.release_before_dispatch(route_key)
            return {"clicked": clicked, "click_attempted": click_attempted, "before_url": before_url,
                    "after_url": page.url if not page.is_closed() else before_url,
                    "server_record_verified": False, "record_id": None,
                    "outcome": "uncertain" if click_attempted else "not_dispatched",
                    "automatic_retry": False}
        record_id = None
        try:
            payload = response.json()
            record_id = verified_record_response(
                response.request.method, response.url, response.status, payload
            )
        except Exception:
            record_id = None
        terminal_state = "verified" if record_id else "uncertain"
        try:
            journal_finished = self._submit_journal.finish(route_key, terminal_state)
        except (OSError, sqlite3.Error):
            journal_finished = False
        if not journal_finished:
            return {
                "clicked": True, "before_url": before_url,
                "after_url": page.url if not page.is_closed() else before_url,
                "server_record_verified": False, "record_id": None,
                "outcome": "uncertain", "automatic_retry": False,
                "journal_error": "submit_lock_persistence_failed",
            }
        return {
            "clicked": True, "before_url": before_url,
            "after_url": page.url if not page.is_closed() else before_url,
            "server_record_verified": bool(record_id), "record_id": record_id,
            "outcome": terminal_state, "automatic_retry": False
        }

    def acknowledge_submit_review(self, confirmation: str) -> bool:
        """Unlock one route only after the operator explicitly checks the AKKPS record list."""
        if confirmation != "I CHECKED AKKPS RECORD LIST":
            raise PermissionError("Exact manual record-review confirmation is required.")
        current_url = validate_runner_url(self.page.url)
        parsed = urlparse(current_url)
        route_key = f"{parsed.hostname}{parsed.path}"
        return self._submit_journal.acknowledge_manual_review(route_key)

    def _download_observed_control(self, label: str, destination: str | Path, operation: str,
                                   confirmation: str):
        expected_confirmation = {
            "document_download": "DOWNLOAD AKKPS DOCUMENT",
            "report_export": "EXPORT AKKPS REPORT",
        }.get(operation)
        if expected_confirmation is None or confirmation != expected_confirmation:
            raise PermissionError("An exact, separate confirmation phrase is required for this AKKPS file action.")
        inventory = self.inventory()
        observed_labels = inventory.downloads if operation == "document_download" else inventory.exports
        label = " ".join(str(label or "").split())
        if not label or label not in observed_labels:
            raise ValueError("The exact file control was not observed on the current AKKPS page.")
        if SENSITIVE_LABEL.search(label):
            raise PermissionError("Sensitive or credential-related controls cannot be downloaded or exported.")
        page = self.page
        page_origin = urlparse(validate_akkps_url(page.url))
        links = page.get_by_role("link", name=label, exact=True)
        buttons = page.get_by_role("button", name=label, exact=True)
        link_count, button_count = links.count(), buttons.count()
        if link_count + button_count != 1:
            raise RuntimeError("Expected exactly one observed same-origin file control; refusing an ambiguous action.")
        if link_count == 1:
            control = links
            href = control.get_attribute("href")
            if not href:
                raise RuntimeError("Observed download link has no href.")
            target_url = urljoin(page.url, href)
            if target_url.startswith("blob:"):
                target_url = target_url[5:]
            parsed_target = urlparse(validate_akkps_url(target_url))
            if (parsed_target.scheme, parsed_target.hostname, parsed_target.port or 443) != (
                page_origin.scheme, page_origin.hostname, page_origin.port or 443
            ):
                raise PermissionError("AKKPS file links must stay on the current approved origin.")
        else:
            control = buttons
            metadata = control.evaluate("""el => ({
                type: (el.getAttribute('type') || '').toLowerCase(),
                insideForm: !!el.closest('form')
            })""")
            if metadata.get("type") in {"submit", "reset"} or (
                metadata.get("insideForm") and metadata.get("type") != "button"
            ):
                raise PermissionError("A form Submit/Reset control cannot be used as a download or export.")
        target = Path(destination).expanduser()
        home = Path.home().resolve()
        parent = target.parent.resolve()
        if parent != home and home not in parent.parents:
            raise ValueError("Choose a destination inside your own user folder.")
        if not parent.is_dir() or target.exists() or target.is_symlink():
            raise ValueError("Download destination must be a new file in an existing folder; overwrite is disabled.")
        allowed_extensions = {".pdf", ".csv", ".xlsx", ".xls", ".docx", ".doc", ".kml", ".zip", ".png", ".jpg", ".jpeg"}
        if target.suffix and target.suffix.lower() not in allowed_extensions:
            raise ValueError("Choose a supported document/report extension.")
        if len(target.name) > 180 or any(ord(ch) < 32 or ord(ch) == 127 for ch in target.name):
            raise ValueError("Download filename is invalid.")
        saved = False
        try:
            with page.expect_download(timeout=30000) as download_info:
                control.click()
            download = download_info.value
            raw_download_url = str(download.url or "")
            if raw_download_url.startswith("blob:"):
                verified_download_url = raw_download_url[5:]
            else:
                verified_download_url = raw_download_url
            parsed_download = urlparse(validate_akkps_url(verified_download_url))
            if (parsed_download.scheme, parsed_download.hostname, parsed_download.port or 443) != (
                page_origin.scheme, page_origin.hostname, page_origin.port or 443
            ):
                download.cancel()
                raise PermissionError("The resulting download did not remain on the approved AKKPS origin.")
            suggested = Path(str(download.suggested_filename or "")).name
            suggested_suffix = Path(suggested).suffix.lower()
            if not suggested_suffix or suggested_suffix not in allowed_extensions or (
                target.suffix and suggested_suffix != target.suffix.lower()
            ):
                download.cancel()
                raise ValueError("The server file type is missing or does not match a supported destination extension.")
            if not target.suffix:
                target = target.with_suffix(suggested_suffix)
            if target.exists() or target.is_symlink():
                download.cancel()
                raise FileExistsError("The final download destination already exists; overwrite is disabled.")
            download.save_as(str(target))
            saved = True
            failure = download.failure()
            if failure:
                raise RuntimeError("Browser reported a failed download.")
            size = target.stat().st_size if target.is_file() else 0
            if size <= 0 or size > 50 * 1024 * 1024:
                raise RuntimeError("Downloaded file is empty or exceeds the 50 MB safety limit.")
            safe_source_page, _ = _safe_runner_location(page.url)
            return {
                "operation": operation,
                "file_name": target.name,
                "bytes": size,
                "source_page": safe_source_page,
                "download_origin": f"{parsed_download.scheme}://{parsed_download.netloc}",
                "verified": True,
                "record_submitted": False,
                "automatic_retry": False,
            }
        except Exception:
            if saved and target.exists():
                try:
                    target.unlink()
                except OSError:
                    pass
            raise

    def download_document_after_confirmation(self, label: str, destination: str | Path, confirmation: str):
        """Download one observed same-origin document link after exact user confirmation."""
        return self._download_observed_control(
            label, destination, "document_download", confirmation
        )

    def export_report_after_confirmation(self, label: str, destination: str | Path, confirmation: str):
        """Export one observed same-origin report control after exact user confirmation."""
        return self._download_observed_control(
            label, destination, "report_export", confirmation
        )

    def _awd_section(self, section_label: str):
        """Resolve one exact AWD section container; never fall back to the whole form."""
        heading = self.page.get_by_text(section_label, exact=True)
        if heading.count() != 1 or not heading.first.is_visible():
            raise RuntimeError("The repeated-entry section heading is missing or ambiguous.")
        section = heading.first.locator(
            "xpath=ancestor::*[self::fieldset or self::section or @data-section or @role='group'][1]"
        )
        if section.count() != 1 or not section.first.is_visible():
            raise RuntimeError("The AWD section has no unique accessible container; refusing an unscoped Add action.")
        return section.first

    def add_repeated_entry(self, section_label: str, add_button_label: str):
        """Add one blank row only inside the exact recognized AWD section."""
        section_label = " ".join(str(section_label or "").split())
        add_button_label = " ".join(str(add_button_label or "").split())
        allowed_sections = {
            "drying events", "drying event", "drying event dates", "drying dates",
            "re-flooding events", "re-flooding dates", "reflooding dates",
            "fertilizer applications", "fertilizer application dates", "other fertilizer rows",
            "field visits", "field visit audit logs", "audit logs",
            "historical yields", "historical yield rows",
            "water level readings", "water level at each visit", "visit readings"
        }
        normalized = section_label.casefold()
        section_aliases = {
            "सूखने की तारीख": "drying event dates", "सूखने की तारीखें": "drying event dates",
            "पुनः बाढ़ की तारीख": "reflooding dates", "पुनः बाढ़ की तारीखें": "reflooding dates",
            "खाद डालने की तारीख": "fertilizer application dates",
            "खाद डालने की तारीखें": "fertilizer application dates",
            "अन्य खाद": "other fertilizer rows", "अन्य उर्वरक": "other fertilizer rows",
            "खेत का दौरा": "field visits", "खेत के दौरे": "field visits",
            "ऐतिहासिक उपज": "historical yield rows",
            "जल स्तर रीडिंग": "water level readings",
            "हर दौरे का जल स्तर": "water level at each visit",
            "दौरे का रिकॉर्ड": "audit logs"
        }
        normalized = section_aliases.get(normalized, normalized)
        if normalized not in allowed_sections:
            raise ValueError("Only recognized AWD repeated-entry sections are supported.")
        if not add_button_label or len(add_button_label) > 80 or SENSITIVE_LABEL.search(add_button_label):
            raise ValueError("A safe, exact visible Add-row label is required.")
        validate_runner_url(self.page.url)
        if not urlparse(self.page.url).path.casefold().startswith("/runner/awd-reports"):
            raise RuntimeError("Repeated AWD rows are available only on an AWD Reports page.")
        forms = self.page.locator("form:visible")
        if forms.count() != 1:
            raise RuntimeError("Expected exactly one visible AWD form.")
        section = self._awd_section(section_label)
        add = section.get_by_role("button", name=add_button_label, exact=True)
        if add.count() != 1 or not add.first.is_visible() or not add.first.is_enabled():
            raise RuntimeError("The exact Add-row control is missing, ambiguous or disabled in this section.")
        if (add.first.get_attribute("type") or "").casefold() != "button":
            raise RuntimeError("Add-row control is not explicitly type=button; refusing a possible form submit.")
        fields = section.locator("input,select,textarea")
        before = fields.count()
        baseline_signature = fields.evaluate_all(
            "(els) => els.map(e => [e.tagName, e.type || '', e.name || '', e.id || '', e.placeholder || ''])"
        )
        before_evidence_state = {"section": section_label, "field_count": before, "field_signature": baseline_signature}
        add.first.click()
        self.page.wait_for_timeout(250)
        after_fields = section.locator("input,select,textarea")
        after = after_fields.count()
        after_signature = after_fields.evaluate_all(
            "(els) => els.map(e => [e.tagName, e.type || '', e.name || '', e.id || '', e.placeholder || ''])"
        )
        observation = _visible_state_evidence_observation(
            self.page, before_evidence_state,
            {"section": section_label, "field_count": after, "field_signature": after_signature},
            "A new editable row appeared in the exact AWD section; no record was submitted."
        )
        if after <= before:
            raise RuntimeError("No new fields appeared inside the selected AWD section; row addition was not verified.")
        self._last_repeater_snapshot = {
            "section": section_label, "url": self.page.url,
            "baseline_signature": baseline_signature,
            "baseline_field_count": before,
            "expected_field_count": after
        }
        return {
            "section": section_label, "fields_before": before, "fields_after": after,
            "row_added": True, "submitted": False,
            "next_step": "Review and fill the newest row with explicit user-provided values.",
            "evidence_observation": observation
        }

    def _plan_latest_repeated_entry(self, values: dict[str, str]):
        snapshot = self._last_repeater_snapshot
        if not snapshot or snapshot.get("url") != self.page.url:
            raise RuntimeError("Add a new AWD row on this page before filling a repeated entry.")
        if not urlparse(self.page.url).path.casefold().startswith("/runner/awd-reports"):
            raise RuntimeError("Repeated AWD entries are available only on AWD Reports pages.")
        if not isinstance(values, dict) or not values or len(values) > 30:
            raise ValueError("Provide 1–30 exact field-label/value pairs for the newest row.")
        forms = self.page.locator("form:visible")
        if forms.count() != 1:
            raise RuntimeError("Expected exactly one visible AWD form.")
        section = self._awd_section(snapshot["section"])
        fields = section.locator("input,select,textarea")
        baseline = int(snapshot["baseline_field_count"])
        if not _repeater_row_shape_unchanged(fields.count(), snapshot.get("expected_field_count")):
            raise RuntimeError("The AWD section changed after the row was added; refusing to fill a different or later row.")
        current_signature = fields.evaluate_all(
            "(els) => els.map(e => [e.tagName, e.type || '', e.name || '', e.id || '', e.placeholder || ''])"
        )
        if current_signature[:baseline] != snapshot.get("baseline_signature"):
            raise RuntimeError("The AWD section changed after the row was added; refusing to fill a different row.")
        planned = []
        for label, value in values.items():
            label = " ".join(str(label or "").split())
            if not label or not isinstance(value, str) or len(value) > 2000 or SENSITIVE_LABEL.search(label):
                raise ValueError("Every repeated-row field needs a safe exact label and text value.")
            matches = section.get_by_label(label, exact=True)
            if matches.count() == 0:
                matches = section.get_by_placeholder(label, exact=True)
            candidates = []
            for index in range(matches.count()):
                candidate = matches.nth(index)
                position = fields.evaluate_all(
                    "(els, target) => els.indexOf(target)",
                    candidate.element_handle()
                )
                if position >= baseline:
                    candidates.append(candidate)
            if len(candidates) != 1:
                raise RuntimeError(f"New-row field {label!r} is missing or ambiguous.")
            field = candidates[0]
            kind = (field.get_attribute("type") or "").casefold()
            tag = field.evaluate("(e) => e.tagName.toLowerCase()")
            if not field.is_visible() or not field.is_enabled() or field.get_attribute("readonly") is not None:
                raise RuntimeError(f"New-row field {label!r} is not editable.")
            if kind in SENSITIVE_TYPES | UNFILLABLE_TYPES | {"checkbox", "radio"} or field.get_attribute("multiple") is not None:
                raise RuntimeError(f"New-row field {label!r} needs a separate safe handler.")
            if tag == "select":
                options = [" ".join(x.split()) for x in field.locator("option").all_text_contents()]
                if value not in options:
                    raise RuntimeError(f"{value!r} is not an exact option for {label!r}.")
            planned.append((label, value, field))
        return {
            "section": snapshot["section"],
            "changes": [{"field": label, "value": value} for label, value, _ in planned],
            "submitted": False, "requires_confirmation": True
        }, planned

    def preview_latest_repeated_entry(self, values: dict[str, str]):
        preview, _ = self._plan_latest_repeated_entry(values)
        return preview

    def fill_latest_repeated_entry(self, values: dict[str, str]):
        """Fill only fields added after the last confirmed AWD row-add action."""
        preview, planned = self._plan_latest_repeated_entry(values)
        validate_runner_url(self.page.url)
        before_state = {
            "section": preview["section"],
            "fields": [{"label": label, "value": field.input_value() if field.evaluate("(e) => e.tagName.toLowerCase()") != "select" else field.locator("option:checked").inner_text().strip()} for label, _value, field in planned]
        }
        filled = []
        for label, value, field in planned:
            if field.evaluate("(e) => e.tagName.toLowerCase()") == "select":
                field.select_option(label=value)
                actual = field.locator("option:checked").inner_text().strip()
            else:
                field.fill(value)
                actual = field.input_value()
            if actual != value:
                raise RuntimeError(f"New AWD row field {label!r} did not retain the requested value; review it manually.")
            filled.append(label)
        self._last_repeater_snapshot = None
        after_state = {
            "section": preview["section"],
            "fields": [{"label": label, "value": field.input_value() if field.evaluate("(e) => e.tagName.toLowerCase()") != "select" else field.locator("option:checked").inner_text().strip()} for label, _value, field in planned]
        }
        observation = _visible_state_evidence_observation(
            self.page, before_state, after_state,
            "The requested values are visible in the newest AWD row; the report was not submitted."
        )
        return {
            "section": preview["section"], "filled_fields": filled,
            "submitted": False, "requires_separate_submit_confirmation": True,
            "evidence_observation": observation
        }

    def choose_autocomplete_option(self, field_label: str, query: str, exact_option: str):
        """Choose an exact suggestion only from the listbox explicitly owned by this field."""
        field_label = " ".join(str(field_label or "").split())
        query = str(query or "").strip()
        exact_option = " ".join(str(exact_option or "").split())
        if not field_label or not query or not exact_option or len(query) > 160 or len(exact_option) > 160:
            raise ValueError("Field label, search text and exact suggestion are required.")
        if SENSITIVE_LABEL.search(field_label):
            raise ValueError("Sensitive fields cannot use autocomplete automation.")
        validate_runner_url(self.page.url)
        forms = self.page.locator("form:visible")
        if forms.count() != 1:
            raise RuntimeError("Expected exactly one visible form.")
        form = forms.first
        field = form.get_by_label(field_label, exact=True)
        if field.count() == 0:
            field = form.get_by_placeholder(field_label, exact=True)
        if field.count() == 0:
            candidates = form.locator("input:not([type]),input[type=text],input[type=search]")
            indexes = candidates.evaluate_all(
                "(elements, exact) => elements.map((e, i) => ({i, match: e.name === exact || e.id === exact})).filter(x => x.match).map(x => x.i)",
                field_label,
            )
            if len(indexes) == 1:
                field = candidates.nth(indexes[0])
        if field.count() != 1 or not field.first.is_visible() or not field.first.is_enabled():
            raise RuntimeError("Autocomplete field is missing, ambiguous or disabled.")
        before_value = field.first.evaluate("(e) => String(e.value || '').trim()")
        field.first.fill(query)
        self.page.wait_for_timeout(150)
        selection = field.first.evaluate("""(e, expected) => {
            const norm = s => String(s || '').normalize('NFKC').replace(/\s+/g, ' ').trim().toLocaleLowerCase();
            const ids = [...new Set([
                ...(e.getAttribute('aria-controls') || '').split(/\s+/),
                ...(e.getAttribute('aria-owns') || '').split(/\s+/)
            ].filter(Boolean))];
            if (!ids.length) return {status: 'suggestion_panel_unlinked'};
            const panels = ids.map(id => document.getElementById(id)).filter(Boolean);
            if (!panels.length) return {status: 'suggestion_panel_missing'};
            const options = panels.flatMap(panel => [
                ...(panel.matches('[role="option"]') ? [panel] : []),
                ...panel.querySelectorAll('[role="option"]')
            ]).filter(option => option.getClientRects().length &&
                getComputedStyle(option).display !== 'none' &&
                getComputedStyle(option).visibility !== 'hidden' &&
                norm(option.innerText || option.getAttribute('aria-label')) === norm(expected));
            if (options.length !== 1) return {status: 'option_ambiguous', count: options.length};
            options[0].click();
            return {status: 'clicked'};
        }""", exact_option)
        if selection.get("status") != "clicked":
            raise RuntimeError(
                "The exact suggestion was not uniquely available in this field's linked panel: " +
                str(selection.get("status"))
            )
        self.page.wait_for_timeout(150)
        selected_value = field.first.evaluate("(e) => String(e.value || '').trim()")
        if selected_value.casefold() != exact_option.casefold():
            raise RuntimeError("Autocomplete selection could not be verified from the selected field value; review it manually.")
        observation = _visible_state_evidence_observation(
            self.page,
            {"field": field_label, "value": before_value},
            {"field": field_label, "value": selected_value},
            "The exact autocomplete option is now selected in its linked field; the form was not submitted."
        )
        return {"field": field_label, "selected_option": exact_option,
                "selection_verified": True, "suggestion_panel_scoped": True,
                "submitted": False, "evidence_observation": observation}

    def attach_document(self, field_label: str, file_path: str | Path):
        """Attach a user-selected document to one exact file input; does not upload/submit."""
        from pathlib import Path
        path = Path(file_path).expanduser().resolve()
        allowed = {".pdf", ".jpg", ".jpeg", ".png"}
        if not path.is_file() or path.suffix.casefold() not in allowed:
            raise ValueError("Choose an existing PDF, JPG or PNG document.")
        if path.stat().st_size <= 0 or path.stat().st_size > 10 * 1024 * 1024:
            raise ValueError("Document must be non-empty and no larger than 10 MB.")
        with path.open("rb") as source:
            signature = source.read(16)
        valid_signature = (
            (path.suffix.casefold() == ".pdf" and signature.startswith(b"%PDF-")) or
            (path.suffix.casefold() in {".jpg", ".jpeg"} and signature.startswith(b"\xff\xd8\xff")) or
            (path.suffix.casefold() == ".png" and signature.startswith(b"\x89PNG\r\n\x1a\n"))
        )
        if not valid_signature:
            raise ValueError("Document contents do not match the selected PDF/JPEG/PNG extension.")
        label = " ".join(str(field_label or "").split())
        if not label or SENSITIVE_LABEL.search(label):
            raise ValueError("A safe exact document field label is required.")
        validate_runner_url(self.page.url)
        forms = self.page.locator("form:visible")
        if forms.count() != 1:
            raise RuntimeError("Expected exactly one visible form.")
        form = forms.first
        candidates = form.locator('input[type="file"]')
        matches = []
        for index in range(candidates.count()):
            item = candidates.nth(index)
            accessible = item.get_attribute("aria-label") or item.get_attribute("name") or item.get_attribute("id") or ""
            labels = item.evaluate("""(e) => {
                const values = [...(e.labels || [])].map(x => (x.innerText || '').trim());
                const ids = (e.getAttribute('aria-labelledby') || '').split(/\s+/).filter(Boolean);
                values.push(...ids.map(id => document.getElementById(id)?.innerText || ''));
                const wrapper = e.closest('label');
                if (wrapper) values.push(wrapper.innerText || '');
                return values;
            }""")
            if label == accessible or label in labels:
                matches.append(item)
        if len(matches) != 1:
            raise RuntimeError("Exact document upload field is missing or ambiguous.")
        target = matches[0]
        accept = (target.get_attribute("accept") or "").casefold()
        extension_mime = {".pdf": "application/pdf", ".jpg": "image/jpeg",
                          ".jpeg": "image/jpeg", ".png": "image/png"}
        accepted = [token.strip() for token in accept.split(",") if token.strip()]
        suffix = path.suffix.casefold()
        mime = extension_mime[suffix]
        if accepted and not any(
            token in {suffix, mime} or (token == "image/*" and mime.startswith("image/"))
            for token in accepted
        ):
            raise ValueError("Selected document type is not allowed by this upload field.")
        target.set_input_files(str(path))
        count = target.evaluate("(e) => e.files ? e.files.length : 0")
        if count != 1:
            raise RuntimeError("Document selection could not be verified.")
        self._pending_document_upload = {
            "field_label": label, "file_name": path.name, "file_size": path.stat().st_size,
            "file_mtime_ms": path.stat().st_mtime_ns // 1_000_000,
            "page_url": self.page.url, "created_at": time.monotonic()
        }
        return {"field": label, "file_name": path.name, "file_attached": True, "file_count": count,
                "upload_submitted": False, "record_submitted": False}

    def upload_attached_document_after_confirmation(self, upload_button_label: str):
        """Click one explicit non-submit Upload control and verify its same-origin response."""
        label = " ".join(str(upload_button_label or "").split())
        if not label or len(label) > 80 or SENSITIVE_LABEL.search(label) or _safe_action_label(label) != "Upload":
            raise ValueError("An exact visible Upload/Attach button label is required.")
        validate_runner_url(self.page.url)
        pending = self._pending_document_upload
        if not _pending_document_upload_is_fresh(pending, self.page.url):
            self._pending_document_upload = None
            raise RuntimeError("Attach and verify the document on this exact page within the last ten minutes before uploading.")
        forms = self.page.locator("form:visible")
        if forms.count() != 1:
            raise RuntimeError("Expected exactly one visible document form.")
        files = forms.first.locator('input[type="file"]')
        matches = []
        for index in range(files.count()):
            item = files.nth(index)
            accessible = item.get_attribute("aria-label") or item.get_attribute("name") or item.get_attribute("id") or ""
            labels = item.evaluate("""(e) => {
                const values = [...(e.labels || [])].map(x => (x.innerText || '').trim());
                const ids = (e.getAttribute('aria-labelledby') || '').split(/\s+/).filter(Boolean);
                values.push(...ids.map(id => document.getElementById(id)?.innerText || ''));
                const wrapper = e.closest('label');
                if (wrapper) values.push(wrapper.innerText || '');
                return values;
            }""")
            if pending["field_label"] == accessible or pending["field_label"] in labels:
                matches.append(item)
        if len(matches) != 1:
            raise RuntimeError("The exact previously selected document field is missing or ambiguous; upload blocked.")
        target_file = matches[0]
        selected_metadata = target_file.evaluate("""(e) => e.files ? [...e.files].map(f => ({
            name: f.name, size: f.size, last_modified: f.lastModified
        })) : []""")
        expected_metadata = [{
            "name": pending["file_name"], "size": pending["file_size"],
            "last_modified": pending["file_mtime_ms"]
        }]
        if selected_metadata != expected_metadata:
            raise RuntimeError("The selected file no longer matches the reviewed document field/file; upload blocked.")
        button = forms.first.get_by_role("button", name=label, exact=True)
        if button.count() != 1 or not button.first.is_visible() or not button.first.is_enabled():
            raise RuntimeError("Exact Upload control is missing, ambiguous or disabled.")
        if (button.first.get_attribute("type") or "").casefold() != "button":
            raise RuntimeError("Upload control may submit the whole record; refusing this action.")
        response = None
        clicked = False
        try:
            with self.page.expect_response(
                lambda item: (
                    item.request.method.upper() in {"POST", "PUT"} and
                    _is_approved_akkps_api_url(item.url) and
                    bool(re.search(r"(upload|document|attachment|file)", urlparse(item.url).path, re.I))
                ), timeout=20000
            ) as response_info:
                button.first.click()
                clicked = True
            response = response_info.value
        except Exception:
            if clicked:
                self._pending_document_upload = None
            return {"clicked": clicked, "upload_verified": False, "outcome": "uncertain",
                    "automatic_retry": False, "record_submitted": False}
        self._pending_document_upload = None
        explicit_success = False
        document_id = ""
        try:
            payload = response.json()
            if isinstance(payload, dict):
                data = payload.get("data") if isinstance(payload.get("data"), dict) else {}
                document = payload.get("document") if isinstance(payload.get("document"), dict) else {}
                data_document = data.get("document") if isinstance(data.get("document"), dict) else {}
                explicit_success = (payload.get("success") is True or payload.get("ok") is True or
                                    data.get("success") is True or
                                    str(payload.get("status") or data.get("status") or "").casefold()
                                    in {"success", "uploaded", "created", "ok"})
                document_id = str(
                    payload.get("documentId") or payload.get("fileId") or payload.get("attachmentId") or
                    data.get("documentId") or data.get("fileId") or data.get("attachmentId") or
                    document.get("id") or data_document.get("id") or ""
                ).strip()[:120]
        except Exception:
            explicit_success = False
            document_id = ""
        verified = 200 <= response.status < 300 and explicit_success and bool(document_id)
        observation = _visible_state_evidence_observation(
            self.page,
            {"upload_request": "pending", "page": urlparse(self.page.url).path},
            {"http_status": int(response.status), "explicit_success": bool(explicit_success),
             "document_id": document_id if verified else ""},
            "AKKPS upload endpoint returned an explicit successful response with a document ID." if verified
            else "AKKPS upload response did not provide a verifiable document ID.",
            kind="UPLOAD_RESPONSE_CONFIRMED"
        ) if verified else None
        return {"clicked": True, "http_status": response.status,
                "document_id": document_id or None,
                "upload_verified": verified, "outcome": "verified" if verified else "uncertain",
                "automatic_retry": False, "record_submitted": False,
                "verification_requires_document_id": True,
                "evidence_observation": observation}

    def attach_boundary_kml(self, field_label: str, file_path: str | Path):
        """Attach a reviewed KML to the exact visible Plot boundary input; never saves the record."""
        from pathlib import Path
        label = " ".join(str(field_label or "").split())
        path = Path(file_path).expanduser().resolve()
        if not label or not re.search(r"(boundary|kml|सीमा|नक्शा|मानचित्र)", label, re.I):
            raise ValueError("Use the exact visible Plot boundary/KML upload field label.")
        if path.suffix.casefold() != ".kml" or not path.is_file():
            raise ValueError("Choose an existing .kml boundary file.")
        if path.stat().st_size <= 0 or path.stat().st_size > 10 * 1024 * 1024:
            raise ValueError("KML must be non-empty and no larger than 10 MB.")
        import xml.etree.ElementTree as ET
        try:
            root = ET.fromstring(path.read_bytes())
        except (ET.ParseError, OSError) as exc:
            raise ValueError("Boundary file is not valid KML/XML.") from exc
        local = lambda node: node.tag.rsplit("}", 1)[-1].casefold()
        polygons = [node for node in root.iter() if local(node) == "polygon"]
        if len(polygons) != 1 or any(local(node) == "innerboundaryis" for node in root.iter()):
            raise ValueError("KML must contain exactly one Polygon outer ring and no interior holes.")
        coordinate_nodes = [node for node in polygons[0].iter() if local(node) == "coordinates"]
        if len(coordinate_nodes) != 1 or not (coordinate_nodes[0].text or "").strip():
            raise ValueError("KML Polygon has no unique coordinate ring.")
        ring = []
        for token in (coordinate_nodes[0].text or "").split():
            parts = token.split(",")
            if len(parts) < 2:
                raise ValueError("KML coordinate tuple is invalid.")
            try:
                lon, lat = float(parts[0]), float(parts[1])
            except ValueError as exc:
                raise ValueError("KML coordinates must be numeric.") from exc
            if not (-180 <= lon <= 180 and -90 <= lat <= 90):
                raise ValueError("KML coordinates are outside valid longitude/latitude ranges.")
            ring.append((lon, lat))
        if len(ring) < 4 or len(ring) > 501 or len(set(ring[:-1])) < 3:
            raise ValueError("KML outer ring must contain 3–500 distinct points.")
        if not _simple_polygon_ring(ring):
            raise ValueError("KML boundary has zero area or self-intersecting edges.")
        validate_runner_url(self.page.url)
        route = urlparse(self.page.url).path.casefold().rstrip("/")
        if not (route == "/runner/plots" or route.startswith("/runner/plots/")):
            raise RuntimeError("KML boundary attachment is allowed only in the AKKPS Runner Plots workflow.")
        route_plot_id = _runner_plot_route_id(self.page.url)
        if not route_plot_id:
            raise RuntimeError("The active URL does not identify one exact Plot record; KML attachment is blocked.")
        if route_plot_id.casefold() not in path.stem.casefold():
            raise ValueError("KML filename must include the active Plot ID to prevent attaching another Plot's boundary.")
        self._pending_boundary_upload = None
        forms = self.page.locator("form:visible")
        if forms.count() != 1:
            raise RuntimeError("Expected exactly one visible Plot boundary form.")
        candidates = forms.first.locator('input[type="file"]')
        matches = []
        for index in range(candidates.count()):
            item = candidates.nth(index)
            labels = item.evaluate("""(e) => {
                const values = [...(e.labels || [])].map(x => (x.innerText || '').replace(/\\s+/g, ' ').trim());
                const ids = (e.getAttribute('aria-labelledby') || '').split(/\\s+/).filter(Boolean);
                values.push(...ids.map(id => document.getElementById(id)?.innerText || ''));
                const wrapper = e.closest('label');
                if (wrapper) values.push(wrapper.innerText || '');
                return values;
            }""")
            hints = [item.get_attribute(key) or "" for key in ("aria-label", "name", "id", "placeholder")]
            if label in labels or label in hints:
                matches.append(item)
        if len(matches) != 1:
            raise RuntimeError("Exact boundary KML file input is missing or ambiguous.")
        target = matches[0]
        accept = (target.get_attribute("accept") or "").casefold()
        if accept and not any(token in accept for token in (".kml", "application/vnd.google-earth.kml+xml", "*/*")):
            raise RuntimeError("This file input does not accept KML.")
        target.set_input_files(str(path))
        verified = target.evaluate("(e, name) => !!e.files && e.files.length === 1 && e.files[0].name === name", path.name)
        if not verified:
            raise RuntimeError("KML attachment could not be verified in the selected Plot form.")
        self._pending_boundary_upload = {
            "field_label": label, "file_name": path.name, "file_size": path.stat().st_size,
            "file_mtime_ms": path.stat().st_mtime_ns // 1_000_000,
            "page_url": self.page.url, "plot_id": route_plot_id,
            "created_at": time.monotonic()
        }
        return {
            "field": label, "file_name": path.name, "file_attached": True,
            "portal_uploaded": False, "record_submitted": False,
            "next_step": "Review the visible map and use the portal's own Upload/Save control with separate confirmation."
        }

    def _visible_polygon_render_fingerprint(self):
        """Fingerprint visible SVG polygon geometry without exporting coordinates."""
        data = self.page.evaluate("""() => {
          const visible = e => !!(e && e.getClientRects().length &&
            getComputedStyle(e).display !== 'none' && getComputedStyle(e).visibility !== 'hidden');
          const selectors = ['.leaflet-overlay-pane svg path', '.ol-overlaycontainer svg path',
            'svg path[data-geometry-type*="polygon" i]', 'svg path[data-layer-type*="polygon" i]'];
          const paths = [...new Set(selectors.flatMap(s => {
            try { return [...document.querySelectorAll(s)]; } catch (_) { return []; }
          }))].filter(visible).filter(e => {
            const d = (e.getAttribute('d') || '').trim();
            const fill = (e.getAttribute('fill') || getComputedStyle(e).fill || '').trim();
            return d.length > 8 && fill && fill !== 'none' && fill !== 'transparent';
          }).map(e => ({
            d: (e.getAttribute('d') || '').replace(/\s+/g, ' ').trim(),
            cls: String(e.getAttribute('class') || '').trim(),
            fillRule: e.getAttribute('fill-rule') || '',
            fill: e.getAttribute('fill') || getComputedStyle(e).fill || ''
          })).sort((a,b) => JSON.stringify(a).localeCompare(JSON.stringify(b)));
          return {count: paths.length, paths};
        }""")
        paths = data.get("paths", []) if isinstance(data, dict) else []
        if not paths or len(paths) > 80:
            return None, len(paths)
        canonical = json.dumps(paths, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
        if len(canonical) > 200_000:
            return None, len(paths)
        return hashlib.sha256(canonical.encode("utf-8")).hexdigest(), len(paths)
    def upload_boundary_kml_after_confirmation(self, upload_button_label: str):
        """Use one explicit non-submit Plot boundary Upload button and require a server record ID."""
        label = " ".join(str(upload_button_label or "").split())
        if (not label or len(label) > 100 or SENSITIVE_LABEL.search(label) or
                not re.search(r"(boundary|kml|upload|save|सीमा|अपलोड)", label, re.I) or
                _is_explicit_submit_label(label)):
            raise ValueError("Provide the exact visible boundary/KML Upload or Save button label, not the record Submit label.")
        validate_runner_url(self.page.url)
        route = urlparse(self.page.url).path.casefold().rstrip("/")
        if not (route == "/runner/plots" or route.startswith("/runner/plots/")):
            raise RuntimeError("Boundary upload is available only in the AKKPS Runner Plots workflow.")
        forms = self.page.locator("form:visible")
        if forms.count() != 1:
            raise RuntimeError("Expected exactly one visible Plot boundary form.")
        pending = self._pending_boundary_upload
        route_plot_id = _runner_plot_route_id(self.page.url)
        if (not pending or pending.get("page_url") != self.page.url or
                pending.get("plot_id") != route_plot_id or not route_plot_id):
            raise RuntimeError("Attach and review a KML on this exact Plot page immediately before uploading.")
        files = forms.first.locator('input[type="file"]')
        matching_fields = []
        for index in range(files.count()):
            item = files.nth(index)
            accessible = item.get_attribute("aria-label") or item.get_attribute("name") or item.get_attribute("id") or ""
            labels = item.evaluate("""(e) => {
                const values = [...(e.labels || [])].map(x => (x.innerText || '').replace(/\\s+/g, ' ').trim());
                const ids = (e.getAttribute('aria-labelledby') || '').split(/\\s+/).filter(Boolean);
                values.push(...ids.map(id => document.getElementById(id)?.innerText || ''));
                const wrapper = e.closest('label');
                if (wrapper) values.push(wrapper.innerText || '');
                return values;
            }""")
            if pending["field_label"] == accessible or pending["field_label"] in labels:
                metadata = item.evaluate("""(e) => e.files ? [...e.files].map(f => ({
                    name: f.name, size: f.size, last_modified: f.lastModified
                })) : []""")
                if _pending_boundary_upload_matches(
                        pending, pending["field_label"], metadata, self.page.url,
                        route_plot_id):
                    matching_fields.append(item)
        if len(matching_fields) != 1:
            raise RuntimeError("The exact reviewed KML field/file changed or became ambiguous; boundary upload blocked.")
        selected_kml = [pending["file_name"]]
        if route_plot_id.casefold() not in Path(selected_kml[0]).stem.casefold():
            raise RuntimeError("Selected KML does not match the active Plot ID; upload was blocked.")
        button = forms.first.get_by_role("button", name=label, exact=True)
        if button.count() != 1 or not button.first.is_visible() or not button.first.is_enabled():
            raise RuntimeError("Exact boundary Upload/Save control is missing, ambiguous or disabled.")
        if (button.first.get_attribute("type") or "").casefold() != "button":
            raise RuntimeError("Boundary control may submit the whole Plot record; refusing to click it.")
        route_plot_id = _runner_plot_route_id(self.page.url)
        self._boundary_pre_save_signature, pre_save_path_count = self._visible_polygon_render_fingerprint()
        self._boundary_pre_save_plot_id = route_plot_id
        self._pending_boundary_reopen = None
        clicked = False
        try:
            with self.page.expect_response(
                lambda item: (
                    item.request.method.upper() in {"POST", "PUT", "PATCH"} and
                    _is_approved_akkps_api_url(item.url) and
                    bool(re.search(r"(boundary|plot|map|kml)", urlparse(item.url).path, re.I))
                ), timeout=25000
            ) as response_info:
                button.first.click()
                clicked = True
            response = response_info.value
        except Exception:
            self._pending_boundary_reopen = None
            if clicked:
                self._pending_boundary_upload = None
            return {
                "clicked": clicked, "boundary_upload_verified": False,
                "outcome": "uncertain", "automatic_retry": False,
                "record_submitted": False, "selected_file": selected_kml[0],
                "pre_save_polygon_path_count": pre_save_path_count
            }
        self._pending_boundary_upload = None
        try:
            payload = response.json()
        except Exception:
            payload = None
        record_id = verified_record_response(
            response.request.method, response.url, response.status, payload
        )
        plot_match, plot_match_source = boundary_response_matches_plot(
            payload, response.url, route_plot_id
        )
        verified = _is_distinct_boundary_record_id(record_id, route_plot_id) and plot_match
        self._pending_boundary_reopen = (
            {"record_id": record_id, "plot_id": route_plot_id, "page_url": self.page.url, "created_at": time.monotonic()}
            if verified else None
        )
        observation = _visible_state_evidence_observation(
            self.page,
            {"boundary_upload": "pending", "plot_id": route_plot_id},
            {"http_status": int(response.status), "record_id": record_id if verified else "",
             "plot_match": bool(plot_match)},
            "AKKPS returned a distinct boundary record ID explicitly related to the active Plot." if verified
            else "Boundary upload response could not be independently correlated to the active Plot.",
            kind="RECORD_ID_CONFIRMED"
        ) if verified else None
        return {
            "clicked": True, "http_status": response.status,
            "boundary_upload_verified": verified, "record_id": record_id,
            "plot_id": route_plot_id if verified else None,
            "plot_id_relationship_verified": plot_match,
            "plot_id_match_source": plot_match_source,
            "outcome": "verified" if verified else "uncertain",
            "automatic_retry": False, "record_submitted": False,
            "selected_file": selected_kml[0],
            "pre_save_polygon_path_count": pre_save_path_count,
            "evidence_observation": observation
        }

    def reopen_plot_map_after_upload(self, record_id: str):
        """Reload the same authenticated Plot route and report post-reload map evidence."""
        record_id = str(record_id or "").strip()
        if not record_id or len(record_id) > 120:
            raise ValueError("A verified AKKPS boundary record ID is required before reopen verification.")
        validate_runner_url(self.page.url)
        before_url = self.page.url
        before = urlparse(before_url)
        route = before.path.casefold().rstrip("/")
        if not (route == "/runner/plots" or route.startswith("/runner/plots/")):
            raise RuntimeError("Open the same AKKPS Runner Plot page before reopening the saved boundary.")
        plot_id_before = _runner_plot_route_id(before_url)
        if not plot_id_before or not _pending_boundary_reopen_matches(
                self._pending_boundary_reopen, record_id, plot_id_before, before_url):
            raise RuntimeError("Reopen requires the exact Record ID from the immediately preceding verified upload on this same Plot page.")
        self._boundary_reopen_in_progress = True
        try:
            self.page.reload(wait_until="domcontentloaded", timeout=30000)
        finally:
            self._boundary_reopen_in_progress = False
        self.page.wait_for_timeout(900)
        validate_runner_url(self.page.url)
        after = urlparse(self.page.url)
        plot_id_after = _runner_plot_route_id(self.page.url)
        if (after.netloc.casefold() != before.netloc.casefold() or
                after.path.casefold().rstrip("/") != route or
                plot_id_after != plot_id_before):
            raise RuntimeError("AKKPS did not reopen the same Plot record; persistence remains unverified.")
        evidence = self.verify_map_boundary_layers()
        map_count = len(evidence.get("maps", []))
        layer_evidence = evidence.get("layer_evidence", {})
        visible_hints = sum(int(value or 0) for value in layer_evidence.values())
        after_signature, after_path_count = self._visible_polygon_render_fingerprint()
        before_signature = self._boundary_pre_save_signature
        fingerprint_matches = bool(self._boundary_pre_save_plot_id == plot_id_before and before_signature and after_signature and before_signature == after_signature)
        self._boundary_pre_save_signature = None
        self._boundary_pre_save_plot_id = None
        self._pending_boundary_reopen = None
        return {
            "reopened": True, "same_plot_route": True, "plot_id": plot_id_before,
            "record_id": record_id, "map_count_after_reload": map_count,
            "visible_vector_layer_hints_after_reload": visible_hints,
            "post_reload_polygon_path_count": after_path_count,
            "rendered_polygon_fingerprint_matches": fingerprint_matches,
            # Fingerprints are non-reversible hashes of visible SVG geometry, not coordinates.
            # They bind this observation to the exact same Plot route but do not prove server persistence.
            "before_fingerprint": before_signature or "",
            "after_fingerprint": after_signature or "",
            "target_application": f"{urlparse(self.page.url).scheme}://{urlparse(self.page.url).netloc}{urlparse(self.page.url).path}",
            "target_window": str(self.page.title() or "")[:240],
            "polygon_persistence_verified": False,
            "outcome": "rendered_geometry_matches_before_and_after_reload" if fingerprint_matches else ("reopened_but_rendered_geometry_did_not_match" if before_signature else "reopened_but_no_comparable_polygon_fingerprint"),
            "note": "A matching pre-save/post-reload SVG fingerprint is supporting visual evidence only. It does not independently bind the rendered polygon to this Record ID; verify the Plot boundary in AKKPS before treating persistence as complete."
        }

    def inspect_map_boundary(self):
        """Inspect visible map/drawing controls without reading coordinates or changing geometry."""
        validate_runner_url(self.page.url)
        data = self.page.evaluate("""() => {
          const visible = e => !!(e && (e.offsetWidth || e.offsetHeight || e.getClientRects().length));
          const clean = e => (e.innerText || e.getAttribute('aria-label') || e.getAttribute('title') || '')
            .replace(/\s+/g, ' ').trim().slice(0, 100);
          const mapSelector = '.leaflet-container, .mapboxgl-map, .ol-viewport, .gm-style, ' +
            '[data-testid*="map" i], [role=application][aria-label*=map i], [aria-label*=map i]';
          const candidates = [...document.querySelectorAll(mapSelector)].filter(visible);
          const engineRoots = candidates.filter(e =>
            e.classList.contains('leaflet-container') || e.classList.contains('mapboxgl-map') ||
            e.classList.contains('ol-viewport') || e.classList.contains('gm-style'));
          const preferred = engineRoots.length ? engineRoots : candidates;
          const roots = preferred.filter(e => !preferred.some(other => other !== e && other.contains(e)));
          const maps = roots.slice(0, 12).map(e => ({
            kind: e.classList.contains('leaflet-container') ? 'leaflet' :
              e.classList.contains('mapboxgl-map') ? 'mapbox-gl' :
              e.classList.contains('ol-viewport') ? 'openlayers' :
              e.classList.contains('gm-style') ? 'google-maps' : 'labelled-map',
            label: clean(e), width: Math.round(e.getBoundingClientRect().width),
            height: Math.round(e.getBoundingClientRect().height)
          }));
          const mapRoot = roots.length === 1 ? roots[0] : null;
          // Map drawing toolbars are commonly siblings of the canvas; keep inspection bounded.
          const mapScope = mapRoot ? (mapRoot.parentElement || mapRoot) : null;
          const controls = mapScope ? [...mapScope.querySelectorAll('button,[role=button],a')].filter(visible)
            .map(clean).filter(x => /(polygon|boundary|draw|vertex|point|clear|undo|save|upload|kml|सीमा|बहुभुज|नक्शा|मानचित्र)/i.test(x))
            .slice(0, 60) : [];
          const uploads = [...document.querySelectorAll('input[type=file]')].slice(0, 20).map(e => ({
            label: [...(e.labels || [])].map(x => clean(x)).filter(Boolean).join(' / ') ||
              e.getAttribute('aria-label') || e.name || e.id || 'unlabelled file input',
            accept: e.accept || '', visible: visible(e)
          }));
          // Prefer the unique rendered map root's concrete engine class; bundled map
          // libraries may intentionally hide their globals inside module scope.
          const rootEngine = maps.length === 1 && maps[0].kind !== 'labelled-map' ? maps[0].kind : null;
          const engine = rootEngine || (window.L ? 'leaflet' :
            (window.mapboxgl ? 'mapbox-gl' : (window.google && window.google.maps ? 'google-maps' :
            (window.ol ? 'openlayers' : (window.maplibregl ? 'maplibre' : 'unknown')))));
          const vectorLayerHints = [...document.querySelectorAll(
            '.leaflet-overlay-pane svg path, .ol-overlaycontainer svg path, [data-layer-type*="polygon" i], [data-geometry-type="polygon" i]'
          )].filter(visible).length;
          return {engine, maps, controls, uploads, vectorLayerHints};
        }""")
        return {"page": _safe_runner_location(self.page.url)[1],
                "map_engine": data["engine"], "maps": data["maps"], "boundary_controls": data["controls"],
                "file_inputs": data.get("uploads", []), "visible_vector_layer_hints": data.get("vectorLayerHints", 0),
                "geometry_changed": False, "submitted": False,
                "note": "No coordinates or farmer records were read. KML may be attached to an exact visible Plot boundary field; portal drawing/save still requires live page verification."}

    def activate_map_tool(self, tool: str, exact_button_label: str):
        """Arm one exact visible AKKPS map Draw/Edit tool; the user places/moves vertices manually."""
        tool_key = " ".join(str(tool or "").casefold().split())
        if tool_key not in {"draw", "edit"}:
            raise ValueError("Map tool must be draw or edit.")
        label = " ".join(str(exact_button_label or "").split())
        if (not label or len(label) > 100 or SENSITIVE_LABEL.search(label) or
                re.search(r"(save|upload|submit|delete|remove|clear|cancel|reset|जमा|सबमिट|हटाएं|मिटाएं|साफ)", label, re.I) or
                not re.search(r"(draw|polygon|edit|vertex|boundary|geometry|point|बहुभुज|सीमा|बिंदु|रेखा|नक्शा|मानचित्र|संपादित)", label, re.I)):
            raise ValueError("Provide an exact Draw/Edit/Polygon/Boundary control label; Save, Upload, Clear and Submit controls are blocked.")
        validate_runner_url(self.page.url)
        route = urlparse(self.page.url).path.casefold().rstrip("/")
        if not (route == "/runner/plots" or route.startswith("/runner/plots/")):
            raise RuntimeError("Live map editing is available only in the AKKPS Runner Plots workflow.")
        map_candidates = self.page.locator(
            ".leaflet-container, .mapboxgl-map, .ol-viewport, .gm-style, "
            "[data-testid*='map' i], [role=application][aria-label*='map' i], [aria-label*='map' i]"
        )
        root_indices = map_candidates.evaluate_all("""items => {
          const visible = e => !!(e && e.getClientRects().length &&
            getComputedStyle(e).display !== 'none' && getComputedStyle(e).visibility !== 'hidden');
          const entries = items.map((e, i) => ({e, i})).filter(x => visible(x.e));
          const engine = entries.filter(({e}) =>
            e.classList.contains('leaflet-container') || e.classList.contains('mapboxgl-map') ||
            e.classList.contains('ol-viewport') || e.classList.contains('gm-style'));
          const preferred = engine.length ? engine : entries;
          return preferred.filter(({e}) =>
            !preferred.some(({e: other}) => other !== e && other.contains(e))
          ).map(x => x.i);
        }""")
        if len(root_indices) != 1:
            raise RuntimeError(
                f"Expected one visible AKKPS Plot map container; found {len(root_indices)}. "
                "Inspect the authenticated page before choosing a map target."
            )
        # Only controls inside the unique map root are eligible. Page-level Edit/Save
        # controls are never mistaken for map tools.
        map_locator = map_candidates.nth(root_indices[0])
        # Drawing toolbars often sit beside the canvas; never search page-level controls.
        map_scope = map_locator.locator("xpath=..")
        controls = map_scope.locator("button,[role=button],a[title],a[aria-label]")
        matches = controls.evaluate_all("""(items, wanted) => items.map((e, i) => ({
          i, label: String(e.innerText || e.getAttribute('aria-label') ||
            e.getAttribute('title') || '').replace(/\s+/g, ' ').trim(),
          visible: !!(e.getClientRects().length && getComputedStyle(e).display !== 'none' &&
            getComputedStyle(e).visibility !== 'hidden'),
          disabled: !!e.disabled
        })).filter(x => x.label === wanted && x.visible && !x.disabled).map(x => x.i)""", label)
        if len(matches) != 1:
            raise RuntimeError("The exact visible map Draw/Edit control is missing, ambiguous or disabled.")
        control = controls.nth(matches[0])
        tag_name = control.evaluate("(e) => e.tagName.toLowerCase()")
        if tag_name == "a":
            href = (control.get_attribute("href") or "").strip().casefold()
            if href not in {"", "#"}:
                raise RuntimeError("A map link that navigates away from the current page cannot be activated as a Draw/Edit tool.")
        if (control.get_attribute("type") or "").casefold() in {"submit", "reset"}:
            raise RuntimeError("A form-submit/reset control cannot be used as a map tool.")
        if _is_explicit_submit_label(label):
            raise RuntimeError("Record Submit controls are never map tools.")
        before = control.evaluate("""e => ({
          pressed: e.getAttribute('aria-pressed'),
          checked: e.getAttribute('aria-checked'),
          className: String(e.className || ''),
          disabled: !!e.disabled
        })""")
        control.click()
        self.page.wait_for_timeout(150)
        after = control.evaluate("""e => ({
          pressed: e.getAttribute('aria-pressed'),
          checked: e.getAttribute('aria-checked'),
          className: String(e.className || ''),
          disabled: !!e.disabled
        })""")
        active = (
            after.get("pressed") == "true" or after.get("checked") == "true" or
            (re.search(r"(active|selected|is-active|is-selected)", after.get("className", ""), re.I)
             and after.get("className") != before.get("className"))
        )
        observation = _visible_state_evidence_observation(
            self.page, before, after,
            "The exact AKKPS map Draw/Edit control exposed an active state." if active
            else "The Draw/Edit control did not expose a verified active state.",
            kind="VISIBLE_STATE_CHANGED"
        ) if active else None
        return {
            "tool": tool_key, "button": label, "button_clicked": True,
            "tool_active_verified": bool(active),
            "manual_map_interaction_required": True,
            "vertex_coordinates_read": False, "geometry_changed_by_automation": False,
            "record_submitted": False,
            "outcome": "armed" if active else "uncertain",
            "evidence_observation": observation,
            "next_step": (
                "The map tool appears active. Place or move vertices manually on the visible AKKPS map, then inspect the polygon."
                if active else
                "The button was clicked, but its active state was not exposed. Check the map manually; do not assume Draw/Edit mode is active."
            )
        }

    def verify_map_boundary_layers(self):
        """Re-inspect map containers and visible vector-layer evidence after user map interaction."""
        result = self.inspect_map_boundary()
        evidence = self.page.evaluate("""() => {
          const visible = e => !!(e && (e.offsetWidth || e.offsetHeight || e.getClientRects().length));
          const selectors = [
            '.leaflet-overlay-pane svg path', '.ol-overlaycontainer svg path',
            '[data-layer-type*="polygon" i]', '[data-geometry-type="polygon" i]'
          ];
          const counts = {};
          for (const selector of selectors) {
            try { counts[selector] = [...document.querySelectorAll(selector)].filter(visible).length; }
            catch (_) { counts[selector] = 0; }
          }
          const status = [...document.querySelectorAll('[role=status],[aria-live],.leaflet-draw-tooltip')]
            .filter(visible).map(e => (e.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 120))
            .filter(Boolean).slice(0, 10);
          return {layerEvidence: counts, status};
        }""")
        return {
            **result,
            "layer_evidence": evidence.get("layerEvidence", {}),
            "map_status_messages": evidence.get("status", []),
            "polygon_persistence_verified": False,
            "note": "Visible layer evidence is not proof of server persistence. Use the portal Save/Upload action separately, then reopen the Plot and inspect again."
        }

    def export_inventory(self, destination: str | Path):
        inventory = self.inventory()
        Path(destination).write_text(
            json.dumps(asdict(inventory), ensure_ascii=False, indent=2), encoding="utf-8"
        )
        return str(destination)
