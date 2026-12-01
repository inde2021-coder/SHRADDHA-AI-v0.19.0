"""Shraddha AI Windows PC Companion.

Pair with an Android-created relay code. Remote control is opt-in on this PC and
each control request requires a local approval dialog. No arbitrary shell commands.
"""
import json
import base64
import struct
import os
import re
import queue
import ssl
import threading
import time
import uuid
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
import tkinter as tk
from tkinter import messagebox, ttk, filedialog

import keyring
import mss
import pyautogui
import pyperclip
import websocket
from PIL import Image, ImageTk

from actions import execute_action
from protocol import valid_pairing_ids, validate_remote_action, validate_remote_action_envelope, remote_action_result_kind_matches, valid_phone_remote_action_result, remote_action_approval_summary, claim_remote_action_id, valid_remote_action_evidence, remote_action_requires_uncertain_recovery
from e2e_crypto import DeviceE2ECrypto, visual_frame_aad
try:
    from .workflow_sync_protocol import WorkflowSyncEnvelope, WorkflowSyncEvent, safe_progress_snapshot
except ImportError:  # Running agent.py directly from the companion folder.
    from workflow_sync_protocol import WorkflowSyncEnvelope, WorkflowSyncEvent, safe_progress_snapshot
from windows_hardware import get_hardware_status, execute_hardware_action
from reconnect import reconnect_delay_ms
try:
    from .control_session import control_grant_is_valid
except ImportError:  # Running agent.py directly from the companion folder.
    from control_session import control_grant_is_valid
from command_parser import parse_android_command
try:
    from .language_lab import LanguageLabDialog
except ImportError:  # Running agent.py directly from the companion folder.
    from language_lab import LanguageLabDialog
from file_transfer import FILE_CHUNK_BYTES, MAX_PC_FILE_BYTES, all_chunk_indexes, chunk_count_for_size, expected_chunk_bytes, take_chunk_window, validate_resume_indexes, valid_transfer_manifest, can_accept_incoming_transfer, requeue_rejected_chunk, prepare_retry_queue, sha256_file, TransferPersistenceError
try:
    from .akkps_browser_operator import boundary_reopen_persistence_verified
except ImportError:
    from akkps_browser_operator import boundary_reopen_persistence_verified

SERVICE_NAME = "ShraddhaAI-PC-Companion"
CONFIG_PATH = Path(os.environ.get("APPDATA", str(Path.home()))) / "ShraddhaAI" / "pc-companion.json"
MAX_FRAME_BYTES = 2_500_000


def _https_base(value):
    value = value.strip().rstrip("/")
    parsed = urllib.parse.urlparse(value)
    if parsed.scheme != "https" or not parsed.netloc or parsed.username or parsed.password:
        raise ValueError("Relay URL must be HTTPS and must not contain credentials.")
    return value


def join_with_pairing_code(base_url, device_name, code):
    base = _https_base(base_url)
    if len(code) != 6 or not code.isdigit():
        raise ValueError("Enter the six-digit pairing code shown on the Android phone.")
    payload = json.dumps({"deviceName": device_name[:48], "pairingCode": code}).encode("utf-8")
    request = urllib.request.Request(
        base + "/api/device/join", data=payload,
        headers={"Content-Type": "application/json"}, method="POST"
    )
    with urllib.request.urlopen(request, timeout=20) as response:
        result = json.loads(response.read(64 * 1024).decode("utf-8"))
    required = ("sessionId", "deviceId", "deviceToken")
    if not all(isinstance(result.get(key), str) and result[key] for key in required):
        raise RuntimeError("Relay returned an incomplete pairing response.")
    return result


