"""General-purpose visible browser workspace for ordinary HTTPS websites."""
import tkinter as tk
from tkinter import ttk, messagebox
from pathlib import Path
import re
from urllib.parse import urlsplit

try:
    from .browser_session_recovery import BrowserSessionRecovery
except ImportError:
    from browser_session_recovery import BrowserSessionRecovery

try:
    from .website_profiles import WebsiteProfileStore
except ImportError:
    from website_profiles import WebsiteProfileStore

try:
    from .web_page_reader import inspect_page, validate_page_url, resolve_public_ipv4
except ImportError:
    from web_page_reader import inspect_page, validate_page_url, resolve_public_ipv4
try:
    from .universal_command_protocol import BrowserProtocolClient, CommandEvidence, browser_click_postcondition
except ImportError:
    from universal_command_protocol import BrowserProtocolClient, CommandEvidence, browser_click_postcondition

_SENSITIVE = re.compile(
    r"(?i)\b(password|otp|captcha|payment|checkout|delete|remove|publish|post|deploy|merge|transfer|"
    r"send|submit|purchase|buy|approve|reject|confirm|share|forward|follow|unfollow|comment|like|"
    r"invite|revoke|archive|refund|cancel|subscribe|unsubscribe|order|save|create|add|edit|update|"
    r"login|log in|sign in|place order|continue|next|ok|yes|done|finish|apply|complete|activate|enable|disable)\b|पासवर्ड|ओटीपी|कैप्चा|भुगतान|हटाएं|हटाओ|डिलीट|प्रकाशित|"
    r"डिप्लॉय|मर्ज|भेजो|भेजें|सबमिट|खरीद|अनुमति दें|स्वीकार|अस्वीकार|पुष्टि|शेयर|साझा|फॉलो|"
    r"अनफॉलो|कमेंट|टिप्पणी|लाइक|बनाएं|जोड़ें|संपादित|अपडेट|जारी रखें|अगला|ठीक है|हाँ|पूरा करें|लागू करें|सक्रिय|बंद करें"
)


_BLOCKED_GENERIC_CLICK = re.compile(
    r"(?i)\b(password|passcode|otp|captcha|payment|pay now|checkout|delete|remove|"
    r"publish|post|deploy|merge|transfer|send|submit|purchase|buy|approve|reject|"
    r"share|forward|follow|unfollow|comment|like|invite|revoke|archive|refund|"
    r"cancel|subscribe|unsubscribe|place order|sign in|log in|login|authenticate|"
    r"confirm purchase|confirm payment)\b|पासवर्ड|ओटीपी|कैप्चा|भुगतान|हटाएं|हटाओ|डिलीट|"
    r"प्रकाशित|डिप्लॉय|मर्ज|भेजो|भेजें|सबमिट|खरीद|भुगतान करें|शेयर|साझा|फॉलो|"
    r"अनफॉलो|कमेंट|टिप्पणी|लाइक|निमंत्रण|रद्द|रिफंड|ऑर्डर करें|जारी रखें|लॉग.?इन|साइन.?इन"
)


def sha256_file(path):
    import hashlib
    digest = hashlib.sha256()
    with Path(path).open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def safe_download_filename(name):
    """Accept a single non-executable filename; never honor a website-supplied path."""
    if not isinstance(name, str) or not 1 <= len(name) <= 180:
        raise ValueError("The website supplied an invalid or overly long download filename.")
    if name in {".", ".."} or name != name.rstrip(" .") or any(char in name for char in ("/", chr(92), ":")):
        raise ValueError("Path components and trailing dot/space tricks are not accepted in a website download filename.")
    if any(
        ord(char) < 32 or ord(char) == 127 or ord(char) in set(range(0x202A, 0x202F)) | set(range(0x2066, 0x206A))
        for char in name
    ):
        raise ValueError("Control and bidirectional override characters are not accepted in a download filename.")
    blocked = {
        ".exe", ".msi", ".msp", ".msix", ".appx", ".bat", ".cmd", ".ps1", ".psm1",
        ".psd1", ".vbs", ".vbe", ".js", ".jse", ".wsf", ".wsh", ".scr", ".com",
        ".dll", ".sys", ".drv", ".ocx", ".cpl", ".jar", ".class", ".apk", ".aab",
        ".dex", ".dmg", ".pkg", ".app", ".deb", ".rpm", ".run", ".bin", ".so",
        ".dylib", ".sh", ".bash", ".zsh", ".fish", ".command", ".py", ".pyc",
        ".rb", ".pl", ".php", ".hta", ".reg", ".lnk", ".url", ".desktop"
    }
    if Path(name).suffix.casefold() in blocked:
        raise ValueError("Executable or installable downloads are blocked in the browser workspace.")
    return name


def is_safe_click_label(label):
    """Allow routine navigation/settings only; high-impact actions use a dedicated flow."""
    return (
        isinstance(label, str)
        and label == label.strip()
        and 0 < len(label) <= 120
        and not any(ord(char) < 32 or ord(char) == 127 or ord(char) in {0x200B, 0x200C, 0x200D, 0xFEFF} for char in label)
        and not _BLOCKED_GENERIC_CLICK.search(label)
    )


class GeneralBrowserWindow:
    def __init__(self, parent, initial_url="https://github.com", close_parent_on_exit=False):
        self.parent = parent
        self.close_parent_on_exit = close_parent_on_exit
        self.initial_url = initial_url
        self.window = tk.Toplevel(parent)
        self.window.title("Shraddha AI • Website Workspace")
        self.window.geometry("920x700")
        self.window.minsize(680, 480)
        self.context = None
        self.page = None
        self.last_error = ""
        self._pinned_host = None
        self._pinned_port = None
        self._pinned_ip = None
        self._recovery_listener_page = None
        try:
            self.recovery = BrowserSessionRecovery()
            self.recovery_error = ""
        except Exception as recovery_error:
            self.recovery = None
            self.recovery_error = str(recovery_error)[:240]
        try:
            self.website_profiles = WebsiteProfileStore()
            self.website_profile_error = ""
        except Exception as profile_error:
            self.website_profiles = None
            self.website_profile_error = str(profile_error)[:240]
        self.command_protocol = BrowserProtocolClient()
        self._build()
        self.window.protocol("WM_DELETE_WINDOW", self.close)
        if not self.open_page(show_errors=False):
            error = self.last_error or "The browser did not confirm navigation."
            self.close()
            raise RuntimeError(error)

    def _build(self):
        root = ttk.Frame(self.window, padding=12)
        root.pack(fill="both", expand=True)
        ttk.Label(root, text="WEBSITE WORKSPACE", font=("Segoe UI", 14, "bold")).pack(anchor="w")
        ttk.Label(root, text="GitHub • Vercel • dashboards • other HTTPS websites").pack(anchor="w", pady=(2, 8))
        row = ttk.Frame(root)
        row.pack(fill="x")
        self.url = tk.StringVar(value=self.initial_url)
        ttk.Entry(row, textvariable=self.url).pack(side="left", fill="x", expand=True)
        ttk.Button(row, text="Open website", command=self.open_page).pack(side="left", padx=(6, 0))
        ttk.Button(row, text="Restore previous safe page", command=self.restore_previous_page).pack(side="left", padx=(6, 0))
        profile_row = ttk.Frame(root)
        profile_row.pack(fill="x", pady=(6, 0))
        ttk.Label(profile_row, text="Website profiles:").pack(side="left")
        self.website_profile_name = tk.StringVar(value="")
        self.website_profile_combo = ttk.Combobox(
            profile_row, textvariable=self.website_profile_name, state="readonly", width=28
        )
        self.website_profile_combo.pack(side="left", padx=6)
        ttk.Button(profile_row, text="Open profile", command=self.open_website_profile).pack(side="left")
        ttk.Button(profile_row, text="Save current", command=self.save_website_profile).pack(side="left", padx=6)
        ttk.Button(profile_row, text="Remove", command=self.remove_website_profile).pack(side="left")
        self._refresh_website_profiles()
        controls = ttk.Frame(root)
        controls.pack(fill="x", pady=8)
        ttk.Button(controls, text="Read current page", command=self.inspect).pack(side="left")
        ttk.Button(controls, text="Click exact button/link", command=self.click_target).pack(side="left", padx=6)
        ttk.Button(controls, text="Fill exact text field", command=self.fill_target).pack(side="left")
        ttk.Button(controls, text="Run natural-language command", command=self.run_universal_command).pack(side="left", padx=6)
        ttk.Button(controls, text="Supported actions", command=self.show_capabilities).pack(side="left", padx=6)
        ttk.Button(controls, text="Set dropdown / checkbox / radio", command=self.set_choice_target).pack(side="left", padx=6)
        ttk.Button(controls, text="Set custom ARIA choice", command=self.set_aria_choice_target).pack(side="left")
        ttk.Button(controls, text="Upload user-selected file", command=self.upload_target_file).pack(side="left")
        ttk.Button(controls, text="Upload multiple files", command=self.upload_multiple_target_files).pack(side="left", padx=6)
        ttk.Button(controls, text="Download exact website file", command=self.download_target_file).pack(side="left", padx=6)
        ttk.Button(controls, text="Enter password locally (masked)", command=self.enter_password_locally).pack(side="left")
        ttk.Button(controls, text="Enter one-time code locally (masked)", command=self.enter_one_time_code_locally).pack(side="left", padx=6)
        ttk.Button(controls, text="Close browser", command=self.close_browser).pack(side="left", padx=6)
        ttk.Label(root, text="Sign in manually in the browser. Shraddha AI does not read passwords, OTPs, cookies or form values.").pack(anchor="w", pady=(0, 6))
        self.output = tk.Text(root, wrap="word", height=28)
        self.output.pack(fill="both", expand=True)
        self.output.insert("end", "Open a public HTTPS website. Page reading is read-only. Every click requires confirmation.\n")
        self.output.configure(state="disabled")

    def _refresh_website_profiles(self):
        if not hasattr(self, "website_profile_combo"):
            return
        if self.website_profiles is None:
            self.website_profile_combo.configure(values=())
            self.website_profile_name.set("")
            return
        try:
            names = [profile["name"] for profile in self.website_profiles.all()]
            self.website_profile_combo.configure(values=names)
            if self.website_profile_name.get() not in names:
                self.website_profile_name.set(names[0] if names else "")
        except Exception as exc:
            self.website_profile_error = str(exc)[:240]
            self.website_profile_combo.configure(values=())
            self.website_profile_name.set("")

    def save_website_profile(self):
        try:
            if self.website_profiles is None:
                raise RuntimeError("Website profiles are unavailable: " + (self.website_profile_error or "secure storage unavailable"))
            if self.page is None:
                raise RuntimeError("Open a website before saving its profile.")
            from tkinter import simpledialog
            name = simpledialog.askstring(
                "Save website profile",
                "Give this HTTPS website a profile name:",
                parent=self.window,
            )
            if not name:
                return
            if not self.website_profiles.save(name, self.page.url):
                raise ValueError("Profile name or current URL is unsafe, or the 30-profile limit was reached.")
            self._refresh_website_profiles()
            self.website_profile_name.set(name.strip())
            messagebox.showinfo(
                "Website profile saved",
                "Saved only the profile name and safe HTTPS path. Query strings, fragments, passwords and form values are not stored.",
                parent=self.window,
            )
        except Exception as exc:
            messagebox.showerror("Website profile could not be saved", str(exc)[:500], parent=self.window)

    def open_website_profile(self):
        try:
            if self.website_profiles is None:
                raise RuntimeError("Website profiles are unavailable: " + (self.website_profile_error or "secure storage unavailable"))
            name = self.website_profile_name.get().strip()
            profile = self.website_profiles.get(name)
            if profile is None:
                raise LookupError("Choose a saved website profile first.")
            if not messagebox.askyesno(
                "Open website profile",
                "Switch the visible browser to this saved HTTPS website?\n\n" + profile["url"] +
                "\n\nThe browser will not restore query strings, fragments or form values.",
                parent=self.window,
            ):
                return
            self.url.set(profile["url"])
            self.open_page(show_errors=True)
        except Exception as exc:
            messagebox.showerror("Website profile could not be opened", str(exc)[:500], parent=self.window)

    def remove_website_profile(self):
        try:
            if self.website_profiles is None:
                raise RuntimeError("Website profiles are unavailable: " + (self.website_profile_error or "secure storage unavailable"))
            name = self.website_profile_name.get().strip()
            if not name:
                return
            if not messagebox.askyesno(
                "Remove website profile",
                "Remove the saved profile name and safe URL? This does not clear browser cookies or sign you out.",
                parent=self.window,
            ):
                return
            if not self.website_profiles.remove(name):
                raise LookupError("The selected website profile no longer exists.")
            self._refresh_website_profiles()
        except Exception as exc:
            messagebox.showerror("Website profile could not be removed", str(exc)[:500], parent=self.window)

    def _show(self, value):
        self.output.configure(state="normal")
        self.output.delete("1.0", "end")
        self.output.insert("end", str(value)[:18000])
        self.output.configure(state="disabled")

    def _guard_request(self, route, request):
        try:
            parsed = validate_page_url(request.url, resolve_host=False)
            # Only the origin pinned when this browser context was created is
            # allowed. Cross-origin redirects/resources are blocked rather than
            # performing fresh DNS lookups that could be rebound.
            if (parsed.hostname.casefold() != self._pinned_host or
                    (parsed.port or 443) != self._pinned_port):
                raise ValueError("Cross-origin browser requests are blocked.")
        except Exception:
            route.abort()
            return
        route.continue_()

    def open_page(self, show_errors=True):
        try:
            target = self.url.get().strip()
            parsed_target = validate_page_url(target, resolve_host=False)
            pinned_host = parsed_target.hostname.casefold()
            pinned_port = parsed_target.port or 443
            pinned_ip = resolve_public_ipv4(pinned_host, pinned_port)
            from playwright.sync_api import sync_playwright
            if not hasattr(self, "_playwright"):
                self._playwright = sync_playwright().start()
            if (self.context is not None and
                    (self._pinned_host != pinned_host or self._pinned_port != pinned_port or
                     self._pinned_ip != pinned_ip)):
                self.close_browser()
            if self.context is None:
                profile = Path.home() / "AppData" / "Local" / "ShraddhaAI" / "GeneralBrowserProfile"
                profile.mkdir(parents=True, exist_ok=True)
                self.context = self._playwright.chromium.launch_persistent_context(
                    user_data_dir=str(profile), channel="msedge", headless=False,
                    # Routing and DNS pinning are security boundaries: prevent
                    # service workers and system proxies from bypassing them.
                    service_workers="block",
                    args=[
                        "--disable-features=msEdgeSidebarV2",
                        "--no-proxy-server",
                        f"--host-resolver-rules=MAP {pinned_host} {pinned_ip}, EXCLUDE localhost"
                    ]
                )
                self._pinned_host, self._pinned_port, self._pinned_ip = pinned_host, pinned_port, pinned_ip
                # Pin Chromium's DNS result and allow only this exact origin.
                self.context.route("**/*", self._guard_request)
                self.page = self.context.pages[0] if self.context.pages else self.context.new_page()
            if self._recovery_listener_page is not self.page:
                self.page.on("framenavigated", self._record_page_navigation)
                self._recovery_listener_page = self.page
            self.page.goto(target, wait_until="domcontentloaded", timeout=45000)
            validate_page_url(self.page.url, resolve_host=False)
            if self.recovery is not None:
                self.recovery.record(self.page.url)
            self.last_error = ""
            self._show("Opened: " + self.page.url + "\nSign in manually if needed, then choose Read current page.")
            return True
        except Exception as exc:
            self.last_error = str(exc)[:500]
            if show_errors:
                messagebox.showerror("Website could not be opened", self.last_error, parent=self.window)
            return False

    def _record_page_navigation(self, frame):
        """Persist only safe HTTPS paths; never persist page contents or query state."""
        try:
            if self.page is None or frame != self.page.main_frame or self.recovery is None:
                return
            self.recovery.record(frame.url)
        except Exception:
            # Navigation continues even if optional recovery storage is unavailable.
            return

    def restore_previous_page(self):
        """Restore a previously visited safe path after explicit local confirmation."""
        try:
            if self.recovery is None:
                raise RuntimeError("Safe browser recovery is unavailable: " + (self.recovery_error or "storage unavailable"))
            current = self.page.url if self.page is not None else self.url.get().strip()
            target = self.recovery.previous_page(current)
            if not target:
                self._show("No previous safe page is available. Query strings, fragments and sensitive routes are intentionally not saved.")
                return
            if not messagebox.askyesno(
                "Restore previous safe page",
                "Reopen this previously visited HTTPS page?\n\n" + target +
                "\n\nAuthentication, cookies and form values are not restored.",
                parent=self.window
            ):
                return
            self.url.set(target)
            if self.open_page(show_errors=True):
                self._show("Restored previous safe page:\n" + self.page.url +
                           "\n\nSign in manually if needed. Cookies and form values were not restored.")
        except Exception as exc:
            messagebox.showerror("Browser recovery failed", str(exc)[:500], parent=self.window)

    def inspect(self):
        try:
            if self.page is None:
                raise RuntimeError("Open a website first.")
            data = inspect_page(self.page)
            lines = [data["title"], data["url"], "", "HEADINGS"]
            lines.extend("• " + item for item in data["headings"])
            lines.extend(["", "VISIBLE PAGE TEXT", data["text"], "", "SAFE LINKS"])
            lines.extend(f'• {item["text"]} — {item["url"]}' for item in data["links"])
            lines.extend(["", "VISIBLE CONTROLS"])
            lines.extend(f'• {item["type"]}: {item["label"]}' for item in data["controls"])
            lines.extend(["", data["notice"]])
            self._show("\n".join(lines))
        except Exception as exc:
            messagebox.showerror("Page reading failed", str(exc)[:500], parent=self.window)

    def read_current_page(self):
        if self.page is None:
            return "No active browser page. Open a website first."
        data = inspect_page(self.page)
        summary = {
            "title": data["title"],
            "url": data["url"],
            "headings": data["headings"],
            "visible_text": data["text"],
            "links": data["links"],
            "controls": data["controls"],
            "notice": data["notice"],
        }
        self._show("\n".join([
            summary["title"], summary["url"], "", "HEADINGS",
            *["• " + item for item in summary["headings"]],
            "", "VISIBLE PAGE TEXT", summary["visible_text"],
            "", "SAFE LINKS",
            *[f'{item["text"]} — {item["url"]}' for item in summary["links"]],
            "", summary["notice"]
        ]))
        import json
        return json.dumps(summary, ensure_ascii=False)[:12000]

    def click_target(self):
        """Run one safe browser click through the shared, evidence-gated protocol."""
        try:
            if self.page is None:
                raise RuntimeError("Open a website first.")
            from tkinter import simpledialog
            import uuid
            import time
            import json
            label = simpledialog.askstring("Exact visible control", "Enter the exact button or link text:", parent=self.window)
            if not label:
                return
            if not is_safe_click_label(label):
                raise ValueError("Sensitive or high-impact control labels are blocked in this generic click flow.")
            matches = self.page.get_by_role("button", name=label, exact=True)
            count = matches.count()
            role = "button"
            if count == 0:
                matches = self.page.get_by_role("link", name=label, exact=True)
                role = "link"
                count = matches.count()
                if count != 1:
                    raise RuntimeError("The exact label must match exactly one visible button or link.")
            if not matches.first.is_visible() or not matches.first.is_enabled():
                raise RuntimeError("The exact control is hidden or disabled.")
            if not messagebox.askyesno("Confirm website action", f'Click this exact {role}?\n\n{label}\n\nReview the page before confirming.', parent=self.window):
                return

            before_url = self.page.url
            before_pressed = None
            if role == "button":
                before_pressed = matches.first.get_attribute("aria-pressed")
            link_target = matches.first.get_attribute("href") if role == "link" else None
            command_id = "browser_" + uuid.uuid4().hex
            request = {
                "protocolVersion": 1,
                "commandId": command_id,
                "idempotencyKey": command_id,
                "target": before_url,
                "action": "CLICK",
                "payload": label,
                "requiresUserConfirmation": True,
            }

            def dispatch(_request):
                matches.click(timeout=10000)
                return True

            def verify(_request):
                self.page.wait_for_timeout(700)
                after_url = self.page.url
                after_pressed = matches.first.get_attribute("aria-pressed") if role == "button" else None
                condition = browser_click_postcondition(
                    role, before_url, after_url, before_pressed, after_pressed
                )
                if condition is None:
                    return ()
                parsed = urlsplit(after_url)
                return (CommandEvidence(
                    source="fresh_browser_dom_snapshot",
                    observedAtEpochMs=int(time.time() * 1000),
                    packageOrOrigin=(parsed.scheme + "://" + (parsed.netloc or ""))[:512],
                    postcondition=condition,
                    matched=True,
                ),)

            response = self.command_protocol.execute(
                request, dispatch, verify, user_confirmed=True
            )
            self._show(json.dumps(response.to_wire(), ensure_ascii=False, indent=2))
        except Exception as exc:
            messagebox.showerror("Website action blocked/failed", str(exc)[:500], parent=self.window)

    def fill_target(self):
        """Collect a user-selected label/value locally, then require a separate confirmation."""
        try:
            if self.page is None:
                raise RuntimeError("Open a website first.")
            from tkinter import simpledialog
            label = simpledialog.askstring(
                "Fill exact text field",
                "Enter the exact accessible field label (not a password/OTP field):",
                parent=self.window
            )
            if label is None:
                return
            value = simpledialog.askstring(
                "Fill exact text field",
                "Enter the exact text to place in that field:",
                parent=self.window
            )
            if value is None:
                return
            result = self.fill_exact_text_field(label, value)
            self._show(result + "\nReview the website. The app did not click Submit; check the website for automatic reactions.")
        except Exception as exc:
            messagebox.showerror("Field entry blocked/failed", str(exc)[:500], parent=self.window)

    def set_choice_target(self):
        """Change one native select/checkbox/radio control; never submit its form."""
        try:
            if self.page is None:
                raise RuntimeError("Open a website first.")
            from tkinter import simpledialog
            label = simpledialog.askstring(
                "Exact form control", "Enter the exact visible dropdown / checkbox / radio label:",
                parent=self.window
            )
            if not label:
                return
            kind = simpledialog.askstring(
                "Control type", "Enter exactly: dropdown, checkbox, or radio",
                parent=self.window
            )
            if kind is None:
                return
            kind = kind.strip().casefold()
            if kind not in {"dropdown", "checkbox", "radio"}:
                raise ValueError("Only native dropdown, checkbox and radio controls are supported.")
            choice = simpledialog.askstring(
                "Desired state",
                "Enter the exact visible dropdown option, or check / uncheck for a checkbox, or select for a radio:",
                parent=self.window
            )
            if choice is None:
                return
            result = self.set_native_choice_control(label, kind, choice)
            self._show(result + "\nThe app did not click Submit; the website may react or auto-submit.")
        except Exception as exc:
            messagebox.showerror("Form control blocked/failed", str(exc)[:500], parent=self.window)

    def resolve_password_field(self, label):
        """Resolve one exact, visible native password input; never fall back to text fields."""
        if self.page is None:
            raise RuntimeError("Open a website first.")
        wanted = " ".join(str(label).casefold().split())
        if not wanted or len(wanted) > 120 or any(ord(char) < 32 or ord(char) == 127 or ord(char) in {0x200B, 0x200C, 0x200D, 0xFEFF} for char in str(label)):
            raise ValueError("A short exact password-field label is required.")
        candidates = self.page.locator('input[type="password"]')
        if candidates.count() > 50:
            raise RuntimeError("Too many password fields are present; narrow the target.")
        matches = []
        for index in range(candidates.count()):
            field = candidates.nth(index)
            if not field.is_visible() or not field.is_enabled():
                continue
            metadata = field.evaluate("""el => {
              const norm = value => String(value || '').replace(/\\s+/g, ' ').trim();
              const labels = el.labels ? [...el.labels].filter(item =>
                item.offsetWidth || item.offsetHeight || item.getClientRects().length
              ).map(item => norm(item.innerText || item.textContent)) : [];
              const labelledBy = (el.getAttribute('aria-labelledby') || '').split(/\\s+/)
                .filter(Boolean).map(id => document.getElementById(id))
                .filter(Boolean).map(item => norm(item.innerText || item.textContent));
              return {labels, labelledBy, ariaLabel: norm(el.getAttribute('aria-label'))};
            }""")
            names = [
                *metadata["labels"], *metadata["labelledBy"], metadata["ariaLabel"]
            ]
            if wanted in [" ".join(str(item).casefold().split()) for item in names if item]:
                matches.append(field)
        if len(matches) != 1:
            raise RuntimeError("The password label must match exactly one visible, enabled password input.")
        return matches[0]

    def enter_password_locally(self):
        """Get a masked secret from the local PC user and fill only a password input."""
        secret = None
        try:
            if self.page is None:
                raise RuntimeError("Open a website first.")
            from tkinter import simpledialog
            label = simpledialog.askstring(
                "Exact password field", "Enter the exact visible password-field label:",
                parent=self.window
            )
            if not label:
                return
            field = self.resolve_password_field(label)
            origin = urlsplit(self.page.url)
            if not messagebox.askyesno(
                "Confirm local password entry",
                f"Fill the password field '{label}' on {origin.scheme}://{origin.netloc}?\n\nThe secret will be requested in a masked local dialog, sent directly to this page field, and never sent to the AI, copied to the clipboard, or written to the action journal. The app will not click Submit; a website may still auto-submit on field change.",
                parent=self.window
            ):
                raise RuntimeError("Password entry cancelled by the PC user.")
            secret = simpledialog.askstring(
                "Enter password locally",
                "Type the secret here. It is not sent to SHRADDHA AI. The app will not click Submit; some websites auto-submit immediately after a one-time code is entered.",
                show="*",
                parent=self.window
            )
            if secret is None:
                return
            if not secret or len(secret) > 512 or any(ord(char) < 32 for char in secret):
                raise ValueError("Password must be non-empty, at most 512 characters and contain no control characters.")
            field.fill(secret, timeout=10000)
            verified = field.evaluate("el => el.type === 'password' && el.value.length > 0")
            if not verified:
                raise RuntimeError("Password-field state could not be verified; the app did not click Submit; check the page manually.")
            self._show("Password entered locally into the exact password field. It was not read back, logged or copied; the app did not click Submit.")
        except Exception as exc:
            messagebox.showerror("Local password entry blocked/failed", "No password was submitted. Check the exact visible password field and try again.", parent=self.window)
        finally:
            secret = None

    def resolve_one_time_code_field(self, label):
        """Resolve one exact visible input explicitly marked by the page as one-time-code."""
        if self.page is None:
            raise RuntimeError("Open a website first.")
        wanted = " ".join(str(label).casefold().split())
        if not wanted or len(wanted) > 120 or any(ord(char) < 32 or ord(char) == 127 or ord(char) in {0x200B, 0x200C, 0x200D, 0xFEFF} for char in str(label)):
            raise ValueError("A short exact one-time-code field label is required.")
        candidates = self.page.locator('input[autocomplete="one-time-code"]')
        if candidates.count() > 20:
            raise RuntimeError("Too many one-time-code fields are present; narrow the target.")
        matches = []
        for index in range(candidates.count()):
            field = candidates.nth(index)
            if not field.is_visible() or not field.is_enabled():
                continue
            metadata = field.evaluate("""el => {
              const norm = value => String(value || '').replace(/\\s+/g, ' ').trim();
              const labels = el.labels ? [...el.labels].filter(item =>
                item.offsetWidth || item.offsetHeight || item.getClientRects().length
              ).map(item => norm(item.innerText || item.textContent)) : [];
              const labelledBy = (el.getAttribute('aria-labelledby') || '').split(/\\s+/)
                .filter(Boolean).map(id => document.getElementById(id))
                .filter(Boolean).map(item => norm(item.innerText || item.textContent));
              return {labels, labelledBy, ariaLabel: norm(el.getAttribute('aria-label'))};
            }""")
            names = [*metadata["labels"], *metadata["labelledBy"], metadata["ariaLabel"]]
            if wanted in [" ".join(str(item).casefold().split()) for item in names if item]:
                matches.append(field)
        if len(matches) != 1:
            raise RuntimeError("The label must match exactly one visible, enabled one-time-code input.")
        return matches[0]

    def enter_one_time_code_locally(self):
        """Enter a one-time code only from a masked local dialog into a declared OTP field."""
        code = None
        try:
            if self.page is None:
                raise RuntimeError("Open a website first.")
            from tkinter import simpledialog
            label = simpledialog.askstring(
                "Exact one-time-code field", "Enter the exact visible one-time-code field label:",
                parent=self.window
            )
            if not label:
                return
            field = self.resolve_one_time_code_field(label)
            origin = urlsplit(self.page.url)
            if not messagebox.askyesno(
                "Confirm local one-time-code entry",
                f"Fill the declared one-time-code field '{label}' on {origin.scheme}://{origin.netloc}?\n\nThe code is requested in a masked local dialog, sent directly to this field, never sent to the AI, clipboard or action journal, and the app will not click Submit; the website may react or auto-submit.",
                parent=self.window
            ):
                raise RuntimeError("One-time-code entry cancelled by the PC user.")
            code = simpledialog.askstring(
                "Enter one-time code locally",
                "Type the code here. It is not sent to SHRADDHA AI. The app will not click Submit; some websites auto-submit on field change.",
                show="*",
                parent=self.window
            )
            if code is None:
                return
            if not code or len(code) > 32 or any(ord(char) < 32 for char in code):
                raise ValueError("One-time code must be non-empty, at most 32 characters and contain no control characters.")
            field.fill(code, timeout=10000)
            verified = field.evaluate("el => el.autocomplete === 'one-time-code' && el.value.length > 0")
            if not verified:
                raise RuntimeError("One-time-code field state could not be verified; the app did not click Submit; check the page manually.")
            self._show("One-time code entered locally into the declared field. It was not read back, logged or copied; the app did not click Submit.")
        except Exception as exc:
            messagebox.showerror("Local one-time-code entry blocked/failed", "No one-time code was submitted. Check the exact declared one-time-code field and try again.", parent=self.window)
        finally:
            code = None

    def download_target_file(self):
        """Download one exact link/button into a user-selected folder without opening it."""
        try:
            if self.page is None:
                raise RuntimeError("Open a website first.")
            from tkinter import filedialog, simpledialog
            label = simpledialog.askstring(
                "Exact download control", "Enter the exact visible download link or button label:",
                parent=self.window
            )
            if not label:
                return
            if not is_safe_click_label(label):
                raise ValueError("Sensitive or high-impact controls are blocked from generic download.")
            folder = filedialog.askdirectory(parent=self.window, title="Choose a download destination folder")
            if not folder:
                return
            from pathlib import Path
            folder_path = Path(folder)
            if any(part.is_symlink() for part in (folder_path, *folder_path.parents)):
                raise ValueError("Symbolic-link download destinations are not accepted.")
            destination = folder_path.resolve(strict=True)
            if not destination.is_dir():
                raise ValueError("Choose an existing local folder, not a symbolic link.")
            matches = self.page.get_by_role("link", name=label, exact=True)
            role = "link"
            if matches.count() == 0:
                matches = self.page.get_by_role("button", name=label, exact=True)
            if matches.count() != 1 or not matches.first.is_visible() or not matches.first.is_enabled():
                raise RuntimeError("The exact visible download control must resolve to one enabled link or button.")
            origin = urlsplit(self.page.url)
            if not messagebox.askyesno(
                "Confirm website download",
                f"Download from {origin.scheme}://{origin.netloc}?\n\nControl: {label}\nDestination: {destination}\n\nThe publisher-supplied filename will be checked. Executable/installable files are blocked. Nothing will be opened or executed.",
                parent=self.window
            ):
                raise RuntimeError("Download cancelled by the PC user.")
            with self.page.expect_download(timeout=45000) as pending:
                matches.first.click(timeout=10000)
            download = pending.value
            filename = safe_download_filename(download.suggested_filename)
            target = destination / filename
            if target.exists() or target.is_symlink():
                download.cancel()
                raise FileExistsError("A file with this name already exists; it will not be overwritten.")
            temporary = download.path()
            if temporary is None:
                raise RuntimeError("The browser did not provide a completed download file.")
            size = Path(temporary).stat().st_size
            if size <= 0 or size > 100 * 1024 * 1024:
                download.cancel()
                raise ValueError("Downloads must be between 1 byte and 100 MB.")
            digest = sha256_file(temporary)
            try:
                download.save_as(str(target))
                if not target.is_file() or target.is_symlink() or target.stat().st_size != size:
                    raise RuntimeError("Download destination size verification failed.")
                final_digest = sha256_file(target)
                if final_digest != digest:
                    raise RuntimeError("Download SHA-256 read-back verification failed.")
            except Exception:
                if target.exists() and not target.is_symlink():
                    target.unlink(missing_ok=True)
                raise
            self._show(
                f"Verified download: {filename}\nSize: {size} bytes\nSHA-256: {digest}\nSaved to: {target}\nThe file was not opened or executed."
            )
        except Exception as exc:
            messagebox.showerror("Website download blocked/failed", str(exc)[:500], parent=self.window)

    def upload_target_file(self):
        """Upload one file explicitly chosen by the local user to one exact page field."""
        try:
            if self.page is None:
                raise RuntimeError("Open a website first.")
            from tkinter import filedialog, simpledialog
            selected = filedialog.askopenfilename(parent=self.window, title="Choose one file to upload")
            if not selected:
                return
            label = simpledialog.askstring(
                "Exact upload field", "Enter the exact visible label for the website file field:",
                parent=self.window
            )
            if not label:
                return
            result = self.upload_user_selected_file(label, selected)
            self._show(result + "\nThe app did not click Submit; the website may react or auto-submit.")
        except Exception as exc:
            messagebox.showerror("File upload blocked/failed", str(exc)[:500], parent=self.window)

    def upload_multiple_target_files(self):
        """Upload a bounded set of explicitly selected files to one exact field."""
        try:
            if self.page is None:
                raise RuntimeError("Open a website first.")
            from tkinter import filedialog, simpledialog
            selected = filedialog.askopenfilenames(parent=self.window, title="Choose files to upload (max 10)")
            if not selected:
                return
            if len(selected) > 10:
                raise ValueError("Select no more than 10 files at once.")
            label = simpledialog.askstring(
                "Exact upload field", "Enter the exact visible label for the website file field:",
                parent=self.window
            )
            if not label:
                return
            result = self.upload_user_selected_files(label, list(selected))
            self._show(result + "\nThe app did not click Submit; the website may react or auto-submit.")
        except Exception as exc:
            messagebox.showerror("Multiple file upload blocked/failed", str(exc)[:500], parent=self.window)

    def upload_user_selected_files(self, label, selected_paths):
        """Validate and disclose every file, then verify the complete file-input selection."""
        import stat
        from pathlib import Path
        if self.page is None:
            raise RuntimeError("Open a website first.")
        if not isinstance(label, str) or not is_safe_click_label(label):
            raise ValueError("Sensitive or high-impact upload field labels are blocked.")
        if not isinstance(selected_paths, (list, tuple)) or not 1 <= len(selected_paths) <= 10:
            raise ValueError("Choose between 1 and 10 files.")
        try:
            from .web_page_reader import _SECRET
        except ImportError:
            from web_page_reader import _SECRET
        resolved_files = []
        total_size = 0
        for raw_path in selected_paths:
            path = Path(raw_path)
            if any(part.is_symlink() for part in (path, *path.parents)):
                raise ValueError("Symbolic-link paths are not accepted for upload.")
            resolved = path.resolve(strict=True)
            info = resolved.stat()
            if not stat.S_ISREG(info.st_mode) or info.st_size <= 0 or info.st_size > 20 * 1024 * 1024:
                raise ValueError("Each selected file must be a regular file between 1 byte and 20 MB.")
            if _SECRET.search(resolved.name):
                raise ValueError("Files with credential-like names are blocked.")
            total_size += info.st_size
            if total_size > 50 * 1024 * 1024:
                raise ValueError("Combined upload size is limited to 50 MB.")
            resolved_files.append((resolved, info.st_size))
        if len({item[0].name.casefold() for item in resolved_files}) != len(resolved_files):
            raise ValueError("Selected files contain duplicate filenames; rename them before upload.")
        field = self.resolve_file_upload_control(label)
        origin = urlsplit(self.page.url)
        manifest = "\\n".join(f"• {path.name} ({size} bytes)" for path, size in resolved_files)
        if not messagebox.askyesno(
            "Confirm multiple external uploads",
            f"Upload these {len(resolved_files)} files to the current website?\\n\\nSite: {origin.scheme}://{origin.netloc}\\nField: {label}\\n{manifest}\\n\\nCombined size: {total_size} bytes. The file contents will be sent to this website. The app will not click Submit; the website may react or auto-submit.",
            parent=getattr(self, "window", None)
        ):
            raise RuntimeError("Multiple file upload cancelled by the PC user.")
        field.set_input_files([str(path) for path, _size in resolved_files], timeout=20000)
        observed = field.evaluate("""el => Array.from(el.files || []).map(file => ({
          name: file.name, size: file.size
        }))""")
        expected = [{"name": path.name, "size": size} for path, size in resolved_files]
        if observed != expected:
            raise RuntimeError("The selected file set could not be verified exactly; the app did not click Submit; inspect the website manually.")
        return f"Verified {len(expected)} selected files in {label} ({total_size} bytes total). The app did not click Submit."

    def resolve_file_upload_control(self, label):
        """Resolve a unique enabled file input by visible associated label metadata."""
        if self.page is None:
            raise RuntimeError("Open a website first.")
        wanted = " ".join(str(label).casefold().split())
        if not wanted or len(wanted) > 120:
            raise ValueError("A short, exact upload field label is required.")
        candidates = self.page.locator('input[type="file"]')
        if candidates.count() > 50:
            raise RuntimeError("Too many file inputs are present; narrow the target.")
        matches = []
        for index in range(candidates.count()):
            candidate = candidates.nth(index)
            if not candidate.is_enabled():
                continue
            metadata = candidate.evaluate("""el => {
              const norm = value => String(value || '').replace(/\\s+/g, ' ').trim();
              const labels = el.labels ? [...el.labels].map(item => ({
                text: norm(item.innerText || item.textContent),
                visible: !!(item.offsetWidth || item.offsetHeight || item.getClientRects().length)
              })) : [];
              const labelledBy = (el.getAttribute('aria-labelledby') || '').split(/\\s+/)
                .filter(Boolean).map(id => document.getElementById(id))
                .filter(Boolean).map(item => norm(item.innerText || item.textContent));
              return {
                labels, labelledBy, ariaLabel: norm(el.getAttribute('aria-label')),
                name: norm(el.getAttribute('name')), id: norm(el.id),
                context: el.parentElement ? norm(el.parentElement.innerText || el.parentElement.textContent).slice(0, 180) : '',
                disabled: !!el.disabled
              };
            }""")
            names = [
                *[item["text"] for item in metadata["labels"]],
                *metadata["labelledBy"], metadata["ariaLabel"], metadata["name"], metadata["id"]
            ]
            if metadata["disabled"] or not any(item["visible"] for item in metadata["labels"]):
                continue
            metadata_text = " ".join(str(item or "") for item in [*names, metadata["context"]])
            try:
                from .web_page_reader import _SECRET
            except ImportError:
                from web_page_reader import _SECRET
            if _SECRET.search(metadata_text):
                continue
            normalized = [" ".join(str(item).casefold().split()) for item in names if item]
            if wanted in normalized:
                matches.append((2, candidate))
            elif any(re.search(r"(?<![\w])" + re.escape(wanted) + r"(?![\w])", name) for name in normalized):
                matches.append((1, candidate))
        exact = [item for score, item in matches if score == 2]
        if exact:
            matches = exact
        elif matches:
            best = max(score for score, _item in matches)
            matches = [item for score, item in matches if score == best]
        if len(matches) != 1:
            raise RuntimeError(
                "The upload field must resolve to exactly one enabled control with a visible label; "
                f"found {len(matches)}."
            )
        return matches[0]

    def upload_user_selected_file(self, label, selected_path):
        """Upload one user-picked regular file after explicit disclosure and exact verification."""
        import stat
        from pathlib import Path
        if not isinstance(label, str) or not is_safe_click_label(label):
            raise ValueError("Sensitive or high-impact upload field labels are blocked.")
        path = Path(selected_path)
        if any(part.is_symlink() for part in (path, *path.parents)):
            raise ValueError("Symbolic-link paths are not accepted for upload.")
        resolved = path.resolve(strict=True)
        info = resolved.stat()
        if not stat.S_ISREG(info.st_mode) or info.st_size <= 0 or info.st_size > 20 * 1024 * 1024:
            raise ValueError("Choose one regular file between 1 byte and 20 MB.")
        try:
            from .web_page_reader import _SECRET
        except ImportError:
            from web_page_reader import _SECRET
        if _SECRET.search(resolved.name):
            raise ValueError("Files with credential-like names are blocked.")
        field = self.resolve_file_upload_control(label)
        origin = urlsplit(self.page.url)
        if not messagebox.askyesno(
            "Confirm external file upload",
            f"Upload this user-selected file to the current website?\n\nSite: {origin.scheme}://{origin.netloc}\nField: {label}\nFile: {resolved.name} ({info.st_size} bytes)\n\nThe file contents will be sent to this website. Review the selected file and destination. The app will not click Submit; the website may react or auto-submit.",
            parent=getattr(self, "window", None)
        ):
            raise RuntimeError("File upload cancelled by the PC user.")
        field.set_input_files(str(resolved), timeout=15000)
        observed = field.evaluate("""el => Array.from(el.files || []).map(file => ({
          name: file.name, size: file.size
        }))""")
        if observed != [{"name": resolved.name, "size": info.st_size}]:
            raise RuntimeError("Selected file was not verified in the exact upload field; the app did not click Submit; check the page manually.")
        return f"Verified file selected for upload: {resolved.name} ({info.st_size} bytes) to {label}. The app did not click Submit; the website may react or auto-submit."

    def set_aria_choice_target(self):
        """Operate one custom ARIA combobox, checkbox or radio by live semantic evidence."""
        try:
            if self.page is None:
                raise RuntimeError("Open a website first.")
            from tkinter import simpledialog
            label = simpledialog.askstring(
                "Custom control label", "Enter the exact visible label of the custom dropdown / checkbox / radio:",
                parent=self.window
            )
            if not label:
                return
            kind = simpledialog.askstring(
                "Custom control type", "Enter exactly: dropdown, checkbox, or radio",
                parent=self.window
            )
            if kind is None:
                return
            kind = kind.strip().casefold()
            if kind not in {"dropdown", "checkbox", "radio"}:
                raise ValueError("Only custom ARIA dropdown, checkbox and radio controls are supported.")
            choice = simpledialog.askstring(
                "Desired option/state",
                "Enter the exact option label, or check / uncheck for checkbox, or select for radio:",
                parent=self.window
            )
            if choice is None:
                return
            result = self.set_aria_choice_control(label, kind, choice)
            self._show(result + "\\nThe app did not click Submit; the website may react or auto-submit.")
        except Exception as exc:
            messagebox.showerror("Custom form control blocked/failed", str(exc)[:500], parent=self.window)

    def set_aria_choice_control(self, label, kind, choice):
        """Resolve one visible custom ARIA widget, confirm locally, then verify fresh state."""
        if self.page is None:
            raise RuntimeError("Open a website first.")
        import re
        try:
            from .web_page_reader import _SECRET
        except ImportError:
            from web_page_reader import _SECRET
        if not isinstance(label, str) or not label.strip() or len(label) > 120 or _SECRET.search(label):
            raise ValueError("A short non-sensitive exact control label is required.")
        if not isinstance(choice, str) or not choice.strip() or len(choice) > 120 or _SECRET.search(choice):
            raise ValueError("A short non-sensitive exact option/state is required.")
        wanted = " ".join(label.casefold().split())
        candidates = self.page.locator({
            "dropdown": '[role="combobox"], [aria-haspopup="listbox"]',
            "checkbox": '[role="checkbox"]',
            "radio": '[role="radio"]'
        }[kind])
        if candidates.count() > 200:
            raise RuntimeError("Too many custom controls are present; narrow the target.")
        matches = []
        for index in range(candidates.count()):
            candidate = candidates.nth(index)
            if not candidate.is_visible() or not candidate.is_enabled():
                continue
            meta = candidate.evaluate("""el => {
              const norm = v => String(v || '').replace(/\\s+/g, ' ').trim();
              const ids = (el.getAttribute('aria-labelledby') || '').split(/\\s+/).filter(Boolean);
              const labelled = ids.map(id => document.getElementById(id)).filter(Boolean)
                .map(node => norm(node.innerText || node.textContent));
              const label = el.closest('label');
              const parent = el.parentElement;
              return {
                name: norm(el.getAttribute('aria-label')),
                labelled, label: label ? norm(label.innerText || label.textContent) : '',
                text: norm(el.innerText || el.textContent).slice(0, 160),
                context: parent ? norm(parent.innerText || parent.textContent).slice(0, 180) : '',
                disabled: el.getAttribute('aria-disabled') === 'true' || !!el.disabled,
                expanded: el.getAttribute('aria-expanded'),
                checked: el.getAttribute('aria-checked')
              };
            }""")
            names = [meta["name"], *meta["labelled"], meta["label"]]
            if meta["disabled"] or _SECRET.search(" ".join([*names, meta["text"], meta["context"]])):
                continue
            normalized = [" ".join(str(item).casefold().split()) for item in names if item]
            if wanted in normalized:
                matches.append((2, candidate, meta))
            elif any(re.search(r"(?<![\\w])" + re.escape(wanted) + r"(?![\\w])", name) for name in normalized):
                matches.append((1, candidate, meta))
            elif meta["context"] and re.search(r"(?<![\\w])" + re.escape(wanted) + r"(?![\\w])", meta["context"].casefold()):
                matches.append((0, candidate, meta))
        exact = [item for item in matches if item[0] == 2]
        if exact:
            matches = exact
        elif matches:
            best = max(item[0] for item in matches)
            matches = [item for item in matches if item[0] == best]
        if len(matches) != 1:
            raise RuntimeError(f"Custom control label must resolve uniquely; found {len(matches)}.")
        _score, field, before = matches[0]
        if kind == "dropdown":
            if not messagebox.askyesno(
                "Confirm custom dropdown",
                f"Open this exact dropdown and select one exact option?\\n\\n{label}\\n{choice}\\n\\nNo Submit button will be clicked.",
                parent=getattr(self, "window", None)
            ):
                raise RuntimeError("Custom dropdown change cancelled by the PC user.")
            field.click(timeout=8000)
            self.page.wait_for_timeout(150)
            options = self.page.locator('[role="option"]:visible')
            if options.count() > 200:
                raise RuntimeError("Too many visible custom options; selection is blocked.")
            exact_options = []
            for index in range(options.count()):
                option = options.nth(index)
                text = " ".join(str(option.inner_text(timeout=2000) or "").split())
                if text.casefold() == choice.strip().casefold() and option.is_enabled():
                    exact_options.append(option)
            if len(exact_options) != 1:
                raise RuntimeError("The requested custom dropdown option is not uniquely visible.")
            exact_options[0].click(timeout=8000)
            self.page.wait_for_timeout(150)
            after = field.evaluate("""el => ({
              value: (el.getAttribute('aria-valuetext') || el.innerText || el.textContent || '').replace(/\\s+/g, ' ').trim(),
              expanded: el.getAttribute('aria-expanded')
            })""")
            if after["value"].casefold() != choice.strip().casefold():
                raise RuntimeError("Custom dropdown selection could not be verified from the live control.")
            return f"Verified custom dropdown: {label} = {after['value']}"
        desired = choice.strip().casefold()
        if (kind == "checkbox" and desired not in {"check", "uncheck"}) or (kind == "radio" and desired != "select"):
            raise ValueError("Checkbox requires check/uncheck; radio requires select.")
        if not messagebox.askyesno(
            "Confirm custom control change",
            f"{'Select' if kind == 'radio' else desired.capitalize()} this exact custom {kind}?\\n\\n{label}",
            parent=getattr(self, "window", None)
        ):
            raise RuntimeError("Custom control change cancelled by the PC user.")
        current = before["checked"] == "true"
        if kind == "radio" and current:
            return f"Already selected and verified: {label}"
        if kind == "checkbox" and current == (desired == "check"):
            return f"Already in requested state and verified: {label} = {desired}"
        field.click(timeout=8000)
        self.page.wait_for_timeout(100)
        after = field.get_attribute("aria-checked")
        expected = "true" if kind == "radio" or desired == "check" else "false"
        if after != expected:
            raise RuntimeError("Custom checkbox/radio state could not be verified from fresh aria-checked state.")
        return f"Verified custom {kind}: {label} = {'selected' if kind == 'radio' else desired}"

    def resolve_semantic_choice_control(self, label, kind):
        """Resolve a unique visible native choice control using non-secret labels only."""
        if self.page is None:
            raise RuntimeError("Open a website first.")
        wanted = " ".join(str(label).casefold().split())
        if not wanted or len(wanted) > 120:
            raise ValueError("A short, exact control label is required.")
        selectors = {
            "dropdown": "select",
            "checkbox": 'input[type="checkbox"]',
            "radio": 'input[type="radio"]'
        }
        candidates = self.page.locator(selectors[kind])
        count = candidates.count()
        if count > 200:
            raise RuntimeError("Too many controls are present; narrow the target.")
        matches = []
        for index in range(count):
            candidate = candidates.nth(index)
            if not candidate.is_visible() or not candidate.is_enabled():
                continue
            metadata = candidate.evaluate("""el => {
              const norm = value => String(value || '').replace(/\\s+/g, ' ').trim();
              const labels = el.labels ? [...el.labels].map(item => norm(item.innerText || item.textContent)) : [];
              const labelledBy = (el.getAttribute('aria-labelledby') || '').split(/\\s+/)
                .filter(Boolean).map(id => document.getElementById(id))
                .filter(Boolean).map(item => norm(item.innerText || item.textContent));
              const fieldset = el.closest('fieldset');
              const legend = fieldset ? norm(fieldset.querySelector('legend')?.innerText) : '';
              const context = legend || (el.parentElement ? norm(el.parentElement.innerText || el.parentElement.textContent).slice(0, 180) : '');
              return {
                labels, labelledBy, ariaLabel: norm(el.getAttribute('aria-label')),
                name: norm(el.getAttribute('name')), id: norm(el.id), context,
                disabled: !!el.disabled, type: (el.getAttribute('type') || el.tagName).toLowerCase()
              };
            }""")
            names = [
                *metadata["labels"], *metadata["labelledBy"], metadata["ariaLabel"],
                metadata["name"], metadata["id"]
            ]
            metadata_text = " ".join(str(item or "") for item in [*names, metadata["context"]])
            try:
                from .web_page_reader import _SECRET
            except ImportError:
                from web_page_reader import _SECRET
            if metadata["disabled"] or _SECRET.search(metadata_text):
                continue
            normalized = [" ".join(str(item).casefold().split()) for item in names if item]
            context = " ".join(str(metadata["context"]).casefold().split())
            if wanted in normalized:
                matches.append((2, candidate))
            elif any(re.search(r"(?<![\w])" + re.escape(wanted) + r"(?![\w])", name) for name in normalized):
                matches.append((1, candidate))
            elif context and re.search(r"(?<![\w])" + re.escape(wanted) + r"(?![\w])", context):
                matches.append((0, candidate))
        exact = [item for score, item in matches if score == 2]
        if exact:
            matches = exact
        elif matches:
            best = max(score for score, _item in matches)
            matches = [item for score, item in matches if score == best]
        if len(matches) != 1:
            raise RuntimeError(
                "The form control label must resolve to exactly one visible, enabled, non-sensitive control; "
                f"found {len(matches)}."
            )
        return matches[0]

    def set_native_choice_control(self, label, kind, choice):
        """Set a native choice control after local confirmation and verify its live state."""
        if not isinstance(label, str) or not is_safe_click_label(label):
            raise ValueError("Sensitive or high-impact form labels are blocked.")
        if not isinstance(choice, str) or not choice.strip() or len(choice) > 120 or any(ord(char) < 32 or ord(char) == 127 or ord(char) in {0x200B, 0x200C, 0x200D, 0xFEFF} for char in choice):
            raise ValueError("A short, exact option or state is required.")
        field = self.resolve_semantic_choice_control(label, kind)
        if kind == "dropdown":
            options = field.locator("option")
            available = []
            for index in range(options.count()):
                option = options.nth(index)
                text = " ".join(str(option.inner_text(timeout=3000) or "").split())
                if text and option.is_enabled():
                    available.append(text)
            exact = [item for item in available if item.casefold() == choice.strip().casefold()]
            if len(exact) != 1:
                raise RuntimeError("Dropdown option must exactly match one enabled visible option.")
            if not messagebox.askyesno(
                "Confirm dropdown selection",
                f"Select this exact option?\n\n{label}\n{exact[0]}\n\nThe app will not click Submit; the website may react or auto-submit.",
                parent=getattr(self, "window", None)
            ):
                raise RuntimeError("Dropdown change cancelled by the PC user.")
            field.select_option(label=exact[0], timeout=10000)
            selected = " ".join(str(field.locator("option:checked").inner_text(timeout=3000) or "").split())
            if selected != exact[0]:
                raise RuntimeError("Dropdown selection is unverified; the app did not click Submit; check the page manually.")
            return f"Verified dropdown selection: {label} = {selected}"
        desired = choice.strip().casefold()
        if kind == "checkbox" and desired not in {"check", "uncheck"}:
            raise ValueError("Checkbox state must be exactly check or uncheck.")
        if kind == "radio" and desired != "select":
            raise ValueError("Radio state must be exactly select.")
        if not messagebox.askyesno(
            "Confirm form control change",
            f"{'Select' if kind == 'radio' else desired.capitalize()} this exact {kind}?\n\n{label}\n\nThe app will not click Submit; the website may react or auto-submit.",
            parent=getattr(self, "window", None)
        ):
            raise RuntimeError("Form control change cancelled by the PC user.")
        if kind == "radio":
            field.check(timeout=10000)
            verified = field.is_checked()
        else:
            if desired == "check":
                field.check(timeout=10000)
            else:
                field.uncheck(timeout=10000)
            verified = field.is_checked() is (desired == "check")
        if not verified:
            raise RuntimeError("Form control state is unverified; the app did not click Submit; check the page manually.")
        return f"Verified {kind} state: {label} = {'selected' if kind == 'radio' else desired}"

    def resolve_semantic_text_field(self, label):
        """Resolve one live field by accessible name, associated label or placeholder.

        Only visible editable text-like controls are candidates. The inspection reads
        metadata/labels, never existing field values. Ambiguous matches are rejected.
        """
        if self.page is None:
            raise RuntimeError("Open a website first.")
        wanted = " ".join(str(label).casefold().split())
        if not wanted:
            raise ValueError("A non-empty field label is required.")
        candidates = self.page.locator(
            "input:not([type=hidden]), textarea, [role=textbox], [contenteditable=true]"
        )
        count = candidates.count()
        if count > 200:
            raise RuntimeError("The page exposes too many form controls; narrow the target before filling.")
        matches = []
        for index in range(count):
            candidate = candidates.nth(index)
            if not candidate.is_visible() or not candidate.is_enabled():
                continue
            metadata = candidate.evaluate("""el => {
              const norm = value => String(value || '').replace(/\\s+/g, ' ').trim();
              const labels = el.labels ? [...el.labels].map(item => norm(item.innerText || item.textContent)) : [];
              const labelledBy = (el.getAttribute('aria-labelledby') || '').split(/\\s+/)
                .filter(Boolean).map(id => document.getElementById(id))
                .filter(Boolean).map(item => norm(item.innerText || item.textContent));
              const describedBy = (el.getAttribute('aria-describedby') || '').split(/\\s+/)
                .filter(Boolean).map(id => document.getElementById(id))
                .filter(Boolean).map(item => norm(item.innerText || item.textContent));
              const fieldset = el.closest('fieldset');
              const legend = fieldset ? norm(fieldset.querySelector('legend')?.innerText) : '';
              const parentContext = el.parentElement ? norm(el.parentElement.innerText || el.parentElement.textContent).slice(0, 180) : '';
              return {
                tag: el.tagName.toLowerCase(),
                type: (el.getAttribute('type') || 'text').toLowerCase(),
                role: (el.getAttribute('role') || '').toLowerCase(),
                ariaLabel: norm(el.getAttribute('aria-label')),
                ariaLabelledBy: labelledBy,
                describedBy,
                labels,
                context: legend || parentContext,
                placeholder: norm(el.getAttribute('placeholder')),
                title: norm(el.getAttribute('title')),
                name: norm(el.getAttribute('name')),
                id: norm(el.id),
                readOnly: !!el.readOnly,
                disabled: !!el.disabled,
                contentEditable: el.isContentEditable
              };
            }""")
            tag = metadata["tag"]
            field_type = metadata["type"]
            editable = (
                (tag == "input" and field_type in {"text", "search", "email", "url", "tel", "number"})
                or tag == "textarea"
                or metadata["contentEditable"] is True
                or (metadata["role"] == "textbox" and tag not in {"button", "select"})
            )
            if not editable or metadata["readOnly"] or metadata["disabled"]:
                continue
            names = [
                metadata["ariaLabel"], *metadata["ariaLabelledBy"], *metadata["labels"],
                *metadata.get("describedBy", []), metadata["placeholder"], metadata["title"],
                metadata["name"], metadata["id"]
            ]
            metadata_text = " ".join(str(item or "") for item in [
                *names, metadata.get("context", "")
            ])
            try:
                from .web_page_reader import _SECRET
            except ImportError:
                from web_page_reader import _SECRET
            if _SECRET.search(metadata_text):
                continue
            normalized_names = [" ".join(str(item).casefold().split()) for item in names if item]
            context = " ".join(str(metadata.get("context", "")).casefold().split())
            # Prefer exact accessible names. If the page only exposes a longer
            # descriptive label (e.g. "Enter your work email"), allow a unique
            # whole-word match. Context may disambiguate only when it is unique;
            # it never permits fuzzy/partial coordinate guessing.
            if wanted in normalized_names:
                matches.append((2, candidate))
            elif any(re.search(r"(?<![\w])" + re.escape(wanted) + r"(?![\w])", name) for name in normalized_names):
                matches.append((1, candidate))
            elif context and re.search(r"(?<![\w])" + re.escape(wanted) + r"(?![\w])", context):
                matches.append((0, candidate))
        exact_matches = [candidate for score, candidate in matches if score == 2]
        if exact_matches:
            matches = exact_matches
        elif matches:
            best_score = max(score for score, _candidate in matches)
            matches = [candidate for score, candidate in matches if score == best_score]
        if len(matches) != 1:
            raise RuntimeError(
                "The field label must resolve to exactly one visible editable control; "
                f"found {len(matches)} matching controls."
            )
        return matches[0]

    def fill_exact_text_field(self, label, value):
        """Fill one exact visible, non-sensitive text field; never submit the form."""
        if self.page is None:
            raise RuntimeError("Open a website first.")
        sensitive_field_label = re.compile(
            r"(?i)\b(password|passcode|otp|code|secret|token|authorization|payment|card|cvv|pin|captcha|bank|security|verification)\b|पासवर्ड|ओटीपी|कैप्चा|भुगतान|पिन|सत्यापन|गुप्त"
        )
        if (not isinstance(label, str) or not is_safe_click_label(label) or
                sensitive_field_label.search(label)):
            raise ValueError("Sensitive or high-impact field labels are blocked.")
        if not isinstance(value, str) or not value.strip() or len(value) > 2000:
            raise ValueError("Field text must contain 1-2000 characters.")
        try:
            from .web_page_reader import _SECRET, _TOKEN
        except ImportError:
            from web_page_reader import _SECRET, _TOKEN
        if _SECRET.search(value) or _TOKEN.search(value):
            raise ValueError("Credential-like text cannot be entered through the browser workspace.")
        field = self.resolve_semantic_text_field(label)
        metadata = field.evaluate("""el => ({
          tag: el.tagName.toLowerCase(),
          type: (el.getAttribute('type') || 'text').toLowerCase(),
          contentEditable: !!el.isContentEditable
        })""")
        if not messagebox.askyesno(
            "Confirm field entry",
            f"Fill this exact field?\n\n{label}\n\n{value[:500]}\n\nThe app will not click Submit; the website may react or auto-submit.",
            parent=getattr(self, "window", None)
        ):
            raise RuntimeError("Field entry cancelled by the PC user; no value was entered.")
        field.fill(value, timeout=10000)
        observed_value = (
            field.input_value(timeout=10000)
            if metadata["tag"] in {"input", "textarea"}
            else field.inner_text(timeout=10000)
        )
        if observed_value != value:
            raise RuntimeError("Field value could not be read back exactly; entry is unverified and the app did not click Submit; check the page manually.")
        self._show(f"Verified exact text in field: {label}\nThe app did not click Submit; the website may react or auto-submit. Review it and submit manually if intended.")
        return f"Verified field '{label}' by exact read-back. Form submission was not performed."

    def show_capabilities(self):
        """Show the exact adapters available in the current visible browser session."""
        try:
            try:
                from .universal_automation import build_default_registry
            except ImportError:
                from universal_automation import build_default_registry
            registry = build_default_registry(self.page)
            lines = []
            for item in registry.inventory():
                status = "AVAILABLE" if item.available else "NOT CONNECTED"
                detail = (" • " + item.adapter_name) if item.available else (" • " + item.reason)
                lines.append(item.name + ": " + status + detail)
            messagebox.showinfo(
                "Shraddha AI • Supported actions",
                "\n".join(lines) if lines else "No automation capabilities are registered.",
                parent=self.window,
            )
        except Exception as exc:
            messagebox.showerror("Capability discovery failed", str(exc)[:1000], parent=self.window)

    def run_universal_command(self):
        """Run one parsed command through registered, verified adapters only."""
        from tkinter import simpledialog
        import secrets
        if self.page is None:
            messagebox.showerror("No active page", "Open a public HTTPS website first.", parent=self.window)
            return
        command = simpledialog.askstring(
            "Shraddha AI • Universal Command",
            "Enter a supported Hindi/English command (read page, exact safe click, exact field fill, or open HTTPS URL):",
            parent=self.window,
        )
        if not command:
            return
        request_id = secrets.token_urlsafe(18).replace("-", "_")
        idempotency_key = secrets.token_urlsafe(18).replace("-", "_")
        try:
            try:
                from .universal_automation import preview_universal_command, run_universal_command
            except ImportError:
                from universal_automation import preview_universal_command, run_universal_command
            plan = preview_universal_command(command, request_id, peer_id="local-desktop")
            if plan.requires_confirmation:
                summary = "\n".join(
                    f"- {step.action}: {step.target} {step.arguments}"
                    for step in plan.steps
                )
                if not messagebox.askyesno(
                    "Confirm exact browser action",
                    "Review the exact operation. Shraddha AI will not submit a form or activate a blocked high-impact control.\n\n"
                    + summary[:3000],
                    parent=self.window,
                ):
                    self._show("Universal command cancelled locally; no action was executed.")
                    return
            journal = Path.home() / "AppData" / "Local" / "ShraddhaAI" / "universal-workflows.sqlite3"
            result = run_universal_command(
                command, request_id, idempotency_key, journal,
                browser_page=self.page, confirmed=True, peer_id="local-desktop",
            )
            self._show("Universal command result:\n" + str(result.to_dict()))
        except Exception as exc:
            self._show("Universal command was not completed:\n" + str(exc)[:1200])

    def close_browser(self):
        if self.context is not None:
            self.context.close()
            self.context = None
            self.page = None
        self._pinned_host = self._pinned_port = self._pinned_ip = None
        self._show("Browser session closed.")

    def close(self):
        try:
            self.close_browser()
            if hasattr(self, "_playwright"):
                self._playwright.stop()
        finally:
            self.window.destroy()
            if self.close_parent_on_exit:
                try:
                    self.parent.quit()
                    self.parent.destroy()
                except Exception:
                    pass