class PcCompanionApp:
    def __init__(self, root):
        self.root = root
        self.ui_thread_id = threading.get_ident()
        self.root.title("Shraddha AI • Windows PC Companion")
        self.root.geometry("560x470")
        self.root.minsize(520, 430)
        pyautogui.FAILSAFE = True
        pyautogui.PAUSE = 0.04

        self.events = queue.Queue()
        self.ws_app = None
        self.ws_thread = None
        self.send_lock = threading.Lock()
        self.screen_event = threading.Event()
        self.stop_event = threading.Event()
        self.control_grant_until = 0.0
        self.control_grant_peer = None
        self.phone_control_peer = None
        self.phone_control_grant_until = 0.0
        self.device_token = None
        self.e2e_crypto = DeviceE2ECrypto()
        try:
            from .akkps_browser_operator import AkkpsBrowserOperator
        except ImportError:
            from akkps_browser_operator import AkkpsBrowserOperator
        self.akkps_operator = AkkpsBrowserOperator(Path.home() / "AppData" / "Local" / "ShraddhaAI" / "AKKPSBrowserProfile")
        self.peer_keys = {}
        self.e2e_lock = threading.RLock()
        self.seen_remote_actions = {}
        self.seen_translation_requests = {}
        self.translation_runtime = None
        self.translation_runtime_lock = threading.Lock()
        self.frame_window = None
        self.frame_label = None
        self.frame_photo = None
        self._pending_pairing_auth = False
        self.pending_pc_send = None
        self.auto_reconnect_enabled = True
        self.reconnect_attempts = 0
        self.reconnect_scheduled = False
        self.pc_incoming = self._load_pc_incoming()
        self.remote_target_var = tk.StringVar()
        self.remote_action_var = tk.StringVar(value="home")
        self.remote_value_var = tk.StringVar()
        self.config = self._load_config()
        saved_workflow_receipts = self.config.get("workflowSyncReceipts", {})
        self.workflow_sync_receipts = dict(saved_workflow_receipts) if isinstance(saved_workflow_receipts, dict) else {}
        self.pending_workflow_sync = {}
        self.workflow_sync_outbox_lock = threading.RLock()
        now_epoch = time.time()
        for item in self.config.get("remoteActionReceipts", []):
            try:
                peer, action_id, timestamp = item
                if isinstance(peer, str) and isinstance(action_id, str) and now_epoch - float(timestamp) <= 600:
                    self.seen_remote_actions[(peer, action_id)] = now_epoch - max(0.0, now_epoch - float(timestamp))
            except (TypeError, ValueError):
                continue
        self.monitor_labels = self._monitor_labels()
        saved_monitor = str(self.config.get("monitorIndex", 1))
        initial_monitor = next((label for label in self.monitor_labels if label.split(":", 1)[0] == saved_monitor), self.monitor_labels[min(1, len(self.monitor_labels) - 1)])
        self.monitor_var = tk.StringVar(value=initial_monitor)

        self.base_var = tk.StringVar(value=self.config.get("baseUrl", "https://"))
        self.name_var = tk.StringVar(value=self.config.get("deviceName", "Windows PC"))
        self.code_var = tk.StringVar()
        self.remote_var = tk.BooleanVar(value=False)
        self.screen_var = tk.BooleanVar(value=False)
        self.status_var = tk.StringVar(value="Not connected")
        self._build_ui()

        self.screen_thread = threading.Thread(target=self._screen_loop, daemon=True)
        self.screen_thread.start()
        self.root.after(120, self._drain_events)
        self.root.after(30000, self._retry_office_result_outbox)
        # Reconnect saved pair automatically after app launch; no LAN discovery is required.
        self.root.after(1500, self._auto_connect_saved_pair)
        self.root.bind("<F12>", lambda _event: self.disconnect(emergency=True))
        self.root.protocol("WM_DELETE_WINDOW", self._close)

    def _build_ui(self):
        frame = ttk.Frame(self.root, padding=16)
        frame.pack(fill="both", expand=True)
        ttk.Label(frame, text="SHRADDHA AI  /  PC COMPANION", font=("Segoe UI", 15, "bold")).pack(anchor="w")
        ttk.Label(frame, text="Secure relay pairing • local approval • no arbitrary shell access",
                  font=("Segoe UI", 9)).pack(anchor="w", pady=(2, 12))
        ttk.Label(frame, text="HTTPS Relay URL").pack(anchor="w")
        ttk.Entry(frame, textvariable=self.base_var).pack(fill="x", pady=(2, 8))
        ttk.Label(frame, text="PC device name").pack(anchor="w")
        ttk.Entry(frame, textvariable=self.name_var).pack(fill="x", pady=(2, 8))
        ttk.Label(frame, text="6-digit pairing code from the Android phone").pack(anchor="w")
        ttk.Entry(frame, textvariable=self.code_var, width=12).pack(anchor="w", pady=(2, 8))
        buttons = ttk.Frame(frame)
        buttons.pack(fill="x", pady=(2, 8))
        ttk.Button(buttons, text="Join & Connect", command=self.join_and_connect).pack(side="left")
        ttk.Button(buttons, text="Connect Saved PC", command=self.connect_saved).pack(side="left", padx=6)
        ttk.Button(buttons, text="Disconnect", command=self.disconnect).pack(side="left")
        ttk.Button(buttons, text="Revoke PC Pairing", command=self.revoke_pairing).pack(side="left", padx=6)
        ttk.Button(buttons, text="Send File to Phone", command=self.choose_file_for_phone).pack(side="left", padx=6)
        ttk.Button(buttons, text="Retry Pending File Chunks", command=self.retry_pc_file_transfer).pack(side="left", padx=6)
        ttk.Button(buttons, text="PC Hardware Status", command=self._show_hardware_status).pack(side="left", padx=6)
        ttk.Button(buttons, text="Set PC Volume", command=lambda: self._set_local_hardware("set_volume")).pack(side="left", padx=6)
        ttk.Button(buttons, text="Set PC Brightness", command=lambda: self._set_local_hardware("set_brightness")).pack(side="left", padx=6)
        ttk.Button(buttons, text="Offline Language Lab", command=lambda: LanguageLabDialog(self.root)).pack(side="left", padx=6)
        ttk.Button(buttons, text="AKKPS Website Operator", command=self._open_akkps_browser).pack(side="left", padx=6)
        browser_row = ttk.Frame(frame)
        browser_row.pack(fill="x", pady=(0, 4))
        ttk.Button(browser_row, text="Browser Reader • Read-only", command=self._open_browser_reader).pack(side="left")
        ttk.Button(browser_row, text="GitHub / Vercel Operator", command=self._open_website_operator).pack(side="left", padx=8)
        ttk.Button(browser_row, text="Windows File Workflows", command=self._open_file_workflows).pack(side="left", padx=8)
        ttk.Button(browser_row, text="PDF / Word / Excel / PowerPoint", command=self._open_office_workflows).pack(side="left", padx=8)
        ttk.Button(browser_row, text="Office Sync / Recovery Status", command=self._show_workflow_sync_status).pack(side="left", padx=8)
        ttk.Separator(frame).pack(fill="x", pady=8)
        ttk.Checkbutton(frame, text="Allow paired-device PC + AKKPS actions (approve each request on this PC)",
                        variable=self.remote_var, command=self._publish_permissions).pack(anchor="w", pady=4)
        ttk.Checkbutton(frame, text="Share this PC screen with paired devices",
                        variable=self.screen_var, command=self._publish_permissions).pack(anchor="w", pady=4)
        monitor_row = ttk.Frame(frame)
        monitor_row.pack(fill="x", pady=(2, 6))
        ttk.Label(monitor_row, text="Display to share/control").pack(side="left")
        ttk.Combobox(monitor_row, textvariable=self.monitor_var, values=self.monitor_labels, state="readonly", width=28).pack(side="left", padx=8)
        monitor_row.winfo_children()[-1].bind("<<ComboboxSelected>>", lambda _event: self._save_monitor_selection())
        ttk.Separator(frame).pack(fill="x", pady=8)
        ttk.Label(frame, text="CONTROL PAIRED ANDROID").pack(anchor="w")
        ttk.Entry(frame, textvariable=self.remote_target_var).pack(fill="x", pady=3)
        ttk.Label(frame, text="Android device ID • approve control on your phone").pack(anchor="w")
        ttk.Entry(frame, textvariable=self.remote_value_var).pack(fill="x", pady=3)
        ttk.Label(frame, text="Type a command: home, back, open Settings, scroll down, type Hello").pack(anchor="w")
        ttk.Button(frame, text="Request Phone Control", command=self.request_phone_control).pack(anchor="w", pady=3)
        ttk.Button(frame, text="Send command to Android", command=self.send_remote_action_to_phone).pack(anchor="w", pady=3)
        ttk.Label(frame, textvariable=self.status_var, foreground="#146c43", wraplength=510).pack(anchor="w", pady=(10, 4))
        ttk.Label(frame, text="Safety: every control request opens a local approval dialog. F12 or Disconnect stops access. Screen sharing is off by default.",
                  wraplength=510, font=("Segoe UI", 9)).pack(anchor="w", pady=(6, 0))
        ttk.Label(frame, text="E2E safety: screen frames are sent only after both devices confirm the same fingerprint over a separate trusted channel. Reject mismatches. Keys are ephemeral and must be verified again after reconnect.",
                  wraplength=510, foreground="#146c43", font=("Segoe UI", 9)).pack(anchor="w", pady=(5, 0))

    def _open_file_workflows(self):
        try:
            try:
                from .file_workflows_ui import FileWorkflowWindow
            except ImportError:
                from file_workflows_ui import FileWorkflowWindow
            FileWorkflowWindow(self.root)
        except Exception as exc:
            messagebox.showerror("Windows File Workflows", str(exc), parent=self.root)

    def _open_website_operator(self):
        try:
            try:
                from .github_vercel_ui import WebsiteOperatorWindow
            except ImportError:
                from github_vercel_ui import WebsiteOperatorWindow
            WebsiteOperatorWindow(self.root)
        except Exception as exc:
            messagebox.showerror("GitHub / Vercel Operator", str(exc), parent=self.root)

    def _open_office_workflows(self):
        try:
            try:
                from .office_workflows_ui import OfficeWorkflowWindow
            except ImportError:
                from office_workflows_ui import OfficeWorkflowWindow
            OfficeWorkflowWindow(self.root)
        except Exception as exc:
            messagebox.showerror("Office Document Workflows", str(exc), parent=self.root)


    def _show_workflow_sync_status(self):
        """Inspect persisted Android workflow checkpoints without exposing file contents."""
        dialog = tk.Toplevel(self.root)
        dialog.title("Shraddha AI • Office Sync / Recovery Status")
        dialog.geometry("820x480")
        dialog.transient(self.root)
        ttk.Label(dialog, text="Persisted Android → Windows workflow checkpoints",
                  font=("Segoe UI", 11, "bold")).pack(anchor="w", padx=12, pady=(12, 4))
        columns = ("workflow", "revision", "event", "status", "steps", "recovery")
        table = ttk.Treeview(dialog, columns=columns, show="headings", height=11)
        headings = {
            "workflow": ("Workflow", 150), "revision": ("Revision", 70),
            "event": ("Last event", 115), "status": ("Status", 100),
            "steps": ("Progress", 90), "recovery": ("Recoverable", 100),
        }
        for key, (label, width) in headings.items():
            table.heading(key, text=label)
            table.column(key, width=width, anchor="w")
        table.pack(fill="both", expand=True, padx=12, pady=6)
        details = tk.Text(dialog, height=6, wrap="word", state="disabled")
        details.pack(fill="x", padx=12, pady=(0, 12))
        rows = []
        for receipt_key, receipt in self.workflow_sync_receipts.items():
            if not isinstance(receipt, dict):
                continue
            snapshot = receipt.get("snapshot", {})
            if not isinstance(snapshot, dict):
                snapshot = {}
            completed = snapshot.get("completed_steps", 0)
            total = snapshot.get("total_steps", 0)
            progress = f"{completed}/{total}" if type(completed) is int and type(total) is int else "—"
            workflow_id = receipt_key.split("|", 1)[-1][:32]
            run_id = str(receipt.get("runId", ""))
            item_id = table.insert("", "end", values=(
                workflow_id, receipt.get("revision", "—"), receipt.get("event", "—"),
                snapshot.get("status", "—"), progress,
                "Yes" if snapshot.get("recoverable") else "No",
            ))
            rows.append((item_id, run_id, snapshot, receipt))
        def show_selected(_event=None):
            selection = table.selection()
            if not selection:
                return
            row = next((item for item in rows if item[0] == selection[0]), None)
            if not row:
                return
            _item_id, run_id, snapshot, receipt = row
            output_names = [str(item.get("file_name", "")) for item in snapshot.get("outputs", [])
                            if isinstance(item, dict) and item.get("file_name")]
            summary = [
                f"Run ID: {run_id or '—'}",
                f"Last update: {receipt.get('receivedAtMillis', '—')} ms",
                f"Next step: {snapshot.get('next_step', '—')} | Active step: {snapshot.get('active_step', '—')}",
                f"Message: {snapshot.get('message', 'No message in the safe checkpoint snapshot.')}",
                "Output files: " + (", ".join(output_names) if output_names else "No output filenames recorded."),
                "This view is a checkpoint receipt, not proof that a local file still exists or is independently valid.",
            ]
            details.configure(state="normal")
            details.delete("1.0", "end")
            details.insert("1.0", "\\n".join(summary))
            details.configure(state="disabled")
        table.bind("<<TreeviewSelect>>", show_selected)
        if rows:
            table.selection_set(rows[-1][0])
            table.focus(rows[-1][0])
            show_selected()
        else:
            details.configure(state="normal")
            details.insert("1.0", "अभी कोई Android workflow checkpoint synchronize नहीं हुआ है।")
            details.configure(state="disabled")

    def _open_browser_reader(self):
        try:
            try:
                from .browser_reader_ui import BrowserReaderWindow
            except ImportError:
                from browser_reader_ui import BrowserReaderWindow
            BrowserReaderWindow(self.root)
        except Exception as exc:
            messagebox.showerror("Browser Reader", str(exc), parent=self.root)

    def _open_akkps_browser(self):
        try:
            try:
                from .akkps_browser_ui import AkkpsBrowserWindow
            except ImportError:
                from akkps_browser_ui import AkkpsBrowserWindow
            AkkpsBrowserWindow(self.root, self.akkps_operator)
        except Exception as exc:
            messagebox.showerror("AKKPS Website Operator", str(exc), parent=self.root)

    def _set_local_hardware(self, kind):
        from tkinter import simpledialog
        label = "PC volume" if kind == "set_volume" else "Display brightness"
        value = simpledialog.askinteger("Shraddha AI • " + label,
                                        "Set percentage (0–100):", minvalue=0, maxvalue=100,
                                        parent=self.root)
        if value is None:
            return
        try:
            ok, result = execute_hardware_action({"kind": kind, "percent": value})
            self.status_var.set(str(result))
            if not ok:
                messagebox.showwarning("Hardware control unavailable", str(result), parent=self.root)
        except Exception as exc:
            self.status_var.set(f"Hardware control failed: {str(exc)[:140]}")

    def _show_hardware_status(self):
        try:
            status = get_hardware_status()
            messagebox.showinfo("Shraddha AI • PC Hardware Status",
                                json.dumps(status, ensure_ascii=False, indent=2)[:12000],
                                parent=self.root)
            self.status_var.set("PC hardware status refreshed. Unsupported vendor sensors are reported as unavailable.")
        except Exception as exc:
            self.status_var.set(f"Hardware status unavailable: {str(exc)[:160]}")

    def _monitor_labels(self):
        try:
            with mss.mss() as capture:
                return [str(index) + ': ' + str(item.get('width', 0)) + 'x' + str(item.get('height', 0)) for index, item in enumerate(capture.monitors)]
        except Exception:
            return ['1: Primary display']

    def _save_monitor_selection(self):
        self.config["monitorIndex"] = self._selected_monitor_index()
        self._save_config()
        self.status_var.set("Display selection saved: " + str(self.monitor_var.get()))

    def _selected_monitor_index(self):
        try:
            index = int(str(self.monitor_var.get()).split(':', 1)[0])
            with mss.mss() as capture:
                return index if 0 <= index < len(capture.monitors) else 1
        except Exception:
            return 1

    def _selected_monitor_bounds(self):
        try:
            with mss.mss() as capture:
                item = capture.monitors[self._selected_monitor_index()]
                return (int(item['left']), int(item['top']), int(item['width']), int(item['height']))
        except Exception:
            return None

    def _claim_remote_action(self, peer_id, action_id):
        now = time.time()
        key = (peer_id, action_id)
        if not claim_remote_action_id(self.seen_remote_actions, peer_id, action_id, now, ttl_seconds=600, max_entries=4096):
            return False
        # Persist bounded replay receipts so restarting the Windows companion does not
        # reopen the ten-minute replay window for an already accepted remote command.
        self.config["remoteActionReceipts"] = [
            [peer, action, timestamp]
            for (peer, action), timestamp in sorted(self.seen_remote_actions.items(), key=lambda item: item[1])
        ][-4096:]
        try:
            self._save_config()
        except Exception as exc:
            self.seen_remote_actions.pop(key, None)
            self.events.put(("status", "Remote action rejected: replay protection could not be persisted."))
            return False
        return True

    def _load_config(self):
        try:
            return json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
        except Exception:
            return {}

    def _save_config(self):
        CONFIG_PATH.parent.mkdir(parents=True, exist_ok=True)
        temp = CONFIG_PATH.with_suffix(".tmp")
        temp.write_text(json.dumps(self.config), encoding="utf-8")
        temp.replace(CONFIG_PATH)

    def _token_for_saved_device(self):
        device_id = self.config.get("deviceId", "")
        if not device_id:
            return None
        try:
            return keyring.get_password(SERVICE_NAME, device_id)
        except Exception:
            return None

    def join_and_connect(self):
        try:
            if self.ws_thread and self.ws_thread.is_alive():
                raise ValueError("Disconnect the current PC pairing before joining a different session.")
            base = _https_base(self.base_var.get())
            name = self.name_var.get().strip() or "Windows PC"
            joined = join_with_pairing_code(base, name, self.code_var.get().strip())
            # Do not persist a bearer token until the WebSocket handshake proves
            # that the relay accepted it. A successful HTTP join alone is not
            # proof that the new device credential is active.
            self.config = {
                "baseUrl": base, "deviceName": name[:48],
                "sessionId": joined["sessionId"], "deviceId": joined["deviceId"]
            }
            self.device_token = joined["deviceToken"]
            self._pending_pairing_auth = True
            self.status_var.set("Pairing created. Waiting for authenticated relay connection…")
            self.code_var.set("")
            self._connect_socket()
        except Exception as exc:
            if self._pending_pairing_auth:
                self._pending_pairing_auth = False
                self.device_token = None
                self.config = {
                    "baseUrl": self.base_var.get().strip().rstrip("/"),
                    "deviceName": self.name_var.get().strip()[:48] or "Windows PC"
                }
            self.status_var.set(f"Pairing failed: {str(exc)[:180]}")

    def _auto_connect_saved_pair(self):
        if not self.auto_reconnect_enabled:
            return
        if self.config.get("sessionId") and self.config.get("deviceId") and self._token_for_saved_device():
            self.connect_saved()

    def _schedule_reconnect(self):
        if not self.auto_reconnect_enabled or self.stop_event.is_set() or self.reconnect_scheduled:
            return
        self.reconnect_attempts = min(self.reconnect_attempts + 1, 8)
        delay = reconnect_delay_ms(self.reconnect_attempts)
        self.reconnect_scheduled = True
        self.root.after(delay, self._try_reconnect)

    def _try_reconnect(self):
        self.reconnect_scheduled = False
        if not self.auto_reconnect_enabled or self.stop_event.is_set():
            return
        if self.ws_thread and self.ws_thread.is_alive():
            self._schedule_reconnect()
            return
        if not self.config.get("sessionId") or not self.config.get("deviceId") or not self._token_for_saved_device():
            self.status_var.set("Remote link paused: saved pairing credentials are unavailable.")
            return
        try:
            self.device_token = self._token_for_saved_device()
            self._connect_socket()
            self.status_var.set("Internet relay reconnecting…")
        except Exception as exc:
            self.status_var.set(f"Reconnect pending: {str(exc)[:120]}")
            self._schedule_reconnect()

    def connect_saved(self):
        self.auto_reconnect_enabled = True
        try:
            if not self.config.get("sessionId") or not self.config.get("deviceId"):
                raise ValueError("No saved PC pairing. Join with the six-digit code first.")
            self.device_token = self._token_for_saved_device()
            if not self.device_token:
                raise ValueError("Windows Credential Manager has no saved token. Pair this PC again.")
            self.base_var.set(self.config["baseUrl"])
            self._connect_socket()
        except Exception as exc:
            self.status_var.set(f"Connect failed: {str(exc)[:180]}")

    def _connect_socket(self):
        if self.ws_thread and self.ws_thread.is_alive():
            self.status_var.set("Already connecting or connected.")
            return
        base = _https_base(self.config.get("baseUrl", self.base_var.get()))
        query = urllib.parse.urlencode({
            "sessionId": self.config["sessionId"], "deviceId": self.config["deviceId"]
        })
        ws_url = base.replace("https://", "wss://", 1) + "/ws?" + query
        token = self.device_token or self._token_for_saved_device()
        if not token:
            raise ValueError("Device token is unavailable. Pair this PC again.")
        self.ws_app = websocket.WebSocketApp(
            ws_url,
            header={"Authorization": f"Bearer {token}"},
            on_open=self._on_open,
            on_message=self._on_message,
            on_error=self._on_error,
            on_close=self._on_close
        )
        self.ws_thread = threading.Thread(
            target=lambda: self.ws_app.run_forever(
                ping_interval=25, ping_timeout=10, sslopt={"cert_reqs": ssl.CERT_REQUIRED}
            ), daemon=True
        )
        self.ws_thread.start()

    def _send_json(self, payload):
        ws = self.ws_app
        if not ws or not ws.sock or not ws.sock.connected:
            return False
        try:
            with self.send_lock:
                ws.send(json.dumps(payload, separators=(",", ":")))
            return True
        except Exception as exc:
            self.events.put(("status", f"Send failed: {str(exc)[:120]}"))
            return False

    def _on_open(self, _ws):
        self.reconnect_attempts = 0
        self.events.put(("opened", None))
        self._flush_office_result_outbox()

    def _on_message(self, _ws, message):
        if isinstance(message, (bytes, bytearray)):
            self._handle_binary_frame(bytes(message))
            return
        if not isinstance(message, str):
            return
        try:
            self.events.put(("message", json.loads(message)))
        except Exception:
            self.events.put(("status", "Ignored malformed relay message."))

    def _on_error(self, _ws, error):
        status_code = getattr(error, "status_code", None)
        if self._pending_pairing_auth:
            self.events.put(("pairing_failed", f"Relay authentication failed: {str(error)[:140]}"))
        elif status_code in (401, 403):
            self.events.put(("credential_rejected", status_code))
        else:
            self.events.put(("status", f"Relay error: {str(error)[:160]}"))

    def _on_close(self, _ws, code, reason):
        self._clear_peer_keys()
        self.screen_event.clear()
        self.control_grant_until = 0
        self.control_grant_peer = None
        # A disconnected relay invalidates both directions of remote-control approval.
        self.phone_control_grant_until = 0
        self.phone_control_peer = None
        self.events.put(("session_closed", None))
        if code == 4003:
            self.events.put(("revoked", None))
        elif self._pending_pairing_auth:
            self.events.put(("pairing_failed", f"Pairing was not authenticated ({code or 'closed'}): {str(reason or '')[:100]}"))
        else:
            self.events.put(("status", f"Disconnected ({code or 'closed'}): {str(reason or '')[:100]}"))
            if self.auto_reconnect_enabled:
                self.events.put(("schedule_reconnect", None))

    def _publish_permissions(self):
        remote = bool(self.remote_var.get())
        screen = bool(self.screen_var.get())
        self.config['monitorIndex'] = self._selected_monitor_index()
        self._save_config()
        if not remote:
            self.control_grant_until = 0
            self.control_grant_peer = None
        if screen:
            self.screen_event.set()
        else:
            self.screen_event.clear()
        self._send_json({
            "type": "permission_update",
            "permissions": {"remote_control": remote, "screen": screen}
        })

    def _drain_events(self):
        try:
            while True:
                kind, payload = self.events.get_nowait()
                if kind == "schedule_reconnect":
                    self._schedule_reconnect()
                elif kind == "session_closed":
                    self.remote_var.set(False)
                    self.screen_var.set(False)
                    self.control_grant_until = 0
                    self.control_grant_peer = None
                    self.phone_control_grant_until = 0
                    self.phone_control_peer = None
                    self.screen_event.clear()
                    self.remote_target_var.set("")
                elif kind == "status":
                    self.status_var.set(payload)
                elif kind == "credential_rejected":
                    device_id = str(self.config.get("deviceId", ""))
                    if device_id:
                        try:
                            keyring.delete_password(SERVICE_NAME, device_id)
                        except Exception:
                            pass
                    self.config.pop("sessionId", None)
                    self.config.pop("deviceId", None)
                    self.device_token = None
                    self._save_config()
                    self.status_var.set(f"Saved PC pairing was rejected by relay (HTTP {payload}). Pair this PC again.")
                elif kind == "revoked":
                    device_id = str(self.config.get("deviceId", ""))
                    if device_id:
                        try:
                            keyring.delete_password(SERVICE_NAME, device_id)
                        except Exception:
                            pass
                    self.config.pop("sessionId", None)
                    self.config.pop("deviceId", None)
                    self.device_token = None
                    self._save_config()
                    self.status_var.set("This PC pairing was revoked by the session owner. Join again with a new pairing code.")
                elif kind == "message":
                    self._handle_message(payload)
                elif kind == "frame":
                    self._show_frame(*payload)
                elif kind == "pairing_failed":
                    self._pending_pairing_auth = False
                    self.device_token = None
                    self.config = {
                        "baseUrl": self.base_var.get().strip().rstrip("/"),
                        "deviceName": self.name_var.get().strip()[:48] or "Windows PC"
                    }
                    self.status_var.set(payload)
                elif kind == "opened":
                    if self._pending_pairing_auth:
                        self._pending_pairing_auth = False
                        device_id = str(self.config.get("deviceId", ""))
                        try:
                            keyring.set_password(SERVICE_NAME, device_id, self.device_token)
                            self._save_config()
                            self.status_var.set("Relay authenticated. Pairing token saved in Windows Credential Manager.")
                        except Exception:
                            try:
                                keyring.delete_password(SERVICE_NAME, device_id)
                            except Exception:
                                pass
                            self.status_var.set("Relay authenticated for this run only; Windows Credential Manager could not save the token.")
                    else:
                        self.status_var.set("Secure relay connected. Remote control and screen sharing are still off.")
                    self._publish_permissions()
        except queue.Empty:
            pass
        self.root.after(120, self._drain_events)

    def _handle_binary_frame(self, frame):
        try:
            if len(frame) < 1:
                return
            source_length = frame[0]
            if source_length < 1 or source_length > 64 or len(frame) < 2 + source_length + 8 + 12 + 16:
                return
            source_id = frame[1:1 + source_length].decode("utf-8")
            frame_type = frame[1 + source_length]
            if frame_type not in (0x81, 0x82):
                return
            sequence_offset = 2 + source_length
            sequence = struct.unpack_from(">Q", frame, sequence_offset)[0]
            nonce = frame[sequence_offset + 8:sequence_offset + 20]
            ciphertext = frame[sequence_offset + 20:]
            with self.e2e_lock:
                state = self.peer_keys.get(source_id)
                if not state or not state["local_confirmed"] or not state["remote_confirmed"]:
                    return
                sequence_key = "recv_screen_sequence" if frame_type == 0x81 else "recv_camera_sequence"
                if sequence <= state[sequence_key]:
                    return
                key = bytes(state["key"])
            local_id = str(self.config.get("deviceId", ""))
            session_id = str(self.config.get("sessionId", ""))
            base_type = frame_type & 0x7f
            aad = visual_frame_aad(session_id, source_id, local_id, base_type, sequence)
            nonce_b64 = base64.b64encode(nonce).decode("ascii").rstrip("=")
            ciphertext_b64 = base64.b64encode(ciphertext).decode("ascii").rstrip("=")
            jpeg = DeviceE2ECrypto.decrypt(key, nonce_b64, ciphertext_b64, aad)
            if len(jpeg) < 4 or jpeg[:2] != b"\xff\xd8" or jpeg[-2:] != b"\xff\xd9":
                return
            with self.e2e_lock:
                current = self.peer_keys.get(source_id)
                if current is not state or sequence <= current[sequence_key]:
                    return
                current[sequence_key] = sequence
            self.events.put(("frame", (source_id, base_type, jpeg)))
        except Exception:
            self.events.put(("status", "Dropped an invalid, replayed or untrusted encrypted visual frame."))

    def _show_frame(self, source_id, frame_type, jpeg):
        try:
            from io import BytesIO
            image = Image.open(BytesIO(jpeg)).convert("RGB")
            image.thumbnail((1280, 800), Image.Resampling.LANCZOS)
            if not self.frame_window or not self.frame_window.winfo_exists():
                self.frame_window = tk.Toplevel(self.root)
                self.frame_window.title("Shraddha AI • Encrypted paired-device screen")
                self.frame_label = ttk.Label(self.frame_window)
                self.frame_label.pack(fill="both", expand=True, padx=8, pady=8)
            self.frame_photo = ImageTk.PhotoImage(image)
            self.frame_label.configure(image=self.frame_photo,
                                       text=f"{source_id} • {'Screen' if frame_type == 1 else 'Camera'}")
            self.frame_window.title(f"Shraddha AI • {source_id} • {'Screen' if frame_type == 1 else 'Camera'}")
            image.close()
        except Exception as exc:
            self.status_var.set(f"Could not display encrypted peer frame: {str(exc)[:120]}")

    def _handle_message(self, msg):
        kind = msg.get("type")
        if kind == "connected":
            peers = msg.get("devices", [])
            role = "Owner" if msg.get("role") == "owner" else "Member"
            for peer in peers:
                peer_id = str(peer.get("id", ""))
                if peer_id and peer_id != self.config.get("deviceId"):
                    self._send_e2e_key_offer(peer_id)
            self.status_var.set(f"Connected as {role} • {len(peers)} other paired device(s).")
        elif kind == "peer_status":
            peer_id = str(msg.get("deviceId", ""))
            if msg.get("revoked"):
                with self.e2e_lock:
                    state = self.peer_keys.pop(peer_id, None)
                    if state:
                        state["key"][:] = b"\x00" * len(state["key"])
            elif msg.get("online") and peer_id:
                self._send_e2e_key_offer(peer_id)
            self.status_var.set(f"{msg.get('name', 'Device')}: {'online' if msg.get('online') else 'offline'}")
        elif kind == "e2e_key_offer":
            peer_id = str(msg.get("fromDeviceId", ""))
            try:
                key, fingerprint = self.e2e_crypto.derive_peer_key(
                    msg.get("publicKey", ""), self.config.get("sessionId", ""),
                    self.config.get("deviceId", ""), peer_id
                )
                with self.e2e_lock:
                    previous = self.peer_keys.pop(peer_id, None)
                    if previous:
                        previous["key"][:] = b"\x00" * len(previous["key"])
                    self.peer_keys[peer_id] = {"key": bytearray(key), "fingerprint": fingerprint,
                                               "local_confirmed": False, "remote_confirmed": False,
                                               "send_sequence": 0, "recv_screen_sequence": -1,
                                               "recv_camera_sequence": -1}
                approved = messagebox.askyesno(
                    "Shraddha AI • Verify paired-device fingerprint",
                    f"Peer device: {peer_id}\n\nFingerprint:\n{fingerprint}\n\n"
                    "Compare this exact fingerprint with the other device using a separate trusted channel. "
                    "Confirm only if every character matches."
                )
                if approved:
                    sent = self._send_json({"type": "e2e_key_confirm", "targetDeviceId": peer_id,
                                            "fingerprint": fingerprint})
                    with self.e2e_lock:
                        if peer_id in self.peer_keys:
                            self.peer_keys[peer_id]["local_confirmed"] = bool(sent)
                    self.status_var.set("Fingerprint confirmation sent; waiting for the other device.")
                else:
                    with self.e2e_lock:
                        rejected = self.peer_keys.pop(peer_id, None)
                        if rejected:
                            rejected["key"][:] = b"\x00" * len(rejected["key"])
                    self.status_var.set("Peer fingerprint rejected; encrypted sharing remains blocked.")
            except Exception as exc:
                self.status_var.set(f"Rejected peer E2E key offer: {str(exc)[:140]}")
        elif kind == "e2e_key_confirm":
            peer_id = str(msg.get("fromDeviceId", ""))
            with self.e2e_lock:
                state = self.peer_keys.get(peer_id)
                if state and state["fingerprint"] == msg.get("fingerprint"):
                    state["remote_confirmed"] = True
                    trusted = state["local_confirmed"]
                else:
                    trusted = False
            if trusted:
                self.status_var.set("Peer fingerprint confirmed. Mutual trust: READY")
                self._flush_office_result_outbox(peer_id)
                self._flush_workflow_sync_outbox(peer_id)
            elif state and state["fingerprint"] == msg.get("fingerprint"):
                self.status_var.set("Peer fingerprint confirmed; waiting for local confirmation.")
            else:
                self.status_var.set("E2E fingerprint mismatch. Do not trust this peer.")
        elif kind == "data_share_request":
            self._handle_data_share_request(msg)
        elif kind == "data_share_result":
            self._handle_data_share_result(msg)
        elif kind == "file_transfer_start":
            self._handle_incoming_file_start(msg)
        elif kind == "file_transfer_ack":
            self._handle_file_ack(msg)
        elif kind == "file_transfer_resume":
            self._handle_file_resume(msg)
        elif kind == "file_transfer_cancel":
            self._handle_file_cancel(msg)
        elif kind == "e2e_message":
            peer_id = str(msg.get("fromDeviceId", ""))
            message_kind = str(msg.get("messageKind", ""))
            action_id = str(msg.get("actionId", ""))
            action_kind = str(msg.get("actionKind", ""))
            if message_kind == "file_transfer_chunk":
                self._handle_incoming_file_chunk(msg, peer_id)
                return
            if message_kind == "remote_action_result_ack":
                if (action_kind not in {"office_workflow", "office_workflow_resume", "browser_workflow"} or not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id)):
                    self.status_var.set("Blocked malformed Office result acknowledgement.")
                    return
                with self.e2e_lock:
                    state = self.peer_keys.get(peer_id)
                    key = bytes(state["key"]) if state and state["local_confirmed"] and state["remote_confirmed"] else None
                if key is None:
                    self.status_var.set("Blocked Office result acknowledgement from an unverified peer.")
                    return
                try:
                    aad = f"{self.config.get('sessionId', '')}|{peer_id}|{self.config.get('deviceId', '')}|remote_action_result_ack|{action_id}".encode("utf-8")
                    plain = DeviceE2ECrypto.decrypt(key, msg.get("nonce", ""), msg.get("ciphertext", ""), aad)
                    acknowledgement = json.loads(plain.decode("utf-8"))
                    if not isinstance(acknowledgement, dict) or acknowledgement.get("received") is not True:
                        raise ValueError("Office result acknowledgement payload is invalid.")
                    removed = self._ack_office_result(peer_id, action_id, action_kind)
                    self.status_var.set("Android acknowledged the final Office workflow result." if removed else
                                        "Office result acknowledgement received; no matching pending result remained.")
                except Exception as exc:
                    self.status_var.set("Office result acknowledgement rejected: " + str(exc)[:120])
                return
            if message_kind == "workflow_sync_ack":
                request_id = str(msg.get("requestId", ""))
                if not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", request_id):
                    self.status_var.set("Blocked malformed workflow sync acknowledgement ID.")
                    return
                with self.e2e_lock:
                    state = self.peer_keys.get(peer_id)
                    key = bytes(state["key"]) if state and state["local_confirmed"] and state["remote_confirmed"] else None
                if key is None:
                    self.status_var.set("Blocked workflow sync acknowledgement from an unverified peer.")
                    return
                try:
                    aad = f"{self.config.get('sessionId', '')}|{peer_id}|{self.config.get('deviceId', '')}|workflow_sync_ack|{request_id}".encode("utf-8")
                    plain = DeviceE2ECrypto.decrypt(key, msg.get("nonce", ""), msg.get("ciphertext", ""), aad)
                    acknowledgement = json.loads(plain.decode("utf-8"))
                    if not isinstance(acknowledgement, dict) or acknowledgement.get("received") is not True:
                        raise ValueError("Workflow sync acknowledgement payload is invalid.")
                    ack_run_id = acknowledgement.get("runId")
                    ack_workflow_id = acknowledgement.get("workflowId")
                    ack_revision = acknowledgement.get("revision")
                    if (not isinstance(ack_run_id, str) or not re.fullmatch(r"[a-f0-9]{64}", ack_run_id) or
                        not isinstance(ack_workflow_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,64}", ack_workflow_id) or
                        not isinstance(ack_revision, int) or isinstance(ack_revision, bool) or ack_revision < 0):
                        raise ValueError("Workflow sync acknowledgement metadata is malformed.")
                    pending_key = (peer_id, request_id)
                    pending = self.pending_workflow_sync.get(pending_key)
                    expected = {
                        "runId": ack_run_id,
                        "workflowId": ack_workflow_id,
                        "revision": ack_revision,
                    }
                    if pending is not None and any(pending.get(key) != value for key, value in expected.items()):
                        raise ValueError("Workflow sync acknowledgement does not match the pending checkpoint.")
                    if not self._ack_workflow_sync(peer_id, request_id, expected=expected):
                        raise ValueError("Workflow sync acknowledgement could not be committed to the durable outbox.")
                    self.pending_workflow_sync.pop(pending_key, None)
                    self.status_var.set("Duplicate workflow checkpoint acknowledgement safely ignored." if pending is None else
                                        "Android received the live Windows workflow checkpoint.")
                except Exception as exc:
                    self.status_var.set("Workflow sync acknowledgement rejected: " + str(exc)[:120])
                return
            if message_kind == "workflow_sync":
                request_id = str(msg.get("requestId", ""))
                if not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", request_id):
                    self.status_var.set("Blocked malformed workflow synchronization message ID.")
                    return
                with self.e2e_lock:
                    state = self.peer_keys.get(peer_id)
                    if not state or not state["local_confirmed"] or not state["remote_confirmed"]:
                        state = None
                    key = bytes(state["key"]) if state else None
                if key is None:
                    self.status_var.set("Blocked workflow sync from an unverified peer.")
                    return
                try:
                    aad = f"{self.config.get('sessionId', '')}|{peer_id}|{self.config.get('deviceId', '')}|workflow_sync|{request_id}".encode("utf-8")
                    plain = DeviceE2ECrypto.decrypt(key, msg.get("nonce", ""), msg.get("ciphertext", ""), aad)
                    envelope = WorkflowSyncEnvelope.from_json(plain.decode("utf-8"))
                    if envelope.message_id != request_id:
                        raise ValueError("Message ID does not match encrypted relay correlation.")
                except Exception as exc:
                    self.status_var.set("Workflow sync rejected: " + str(exc)[:120])
                    return
                receipt_key = peer_id + "|" + envelope.workflow_id
                previous = self.workflow_sync_receipts.get(receipt_key)
                if previous is not None:
                    if not isinstance(previous, dict) or not isinstance(previous.get("revision"), int) or isinstance(previous.get("revision"), bool):
                        self.status_var.set("Blocked malformed local workflow sync receipt; manual recovery is required.")
                        return
                    same_run = previous.get("runId") == envelope.run_id
                    if same_run and envelope.revision <= previous["revision"]:
                        self.status_var.set("Ignored duplicate or stale workflow checkpoint.")
                        self._send_e2e_message(peer_id, "workflow_sync_ack", {"received": True, "runId": envelope.run_id, "workflowId": envelope.workflow_id, "revision": envelope.revision}, request_id)
                        return
                    if not same_run and not (envelope.event.value == "PLAN_SNAPSHOT" and envelope.revision == 0):
                        self.status_var.set("Blocked workflow run replacement without a fresh plan snapshot.")
                        return
                # Persist a bounded, content-free progress snapshot as well as the
                # replay receipt. Never mirror document text, cell values, formulas,
                # tokens, or arbitrary payload fields from the phone to this config.
                safe_payload = safe_progress_snapshot(envelope.payload)
                self.workflow_sync_receipts[receipt_key] = {
                    "runId": envelope.run_id, "revision": envelope.revision,
                    "messageId": envelope.message_id, "event": envelope.event.value,
                    "receivedAtMillis": envelope.created_at_millis,
                    "snapshot": safe_payload,
                }
                self.config["workflowSyncReceipts"] = dict(list(self.workflow_sync_receipts.items())[-256:])
                try:
                    self._save_config()
                except Exception:
                    if previous is None:
                        self.workflow_sync_receipts.pop(receipt_key, None)
                    else:
                        self.workflow_sync_receipts[receipt_key] = previous
                    self.config["workflowSyncReceipts"] = dict(self.workflow_sync_receipts)
                    self.status_var.set("Workflow sync receipt could not be persisted; message not acknowledged.")
                    return
                ack = {"received": True, "runId": envelope.run_id, "workflowId": envelope.workflow_id, "revision": envelope.revision}
                sent = self._send_e2e_message(peer_id, "workflow_sync_ack", ack, request_id)
                self.status_var.set("Workflow checkpoint synchronized and persisted." if sent else "Workflow checkpoint persisted; acknowledgement delivery is pending.")
                return
            if message_kind == "remote_action_result":
                self._handle_phone_remote_action_result(msg, peer_id, action_id, action_kind)
                return
            if message_kind == "translation_request":
                request_id = str(msg.get("requestId", ""))
                if not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", request_id):
                    self.status_var.set("Blocked malformed translation request ID.")
                    return
                with self.e2e_lock:
                    state = self.peer_keys.get(peer_id)
                    if not state or not state["local_confirmed"] or not state["remote_confirmed"]:
                        state = None
                    key = bytes(state["key"]) if state else None
                if key is None:
                    self.status_var.set("Blocked translation: peer fingerprint is not mutually verified.")
                    return
                try:
                    aad = f"{self.config.get('sessionId', '')}|{peer_id}|{self.config.get('deviceId', '')}|translation_request|{request_id}".encode("utf-8")
                    plain = DeviceE2ECrypto.decrypt(key, msg.get("nonce", ""), msg.get("ciphertext", ""), aad)
                    payload = json.loads(plain.decode("utf-8"))
                    if not isinstance(payload, dict):
                        raise ValueError("Invalid translation payload.")
                    text_value = payload.get("text")
                    source = str(payload.get("sourceLanguage", "")).strip().lower()
                    target = str(payload.get("targetLanguage", "")).strip().lower()
                    if not isinstance(text_value, str) or not text_value.strip() or len(text_value) > 5000 or "\x00" in text_value:
                        raise ValueError("Translation text must contain 1–5000 valid characters.")
                    if source not in {"hi", "mr", "sa", "en"} or target not in {"hi", "mr", "sa", "en"} or source == target:
                        raise ValueError("Unsupported translation language pair.")
                except Exception as exc:
                    self.status_var.set(f"Translation request rejected: {str(exc)[:140]}")
                    return
                now = time.time()
                with self.e2e_lock:
                    self.seen_translation_requests = {k: v for k, v in self.seen_translation_requests.items() if now - v < 900}
                    replay_key = (peer_id, request_id)
                    if replay_key in self.seen_translation_requests:
                        self.status_var.set("Blocked replayed translation request.")
                        return
                    self.seen_translation_requests[replay_key] = now
                def approve_translation():
                    approved = messagebox.askyesno(
                        "Shraddha AI • Offline translation request",
                        f"Paired device requests local translation ({source} → {target}).\n\n"
                        f"Text ({len(text_value)} characters):\n{text_value[:1200]}\n\n"
                        "Approve processing on this Windows PC? The text stays in the local model runtime.",
                        parent=self.root
                    )
                    if not approved:
                        self._send_e2e_message(peer_id, "translation_response",
                            {"ok": False, "error": "Translation was declined on the Windows PC.", "sourceLanguage": source, "targetLanguage": target}, request_id)
                        self.status_var.set("Translation request declined locally.")
                        return
                    self.status_var.set("Loading local offline translation model…")
                    def translate_worker():
                        try:
                            try:
                                from .language_runtime import IndicTrans2Runtime
                            except ImportError:
                                from language_runtime import IndicTrans2Runtime
                            with self.translation_runtime_lock:
                                if self.translation_runtime is None:
                                    self.translation_runtime = IndicTrans2Runtime()
                                runtime = self.translation_runtime
                            result = runtime.translate(text_value, source, target)
                            response = {"ok": True, "translation": result[:20000], "sourceLanguage": source, "targetLanguage": target}
                        except Exception as exc:
                            response = {"ok": False, "error": str(exc)[:500], "sourceLanguage": source, "targetLanguage": target}
                        sent = self._send_e2e_message(peer_id, "translation_response", response, request_id)
                        self.root.after(0, lambda: self.status_var.set(
                            "Offline translation result sent securely." if sent else
                            "Translation finished, but the encrypted response could not be delivered."
                        ))
                    threading.Thread(target=translate_worker, daemon=True).start()
                self._invoke_on_ui_thread(approve_translation)
                return
            if message_kind != "remote_action" or not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id):
                self.status_var.set("Ignored unsupported encrypted peer message.")
                return
            with self.e2e_lock:
                state = self.peer_keys.get(peer_id)
                if not state or not state["local_confirmed"] or not state["remote_confirmed"]:
                    state = None
                key = bytes(state["key"]) if state else None
            if key is None:
                self.status_var.set("Blocked encrypted action: peer fingerprint is not mutually verified.")
                return
            try:
                aad = f"{self.config.get('sessionId', '')}|{peer_id}|{self.config.get('deviceId', '')}|remote_action|{action_id}".encode("utf-8")
                plain = DeviceE2ECrypto.decrypt(key, msg.get("nonce", ""), msg.get("ciphertext", ""), aad)
                payload = json.loads(plain.decode("utf-8"))
                action = validate_remote_action_envelope(payload, action_kind)
                if not action or action.get("kind") != action_kind:
                    raise ValueError("Action payload or action-kind binding is invalid.")
            except Exception as exc:
                self.status_var.set(f"Encrypted action rejected: {str(exc)[:140]}")
                return
            if not self._claim_remote_action(peer_id, action_id):
                self.status_var.set("Blocked replayed remote action ID.")
                self._send_e2e_message(peer_id, "remote_action_result", {"ok": False, "reason": "Duplicate action ID rejected."}, action_id, action_kind)
                return
            if not self.remote_var.get() or not control_grant_is_valid(peer_id, self.control_grant_peer, self.control_grant_until, time.time()):
                self.status_var.set("Ignored action: no active local PC approval.")
                self._send_e2e_message(peer_id, "remote_action_result",
                                       {"ok": False, "reason": "No active local PC approval."},
                                       action_id, action_kind)
                return
            approval_summary = remote_action_approval_summary(peer_id, action)
            if not approval_summary:
                self.status_var.set("Blocked remote action: could not create a safe approval summary.")
                self._send_e2e_message(peer_id, "remote_action_result",
                                       {"ok": False, "result": "Local approval summary validation failed."},
                                       action_id, action_kind)
                return
            if action.get("kind") in {"akkps_open", "akkps_runner", "akkps_inspect", "akkps_module", "akkps_workflow", "office_workflow", "office_workflow_resume", "office_workflow_recoveries", "website_operator", "browser_workflow"}:
                try:
                    self._invoke_on_ui_thread(
                        lambda: self._approve_and_execute_akkps_remote(action, peer_id, action_id, action_kind, approval_summary)
                    )
                except Exception as exc:
                    message = f"AKKPS UI-thread action was not completed: {str(exc)[:160]}"
                    self.status_var.set(message)
                    self._send_e2e_message(peer_id, "remote_action_result",
                                           {"ok": False, "result": message[:240]}, action_id, action_kind)
                return
            approved = messagebox.askyesno(
                "Shraddha AI • Approve this exact PC action",
                approval_summary + "\\n\\nApprove only this single action? A separate approval is required for every command."
            )
            if not approved:
                self.status_var.set("Remote action rejected by the local Windows user.")
                self._send_e2e_message(peer_id, "remote_action_result",
                                       {"ok": False, "result": "Rejected by local Windows user."},
                                       action_id, action_kind)
                return
            self._execute(action, peer_id, action_id)
        elif kind == "remote_action":
            self.status_var.set("Blocked plaintext remote action. E2E encryption is mandatory.")
        elif kind == "control_result":
            target_id = str(msg.get("targetDeviceId", ""))
            if target_id != self.phone_control_peer:
                return
            if msg.get("approved") is True:
                minutes = max(1, min(5, int(msg.get("expiresInMinutes", 5))))
                self.phone_control_grant_until = time.time() + minutes * 60
                self.status_var.set(f"Android approved control for {minutes} minutes. Each action still needs phone approval.")
            else:
                self.phone_control_grant_until = 0
                self.status_var.set(f"Android denied control request: {str(msg.get('reason', 'Denied'))[:140]}")
        elif kind == "control_request":
            requester = str(msg.get("requesterName", "Paired device"))[:80]
            requester_id = str(msg.get("fromDeviceId", ""))[:80]
            minutes = max(1, min(5, int(msg.get("requestedMinutes", 5))))
            approved = messagebox.askyesno(
                "Shraddha AI • Remote control request",
                f"{requester} wants to control this PC for up to {minutes} minutes.\n\n"
                "Approve only if you initiated this request on your phone."
            )
            self._send_json({
                "type": "control_response", "requesterDeviceId": requester_id,
                "approved": bool(approved), "minutes": minutes
            })
            self.control_grant_until = time.time() + minutes * 60 if approved else 0
            self.control_grant_peer = requester_id if approved else None
            self.status_var.set("Remote control approved." if approved else "Remote control request denied.")
        elif kind == "permission_status":
            self.status_var.set("Peer permissions updated.")

    def request_phone_control(self):
        peer_id = self.remote_target_var.get().strip()
        if not peer_id or not self.is_e2e_trusted(peer_id):
            self.status_var.set("Select an Android device with a mutually verified fingerprint first.")
            return
        self.phone_control_peer = peer_id
        self.phone_control_grant_until = 0
        if self._send_json({"type": "control_request", "targetDeviceId": peer_id, "minutes": 5}):
            self.status_var.set("Phone control request sent. Unlock Android and approve the request there.")
        else:
            self.status_var.set("Could not request phone control: relay is disconnected.")

    def send_remote_action_to_phone(self):
        peer_id = self.remote_target_var.get().strip()
        if not control_grant_is_valid(peer_id, self.phone_control_peer, self.phone_control_grant_until, time.time()):
            self.status_var.set("First request Phone Control and approve the session on Android.")
            return
        if not peer_id or not self.is_e2e_trusted(peer_id):
            self.status_var.set("Select a paired Android device with a mutually verified fingerprint first.")
            return
        try:
            action = parse_android_command(self.remote_value_var.get())
        except ValueError as exc:
            self.status_var.set(str(exc))
            return
        import secrets
        action_id = secrets.token_urlsafe(18).replace("-", "_")
        kind = action["kind"]
        sent = self._send_e2e_message(peer_id, "remote_action", action, action_id, kind)
        self.status_var.set("Encrypted command sent. Android will show its own consent and per-action approval." if sent
                            else "Could not send command. Check connection and peer verification.")

    def _handle_phone_remote_action_result(self, msg, peer_id, action_id, action_kind):
        if not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id):
            return
        with self.e2e_lock:
            state = self.peer_keys.get(peer_id)
            key = bytes(state["key"]) if state and state["local_confirmed"] and state["remote_confirmed"] else None
        if key is None:
            return
        try:
            aad = f"{self.config.get('sessionId', '')}|{peer_id}|{self.config.get('deviceId', '')}|remote_action_result|{action_id}".encode("utf-8")
            plain = DeviceE2ECrypto.decrypt(key, msg.get("nonce", ""), msg.get("ciphertext", ""), aad)
            result = json.loads(plain.decode("utf-8"))
            if not valid_phone_remote_action_result(result, action_kind):
                raise ValueError("Encrypted Android action result failed its authenticated payload contract.")
            outcome = "reported success" if result["ok"] else "reported failure"
            self.status_var.set(f"Android {action_kind}: {outcome} — {result['result'][:220]}")
        except Exception as exc:
            self.status_var.set(f"Could not verify Android action result: {str(exc)[:120]}")

    def _pc_transfer_state_path(self):
        return CONFIG_PATH.parent / "incoming-transfers.json"

    def _load_pc_incoming(self):
        try:
            raw = json.loads(self._pc_transfer_state_path().read_text(encoding="utf-8"))
            restored = {}
            if not isinstance(raw, dict):
                return restored
            for transfer_id, item in raw.items():
                if (not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", transfer_id) or
                        not isinstance(item, dict) or
                        not isinstance(item.get("path"), str) or len(item["path"]) > 1024 or
                        not isinstance(item.get("peer"), str) or
                        not re.fullmatch(r"[a-f0-9]{64}", str(item.get("sha256", "")))):
                    continue
                part = Path(item["path"] + ".shraddha-part")
                size = item.get("size")
                chunks = item.get("chunks")
                if type(size) is not int or type(chunks) is not int or not valid_transfer_manifest(
                        transfer_id, size, chunks, item.get("sha256", "")):
                    continue
                if not part.is_file() or part.stat().st_size != size:
                    continue
                received = {i for i in item.get("received", []) if type(i) is int and 0 <= i < chunks}
                restored[transfer_id] = {
                    "peer": item["peer"], "path": item["path"], "size": size,
                    "chunks": chunks, "sha256": item["sha256"], "received": received
                }
            return restored
        except Exception:
            return {}

    def _persist_pc_incoming(self):
        try:
            path = self._pc_transfer_state_path()
            path.parent.mkdir(parents=True, exist_ok=True)
            payload = {
                transfer_id: {
                    "peer": item["peer"], "path": item["path"], "size": item["size"],
                    "chunks": item["chunks"], "sha256": item["sha256"],
                    "received": sorted(item["received"])
                }
                for transfer_id, item in self.pc_incoming.items()
            }
            temp = path.with_suffix(".tmp")
            with temp.open("w", encoding="utf-8") as output:
                output.write(json.dumps(payload))
                output.flush()
                os.fsync(output.fileno())
            temp.replace(path)
            return True
        except Exception as exc:
            self.status_var.set(f"Could not save transfer recovery state: {str(exc)[:100]}")
            return False

    def choose_file_for_phone(self):
        peer_id = __import__("tkinter.simpledialog", fromlist=["askstring"]).askstring(
            "Send to paired phone", "Enter the paired Android device ID:", parent=self.root)
        if not peer_id:
            return
        path = filedialog.askopenfilename(title="Choose a file to send to Android")
        if not path:
            return
        try:
            file_path = Path(path)
            size = file_path.stat().st_size
            if size < 1 or size > MAX_PC_FILE_BYTES:
                raise ValueError(f"File size must be between 1 byte and {MAX_PC_FILE_BYTES // (1024 * 1024)} MiB.")
            import secrets
            digest = sha256_file(file_path)
            request_id = secrets.token_urlsafe(18).replace("-", "_")
            transfer_id = secrets.token_urlsafe(18).replace("-", "_")
            self.pending_pc_send = {
                "peer": peer_id.strip(), "path": str(file_path), "name": file_path.name[:120],
                "size": size, "sha256": digest, "requestId": request_id, "transferId": transfer_id
            }
            sent = self._send_json({
                "type": "data_share_request", "targetDeviceId": peer_id.strip(),
                "category": "documents", "requestId": request_id,
                "itemLabel": file_path.name[:120]
            })
            if not sent:
                self.pending_pc_send = None
                raise RuntimeError("Relay is not connected.")
            self.status_var.set("File selected. Waiting for the Android user to approve Documents access.")
        except Exception as exc:
            self.status_var.set(f"Could not prepare file: {str(exc)[:160]}")

    def retry_pc_file_transfer(self):
        pending = self.pending_pc_send
        if not pending:
            self.status_var.set("No pending PC-to-Android file transfer to retry.")
            return
        peer_id = pending.get("peer")
        if not peer_id or not self.is_e2e_trusted(peer_id):
            self.status_var.set("Retry blocked: verify the paired Android device fingerprint on both devices first.")
            return
        path = Path(pending.get("path", ""))
        try:
            if not path.is_file() or path.stat().st_size != pending.get("size"):
                raise ValueError("The selected source file is missing or its size has changed.")
            if sha256_file(path) != pending.get("sha256"):
                raise ValueError("The selected source file changed after the transfer began; select it again.")
            queue = pending.setdefault("send_queue", [])
            in_flight = pending.setdefault("in_flight", set())
            retry_count = prepare_retry_queue(queue, in_flight)
            if retry_count == 0:
                self.status_var.set("No unacknowledged chunks remain. Ask the Android receiver to tap Resume / Retry to reconcile its saved bitmap.")
                return
            self.status_var.set(f"Retrying {retry_count} pending chunk(s) to the verified paired device…")
            self._pump_pc_file_chunks()
        except Exception as exc:
            self.status_var.set(f"Could not retry file transfer: {str(exc)[:160]}")

    def _handle_data_share_request(self, msg):
        peer_id = str(msg.get("fromDeviceId", ""))[:80]
        request_id = str(msg.get("requestId", ""))
        category = str(msg.get("category", ""))
        if not peer_id or category != "documents" or not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", request_id):
            return
        approved = messagebox.askyesno(
            "Shraddha AI • Incoming file permission",
            f"Paired device {peer_id} requests Documents sharing.\n\nApprove only if you initiated this transfer."
        )
        self._send_json({
            "type": "data_share_response", "requesterDeviceId": peer_id,
            "category": category, "requestId": request_id,
            "approved": bool(approved), "minutes": 5
        })

    def _handle_data_share_result(self, msg):
        pending = self.pending_pc_send
        if not pending or msg.get("requestId") != pending["requestId"]:
            return
        if not msg.get("approved"):
            self.pending_pc_send = None
            self.status_var.set("Android user denied file transfer.")
            return
        chunks = chunk_count_for_size(pending["size"])
        sent = self._send_json({
            "type": "file_transfer_start", "targetDeviceId": pending["peer"],
            "requestId": pending["requestId"], "transferId": pending["transferId"],
            "fileName": pending["name"], "sizeBytes": pending["size"],
            "chunkCount": chunks, "sha256": pending["sha256"]
        })
        self.status_var.set("Transfer manifest sent; waiting for Android user to accept and choose a save location." if sent
                            else "Could not send transfer manifest.")

    def _handle_file_ack(self, msg):
        pending = self.pending_pc_send
        if (not pending or msg.get("transferId") != pending["transferId"] or
                msg.get("fromDeviceId") != pending["peer"]):
            return
        index = msg.get("index", -2)
        if not isinstance(index, int) or isinstance(index, bool):
            return
        if index == -1 and msg.get("ok") is True and msg.get("complete") is not True:
            self._send_pc_file_chunks(list(all_chunk_indexes(pending["size"])))
        elif msg.get("complete") is True:
            if msg.get("ok") is True:
                self.pending_pc_send = None
                self.status_var.set("Android receiver verified and saved the file (completion acknowledged).")
            else:
                self.status_var.set("Receiver could not verify the transfer. Resume only after checking the destination.")
        elif index >= 0:
            in_flight = pending.setdefault("in_flight", set())
            if msg.get("ok") is not True:
                # Release the window slot and retain this chunk for explicit retry.
                requeue_rejected_chunk(pending.setdefault("send_queue", []), in_flight, index)
                self.status_var.set(f"Receiver rejected file chunk {index + 1}; transfer paused. Tap Resume / Retry after checking receiver storage.")
                return
            if index in in_flight:
                in_flight.remove(index)
                self._pump_pc_file_chunks()
            self.status_var.set(f"Android acknowledged file chunk {index + 1}.")


    def _send_pc_file_chunks(self, indexes):
        pending = self.pending_pc_send
        if not pending or not self.is_e2e_trusted(pending["peer"]):
            self.status_var.set("File send blocked: verify the Android peer fingerprint on both devices first.")
            return
        pending["send_queue"] = list(indexes)
        pending["in_flight"] = set()
        self._pump_pc_file_chunks()

    def _pump_pc_file_chunks(self):
        pending = self.pending_pc_send
        if not pending or not self.is_e2e_trusted(pending["peer"]):
            return
        queue = pending.setdefault("send_queue", [])
        in_flight = pending.setdefault("in_flight", set())
        try:
            batch = take_chunk_window(queue, in_flight, max_index=chunk_count_for_size(pending["size"]))
            if not batch:
                if not queue and not in_flight:
                    self.status_var.set("All chunks acknowledged by receiver. Waiting for final SHA-256 completion.")
                return
            with Path(pending["path"]).open("rb") as source:
                for index in batch:
                    source.seek(index * FILE_CHUNK_BYTES)
                    data = source.read(FILE_CHUNK_BYTES)
                    expected = expected_chunk_bytes(pending["size"], chunk_count_for_size(pending["size"]), index)
                    if len(data) != expected:
                        raise ValueError(f"Unexpected file length for chunk {index}")
                    if not data:
                        raise ValueError(f"Missing file bytes for chunk {index}")
                    self._send_encrypted_file_chunk(pending["peer"], pending["transferId"], index, data)
            self.status_var.set(f"Sent {len(batch)} chunks; {len(in_flight)} awaiting receiver acknowledgement.")
        except Exception as exc:
            failed_batch = batch if "batch" in locals() else []
            for index in failed_batch:
                in_flight.discard(index)
            # Requeue unsent and ambiguously sent chunks. The receiver deduplicates
            # indexes and validates SHA-256, so retrying this bounded batch is safe.
            queue[:0] = [index for index in failed_batch if index not in queue]
            self.status_var.set(f"File transfer paused; {len(queue)} chunks queued for retry: {str(exc)[:120]}")


    def _send_encrypted_file_chunk(self, peer_id, transfer_id, index, data):
        with self.e2e_lock:
            state = self.peer_keys.get(peer_id)
            if not state or not state["local_confirmed"] or not state["remote_confirmed"]:
                raise ValueError("Peer is not mutually verified")
            key = bytes(state["key"])
        source_id = str(self.config.get("deviceId", ""))
        session_id = str(self.config.get("sessionId", ""))
        aad = f"{session_id}|{source_id}|{peer_id}|file_transfer_chunk|{transfer_id}:{index}".encode("utf-8")
        payload = json.dumps({"payload": base64.b64encode(data).decode("ascii")}, separators=(",", ":")).encode("utf-8")
        nonce, ciphertext = DeviceE2ECrypto.encrypt(key, payload, aad)
        if not self._send_json({
            "type": "e2e_message", "targetDeviceId": peer_id,
            "messageKind": "file_transfer_chunk", "transferId": transfer_id,
            "index": index, "nonce": nonce, "ciphertext": ciphertext
        }):
            raise RuntimeError(f"Relay send failed at chunk {index}")

    def _handle_incoming_file_start(self, msg):
        peer_id = msg.get("fromDeviceId")
        transfer_id = msg.get("transferId")
        if not isinstance(peer_id, str) or not isinstance(transfer_id, str):
            self.status_var.set("Rejected malformed incoming file identifiers.")
            return
        size = msg.get("sizeBytes")
        chunks = msg.get("chunkCount")
        digest = msg.get("sha256", "")
        if not self.is_e2e_trusted(peer_id):
            self._send_json({"type": "file_transfer_cancel", "targetDeviceId": peer_id,
                             "transferId": transfer_id, "reason": "peer_not_verified"})
            return
        if not valid_transfer_manifest(transfer_id, size, chunks, digest):
            self.status_var.set("Rejected invalid incoming file manifest.")
            self._send_json({"type": "file_transfer_cancel", "targetDeviceId": peer_id,
                             "transferId": transfer_id, "reason": "invalid_manifest"})
            return
        existing = self.pc_incoming.get(transfer_id)
        if existing:
            part_path = Path(existing["path"] + ".shraddha-part")
            if (existing["peer"] != peer_id or existing["size"] != size or
                    existing["chunks"] != chunks or existing["sha256"] != digest):
                self._send_json({"type": "file_transfer_cancel", "targetDeviceId": peer_id,
                                 "transferId": transfer_id, "reason": "transfer_manifest_changed"})
                return
            if not part_path.is_file() or part_path.stat().st_size != size:
                self.pc_incoming.pop(transfer_id, None)
                self._persist_pc_incoming()
                self._send_json({"type": "file_transfer_cancel", "targetDeviceId": peer_id,
                                 "transferId": transfer_id, "reason": "resume_state_unavailable"})
                return
            if not self._persist_pc_incoming():
                self._send_json({"type": "file_transfer_cancel", "targetDeviceId": peer_id,
                                 "transferId": transfer_id, "reason": "recovery_state_unavailable"})
                return
            self._send_json({"type": "file_transfer_ack", "targetDeviceId": peer_id,
                             "transferId": transfer_id, "index": -1, "complete": False, "ok": True})
            self.status_var.set(f"Resuming {Path(existing['path']).name}; saved chunks are retained.")
            return
        if not can_accept_incoming_transfer(self.pc_incoming, transfer_id):
            self.status_var.set("Rejected concurrent incoming file transfer; finish or cancel the active transfer first.")
            self._send_json({"type": "file_transfer_cancel", "targetDeviceId": peer_id,
                             "transferId": transfer_id, "reason": "receiver_busy"})
            return
        destination = filedialog.asksaveasfilename(
            title="Choose where to save incoming file",
            initialfile=Path(str(msg.get("fileName", "received-file"))).name
        )
        if not destination:
            self._send_json({"type": "file_transfer_cancel", "targetDeviceId": peer_id,
                             "transferId": transfer_id, "reason": "user_cancelled"})
            return
        self.pc_incoming[transfer_id] = {
            "peer": peer_id, "path": destination, "size": size, "chunks": chunks,
            "sha256": digest, "received": set()
        }
        with open(destination + ".shraddha-part", "wb") as output:
            output.truncate(size)
        if not self._persist_pc_incoming():
            self.pc_incoming.pop(transfer_id, None)
            Path(destination + ".shraddha-part").unlink(missing_ok=True)
            self._send_json({"type": "file_transfer_cancel", "targetDeviceId": peer_id,
                             "transferId": transfer_id, "reason": "recovery_state_unavailable"})
            return
        self._send_json({"type": "file_transfer_ack", "targetDeviceId": peer_id,
                         "transferId": transfer_id, "index": -1, "complete": False, "ok": True})
        self.status_var.set(f"Receiving {Path(destination).name} from paired Android device…")

    def _handle_incoming_file_chunk(self, msg, peer_id):
        transfer_id = str(msg.get("transferId", ""))
        transfer = self.pc_incoming.get(transfer_id)
        if not transfer or transfer["peer"] != peer_id or not self.is_e2e_trusted(peer_id):
            return
        raw_index = msg.get("index", -1)
        if not isinstance(raw_index, int) or isinstance(raw_index, bool):
            return
        index = raw_index
        if not 0 <= index < transfer["chunks"]:
            return
        try:
            with self.e2e_lock:
                state = self.peer_keys.get(peer_id)
                key = bytes(state["key"]) if state else None
            if key is None:
                return
            aad = f"{self.config.get('sessionId', '')}|{peer_id}|{self.config.get('deviceId', '')}|file_transfer_chunk|{transfer_id}:{index}".encode("utf-8")
            plain = DeviceE2ECrypto.decrypt(key, msg.get("nonce", ""), msg.get("ciphertext", ""), aad)
            payload = json.loads(plain.decode("utf-8"))
            data = base64.b64decode(payload["payload"], validate=True)
            expected = expected_chunk_bytes(transfer["size"], transfer["chunks"], index)
            if len(data) != expected:
                raise ValueError("Chunk length mismatch")
            if index not in transfer["received"]:
                with open(transfer["path"] + ".shraddha-part", "r+b") as output:
                    output.seek(index * FILE_CHUNK_BYTES)
                    output.write(data)
                    output.flush()
                    # Persist chunk bytes before persisting the received bitmap or ACKing.
                    os.fsync(output.fileno())
                transfer["received"].add(index)
                if not self._persist_pc_incoming():
                    transfer["received"].discard(index)
                    raise TransferPersistenceError("Could not persist the received-chunk bitmap; chunk acknowledgement withheld.")
            self._send_json({"type": "file_transfer_ack", "targetDeviceId": peer_id,
                             "transferId": transfer_id, "index": index, "complete": False, "ok": True})
            if len(transfer["received"]) == transfer["chunks"]:
                digest = sha256_file(transfer["path"] + ".shraddha-part")
                if digest != transfer["sha256"]:
                    raise ValueError("SHA-256 mismatch; refusing to save corrupted file")
                os.replace(transfer["path"] + ".shraddha-part", transfer["path"])
                self._send_json({"type": "file_transfer_ack", "targetDeviceId": peer_id,
                                 "transferId": transfer_id, "index": -1, "complete": True, "ok": True})
                self.pc_incoming.pop(transfer_id, None)
                self._persist_pc_incoming()
                self.status_var.set("Incoming file saved and SHA-256 verified.")
        except TransferPersistenceError as exc:
            self.status_var.set(f"Incoming file paused safely: {str(exc)[:140]}")
            self._send_json({"type": "file_transfer_ack", "targetDeviceId": peer_id,
                             "transferId": transfer_id, "index": index, "complete": False, "ok": False})
        except Exception as exc:
            self.status_var.set(f"Incoming file rejected: {str(exc)[:140]}")
            self._send_json({"type": "file_transfer_cancel", "targetDeviceId": peer_id,
                             "transferId": transfer_id, "reason": "integrity_or_protocol_error"})
            Path(transfer["path"] + ".shraddha-part").unlink(missing_ok=True)
            self.pc_incoming.pop(transfer_id, None)
            self._persist_pc_incoming()

    def _handle_file_resume(self, msg):
        transfer_id = str(msg.get("transferId", ""))
        incoming = self.pc_incoming.get(transfer_id)
        if incoming:
            peer_id = str(msg.get("fromDeviceId", ""))
            if not peer_id or peer_id != incoming["peer"] or not self.is_e2e_trusted(peer_id):
                return
            missing = [i for i in range(incoming["chunks"]) if i not in incoming["received"]]
            self._send_json({"type": "file_transfer_resume", "targetDeviceId": peer_id,
                             "transferId": transfer_id, "chunkCount": incoming["chunks"],
                             "missingIndexes": missing})
            self.status_var.set(f"Resume response sent: {len(missing)} missing chunks.")
            return
        pending = self.pending_pc_send
        if (not pending or transfer_id != pending["transferId"] or
                msg.get("fromDeviceId") != pending["peer"] or not self.is_e2e_trusted(pending["peer"])):
            return
        missing = validate_resume_indexes(
            msg.get("missingIndexes"), msg.get("chunkCount"), chunk_count_for_size(pending["size"])
        )
        if missing is None:
            self.status_var.set("Rejected invalid file-transfer resume manifest.")
            return
        self._send_pc_file_chunks(missing)

    def _handle_file_cancel(self, msg):
        transfer_id = str(msg.get("transferId", ""))
        sender = str(msg.get("fromDeviceId", ""))
        pending = self.pending_pc_send
        incoming = self.pc_incoming.get(transfer_id)
        if pending and pending.get("transferId") == transfer_id:
            if sender != pending.get("peer") or not self.is_e2e_trusted(pending["peer"]):
                return
            self.pending_pc_send = None
        elif incoming:
            if sender != incoming.get("peer") or not self.is_e2e_trusted(incoming["peer"]):
                return
            self.pc_incoming.pop(transfer_id, None)
            Path(incoming["path"] + ".shraddha-part").unlink(missing_ok=True)
            self._persist_pc_incoming()
        else:
            return
        self.status_var.set(f"File transfer cancelled: {str(msg.get('reason', 'cancelled'))[:120]}")

    def _send_e2e_key_offer(self, peer_id):
        if not peer_id or peer_id == self.config.get("deviceId"):
            return False
        return self._send_json({
            "type": "e2e_key_offer", "targetDeviceId": peer_id,
            "publicKey": self.e2e_crypto.public_key_base64()
        })

    def is_e2e_trusted(self, peer_id):
        with self.e2e_lock:
            state = self.peer_keys.get(peer_id)
            return bool(state and state["local_confirmed"] and state["remote_confirmed"])

    def _clear_peer_keys(self):
        with self.e2e_lock:
            for state in self.peer_keys.values():
                state["key"][:] = b"\x00" * len(state["key"])
            self.peer_keys.clear()

    def _send_e2e_message(self, peer_id, kind, payload, action_id, action_kind=""):
        with self.e2e_lock:
            state = self.peer_keys.get(peer_id)
            if not state or not state["local_confirmed"] or not state["remote_confirmed"]:
                return False
            key = bytes(state["key"])
        source_id = str(self.config.get("deviceId", ""))
        target_id = peer_id
        session_id = str(self.config.get("sessionId", ""))
        aad = f"{session_id}|{source_id}|{target_id}|{kind}|{action_id}".encode("utf-8")
        if kind == "remote_action_result":
            payload = dict(payload)
            payload["action_kind"] = action_kind
        nonce, ciphertext = DeviceE2ECrypto.encrypt(key, json.dumps(payload, separators=(",", ":")).encode("utf-8"), aad)
        envelope = {
            "type": "e2e_message", "targetDeviceId": target_id, "messageKind": kind,
            "nonce": nonce, "ciphertext": ciphertext
        }
        if kind in {"translation_response", "workflow_sync", "workflow_sync_ack"}:
            envelope["requestId"] = action_id
        else:
            envelope["actionId"] = action_id
        if action_kind:
            envelope["actionKind"] = action_kind
        return self._send_json(envelope)

    def _workflow_sync_outbox_path(self):
        return CONFIG_PATH.parent / "workflow-sync-outbox.json"

    def _persist_workflow_sync_outbox(self, items):
        if len(items) > 128:
            raise ValueError("Workflow sync outbox is full; pending checkpoints were not discarded.")
        path = self._workflow_sync_outbox_path()
        path.parent.mkdir(parents=True, exist_ok=True)
        temporary = path.with_suffix(".tmp")
        encoded = json.dumps(items, ensure_ascii=False, separators=(",", ":"))
        if len(encoded.encode("utf-8")) > 512 * 1024:
            raise ValueError("Workflow sync outbox exceeded its size limit.")
        with temporary.open("w", encoding="utf-8", newline="") as stream:
            stream.write(encoded)
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temporary, path)

    def _ack_workflow_sync(self, peer_id, message_id, expected=None):
        """Idempotently remove one authenticated checkpoint from the durable outbox."""
        try:
            with self.workflow_sync_outbox_lock:
                path = self._workflow_sync_outbox_path()
                if not path.exists():
                    return True
                items = json.loads(path.read_text(encoding="utf-8"))
                if not isinstance(items, list):
                    raise ValueError("Workflow sync outbox format is invalid.")
                kept = []
                matched = False
                for item in items:
                    envelope = item.get("envelope") if isinstance(item, dict) else None
                    same_message = (
                        isinstance(item, dict) and item.get("peer_id") == peer_id and
                        isinstance(envelope, dict) and envelope.get("messageId") == message_id
                    )
                    if same_message:
                        if expected and any(envelope.get(key) != value for key, value in expected.items()):
                            raise ValueError("Acknowledgement metadata does not match the durable checkpoint.")
                        matched = True
                    else:
                        kept.append(item)
                if matched:
                    self._persist_workflow_sync_outbox(kept)
                return True
        except Exception as exc:
            self.events.put(("status", "Workflow sync acknowledgement could not update outbox: " + str(exc)[:100]))
            return False

    def _flush_workflow_sync_outbox(self, peer_id=None):
        try:
            with self.workflow_sync_outbox_lock:
                path = self._workflow_sync_outbox_path()
                if not path.exists():
                    return 0
                items = json.loads(path.read_text(encoding="utf-8"))
                if not isinstance(items, list):
                    raise ValueError("Workflow sync outbox format is invalid.")
            sent_count = 0
            for item in items:
                if not isinstance(item, dict):
                    continue
                target = str(item.get("peer_id", ""))
                envelope_data = item.get("envelope")
                if not re.fullmatch(r"[A-Za-z0-9_-]{8,128}", target):
                    continue
                if peer_id and target != peer_id:
                    continue
                if not isinstance(envelope_data, dict):
                    continue
                try:
                    validated = WorkflowSyncEnvelope.from_json(
                        json.dumps(envelope_data, ensure_ascii=False, separators=(",", ":"))
                    )
                except Exception:
                    continue
                if safe_progress_snapshot(validated.payload) != validated.payload:
                    continue
                message_id = validated.message_id
                envelope = validated.to_dict()
                with self.e2e_lock:
                    state = self.peer_keys.get(target)
                    trusted = bool(state and state["local_confirmed"] and state["remote_confirmed"])
                if not trusted:
                    continue
                pending_key = (target, message_id)
                self.pending_workflow_sync[pending_key] = {
                    "runId": envelope.get("runId"), "workflowId": envelope.get("workflowId"),
                    "revision": envelope.get("revision"), "createdAtMillis": int(time.time() * 1000),
                }
                if self._send_e2e_message(target, "workflow_sync", envelope, message_id):
                    sent_count += 1
                else:
                    self.pending_workflow_sync.pop(pending_key, None)
            return sent_count
        except Exception as exc:
            self.events.put(("status", "Workflow sync outbox retry failed: " + str(exc)[:100]))
            return 0

    def _send_workflow_progress(self, peer_id, event, snapshot, workflow_id="office-run"):
        """Persist and send one content-free, encrypted Windows workflow checkpoint."""
        try:
            if not isinstance(snapshot, dict):
                return False
            if not re.fullmatch(r"[A-Za-z0-9_-]{8,128}", str(peer_id)):
                return False
            run_id = str(snapshot.get("run_id", ""))
            revision = snapshot.get("revision")
            if not isinstance(revision, int) or isinstance(revision, bool):
                return False
            envelope = WorkflowSyncEnvelope.create(
                run_id=run_id, workflow_id=workflow_id, revision=revision,
                event=WorkflowSyncEvent(str(event)),
                payload=safe_progress_snapshot(snapshot),
                now_millis=int(time.time() * 1000),
            ).to_dict()
            message_id = envelope["messageId"]
            with self.workflow_sync_outbox_lock:
                path = self._workflow_sync_outbox_path()
                items = json.loads(path.read_text(encoding="utf-8")) if path.exists() else []
                if not isinstance(items, list):
                    raise ValueError("Workflow sync outbox format is invalid.")
                if not any(isinstance(item, dict) and item.get("peer_id") == peer_id and
                           isinstance(item.get("envelope"), dict) and item["envelope"].get("messageId") == message_id
                           for item in items):
                    if len(items) >= 128:
                        raise ValueError("Workflow sync outbox is full; newest checkpoint was not silently dropped.")
                    items.append({"peer_id": peer_id, "envelope": envelope})
                    self._persist_workflow_sync_outbox(items)
            now = int(time.time() * 1000)
            for key, value in list(self.pending_workflow_sync.items()):
                if now - int(value.get("createdAtMillis", now)) > 10 * 60 * 1000:
                    self.pending_workflow_sync.pop(key, None)
            with self.e2e_lock:
                state = self.peer_keys.get(peer_id)
                trusted = bool(state and state["local_confirmed"] and state["remote_confirmed"])
            if trusted:
                pending_key = (peer_id, message_id)
                self.pending_workflow_sync[pending_key] = {
                    "runId": envelope.get("runId"), "workflowId": envelope.get("workflowId"),
                    "revision": envelope.get("revision"), "createdAtMillis": now,
                }
                if not self._send_e2e_message(peer_id, "workflow_sync", envelope, message_id):
                    self.pending_workflow_sync.pop(pending_key, None)
            return True
        except Exception as exc:
            self.events.put(("status", "Live workflow progress could not be queued: " + str(exc)[:120]))
            return False

    def _retry_office_result_outbox(self):
        if self.stop_event.is_set():
            return
        self._flush_office_result_outbox()
        self.root.after(30000, self._retry_office_result_outbox)

    def _office_result_outbox_path(self):
        return CONFIG_PATH.parent / "office-result-outbox.json"

    def _persist_office_result_outbox(self, items):
        if len(items) > 100:
            raise ValueError("Office result outbox is full; pending results were not discarded.")
        path = self._office_result_outbox_path()
        path.parent.mkdir(parents=True, exist_ok=True)
        temporary = path.with_suffix(".tmp")
        encoded = json.dumps(items, ensure_ascii=False, separators=(",", ":"))
        if len(encoded.encode("utf-8")) > 256 * 1024:
            raise ValueError("Office result outbox exceeded its size limit.")
        temporary.write_text(encoded, encoding="utf-8")
        os.replace(temporary, path)

    def _queue_office_result(self, peer_id, action_id, payload, action_kind="office_workflow"):
        if not re.fullmatch(r"[A-Za-z0-9_-]{8,128}", str(peer_id)) or not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", str(action_id)):
            return False
        try:
            path = self._office_result_outbox_path()
            items = json.loads(path.read_text(encoding="utf-8")) if path.exists() else []
            if not isinstance(items, list):
                raise ValueError("Office result outbox format is invalid.")
            clean_payload = {
                "ok": bool(payload.get("ok")),
                "result": str(payload.get("result", ""))[:12500],
            }
            if action_kind not in {"office_workflow", "office_workflow_resume", "browser_workflow"}:
                return False
            item = {"peer_id": peer_id, "action_id": action_id, "action_kind": action_kind, "payload": clean_payload}
            key = (peer_id, action_id)
            items = [entry for entry in items if not (isinstance(entry, dict) and (entry.get("peer_id"), entry.get("action_id")) == key)]
            items.append(item)
            self._persist_office_result_outbox(items)
            return True
        except Exception as exc:
            self.events.put(("status", "Office result could not be queued safely: " + str(exc)[:120]))
            return False

    def _send_or_queue_office_result(self, peer_id, action_id, payload, action_kind="office_workflow"):
        queued = self._queue_office_result(peer_id, action_id, payload, action_kind)
        if queued:
            self._flush_office_result_outbox(peer_id)
        return queued

    def _ack_office_result(self, peer_id, action_id, action_kind):
        try:
            path = self._office_result_outbox_path()
            if not path.exists():
                return False
            items = json.loads(path.read_text(encoding="utf-8"))
            if not isinstance(items, list):
                return False
            remaining = [item for item in items if not (
                isinstance(item, dict) and item.get("peer_id") == peer_id and item.get("action_id") == action_id and item.get("action_kind") == action_kind
            )]
            changed = len(remaining) != len(items)
            if changed:
                self._persist_office_result_outbox(remaining)
            return changed
        except Exception as exc:
            self.events.put(("status", "Office result acknowledgement could not be saved: " + str(exc)[:120]))
            return False

    def _flush_office_result_outbox(self, peer_id=None):
        path = self._office_result_outbox_path()
        if not path.exists():
            return
        try:
            items = json.loads(path.read_text(encoding="utf-8"))
            if not isinstance(items, list):
                raise ValueError("Office result outbox format is invalid.")
            remaining = []
            for item in items:
                if not isinstance(item, dict):
                    continue
                target = item.get("peer_id")
                action_id = item.get("action_id")
                kind = item.get("action_kind")
                payload = item.get("payload")
                if (not isinstance(target, str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,128}", target) or
                        not isinstance(action_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id) or
                        kind not in {"office_workflow", "office_workflow_resume", "browser_workflow"} or not isinstance(payload, dict) or
                        not isinstance(payload.get("result"), str) or len(payload["result"]) > 12500 or
                        not isinstance(payload.get("ok"), bool)):
                    continue
                if peer_id and target != peer_id:
                    remaining.append(item)
                    continue
                last_attempt = item.get("last_attempt_epoch", 0)
                if isinstance(last_attempt, (int, float)) and time.time() - last_attempt < 20:
                    remaining.append(item)
                    continue
                if self._send_e2e_message(target, "remote_action_result", payload, action_id, kind):
                    item["last_attempt_epoch"] = time.time()
                    item["attempt_count"] = min(1000, int(item.get("attempt_count", 0)) + 1)
                remaining.append(item)
            self._persist_office_result_outbox(remaining)
        except Exception as exc:
            self.events.put(("status", "Office result retry paused: " + str(exc)[:120]))

    def _invoke_on_ui_thread(self, callback, timeout_seconds=180):
        """Run browser/Tk work on the thread that created the Tk root and Playwright session."""
        if threading.get_ident() == self.ui_thread_id:
            return callback()
        completed = threading.Event()
        started = threading.Event()
        abandoned = threading.Event()
        outcome = {}
        def run_callback():
            if abandoned.is_set():
                completed.set()
                return
            started.set()
            try:
                outcome["value"] = callback()
            except Exception as exc:
                outcome["error"] = exc
            finally:
                completed.set()
        self.root.after(0, run_callback)
        if not completed.wait(timeout_seconds):
            if not started.is_set():
                abandoned.set()
                raise TimeoutError("Windows UI thread did not start the AKKPS action in time.")
            # Once a local approval dialog or browser action has started, wait for its
            # actual outcome rather than sending a timeout result and a later success.
            completed.wait()
        if "error" in outcome:
            raise outcome["error"]
        return outcome.get("value")

    def _approve_and_execute_akkps_remote(self, action, peer_id, action_id, action_kind, approval_summary):
        """Require a fresh local confirmation before opening a paired-device workflow."""
        approval_detail = (
            "\\n\\nOpen the local Office recovery list? It shows validated recovery metadata only. "
            "No document contents are sent and no workflow step will run. Selecting a run creates a preview; "
            "continuation still requires a separate Windows approval."
            if action_kind == "office_workflow_recoveries" else
            "\\n\\nApprove loading this exact multi-site browser plan? Each click/fill requires a fresh local approval; website navigation is limited to the listed HTTPS hosts. No password, OTP or CAPTCHA automation is allowed."
            if action_kind == "browser_workflow" else
            "\\n\\nApprove loading this exact request into the local workflow window? "
            "A second approval is required before any file/provider change."
        )
        approved = messagebox.askyesno(
            "Shraddha AI • Review Android request",
            approval_summary + approval_detail,
            parent=self.root
        )
        if not approved:
            self.status_var.set("Android workflow request rejected locally.")
            rejection = {"ok": False, "result": "Rejected by local Windows user."}
            if action_kind in {"office_workflow", "office_workflow_resume", "browser_workflow"}:
                self._send_or_queue_office_result(peer_id, action_id, rejection, action_kind)
            else:
                self._send_e2e_message(peer_id, "remote_action_result", rejection, action_id, action_kind)
            return
        try:
            if action_kind == "office_workflow_recoveries":
                try:
                    from .office_workflows_ui import OfficeWorkflowWindow
                except ImportError:
                    from office_workflows_ui import OfficeWorkflowWindow
                def report_recovery_preview(metadata):
                    # Only bounded journal metadata crosses the encrypted peer link.
                    # Document contents, paths, error text and approval tokens stay local.
                    allowed = {
                        "recovery_id": str(metadata.get("recovery_id", ""))[:64],
                        "state": str(metadata.get("state", ""))[:24],
                        "completed_steps": metadata.get("completed_steps", 0),
                        "total_steps": metadata.get("total_steps", 0),
                        "remaining_steps": metadata.get("remaining_steps", 0),
                        "next_operation": str(metadata.get("next_operation", ""))[:48],
                        "requires_inspection": metadata.get("requires_inspection") is True,
                        "execution_approved": False,
                    }
                    if metadata.get("status") == "empty":
                        allowed = {"status": "empty", "execution_approved": False}
                    preview_text = "RECOVERY_PREVIEW:" + json.dumps(allowed, ensure_ascii=False, separators=(",", ":"))
                    sent = self._send_e2e_message(
                        peer_id, "remote_action_result",
                        {"ok": True, "result": preview_text}, action_id, action_kind
                    )
                    self.root.after(0, lambda: self.status_var.set(
                        "Selected recovery preview metadata sent securely to Android." if sent else
                        "Recovery preview is ready locally; encrypted Android metadata delivery failed."
                    ))
                OfficeWorkflowWindow(
                    self.root, initial_recovery_list=True,
                    on_recovery_preview=report_recovery_preview
                )
                self.status_var.set("Office recovery list opened on Windows. Select a run to inspect its resume preview; no step will execute automatically.")
                self._send_e2e_message(
                    peer_id, "remote_action_result",
                    {"ok": True, "result": "Windows Office recovery list opened. Select a workflow locally to inspect its resume preview; execution still requires a separate Windows approval."},
                    action_id, action_kind
                )
                return
            if action_kind in {"office_workflow", "office_workflow_resume"}:
                plan = json.loads(action["plan_json"]) if action_kind == "office_workflow" else None
                recovery_id = action.get("recovery_id") if action_kind == "office_workflow_resume" else None
                try:
                    from .office_workflows_ui import OfficeWorkflowWindow
                except ImportError:
                    from office_workflows_ui import OfficeWorkflowWindow
                def report_office_progress(event_name, progress_payload):
                    # The engine persists a monotonic revision in the recovery
                    # journal before each callback. Reuse it across reconnects.
                    self._send_workflow_progress(peer_id, event_name, progress_payload)

                def report_office_result(outcome):
                    status = str(outcome.get("status", "unknown"))[:32]
                    completed = outcome.get("completed_steps", 0)
                    if type(completed) is not int or not 0 <= completed <= 30:
                        completed = 0
                    total_steps = outcome.get("total_steps", completed)
                    if type(total_steps) is not int or not completed <= total_steps <= 30:
                        total_steps = completed
                    remaining = outcome.get("remaining_steps", max(0, total_steps - completed))
                    if type(remaining) is not int or not 0 <= remaining <= 30:
                        remaining = max(0, total_steps - completed)
                    recovery_id_value = str(outcome.get("recovery_id", ""))[:64]
                    summary = {
                        "schema_version": 2,
                        "status": status,
                        "run_id": str(outcome.get("run_id", recovery_id_value))[:64],
                        "completed_steps": completed,
                        "total_steps": total_steps,
                        "remaining_steps": remaining,
                        "next_step": str(outcome.get("next_step", ""))[:64] or None,
                        "active_step": outcome.get("active_step") if type(outcome.get("active_step")) is int else None,
                        "recovery_id": recovery_id_value,
                        "recoverable": bool(outcome.get("recoverable", status == "interrupted")),
                        "outputs": [
                            {
                                "step": item.get("step"),
                                "operation": str(item.get("operation", ""))[:48],
                                "file_name": Path(str(item.get("output", ""))).name[:180],
                                "verified": item.get("verified") is True,
                                "format": str(item.get("verification", {}).get("format", ""))[:16]
                                if isinstance(item.get("verification"), dict) else "",
                            }
                            for item in outcome.get("results", [])[:30]
                            if isinstance(item, dict)
                        ],
                        "message": str(outcome.get("message", ""))[:900],
                    }
                    if status == "interrupted":
                        summary["error"] = str(outcome.get("error", ""))[:900]
                    payload_text = json.dumps(summary, ensure_ascii=False, separators=(",", ":"))
                    if len(payload_text) > 12500:
                        summary.pop("outputs", None)
                        payload_text = json.dumps(summary, ensure_ascii=False, separators=(",", ":"))
                    if len(payload_text) > 12500:
                        summary["message"] = "Workflow finished; detailed per-step output is available in the Windows Office window."
                        summary.pop("error", None)
                        payload_text = json.dumps(summary, ensure_ascii=False, separators=(",", ":"))
                        payload_text = json.dumps(summary, ensure_ascii=False, separators=(",", ":"))
                    sent = self._send_or_queue_office_result(
                        peer_id, action_id,
                        {"ok": status == "completed", "result": payload_text},
                        action_kind
                    )
                    self.root.after(0, lambda: self.status_var.set(
                        "Final Office result queued for Android receipt confirmation." if sent else
                        "Office workflow finished, but its final result could not be saved for delivery."
                    ))
                OfficeWorkflowWindow(self.root, initial_plan=plan, initial_recovery_id=recovery_id, on_result=report_office_result, on_progress=report_office_progress)
                self.status_var.set(
                    "Office recovery loaded. Android result will be sent after continuation, cancellation or interruption."
                    if recovery_id else
                    "Office workflow loaded. Android result will be sent only after completion, cancellation or interruption."
                )
                return
            elif action_kind == "browser_workflow":
                request = json.loads(action["request_json"])
                try:
                    from .browser_workflows_ui import BrowserWorkflowWindow
                except ImportError:
                    from browser_workflows_ui import BrowserWorkflowWindow

                def report_browser_result(outcome):
                    if hasattr(outcome, "run_id"):
                        total_steps = len(request.get("steps", []))
                        completed_steps = min(int(outcome.next_step), total_steps)
                        payload = {
                            "status": str(outcome.status)[:16],
                            "run_id": str(outcome.run_id)[:64],
                            "revision": int(outcome.revision),
                            "next_step": int(outcome.next_step),
                            "completed_steps": completed_steps,
                            "total_steps": total_steps,
                            "remaining_steps": max(0, total_steps - completed_steps),
                            "recoverable": outcome.status in {"paused", "failed", "running"},
                            "outputs": {
                                str(key)[:16]: str(value)[:700]
                                for key, value in list(outcome.outputs.items())[-10:]
                            },
                        }
                    else:
                        status = str(outcome.get("status", "failed"))[:16]
                        payload = {"status": status}
                        if status == "failed":
                            payload["error"] = str(outcome.get("error", "Browser workflow failed."))[:400]
                    result_text = "BROWSER_WORKFLOW:" + json.dumps(payload, ensure_ascii=False, separators=(",", ":"))
                    sent = self._send_or_queue_office_result(
                        peer_id, action_id,
                        {"ok": payload.get("status") == "completed", "result": result_text},
                        action_kind
                    )
                    self.root.after(0, lambda: self.status_var.set(
                        "Browser workflow result sent to Android." if sent else
                        "Browser workflow finished; encrypted Android result delivery failed."
                    ))

                def report_browser_progress(event_name, progress_payload):
                    self._send_workflow_progress(
                        peer_id, event_name, progress_payload, workflow_id="browser-run"
                    )

                BrowserWorkflowWindow(
                    self.root, initial_plan=request,
                    on_result=report_browser_result, on_progress=report_browser_progress
                )
                self.status_var.set("Multi-site browser workflow preview opened. Per-step progress sync is enabled; no browser action runs until local Start approval.")
                return
            elif action_kind == "website_operator":
                request = json.loads(action["request_json"])
                try:
                    from .github_vercel_ui import WebsiteOperatorWindow
                except ImportError:
                    from github_vercel_ui import WebsiteOperatorWindow
                WebsiteOperatorWindow(self.root, initial_request=request)
                result = "GitHub/Vercel request loaded. Review and preview it locally; provider action requires a separate approval."
            else:
                self._execute(action, peer_id, action_id)
                return
            self.status_var.set(result)
            self._send_e2e_message(peer_id, "remote_action_result",
                                   {"ok": True, "result": result}, action_id, action_kind)
        except Exception as exc:
            result = "Could not load approved workflow: " + str(exc)[:240]
            self.status_var.set(result)
            failure = {"ok": False, "result": result}
            if action_kind in {"office_workflow", "office_workflow_resume", "browser_workflow"}:
                self._send_or_queue_office_result(peer_id, action_id, failure, action_kind)
            else:
                self._send_e2e_message(peer_id, "remote_action_result", failure, action_id, action_kind)


        """Show the per-action approval and run AKKPS browser work on the Playwright owner thread."""
        approved = messagebox.askyesno(
            "Shraddha AI - Approve this exact AKKPS action",
            approval_summary + "\\n\\nApprove only this single AKKPS action? No whole-record Submit is exposed.",
            parent=self.root
        )
        if not approved:
            self.status_var.set("AKKPS remote action rejected by the local Windows user.")
            self._send_e2e_message(peer_id, "remote_action_result",
                                   {"ok": False, "result": "Rejected by local Windows user."},
                                   action_id, action_kind)
            return
        self._execute(action, peer_id, action_id)

    def _execute(self, action, peer_id=None, action_id=None):
        ok = False
        message = "Action failed."
        evidence = None
        try:
            if action.get("kind") in {"hardware_status", "set_volume", "set_brightness", "power"}:
                ok, result = execute_hardware_action(
                    action,
                    confirm_power=lambda operation: messagebox.askyesno(
                        "Shraddha AI • Confirm Windows power action",
                        f"Are you sure you want to {operation} this PC now?\\n\\n"
                        "This confirmation must be approved locally on the Windows PC."
                    )
                )
                message = json.dumps(result, ensure_ascii=False)[:1200] if isinstance(result, dict) else str(result)
            elif action.get("kind") in {"akkps_open", "akkps_runner", "akkps_inspect", "akkps_module"}:
                message = self._run_akkps_action(action.get("kind"), action.get("module"))
                ok = True
            elif action.get("kind") == "akkps_workflow":
                result = self._run_akkps_workflow(action)
                operation = action.get("operation")
                if operation == "upload_document":
                    ok = bool(result.get("upload_verified"))
                elif operation == "upload_boundary_kml":
                    ok = bool(result.get("boundary_upload_verified"))
                elif operation == "reopen_plot_after_boundary_upload":
                    ok = boundary_reopen_persistence_verified(result)
                    before_fp = str(result.get("before_fingerprint", ""))
                    after_fp = str(result.get("after_fingerprint", ""))
                    if (result.get("reopened") is True and result.get("same_plot_route") is True and
                            result.get("rendered_polygon_fingerprint_matches") is True and
                            re.fullmatch(r"[a-fA-F0-9]{64}", before_fp) and
                            re.fullmatch(r"[a-fA-F0-9]{64}", after_fp)):
                        candidate_evidence = {
                            "contract_version": 1, "action_id": action_id,
                            "action_kind": action.get("kind", ""),
                            "target_application": str(result.get("target_application", ""))[:200],
                            "target_window": str(result.get("target_window", ""))[:240],
                            "source": "windows_browser_dom",
                            "kind": "POST_RELOAD_STATE_CONFIRMED",
                            "observed_at_epoch_ms": int(time.time() * 1000),
                            "before_fingerprint": before_fp, "after_fingerprint": after_fp,
                            "state_summary": "Same Plot route reopened and visible polygon SVG fingerprint matched; supporting visual evidence only, not proof of server-side polygon persistence.",
                            "record_id": str(result.get("record_id", ""))[:160],
                            "parent_record_id": str(result.get("plot_id", ""))[:160]
                        }
                        if valid_remote_action_evidence(candidate_evidence, action_id, action.get("kind", "")):
                            evidence = candidate_evidence
                elif operation == "activate_map_tool":
                    ok = bool(result.get("tool_active_verified"))
                elif operation == "add_awd_row":
                    ok = bool(result.get("row_added"))
                elif operation == "fill_awd_row":
                    ok = {" ".join(str(x).split()) for x in result.get("filled_fields", [])} == {" ".join(str(x).split()) for x in action.get("values", {}).keys()}
                elif operation == "autocomplete":
                    ok = bool(result.get("selection_verified"))
                elif operation in {"attach_document", "attach_boundary_kml"}:
                    ok = bool(result.get("file_attached"))
                elif operation == "inspect_map":
                    ok = bool(result.get("maps"))
                elif operation == "verify_map_layers":
                    ok = bool(result.get("maps")) and int(result.get("visible_vector_layer_hints", 0) or 0) > 0
                else:
                    ok = True
                observation = result.get("evidence_observation") if isinstance(result, dict) else None
                if evidence is None and isinstance(observation, dict):
                    candidate_evidence = {
                        "contract_version": 1, "action_id": action_id,
                        "action_kind": action.get("kind", ""),
                        "target_application": str(observation.get("target_application", ""))[:200],
                        "target_window": str(observation.get("target_window", ""))[:240],
                        "source": "windows_browser_dom",
                        "kind": str(observation.get("kind", "VISIBLE_STATE_CHANGED")),
                        "observed_at_epoch_ms": int(time.time() * 1000),
                        "before_fingerprint": str(observation.get("before_fingerprint", "")),
                        "after_fingerprint": str(observation.get("after_fingerprint", "")),
                        "state_summary": str(observation.get("state_summary", ""))[:1000],
                        "record_id": str(result.get("record_id", ""))[:160],
                        "parent_record_id": str(result.get("plot_id", ""))[:160]
                    }
                    if valid_remote_action_evidence(candidate_evidence, action_id, action.get("kind", "")):
                        evidence = candidate_evidence
                message = json.dumps(result, ensure_ascii=False)[:12000]
            else:
                ok, message = execute_action(action, pyautogui, pyperclip, self._open_start_menu_shortcut, self._selected_monitor_bounds(), akkps_handler=self._run_akkps_action)
            self.status_var.set(message)
            if peer_id and action_id:
                result_payload = {"ok": bool(ok), "result": str(message)[:12000]}
                if action.get("kind") == "akkps_workflow":
                    result_payload["operation"] = str(action.get("operation", ""))[:64]
                    if isinstance(result, dict):
                        if result.get("outcome") in {"verified", "uncertain", "failed"}:
                            result_payload["outcome"] = result["outcome"]
                        if isinstance(result.get("automatic_retry"), bool):
                            result_payload["automatic_retry"] = result["automatic_retry"]
                        if isinstance(result.get("record_submitted"), bool):
                            result_payload["record_submitted"] = result["record_submitted"]
                if evidence is not None:
                    result_payload["evidence"] = evidence
                sent = self._send_e2e_message(peer_id, "remote_action_result",
                                              result_payload, action_id, action.get("kind", ""))
                if not sent:
                    self.status_var.set("Action finished, but encrypted result could not be delivered.")
            if not ok and "fail-safe" in message.lower():
                self.disconnect(emergency=True)
        except Exception as exc:
            message = f"Action failed: {str(exc)[:160]}"
            self.status_var.set(message)
            if peer_id and action_id:
                uncertain = remote_action_requires_uncertain_recovery(
                    action.get("kind"), action.get("operation")
                )
                result_payload = {
                    "ok": False,
                    "outcome": "uncertain" if uncertain else "failed",
                    "automatic_retry": False if uncertain else None,
                    "result": (
                        "The Windows action raised an error after dispatch may have begun. "
                        "Its target-application result is uncertain; inspect the AKKPS page before any retry. "
                        + message[:160]
                    ) if uncertain else message[:240]
                }
                if action.get("kind") == "akkps_workflow":
                    result_payload["operation"] = str(action.get("operation", ""))[:64]
                self._send_e2e_message(peer_id, "remote_action_result",
                                       result_payload, action_id, action.get("kind", ""))

    def _run_akkps_workflow(self, action):
        """Run one allow-listed AKKPS page workflow after per-action Windows approval."""
        from tkinter import messagebox, filedialog
        operator = self.akkps_operator
        if operator._page is None:
            raise RuntimeError("पहले Windows AKKPS Operator खोलें और स्वयं authenticated Runner में login करें।")
        operation = action.get("operation")
        if operation == "inspect_map":
            result = operator.inspect_map_boundary()
        elif operation == "verify_map_layers":
            result = operator.verify_map_boundary_layers()
        elif operation == "add_awd_row":
            result = operator.add_repeated_entry(action["section"], action["button"])
        elif operation == "fill_awd_row":
            values = action["values"]
            preview = operator.preview_latest_repeated_entry(values)
            prompt = "Review exact field values. Only the newest verified row will be filled; no record Submit.\\n\\n" + json.dumps(preview, ensure_ascii=False, indent=2)[:6000]
            if not messagebox.askyesno("Shraddha AI - Confirm AWD newest row", prompt, parent=self.root):
                raise RuntimeError("Windows user cancelled AWD row fill.")
            result = operator.fill_latest_repeated_entry(values)
        elif operation == "autocomplete":
            result = operator.choose_autocomplete_option(action["field"], action["query"], action["option"])
        elif operation == "activate_map_tool":
            result = operator.activate_map_tool(action["tool"], action["button"])
        elif operation in {"attach_document", "attach_boundary_kml"}:
            field = action["field"]
            is_kml = operation == "attach_boundary_kml"
            filetypes = [("KML boundary", "*.kml")] if is_kml else [("PDF and images", "*.pdf *.jpg *.jpeg *.png")]
            path = filedialog.askopenfilename(parent=self.root, title="Choose reviewed AKKPS file", filetypes=filetypes)
            if not path:
                raise RuntimeError("Windows file selection cancelled; no file was attached.")
            preview = {"field": field, "file_name": Path(path).name, "action": "Attach to exact visible field only; no portal upload or record Submit"}
            if not messagebox.askyesno("Shraddha AI - Confirm local file attachment", json.dumps(preview, ensure_ascii=False, indent=2), parent=self.root):
                raise RuntimeError("Windows user cancelled file attachment.")
            result = operator.attach_boundary_kml(field, path) if is_kml else operator.attach_document(field, path)
        elif operation == "reopen_plot_after_boundary_upload":
            result = operator.reopen_plot_map_after_upload(action["record_id"])
        elif operation in {"upload_document", "upload_boundary_kml"}:
            button = action["button"]
            is_kml = operation == "upload_boundary_kml"
            preview = {"button": button, "action": "Upload selected document/boundary only; never submit the Plot/record"}
            if not messagebox.askyesno("Shraddha AI - Confirm portal upload", json.dumps(preview, ensure_ascii=False, indent=2), parent=self.root):
                raise RuntimeError("Windows user cancelled portal upload.")
            result = operator.upload_boundary_kml_after_confirmation(button) if is_kml else operator.upload_attached_document_after_confirmation(button)
        else:
            raise ValueError("Unsupported AKKPS workflow operation.")
        return result

    def _run_akkps_action(self, kind, module=None):
        if kind == "akkps_module":
            inventory = self.akkps_operator.open_module(module)
        elif kind == "akkps_open":
            inventory = self.akkps_operator.start()
        elif kind == "akkps_runner":
            if self.akkps_operator._page is None:
                raise RuntimeError("पहले Windows पर AKKPS वेबसाइट खोलकर स्वयं लॉगिन करें।")
            inventory = self.akkps_operator.open_runner()
        else:
            inventory = self.akkps_operator.inventory()
        return json.dumps({
            "title": inventory.title, "url": inventory.url,
            "navigation": [{"label": label, "url": url} for label, url in inventory.navigation], "links": list(inventory.links), "fields": [f.__dict__ for f in inventory.fields],
            "buttons": list(inventory.buttons), "table_headers": [list(x) for x in inventory.table_headers],
            "sections": list(inventory.sections), "forms": [list(x) for x in inventory.forms]
        }, ensure_ascii=False)[:12000]

    def _open_start_menu_shortcut(self, app_name):
        roots = [
            Path(os.environ.get("APPDATA", "")) / "Microsoft/Windows/Start Menu/Programs",
            Path(os.environ.get("PROGRAMDATA", "C:/ProgramData")) / "Microsoft/Windows/Start Menu/Programs"
        ]
        query = app_name.casefold()
        for root in roots:
            if not root.exists():
                continue
            for shortcut in root.rglob("*.lnk"):
                if shortcut.stem.casefold() == query:
                    os.startfile(str(shortcut))
                    return True
        return False

    def _screen_loop(self):
        while not self.stop_event.is_set():
            if not self.screen_event.is_set():
                time.sleep(0.25)
                continue
            ws = self.ws_app
            if not ws or not ws.sock or not ws.sock.connected:
                time.sleep(0.25)
                continue
            try:
                with mss.mss() as capture:
                    monitor = capture.monitors[self._selected_monitor_index()]
                    shot = capture.grab(monitor)
                image = Image.frombytes("RGB", shot.size, shot.rgb)
                try:
                    image.thumbnail((1280, 720), Image.Resampling.LANCZOS)
                    from io import BytesIO
                    with BytesIO() as output:
                        image.save(output, format="JPEG", quality=55, optimize=True)
                        jpeg = output.getvalue()
                    if jpeg and len(jpeg) <= MAX_FRAME_BYTES:
                        source_id = str(self.config.get("deviceId", ""))
                        session_id = str(self.config.get("sessionId", ""))
                        with self.e2e_lock:
                            targets = [
                                (peer_id, state) for peer_id, state in self.peer_keys.items()
                                if state["local_confirmed"] and state["remote_confirmed"]
                            ]
                        for peer_id, state in targets:
                            target_bytes = peer_id.encode("utf-8")
                            if not target_bytes or len(target_bytes) > 64:
                                continue
                            with self.e2e_lock:
                                current = self.peer_keys.get(peer_id)
                                if current is not state or not current["local_confirmed"] or not current["remote_confirmed"]:
                                    continue
                                sequence = current["send_sequence"]
                                current["send_sequence"] += 1
                                key = bytes(current["key"])
                            aad = visual_frame_aad(session_id, source_id, peer_id, 1, sequence)
                            nonce_b64, ciphertext_b64 = DeviceE2ECrypto.encrypt(key, jpeg, aad)
                            nonce = base64.b64decode(nonce_b64 + "=" * ((4 - len(nonce_b64) % 4) % 4))
                            ciphertext = base64.b64decode(ciphertext_b64 + "=" * ((4 - len(ciphertext_b64) % 4) % 4))
                            packet = bytes((0x81, len(target_bytes))) + target_bytes + struct.pack(">Q", sequence) + nonce + ciphertext
                            with self.send_lock:
                                if ws.sock and ws.sock.connected:
                                    ws.send(packet, opcode=websocket.ABNF.OPCODE_BINARY)
                finally:
                    image.close()
            except Exception as exc:
                self.events.put(("status", f"Screen capture paused: {str(exc)[:120]}"))
                self.screen_event.clear()
            time.sleep(0.25)

    def revoke_pairing(self):
        if not messagebox.askyesno(
            "Revoke PC pairing?",
            "This permanently revokes this PC's relay pairing. You will need a new six-digit code to connect again. Continue?",
            parent=self.root,
        ):
            return
        device_id = str(self.config.get("deviceId", ""))
        session_id = str(self.config.get("sessionId", ""))
        token = self.device_token or self._token_for_saved_device()
        try:
            base = _https_base(self.config.get("baseUrl", self.base_var.get()))
            if not valid_pairing_ids(session_id, device_id) or not token:
                raise ValueError("Saved PC pairing identifiers are invalid or unavailable. Pair this PC again.")
            payload = json.dumps({
                "sessionId": session_id, "deviceId": device_id,
                "targetDeviceId": device_id
            }).encode("utf-8")
            request = urllib.request.Request(
                base + "/api/device/revoke", data=payload, method="POST",
                headers={"Content-Type": "application/json", "Authorization": f"Bearer {token}"}
            )
            with urllib.request.urlopen(request, timeout=20) as response:
                result = json.loads(response.read(16 * 1024).decode("utf-8"))
            if result.get("ok") is not True:
                raise RuntimeError("Relay did not confirm revocation.")
            self.disconnect()
            try:
                keyring.delete_password(SERVICE_NAME, device_id)
            except Exception:
                pass
            self.config = {"baseUrl": base, "deviceName": self.name_var.get().strip()[:48]}
            self._save_config()
            self.device_token = None
            self.status_var.set("This PC pairing was revoked on the relay and its saved token was deleted.")
        except urllib.error.HTTPError as exc:
            detail = exc.read(4096).decode("utf-8", errors="replace")
            self.status_var.set(f"Pairing revoke failed ({exc.code}): {detail[:160]}")
        except Exception as exc:
            self.status_var.set(f"Pairing revoke failed: {str(exc)[:180]}")

    def disconnect(self, emergency=False):
        self.auto_reconnect_enabled = False
        self.reconnect_scheduled = False
        self.screen_event.clear()
        self.remote_var.set(False)
        self.screen_var.set(False)
        self.control_grant_until = 0
        self.control_grant_peer = None
        self.phone_control_grant_until = 0
        self.phone_control_peer = None
        self.remote_target_var.set("")
        self._send_json({"type": "permission_update", "permissions": {"remote_control": False, "screen": False}})
        ws = self.ws_app
        if ws:
            try:
                ws.close()
            except Exception:
                pass
        self._clear_peer_keys()
        self.status_var.set("Emergency stop: permissions revoked." if emergency else "Disconnected. Permissions revoked.")

    def _close(self):
        self.disconnect()
        try:
            self.akkps_operator.close()
        except Exception:
            pass
        self.stop_event.set()
        self.root.destroy()


def main():
    root = tk.Tk()
    PcCompanionApp(root)
    root.mainloop()


if __name__ == "__main__":
    main()
