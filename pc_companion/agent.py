"""Shraddha AI Windows PC Companion.

Pair with an Android-created relay code. Remote control is opt-in on this PC and
each control request requires a local approval dialog. No arbitrary shell commands.
"""
import json
import math
import base64
import struct
import os
import re
import queue
import ssl
import threading
import time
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

from actions import execute_action, capture_active_window_state, capture_active_window_accessibility_state, windows_open_app_postcondition, focused_control_matches_target, focused_control_value_matches, focused_control_value_snapshot_matches, focused_control_value_transition_verified, windows_send_context_preflight
from protocol import valid_pairing_ids, validate_remote_action, validate_remote_action_envelope, remote_action_result_kind_matches, valid_phone_remote_action_result, remote_workflow_result_matches, remote_action_approval_summary, remote_action_requires_local_approval, claim_remote_action_id, claim_remote_action_id_for_key_epoch, valid_remote_action_evidence, remote_action_requires_uncertain_recovery, normalize_remote_action_result, remote_action_approval_is_fresh
from e2e_crypto import DeviceE2ECrypto, visual_frame_aad
try:
    from .remote_action_cancellation import RemoteActionCancellationRegistry
except ImportError:
    from remote_action_cancellation import RemoteActionCancellationRegistry
from windows_hardware import get_hardware_status, execute_hardware_action
try:
    from .workspace_briefing import WorkspaceBriefing
except ImportError:  # Running agent.py directly from the companion folder.
    from workspace_briefing import WorkspaceBriefing
from reconnect import reconnect_delay_ms
try:
    from .universal_command_endpoint import UniversalCommandEndpoint, legacy_pc_action_to_request, parse_shared_pc_action, validate_android_remote_plan, windows_accessibility_command_response
    from .universal_command_protocol import CommandEvidence, CommandResponse
except ImportError:  # Running agent.py directly from the companion folder.
    from universal_command_endpoint import UniversalCommandEndpoint, legacy_pc_action_to_request, parse_shared_pc_action, validate_android_remote_plan, windows_accessibility_command_response
    from universal_command_protocol import CommandEvidence, CommandResponse
try:
    from .control_session import control_grant_is_valid
except ImportError:  # Running agent.py directly from the companion folder.
    from control_session import control_grant_is_valid
from command_parser import parse_android_command, parse_android_command_plan
try:
    from .workflow_journal import validate_recovered_workflow_restart
except ImportError:  # Running agent.py directly from the companion folder.
    from workflow_journal import validate_recovered_workflow_restart
try:
    from .workflow_journal import RemoteWorkflowJournal
except ImportError:
    from workflow_journal import RemoteWorkflowJournal
try:
    from .remote_workflow_control import validate_remote_workflow_control, RemoteWorkflowControlJournal
except ImportError:
    from remote_workflow_control import validate_remote_workflow_control, RemoteWorkflowControlJournal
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
        self.remote_action_cancellations = RemoteActionCancellationRegistry()
        self.pending_remote_plans = {}
        self.active_remote_plan_peers = {}
        self.remote_workflow_journal = RemoteWorkflowJournal(CONFIG_PATH.parent / "remote-workflows.json")
        try:
            self.remote_workflow_control_journal = RemoteWorkflowControlJournal(
                CONFIG_PATH.parent / "remote-workflow-controls.sqlite3"
            )
        except Exception:
            self.remote_workflow_control_journal = None
        # The same durable v1 endpoint is used by the live paired-PC action path.
        self.universal_command_endpoint = UniversalCommandEndpoint(
            CONFIG_PATH.parent / "universal-command-endpoint.sqlite3"
        )
        self.workflow_recovery_error = None
        try:
            self.recovered_remote_workflows = self.remote_workflow_journal.recover()
        except Exception as exc:
            # Keep the local UI available for diagnosis, but fail closed for
            # every remote workflow until the durable journal is repaired.
            self.workflow_recovery_error = str(exc)[:240]
            self.recovered_remote_workflows = {}
            self.auto_reconnect_enabled = False
        self.seen_translation_requests = {}
        self.translation_runtime = None
        self.translation_runtime_lock = threading.Lock()
        self.frame_window = None
        self.frame_label = None
        self.frame_photo = None
        self._pending_pairing_auth = False
        self.pending_pc_send = None
        self.auto_reconnect_enabled = not bool(self.workflow_recovery_error)
        self.reconnect_attempts = 0
        self.reconnect_scheduled = False
        self.pc_incoming = self._load_pc_incoming()
        self.remote_target_var = tk.StringVar()
        self.remote_action_var = tk.StringVar(value="home")
        self.remote_value_var = tk.StringVar()
        self.config = self._load_config()
        self.legacy_remote_actions = set()
        for item in self.config.get("remoteActionReceiptsLegacy", [])[-4096:]:
            try:
                peer, action_id = item
                if (isinstance(peer, str) and re.fullmatch(r"[A-Za-z0-9_-]{1,80}", peer) and
                        isinstance(action_id, str) and re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id)):
                    self.legacy_remote_actions.add((peer, action_id))
            except (TypeError, ValueError):
                continue
        for item in self.config.get("remoteActionReceipts", [])[-4096:]:
            try:
                peer, action_id, claimed_at = item
                if (isinstance(peer, str) and re.fullmatch(r"[A-Za-z0-9_-]{1,80}", peer) and
                        isinstance(action_id, str) and re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id) and
                        isinstance(claimed_at, (int, float)) and not isinstance(claimed_at, bool) and
                        math.isfinite(claimed_at) and claimed_at > 0):
                    self.legacy_remote_actions.add((peer, action_id))
            except (TypeError, ValueError):
                continue
        for item in self.config.get("remoteActionReceiptsV2", [])[-4096:]:
            try:
                peer, fingerprint, action_id = item
                if (isinstance(peer, str) and re.fullmatch(r"[A-Za-z0-9_-]{1,80}", peer) and
                        isinstance(fingerprint, str) and re.fullmatch(r"(?:[A-F0-9]{4}-){7}[A-F0-9]{4}", fingerprint) and
                        isinstance(action_id, str) and re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id)):
                    self.seen_remote_actions[(peer, fingerprint, action_id)] = True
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
        if self.workflow_recovery_error:
            self.status_var.set(
                "REMOTE WORKFLOWS DISABLED: recovery journal is unreadable. "
                "Repair/restore the journal before reconnecting or sending workflows."
            )
        elif any(item.get("state") in {"interrupted", "uncertain"} for item in self.recovered_remote_workflows.values()):
            self.status_var.set("Previous PC workflow needs review. Open Workflow Recovery; uncertain actions are never replayed automatically.")

        self.screen_thread = threading.Thread(target=self._screen_loop, daemon=True)
        self.screen_thread.start()
        self.root.after(120, self._drain_events)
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
        ttk.Button(buttons, text="General Website Workspace", command=self._open_general_browser).pack(side="left", padx=6)
        briefing_row = ttk.Frame(frame)
        briefing_row.pack(fill="x", pady=(0, 4))
        ttk.Button(briefing_row, text="Chronos • One-time Workspace Briefing",
                   command=self._show_workspace_briefing).pack(side="left")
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
        workflow_controls = ttk.Frame(frame)
        workflow_controls.pack(anchor="w", pady=3)
        ttk.Button(workflow_controls, text="Pause workflow", command=self.pause_remote_workflow).pack(side="left", padx=(0, 4))
        ttk.Button(workflow_controls, text="Resume workflow", command=self.resume_remote_workflow).pack(side="left", padx=4)
        ttk.Button(workflow_controls, text="Cancel workflow", command=self.cancel_remote_workflow).pack(side="left", padx=4)
        ttk.Button(frame, text="Review Workflow Recovery", command=self.open_workflow_recovery).pack(anchor="w", pady=(4, 2))
        ttk.Label(frame, textvariable=self.status_var, foreground="#146c43", wraplength=510).pack(anchor="w", pady=(10, 4))
        ttk.Label(frame, text="Safety: every control request opens a local approval dialog. F12 or Disconnect stops access. Screen sharing is off by default.",
                  wraplength=510, font=("Segoe UI", 9)).pack(anchor="w", pady=(6, 0))
        ttk.Label(frame, text="E2E safety: screen frames are sent only after both devices confirm the same fingerprint over a separate trusted channel. Reject mismatches. Keys are ephemeral and must be verified again after reconnect.",
                  wraplength=510, foreground="#146c43", font=("Segoe UI", 9)).pack(anchor="w", pady=(5, 0))


    def open_workflow_recovery(self):
        """Show persisted workflow metadata and require explicit human reconciliation."""
        try:
            records = self.remote_workflow_journal.recover()
        except Exception as exc:
            messagebox.showerror(
                "Workflow recovery unavailable",
                "The saved workflow journal is unreadable. No workflow can be resumed. "
                "Restore or repair the journal file before continuing.\n\n" + str(exc)[:240],
                parent=self.root,
            )
            return
        self.recovered_remote_workflows = records
        window = tk.Toplevel(self.root)
        window.title("Shraddha AI • Workflow Recovery")
        window.geometry("760x360")
        window.transient(self.root)
        container = ttk.Frame(window, padding=12)
        container.pack(fill="both", expand=True)
        ttk.Label(
            container,
            text="Inspect the paired phone/PC before resolving an uncertain step. Nothing is replayed here.",
            wraplength=720
        ).pack(anchor="w", pady=(0, 8))
        columns = ("peer", "state", "step", "updated")
        tree = ttk.Treeview(container, columns=columns, show="tree headings", height=9)
        tree.heading("#0", text="Workflow ID")
        tree.column("#0", width=230, stretch=False)
        tree.heading("peer", text="Paired device ID")
        tree.column("peer", width=180, stretch=False)
        tree.heading("state", text="Recovery state")
        tree.column("state", width=110, stretch=False)
        tree.heading("step", text="Step")
        tree.column("step", width=75, stretch=False)
        tree.heading("updated", text="Last update")
        tree.column("updated", width=125, stretch=True)
        tree.pack(fill="both", expand=True)

        def refresh():
            for row in tree.get_children():
                tree.delete(row)
            for workflow_id, item in self.recovered_remote_workflows.items():
                if item.get("state") not in {"uncertain", "interrupted", "paused"}:
                    continue
                step = str(item.get("next_index", 0) + 1) + "/" + str(item.get("total", 0))
                updated = time.strftime("%Y-%m-%d %H:%M", time.localtime(item.get("updated_at", 0)))
                tree.insert("", "end", iid=workflow_id, text=workflow_id,
                            values=(item.get("peer_id", ""), item.get("state", ""), step, updated))

        def reconcile(resolution):
            selected = tree.selection()
            if not selected:
                messagebox.showinfo("Select workflow", "Select a recovered workflow first.", parent=window)
                return
            workflow_id = selected[0]
            item = self.recovered_remote_workflows.get(workflow_id)
            if not item or item.get("state") != "uncertain":
                messagebox.showwarning(
                    "Not reconcilable",
                    "Only an uncertain in-flight step can be reconciled. An interrupted safe-boundary workflow is not resumed here.",
                    parent=window
                )
                return
            peer_id = item["peer_id"]
            if resolution == "completed":
                explanation = "I inspected the paired device and confirmed this uncertain step DID complete."
            else:
                explanation = "I inspected the paired device and confirmed this uncertain step DID NOT execute."
            prompt = (
                "Workflow: " + workflow_id + "\nPaired device: " + peer_id + "\n\n" + explanation + "\n\n"
                "This only updates the recovery journal; it will NOT send or replay any action. Continue?"
            )
            if not messagebox.askyesno("Confirm manual reconciliation", prompt, parent=window):
                return
            try:
                updated = self.remote_workflow_journal.reconcile_uncertain(workflow_id, peer_id, resolution)
            except Exception as exc:
                messagebox.showerror("Recovery not saved", str(exc)[:240], parent=window)
                return
            self.recovered_remote_workflows[workflow_id] = updated
            self.status_var.set(
                "Workflow " + workflow_id + " manually reconciled as " + resolution + ". No action was executed."
            )
            refresh()

        actions = ttk.Frame(container)
        actions.pack(fill="x", pady=(8, 0))
        def restart_remaining():
            selected = tree.selection()
            if not selected:
                messagebox.showinfo("Select workflow", "Select a recovered workflow first.", parent=window)
                return
            workflow_id = selected[0]
            item = self.recovered_remote_workflows.get(workflow_id)
            if not item or item.get("state") not in {"interrupted", "paused"}:
                messagebox.showwarning(
                    "Manual review required",
                    "Only a safe-boundary interrupted workflow or a manually reconciled workflow can be restarted.",
                    parent=window
                )
                return
            peer_id = item["peer_id"]
            if peer_id in self.active_remote_plan_peers:
                messagebox.showwarning("Workflow active", "This Android device already has an active workflow.", parent=window)
                return
            if not self.is_e2e_trusted(peer_id):
                messagebox.showwarning("Device trust required", "Re-verify the paired Android fingerprint before restarting.", parent=window)
                return
            if not control_grant_is_valid(peer_id, self.phone_control_peer, self.phone_control_grant_until, time.time()):
                messagebox.showwarning(
                    "Android approval required",
                    "Request Phone Control and approve it on Android before restarting reviewed steps.",
                    parent=window
                )
                return
            remaining = item["total"] - item["next_index"]
            if remaining <= 0:
                messagebox.showinfo("No remaining steps", "This workflow has no remaining steps.", parent=window)
                return
            simpledialog = __import__("tkinter.simpledialog", fromlist=["askstring"])
            command_text = simpledialog.askstring(
                "Review remaining steps",
                f"Re-enter exactly {remaining} remaining step(s). The old action text was not stored.\n"
                "Inspect the Android/Windows state first; this creates a new workflow and never replays an old action.",
                parent=window
            )
            if not command_text:
                return
            try:
                actions_to_run = parse_android_command_plan(command_text)
                self._validate_android_remote_plan(actions_to_run)
                validate_recovered_workflow_restart(item, actions_to_run)
                new_workflow_id = __import__("secrets").token_urlsafe(18).replace("-", "_")
                self.remote_workflow_journal.checkpoint(
                    new_workflow_id, peer_id, "running", 0, len(actions_to_run), False
                )
            except Exception as exc:
                messagebox.showerror("Restart blocked", str(exc)[:240], parent=window)
                return
            plan_state = {
                "actions": actions_to_run, "next_index": 0, "total": len(actions_to_run),
                "peer_id": peer_id, "workflow_id": new_workflow_id
            }
            self.active_remote_plan_peers[peer_id] = plan_state
            try:
                self.remote_workflow_journal.clear(workflow_id)
            except Exception:
                # The new workflow is durably checkpointed; retaining the old
                # record is safe and will not cause its actions to be replayed.
                pass
            self.recovered_remote_workflows.pop(workflow_id, None)
            self.status_var.set("Reviewed remaining steps started as a new workflow. Android approval is still required per step.")
            refresh()
            self._send_next_remote_plan_step(plan_state)

        ttk.Button(actions, text="Mark step completed", command=lambda: reconcile("completed")).pack(side="left")
        ttk.Button(actions, text="Mark not executed", command=lambda: reconcile("not_executed")).pack(side="left", padx=8)
        ttk.Button(actions, text="Start reviewed remaining steps", command=restart_remaining).pack(side="left", padx=8)
        ttk.Button(actions, text="Refresh", command=refresh).pack(side="right")
        refresh()

    def _run_workspace_action(self, kind, action):
        try:
            from . import workspace_files
        except ImportError:
            import workspace_files
        path = action.get("path", "")
        if kind == "workspace_list":
            result = workspace_files.list_workspace(path)
        elif kind == "workspace_read":
            result = {"path": path, "content": workspace_files.read_text_document(path)}
        elif kind == "workspace_create":
            result = workspace_files.create_text_document(path, action.get("content", ""))
        else:
            raise ValueError("Unsupported workspace operation.")
        return json.dumps(result, ensure_ascii=False)[:11000]

    def _handle_browser_action(self, action):
        kind = action.get("kind")
        if kind == "browser_workspace":
            try:
                from .general_browser_ui import GeneralBrowserWindow
            except ImportError:
                from general_browser_ui import GeneralBrowserWindow
            self._general_browser_window = GeneralBrowserWindow(self.root, action.get("url", "https://github.com"))
            return "General Website Workspace opened and the HTTPS page reached DOM-ready."
        if kind in {"browser_read", "browser_extract", "browser_fill"}:
            window = getattr(self, "_general_browser_window", None)
            if window is None or not window.window.winfo_exists() or window.page is None:
                raise RuntimeError("No active verified General Website Workspace. Open a website first.")
            page_json = window.read_current_page()
            if kind == "browser_read":
                return page_json
            if kind == "browser_fill":
                return window.fill_exact_text_field(action["label"], action["value"])
            import json
            try:
                from .web_page_reader import extract_page_facts
            except ImportError:
                from web_page_reader import extract_page_facts
            return json.dumps(extract_page_facts(json.loads(page_json), action["topics"]), ensure_ascii=False)[:12000]
        raise ValueError("Unsupported browser operation.")

    def _open_general_browser(self):
        try:
            try:
                from .general_browser_ui import GeneralBrowserWindow
            except ImportError:
                from general_browser_ui import GeneralBrowserWindow
            window = GeneralBrowserWindow(self.root)
            if not hasattr(self, "general_browser_windows"):
                self.general_browser_windows = []
            self.general_browser_windows.append(window)
            self._general_browser_window = window
        except Exception as exc:
            messagebox.showerror("Website Workspace", str(exc), parent=self.root)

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

    def _show_workspace_briefing(self):
        """Show a user-approved, one-shot aggregate snapshot; never starts monitoring."""
        approved = messagebox.askyesno(
            "Shraddha AI • Chronos Workspace Briefing",
            "Create one read-only snapshot of aggregate CPU, memory, battery and hardware availability?\n\n"
            "No clipboard, active-window title, process list, file paths or activity history is collected. "
            "No background monitoring or power changes will start.",
            parent=self.root,
        )
        if not approved:
            self.status_var.set("Workspace briefing cancelled.")
            return
        try:
            briefing = WorkspaceBriefing().capture(
                user_approved=True,
                profile="general",
                include_hardware=True,
            )
            messagebox.showinfo(
                "Shraddha AI • Chronos Workspace Briefing",
                json.dumps(briefing, ensure_ascii=False, indent=2)[:8000],
                parent=self.root,
            )
            self.status_var.set("One-shot workspace briefing completed; no monitoring was started.")
        except Exception as exc:
            self.status_var.set(f"Workspace briefing unavailable: {str(exc)[:160]}")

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

    def _claim_remote_action(self, peer_id, action_id, fingerprint):
        if (peer_id, action_id) in self.legacy_remote_actions:
            return False
        if not claim_remote_action_id_for_key_epoch(
                self.seen_remote_actions, peer_id, fingerprint, action_id, max_entries=4096):
            return False
        # Keep replay receipts for the full verified E2E key epoch. A ten-minute
        # expiry would allow captured ciphertext to execute again in a long session.
        self.config["remoteActionReceiptsV2"] = [
            [peer, key_fingerprint, action]
            for (peer, key_fingerprint, action) in self.seen_remote_actions
        ]
        self.config["remoteActionReceiptsLegacy"] = [
            [peer, action_id] for peer, action_id in sorted(self.legacy_remote_actions)
        ][-4096:]
        self.config.pop("remoteActionReceipts", None)
        try:
            self._save_config()
        except Exception as exc:
            self.seen_remote_actions.pop((peer_id, fingerprint, action_id), None)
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
        if self.workflow_recovery_error:
            return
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
        if self.workflow_recovery_error:
            self.status_var.set("Connect blocked: repair the unreadable workflow journal before reconnecting.")
            return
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

    def _on_message(self, _ws, message):
        if isinstance(message, (bytes, bytearray)):
            self._handle_binary_frame(bytes(message))
            return
        if not isinstance(message, str):
            return
        try:
            decoded = json.loads(message)
            if isinstance(decoded, dict) and decoded.get("type") == "e2e_message" and decoded.get("messageKind") == "remote_action_cancel":
                self._handle_remote_action_cancel_envelope(decoded)
                return
            self.events.put(("message", decoded))
        except Exception:
            self.events.put(("status", "Ignored malformed relay message."))

    def _handle_remote_action_cancel_envelope(self, msg):
        """Authenticate and record Cancel on the WebSocket thread; never touch Tk here."""
        peer_id = str(msg.get("fromDeviceId", ""))
        action_id = str(msg.get("actionId", ""))
        action_kind = str(msg.get("actionKind", ""))
        if (not re.fullmatch(r"[A-Za-z0-9_-]{1,80}", peer_id) or
                not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id) or
                not re.fullmatch(r"[A-Za-z0-9_-]{1,32}", action_kind)):
            return False
        with self.e2e_lock:
            state = self.peer_keys.get(peer_id)
            if not state or not state["local_confirmed"] or not state["remote_confirmed"]:
                return False
            key = bytes(state["key"])
        try:
            aad = f"{self.config.get('sessionId', '')}|{peer_id}|{self.config.get('deviceId', '')}|remote_action_cancel|{action_id}".encode("utf-8")
            plain = DeviceE2ECrypto.decrypt(key, msg.get("nonce", ""), msg.get("ciphertext", ""), aad)
            payload = json.loads(plain.decode("utf-8"))
            created_at = payload.get("createdAt") if isinstance(payload, dict) else None
            now_ms = int(time.time() * 1000)
            if (not isinstance(payload, dict) or set(payload) != {"actionId", "actionKind", "createdAt"} or
                    payload.get("actionId") != action_id or payload.get("actionKind") != action_kind or
                    not isinstance(created_at, int) or isinstance(created_at, bool) or
                    abs(now_ms - created_at) > 60_000):
                return False
        except Exception:
            return False
        return self.remote_action_cancellations.cancel(peer_id, action_id)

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
            if msg.get("online") and peer_id:
                self._send_e2e_key_offer(peer_id)
            elif peer_id:
                # Match Android's disconnect boundary: never retain an old peer
                # key/replay window while the peer is offline or revoked.
                with self.e2e_lock:
                    state = self.peer_keys.pop(peer_id, None)
                    if state:
                        state["key"][:] = b"\x00" * len(state["key"])
                if self.phone_control_peer == peer_id:
                    self.phone_control_grant_until = 0
                    self.phone_control_peer = None
                if self.control_grant_peer == peer_id:
                    self.control_grant_until = 0
                    self.control_grant_peer = None
                # If the peer disappeared during an in-flight Android workflow,
                # the phone may already have executed the step. Persist uncertainty
                # and block automatic replay after it reconnects.
                for action_id, plan_state in list(self.pending_remote_plans.items()):
                    if plan_state.get("peer_id") != peer_id:
                        continue
                    self.pending_remote_plans.pop(action_id, None)
                    plan_state["in_flight_action_id"] = None
                    self.active_remote_plan_peers.pop(peer_id, None)
                    try:
                        self.remote_workflow_journal.checkpoint(
                            plan_state["workflow_id"], peer_id, "uncertain",
                            plan_state["next_index"], plan_state["total"], True
                        )
                    except Exception:
                        # The prior durable running checkpoint is recovered as uncertain.
                        pass
            self.status_var.set(f"{msg.get('name', 'Device')}: {'online' if msg.get('online') else 'offline'}")
        elif kind == "e2e_key_offer":
            peer_id = str(msg.get("fromDeviceId", ""))
            try:
                with self.e2e_lock:
                    key, fingerprint = self.e2e_crypto.derive_peer_key(
                        msg.get("publicKey", ""), self.config.get("sessionId", ""),
                        self.config.get("deviceId", ""), peer_id
                    )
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
            if message_kind == "remote_action_result":
                self._handle_phone_remote_action_result(msg, peer_id, action_id, action_kind)
                return
            if message_kind == "remote_workflow_control":
                self._handle_remote_workflow_control_message(msg, peer_id)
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
                    raw_source = str(payload.get("sourceLanguage", "")).strip()
                    raw_target = str(payload.get("targetLanguage", "")).strip()
                    if not isinstance(text_value, str) or not text_value.strip() or len(text_value) > 5000 or "\x00" in text_value:
                        raise ValueError("Translation text must contain 1–5000 valid characters.")
                    try:
                        from .language_runtime import normalize_language, detect_language
                    except (ImportError, ValueError):
                        from language_runtime import normalize_language, detect_language
                    source = normalize_language(raw_source) or raw_source.lower()
                    target = normalize_language(raw_target) or raw_target.lower()
                    if source == "auto":
                        source = detect_language(text_value) or ""
                    if source not in {"hi", "mr", "sa", "en"} or target not in {"hi", "mr", "sa", "en"} or source == target:
                        raise ValueError("Unsupported or ambiguous translation language pair. Choose a clear supported source language.")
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
                wire_request, action = parse_shared_pc_action(
                    payload, action_id, action_kind
                )
            except Exception as exc:
                self.status_var.set(f"Encrypted action rejected: {str(exc)[:140]}")
                return
            if not self.remote_action_cancellations.register(peer_id, action_id):
                self.status_var.set("Remote action rejected before Windows dispatch; cancellation state unavailable or action already cancelled.")
                self._send_e2e_message(peer_id, "remote_action_result",
                    {"ok": False, "outcome": "REJECTED", "result": "Action was not dispatched because it was cancelled or safe cancellation tracking was unavailable."},
                    action_id, action_kind)
                self.remote_action_cancellations.complete(peer_id, action_id)
                return
            if not self._claim_remote_action(peer_id, action_id, state["fingerprint"]):
                self.remote_action_cancellations.complete(peer_id, action_id)
                self.status_var.set("Blocked replayed remote action ID.")
                self._send_e2e_message(peer_id, "remote_action_result", {"ok": False, "reason": "Duplicate action ID rejected."}, action_id, action_kind)
                return
            if not self.remote_var.get() or not control_grant_is_valid(peer_id, self.control_grant_peer, self.control_grant_until, time.time()):
                self.remote_action_cancellations.complete(peer_id, action_id)
                self.status_var.set("Ignored action: no active local PC approval.")
                self._send_e2e_message(peer_id, "remote_action_result",
                                       {"ok": False, "reason": "No active local PC approval."},
                                       action_id, action_kind)
                return
            approval_summary = remote_action_approval_summary(peer_id, action)
            if not approval_summary:
                self.remote_action_cancellations.complete(peer_id, action_id)
                self.status_var.set("Blocked remote action: could not create a safe approval summary.")
                self._send_e2e_message(peer_id, "remote_action_result",
                                       {"ok": False, "result": "Local approval summary validation failed."},
                                       action_id, action_kind)
                return
            if action.get("kind") in {"akkps_open", "akkps_runner", "akkps_inspect", "akkps_module", "akkps_workflow"}:
                try:
                    self._invoke_on_ui_thread(
                        lambda: self._approve_and_execute_akkps_remote(action, peer_id, action_id, action_kind, approval_summary)
                    )
                except Exception as exc:
                    message = f"AKKPS UI-thread action was not completed: {str(exc)[:160]}"
                    self.status_var.set(message)
                    self._send_e2e_message(peer_id, "remote_action_result",
                                           {"ok": False, "result": message[:240]}, action_id, action_kind)
                    self.remote_action_cancellations.complete(peer_id, action_id)
                return
            local_approval_required = remote_action_requires_local_approval(
                action, wire_request.requiresUserConfirmation
            )
            approved = True
            approval_fresh = True
            if local_approval_required:
                approval_started_at = time.monotonic()
                approved = messagebox.askyesno(
                    "Shraddha AI • Approve this exact PC action",
                    approval_summary + "\\n\\nApprove only this single action?"
                )
                approval_fresh = remote_action_approval_is_fresh(approval_started_at)
            grant_still_valid = self.remote_var.get() and control_grant_is_valid(
                peer_id, self.control_grant_peer, self.control_grant_until, time.time()
            )
            if self.remote_action_cancellations.is_cancelled(peer_id, action_id):
                self.status_var.set("Remote action cancelled while awaiting approval; no action was executed.")
                self._send_e2e_message(peer_id, "remote_action_result",
                    {"ok": False, "outcome": "REJECTED", "result": "Cancelled while awaiting local approval; no action was executed."},
                    action_id, action_kind)
                self.remote_action_cancellations.complete(peer_id, action_id)
                return
            if not approved or not approval_fresh or not grant_still_valid:
                expired = approved and not approval_fresh
                grant_revoked = approved and approval_fresh and not grant_still_valid
                result_text = (
                    "Local approval expired; no action was executed." if expired else
                    "Remote-control grant expired or was revoked; no action was executed."
                    if grant_revoked else "Rejected by local Windows user."
                )
                self.status_var.set(
                    "Remote action approval expired; no action was executed." if expired else
                    "Remote-control grant expired or was revoked." if grant_revoked else
                    "Remote action rejected by the local Windows user."
                )
                self._send_e2e_message(peer_id, "remote_action_result",
                                       {"ok": False, "result": result_text},
                                       action_id, action_kind)
                self.remote_action_cancellations.complete(peer_id, action_id)
                return
            if not self.remote_action_cancellations.mark_dispatched(peer_id, action_id):
                self.status_var.set("Remote action cancelled before dispatch.")
                self._send_e2e_message(peer_id, "remote_action_result",
                    {"ok": False, "outcome": "REJECTED", "result": "Cancelled before local dispatch; no action was executed."},
                    action_id, action_kind)
                self.remote_action_cancellations.complete(peer_id, action_id)
                return
            try:
                self._execute(
                    action, peer_id, action_id,
                    requires_confirmation=local_approval_required,
                    user_confirmed=local_approval_required
                )
            finally:
                self.remote_action_cancellations.complete(peer_id, action_id)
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

    def _validate_android_remote_plan(self, actions):
        """Reject unsupported or unverifiable multi-step Android plans before dispatch."""
        validate_android_remote_plan(actions)

    def send_remote_action_to_phone(self):
        if self.workflow_recovery_error:
            self.status_var.set("Workflow dispatch blocked: the recovery journal must be repaired and reviewed first.")
            return
        peer_id = self.remote_target_var.get().strip()
        if not control_grant_is_valid(peer_id, self.phone_control_peer, self.phone_control_grant_until, time.time()):
            self.status_var.set("First request Phone Control and approve the session on Android.")
            return
        if not peer_id or not self.is_e2e_trusted(peer_id):
            self.status_var.set("Select a paired Android device with a mutually verified fingerprint first.")
            return
        try:
            actions = parse_android_command_plan(self.remote_value_var.get())
            self._validate_android_remote_plan(actions)
        except ValueError as exc:
            self.status_var.set(f"Workflow not sent: {str(exc)[:180]}")
            return
        if peer_id in self.active_remote_plan_peers:
            self.status_var.set("A workflow is already active for this Android device. Wait for it to finish before starting another.")
            return
        workflow_id = __import__("secrets").token_urlsafe(18).replace("-", "_")
        plan_state = {"actions": actions, "next_index": 0, "total": len(actions), "peer_id": peer_id,
                      "workflow_id": workflow_id}
        try:
            self.remote_workflow_journal.checkpoint(workflow_id, peer_id, "running", 0, len(actions), False)
        except Exception as exc:
            self.status_var.set(f"Workflow not started: recovery journal could not be saved ({str(exc)[:100]}).")
            return
        self.active_remote_plan_peers[peer_id] = plan_state
        self._send_next_remote_plan_step(plan_state)

    def _current_remote_plan(self):
        peer_id = self.remote_target_var.get().strip()
        return peer_id, self.active_remote_plan_peers.get(peer_id)

    def _handle_remote_workflow_control_message(self, msg, peer_id):
        request_id = str(msg.get("requestId", ""))
        if not re.fullmatch(r"[A-Za-z0-9_-]{16,64}", request_id):
            self.status_var.set("Blocked malformed Android workflow-control request ID.")
            return
        with self.e2e_lock:
            state = self.peer_keys.get(peer_id)
            if not state or not state["local_confirmed"] or not state["remote_confirmed"]:
                state = None
            key = bytes(state["key"]) if state else None
        if key is None:
            self.status_var.set("Blocked workflow control: Android peer is not mutually verified.")
            return
        try:
            aad = f"{self.config.get('sessionId', '')}|{peer_id}|{self.config.get('deviceId', '')}|remote_workflow_control|{request_id}".encode("utf-8")
            plain = DeviceE2ECrypto.decrypt(key, msg.get("nonce", ""), msg.get("ciphertext", ""), aad)
            payload = json.loads(plain.decode("utf-8"))
            if not isinstance(payload, dict):
                raise ValueError("control payload must be an object")
            command, workflow_id = validate_remote_workflow_control(
                request_id, payload, int(time.time() * 1000)
            )
        except Exception as exc:
            self.status_var.set(f"Rejected Android workflow control: {str(exc)[:120]}")
            return
        if not self.remote_var.get() or not control_grant_is_valid(
                peer_id, self.control_grant_peer, self.control_grant_until, time.time()):
            self.status_var.set("Blocked workflow control: Windows user approval is not active for this Android device.")
            return
        try:
            claimed = self.remote_workflow_control_journal.claim(
                peer_id, request_id, payload["createdAt"], int(time.time() * 1000)
            )
        except Exception:
            self.status_var.set("Workflow control blocked: durable replay journal is unavailable.")
            return
        if not claimed:
            self.status_var.set("Blocked replayed or expired Android workflow-control request.")
            return
        self._invoke_on_ui_thread(
            lambda: self._apply_remote_workflow_control(peer_id, request_id, command, workflow_id)
        )

    def _apply_remote_workflow_control(self, peer_id, request_id, command, workflow_id):
        plan = self.active_remote_plan_peers.get(peer_id)
        accepted = False
        message = "No active Windows workflow exists for this Android device."
        try:
            if plan is not None and (not workflow_id or workflow_id == plan.get("workflow_id")):
                if command == "pause" and not plan.get("cancelled"):
                    if not plan.get("in_flight_action_id"):
                        self.remote_workflow_journal.checkpoint(
                            plan["workflow_id"], peer_id, "paused", plan["next_index"], plan["total"], False
                        )
                        plan["paused"] = True
                        plan["pause_requested"] = False
                    else:
                        plan["pause_requested"] = True
                    accepted = True
                    message = "Pause accepted; the in-flight action may finish, then no next step will start."
                elif command == "resume" and plan.get("paused") and not plan.get("cancelled"):
                    self.remote_workflow_journal.checkpoint(
                        plan["workflow_id"], peer_id, "running", plan["next_index"], plan["total"], False
                    )
                    plan["paused"] = False
                    plan["pause_requested"] = False
                    accepted = True
                    message = "Workflow resumed from its next unstarted step."
                    self._send_next_remote_plan_step(plan)
                elif command == "cancel" and not plan.get("cancelled"):
                    if not plan.get("in_flight_action_id"):
                        self.remote_workflow_journal.checkpoint(
                            plan["workflow_id"], peer_id, "cancelled", plan["next_index"], plan["total"], False
                        )
                        self.active_remote_plan_peers.pop(peer_id, None)
                    plan["cancelled"] = True
                    accepted = True
                    message = "Cancel accepted; no later step will be sent after the current in-flight action."
                elif command == "retry":
                    message = "Retry blocked. Inspect Windows and reconcile the uncertain step in Recovery first; no action was replayed."
            elif plan is not None:
                message = "Workflow ID does not match the active Windows workflow."
        except Exception as exc:
            accepted = False
            message = "Control was not applied because its durable checkpoint failed: " + str(exc)[:120]
        response = {
            "command": command, "status": "accepted" if accepted else "rejected",
            "message": message[:240], "createdAt": int(time.time() * 1000)
        }
        self._send_e2e_message(peer_id, "remote_workflow_control_result", response, request_id)
        self.status_var.set("Android workflow control: " + message)

    def pause_remote_workflow(self):
        peer_id, plan = self._current_remote_plan()
        if plan is None:
            self.status_var.set("No active workflow to pause.")
            return
        plan["pause_requested"] = True
        if not plan.get("in_flight_action_id"):
            plan["paused"] = True
            self.remote_workflow_journal.checkpoint(
                plan["workflow_id"], peer_id, "paused", plan["next_index"], plan["total"], False
            )
            self.status_var.set("Workflow paused at a safe step boundary. Use Resume to continue.")
        else:
            self.status_var.set("Pause requested. Current approved step will finish; no later step will be sent.")

    def resume_remote_workflow(self):
        peer_id, plan = self._current_remote_plan()
        if plan is None or not plan.get("paused"):
            self.status_var.set("No paused workflow for this Android device.")
            return
        plan["paused"] = False
        plan["pause_requested"] = False
        self.status_var.set("Resuming workflow from its next unstarted step.")
        self._send_next_remote_plan_step(plan)

    def cancel_remote_workflow(self):
        peer_id, plan = self._current_remote_plan()
        if plan is None:
            self.status_var.set("No active workflow to cancel.")
            return
        plan["cancelled"] = True
        if not plan.get("in_flight_action_id"):
            self.active_remote_plan_peers.pop(peer_id, None)
            self.remote_workflow_journal.checkpoint(
                plan["workflow_id"], peer_id, "cancelled", plan["next_index"], plan["total"], False
            )
            self.status_var.set("Workflow cancelled. No further steps will be sent.")
        else:
            self.status_var.set("Cancellation requested. The current step may finish; no later steps will be sent.")

    def _send_next_remote_plan_step(self, plan_state):
        """Send one step and wait for its authenticated result before continuing."""
        if self.workflow_recovery_error:
            self.status_var.set("Workflow dispatch blocked: recovery journal integrity has not been restored.")
            return
        import secrets
        peer_id = plan_state["peer_id"]
        if plan_state.get("cancelled") or plan_state.get("paused") or plan_state.get("pause_requested"):
            return
        # UI callbacks and reconnect/result callbacks can race. Never create a
        # second action ID while this plan already has a dispatched/uncertain step.
        if plan_state.get("in_flight_action_id"):
            self.status_var.set("Workflow is already waiting for the current step result; duplicate dispatch blocked.")
            return
        if self.active_remote_plan_peers.get(peer_id) is not plan_state:
            self.status_var.set("Workflow dispatch blocked because this plan is no longer the active plan for this device.")
            return
        actions = plan_state.get("actions")
        index = plan_state.get("next_index")
        total = plan_state.get("total")
        if (not isinstance(actions, list) or type(total) is not int or
                total != len(actions) or not 1 <= total <= 5 or
                type(index) is not int or not 0 <= index < total or
                not isinstance(actions[index], dict) or
                not isinstance(actions[index].get("kind"), str)):
            self.active_remote_plan_peers.pop(peer_id, None)
            plan_state["in_flight_action_id"] = None
            try:
                self.remote_workflow_journal.checkpoint(
                    plan_state["workflow_id"], peer_id, "interrupted",
                    index if type(index) is int and 0 <= index <= 5 else 0,
                    total if type(total) is int and 0 <= total <= 5 else 0,
                    False
                )
            except Exception:
                pass
            self.status_var.set("Workflow stopped: its saved step plan is inconsistent. No action was sent.")
            return
        action = actions[index]
        action_id = secrets.token_urlsafe(18).replace("-", "_")
        try:
            request = legacy_pc_action_to_request(
                action_id, action, target="android.accessibility",
                requires_user_confirmation=True
            )
        except (TypeError, ValueError) as exc:
            self.active_remote_plan_peers.pop(peer_id, None)
            try:
                self.remote_workflow_journal.checkpoint(
                    plan_state["workflow_id"], peer_id, "interrupted", index,
                    plan_state["total"], False
                )
            except Exception:
                pass
            self.status_var.set(f"Workflow step was not sent: Android does not support this action ({str(exc)[:100]}).")
            return
        plan_state["in_flight_action_id"] = action_id
        try:
            self.remote_workflow_journal.checkpoint(
                plan_state["workflow_id"], peer_id, "running", index, plan_state["total"], True
            )
        except Exception as exc:
            plan_state["in_flight_action_id"] = None
            self.active_remote_plan_peers.pop(peer_id, None)
            self.status_var.set(f"Workflow stopped: could not persist step checkpoint ({str(exc)[:100]}).")
            return
        self.pending_remote_plans[action_id] = plan_state
        try:
            # Only transport failures are uncertain: the phone may already have
            # received the action, so never automatically replay that side effect.
            sent = self._send_e2e_message(
                peer_id, "remote_action", request, action_id, action["kind"]
            )
        except Exception:
            sent = False
        if not sent:
            if self.pending_remote_plans.get(action_id) is plan_state:
                self.pending_remote_plans.pop(action_id, None)
            if self.active_remote_plan_peers.get(peer_id) is plan_state:
                self.active_remote_plan_peers.pop(peer_id, None)
            try:
                self.remote_workflow_journal.checkpoint(
                    plan_state["workflow_id"], peer_id, "uncertain", index, plan_state["total"], True
                )
            except Exception:
                # The previous durable checkpoint is still running/in-flight;
                # restart recovery will conservatively convert it to uncertain.
                pass
            self.status_var.set("Could not confirm workflow-step delivery. Its outcome is uncertain; inspect the device before retrying.")
            return
        self.status_var.set(
            f"Encrypted workflow step {index + 1}/{plan_state['total']} sent. "
            "Android will request consent and approval for this step."
        )

    def _handle_phone_remote_action_result(self, msg, peer_id, action_id, action_kind):
        # WebSocket callbacks may deliver duplicate results concurrently.
        # Serialize correlation, consume, and advancement so one authenticated
        # result can never advance the same pending workflow step twice.
        with self.e2e_lock:
            return self._process_phone_remote_action_result(msg, peer_id, action_id, action_kind)

    def _process_phone_remote_action_result(self, msg, peer_id, action_id, action_kind):
        if not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id):
            return
        # Correlate the response with the exact paired device before attempting
        # decryption or touching the pending workflow. A different peer must
        # never be able to clear or interrupt another device's in-flight step.
        pending_plan = self.pending_remote_plans.get(action_id)
        if pending_plan is not None and pending_plan.get("peer_id") != peer_id:
            self.status_var.set("Ignored a workflow result from a device that does not own this pending action.")
            return
        with self.e2e_lock:
            state = self.peer_keys.get(peer_id)
            key = bytes(state["key"]) if state and state["local_confirmed"] and state["remote_confirmed"] else None
        if key is None:
            plan_state = self.pending_remote_plans.pop(action_id, None)
            if plan_state is not None:
                plan_state["in_flight_action_id"] = None
                self.active_remote_plan_peers.pop(plan_state["peer_id"], None)
                self.remote_workflow_journal.checkpoint(
                    plan_state["workflow_id"], plan_state["peer_id"],
                    "uncertain", plan_state["next_index"], plan_state["total"], True
                )
                self.status_var.set(
                    "Workflow stopped: the paired-device trust state was unavailable, so the step result could not be verified. Inspect the device before starting a new command."
                )
            return
        try:
            aad = f"{self.config.get('sessionId', '')}|{peer_id}|{self.config.get('deviceId', '')}|remote_action_result|{action_id}".encode("utf-8")
            plain = DeviceE2ECrypto.decrypt(key, msg.get("nonce", ""), msg.get("ciphertext", ""), aad)
            result = json.loads(plain.decode("utf-8"))
            if not valid_phone_remote_action_result(result, action_kind, action_id):
                raise ValueError("Encrypted Android action result failed its authenticated payload contract.")
            if pending_plan is not None and not remote_workflow_result_matches(
                    pending_plan, peer_id, action_kind, result, action_id):
                raise ValueError("Android result does not match the pending workflow step.")
            outcome = {
                "VERIFIED": "verified",
                "ACCEPTED": "accepted but not verified",
                "EXECUTED_UNVERIFIED": "executed but not verified",
                "REJECTED": "rejected",
                "UNKNOWN": "outcome unknown",
            }.get(result["outcome"], "not verified")
            plan_state = self.pending_remote_plans.pop(action_id, None)
            if plan_state is not None:
                plan_state["in_flight_action_id"] = None
                if plan_state.get("cancelled"):
                    self.active_remote_plan_peers.pop(plan_state["peer_id"], None)
                    completed_index = plan_state["next_index"] + (1 if result["ok"] else 0)
                    self.remote_workflow_journal.checkpoint(
                        plan_state["workflow_id"], plan_state["peer_id"],
                        "cancelled", completed_index, plan_state["total"], False
                    )
                    self.status_var.set("Workflow cancelled. The in-flight step finished; no later steps were sent.")
                elif result["ok"]:
                    plan_state["next_index"] += 1
                    self.remote_workflow_journal.checkpoint(
                        plan_state["workflow_id"], plan_state["peer_id"],
                        "running", plan_state["next_index"], plan_state["total"], False
                    )
                    if plan_state["next_index"] >= plan_state["total"]:
                        self.active_remote_plan_peers.pop(plan_state["peer_id"], None)
                        self.remote_workflow_journal.checkpoint(
                            plan_state["workflow_id"], plan_state["peer_id"],
                            "completed", plan_state["total"], plan_state["total"], False
                        )
                        self.status_var.set(f"Workflow completed: {plan_state['total']} steps reported successful.")
                    elif plan_state.get("pause_requested"):
                        plan_state["paused"] = True
                        plan_state["pause_requested"] = False
                        self.remote_workflow_journal.checkpoint(
                            plan_state["workflow_id"], plan_state["peer_id"],
                            "paused", plan_state["next_index"], plan_state["total"], False
                        )
                        self.status_var.set("Workflow paused at a verified safe boundary. Use Resume to continue.")
                    else:
                        self.status_var.set(
                            f"Step {plan_state['next_index']}/{plan_state['total']} verified. Continuing after per-step approval."
                        )
                        self._send_next_remote_plan_step(plan_state)
                else:
                    self.active_remote_plan_peers.pop(plan_state["peer_id"], None)
                    self.remote_workflow_journal.checkpoint(
                        plan_state["workflow_id"], plan_state["peer_id"],
                        "uncertain", plan_state["next_index"], plan_state["total"], False
                    )
                    self.status_var.set(
                        f"Workflow stopped at step {plan_state['next_index'] + 1}/{plan_state['total']}: "
                        f"{result['result'][:180]}. No later steps were sent."
                    )
            else:
                self.status_var.set(f"Android {action_kind}: {outcome} — {result['result'][:220]}")
        except Exception as exc:
            plan_state = self.pending_remote_plans.pop(action_id, None)
            if plan_state is not None:
                plan_state["in_flight_action_id"] = None
                self.active_remote_plan_peers.pop(plan_state["peer_id"], None)
                self.remote_workflow_journal.checkpoint(
                    plan_state["workflow_id"], plan_state["peer_id"],
                    "uncertain", plan_state["next_index"], plan_state["total"], True
                )
                self.status_var.set(
                    "Workflow stopped: the step result was not authenticated/verified. Its outcome is uncertain; inspect the device before issuing a new command."
                )
            else:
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
        with self.e2e_lock:
            public_key = self.e2e_crypto.public_key_base64()
        return self._send_json({
            "type": "e2e_key_offer", "targetDeviceId": peer_id,
            "publicKey": public_key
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
            # A fresh private key ensures reconnect cannot derive the same
            # session key after per-peer sequence/replay state is reset.
            self.e2e_crypto = DeviceE2ECrypto()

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
            payload = normalize_remote_action_result(action_id, action_kind, payload)
        nonce, ciphertext = DeviceE2ECrypto.encrypt(key, json.dumps(payload, separators=(",", ":")).encode("utf-8"), aad)
        envelope = {
            "type": "e2e_message", "targetDeviceId": target_id, "messageKind": kind,
            "nonce": nonce, "ciphertext": ciphertext
        }
        if kind in {"translation_response", "remote_workflow_control_result"}:
            envelope["requestId"] = action_id
        else:
            envelope["actionId"] = action_id
        if action_kind:
            envelope["actionKind"] = action_kind
        return self._send_json(envelope)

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
        """Show the per-action approval and run AKKPS browser work on the Playwright owner thread."""
        approval_started_at = time.monotonic()
        approved = messagebox.askyesno(
            "Shraddha AI - Approve this exact AKKPS action",
            approval_summary + "\\n\\nApprove only this single AKKPS action? No whole-record Submit is exposed.",
            parent=self.root
        )
        approval_fresh = remote_action_approval_is_fresh(approval_started_at)
        if self.remote_action_cancellations.is_cancelled(peer_id, action_id):
            self.status_var.set("AKKPS action cancelled before dispatch; no browser action was started.")
            self._send_e2e_message(peer_id, "remote_action_result",
                {"ok": False, "outcome": "REJECTED", "result": "Cancelled before local dispatch; no action was executed."},
                action_id, action_kind)
            self.remote_action_cancellations.complete(peer_id, action_id)
            return
        grant_still_valid = self.remote_var.get() and control_grant_is_valid(
            peer_id, self.control_grant_peer, self.control_grant_until, time.time()
        )
        if not approved or not approval_fresh or not grant_still_valid:
            expired = approved and not approval_fresh
            grant_revoked = approved and approval_fresh and not grant_still_valid
            result_text = (
                "Local approval expired; no action was executed." if expired else
                "Remote-control grant expired or was revoked; no action was executed."
                if grant_revoked else "Rejected by local Windows user."
            )
            self.status_var.set(
                "AKKPS remote action approval expired." if expired else
                "AKKPS remote-control grant expired or was revoked." if grant_revoked else
                "AKKPS remote action rejected by the local Windows user."
            )
            self._send_e2e_message(peer_id, "remote_action_result",
                                   {"ok": False, "result": result_text},
                                   action_id, action_kind)
            self.remote_action_cancellations.complete(peer_id, action_id)
            return
        if not self.remote_action_cancellations.mark_dispatched(peer_id, action_id):
            self.status_var.set("AKKPS action cancelled before dispatch.")
            self._send_e2e_message(peer_id, "remote_action_result",
                {"ok": False, "outcome": "REJECTED", "result": "Cancelled before local dispatch; no action was executed."},
                action_id, action_kind)
            self.remote_action_cancellations.complete(peer_id, action_id)
            return
        try:
            self._execute(action, peer_id, action_id, requires_confirmation=True, user_confirmed=True)
        finally:
            self.remote_action_cancellations.complete(peer_id, action_id)

    def _execute(self, action, peer_id=None, action_id=None, requires_confirmation=True, user_confirmed=False):
        # All authenticated remote actions pass through the shared v1 protocol,
        # durable idempotency journal and evidence gate. Local-only calls retain
        # the existing direct executor.
        if not peer_id or not action_id:
            return self._execute_core(action, peer_id, action_id)
        try:
            request = legacy_pc_action_to_request(
                action_id, action, requires_user_confirmation=requires_confirmation
            )
            execution = {}

            def dispatch(_request):
                ok, message, evidence = self._execute_core(action, None, action_id)
                execution.update(ok=ok, message=message, evidence=evidence)
                return ok is True

            def verify(_request):
                candidate = execution.get("evidence")
                if not isinstance(candidate, dict):
                    return None
                observed = candidate.get("observed_at_epoch_ms")
                source = candidate.get("source")
                origin = candidate.get("target_application") or candidate.get("target_window")
                postcondition = candidate.get("kind")
                if (not isinstance(observed, int) or isinstance(observed, bool) or observed <= 0 or
                        not isinstance(source, str) or not source.strip() or
                        not isinstance(origin, str) or not origin.strip() or
                        not isinstance(postcondition, str) or not postcondition.strip()):
                    return None
                return CommandEvidence(
                    source=source[:80],
                    observedAtEpochMs=observed,
                    packageOrOrigin=origin[:512],
                    postcondition=postcondition[:256],
                    matched=True,
                )

            wire_response = self.universal_command_endpoint.handle(
                request, dispatch, verify, user_confirmed=user_confirmed
            )
            response = CommandResponse.from_wire(wire_response)
            result_payload = response.to_wire()
            result_payload.update({
                "ok": response.may_report_success(),
                "result": str(execution.get("message") or response.reason)[:12000],
                "action_kind": str(action.get("kind", ""))[:32],
            })
            if (isinstance(execution.get("evidence"), dict) and
                    execution["evidence"].get("contract_version") == 1):
                # Keep the shared v1 evidence array intact; AKKPS-specific evidence
                # has its own separately validated envelope.
                result_payload["targetEvidence"] = execution["evidence"]
            if action.get("kind") == "akkps_workflow":
                result_payload["operation"] = str(action.get("operation", ""))[:64]
            sent = self._send_e2e_message(
                peer_id, "remote_action_result", result_payload,
                action_id, str(action.get("kind", ""))[:32]
            )
            if response.outcome == "VERIFIED":
                self.status_var.set(
                    "Windows action verified by fresh target-state evidence." if sent else
                    "Action verified, but the encrypted result could not be delivered."
                )
            elif response.outcome == "EXECUTED_UNVERIFIED":
                self.status_var.set(
                    "Windows action was dispatched but target-state verification is unavailable; result is not marked complete."
                )
            elif response.outcome == "UNKNOWN":
                self.status_var.set(
                    "Windows action outcome is uncertain. Inspect the target app; do not resend automatically."
                )
            else:
                self.status_var.set("Windows action rejected by the shared command safety protocol.")
            return response
        except Exception as exc:
            message = f"Shared command endpoint failed closed: {str(exc)[:160]}"
            self.status_var.set(message)
            self._send_e2e_message(
                peer_id, "remote_action_result",
                {
                    "protocolVersion": 1, "commandId": action_id,
                    "outcome": "REJECTED", "reason": "shared_endpoint_rejected",
                    "evidence": [], "ok": False, "result": message[:240],
                    "action_kind": str(action.get("kind", ""))[:32],
                },
                action_id, str(action.get("kind", ""))[:32]
            )
            return None

    def _execute_core(self, action, peer_id=None, action_id=None):
        ok = False
        message = "Action failed."
        evidence = None
        dispatched_at_ms = int(time.time() * 1000)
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
                action_kind = action.get("kind")
                before_window = capture_active_window_state() if action_kind == "open_app" else None
                before_ui = capture_active_window_accessibility_state() if action_kind in {"click_text", "scroll", "back", "swipe", "home"} and action.get("expectedVisibleText") else None
                dispatched_at_ms = int(time.time() * 1000)
                type_value_matched_before = (
                    focused_control_value_snapshot_matches(action.get("target", ""), action.get("text", ""))
                    if action_kind == "type" and focused_control_matches_target(action.get("target", ""))
                    else None
                )
                if action_kind == "type" and not focused_control_matches_target(action.get("target", "")):
                    ok, message = False, "Text entry blocked: the exact planned edit field is not focused."
                elif action_kind == "scroll" and (
                    before_ui is None or before_ui.get("scrollable_count") != 1
                ):
                    ok, message = False, "Scroll blocked: exactly one visible vertical UIA scroll area is required."
                elif action_kind == "click_text" and str(action.get("text", "")).strip().casefold() in {
                    "send", "send message", "send now", "भेजें", "भेजो", "सेंड", "सेंड मैसेज"
                }:
                    recipient = action.get("requiredContextText", "")
                    expected_message = action.get("expectedMessageText", "")
                    explicitly_authorized = action.get("explicitlyAuthorizedByUser") is True
                    if (not explicitly_authorized or not recipient or not expected_message or
                            expected_message != action.get("expectedVisibleText", "") or
                            len(expected_message) > 120 or
                            not windows_send_context_preflight(recipient, expected_message)):
                        ok, message = False, "Send blocked: the exact one-to-one recipient and exact composed message were not uniquely verified in Windows UI Automation."
                    else:
                        ok, message = execute_action(action, pyautogui, pyperclip, self._open_start_menu_shortcut, self._selected_monitor_bounds(), akkps_handler=self._run_akkps_action, browser_handler=self._handle_browser_action, workspace_handler=self._run_workspace_action)
                else:
                    ok, message = execute_action(action, pyautogui, pyperclip, self._open_start_menu_shortcut, self._selected_monitor_bounds(), akkps_handler=self._run_akkps_action, browser_handler=self._handle_browser_action, workspace_handler=self._run_workspace_action)
                if ok and action_kind in {"click_text", "scroll", "back", "swipe", "home"} and before_ui is not None:
                    expected = " ".join(str(action.get("expectedVisibleText", "")).casefold().split())
                    before_labels = " ".join(before_ui.get("labels", ())).casefold()
                    if expected and expected not in before_labels:
                        deadline = time.monotonic() + 4.0
                        while time.monotonic() < deadline:
                            after_ui = capture_active_window_accessibility_state()
                            after_labels = " ".join(after_ui.get("labels", ())).casefold() if after_ui else ""
                            after_title = str(after_ui.get("title", "")).strip().casefold() if after_ui else ""
                            same_window = bool(after_ui and (
                                after_title in {"program manager", "desktop"}
                                if action_kind == "home"
                                else after_ui.get("title") == before_ui.get("title")
                            ))
                            if (after_ui and same_window and
                                    (action_kind != "scroll" or after_ui.get("scrollable_count") == 1) and
                                    expected in after_labels):
                                evidence = {
                                    "source": "windows_accessibility",
                            "action_id": action_id,
                            "action_kind": action_kind,
                                    "observed_at_epoch_ms": after_ui["observed_at_epoch_ms"],
                                    "target_application": "windows.desktop",
                                    "target_window": after_ui["title"],
                                    "kind": (
                                        "WINDOWS_DESKTOP_SHOWN_WITH_EXPECTED_TEXT"
                                        if action_kind == "home"
                                        else "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_" + action_kind.upper()
                                    ),
                                }
                                break
                            time.sleep(0.15)
                if ok and action_kind == "type" and focused_control_value_transition_verified(
                    action.get("target", ""), action.get("text", ""), type_value_matched_before
                ):
                    evidence = {
                        "source": "windows_accessibility",
                            "action_id": action_id,
                            "action_kind": action_kind,
                        "observed_at_epoch_ms": int(time.time() * 1000),
                        "target_application": "windows.desktop",
                        "target_window": (capture_active_window_state() or {}).get("title", "Windows desktop"),
                        "kind": "EXACT_TEXT_PRESENT_IN_PLANNED_EDIT_FIELD",
                    }
                if ok and action_kind == "open_app" and before_window is not None:
                    import time
                    deadline = time.monotonic() + 5.0
                    after_window = None
                    while time.monotonic() < deadline:
                        candidate = capture_active_window_state()
                        if windows_open_app_postcondition(action.get("appName", ""), before_window, candidate):
                            after_window = candidate
                            break
                        time.sleep(0.15)
                    if after_window is not None:
                        evidence = {
                            "source": "windows_accessibility",
                            "action_id": action_id,
                            "action_kind": action_kind,
                            "observed_at_epoch_ms": after_window["observed_at_epoch_ms"],
                            "target_application": "windows.desktop",
                            "target_window": after_window["title"],
                            "kind": "APP_LAUNCH_CONFIRMED",
                        }
            self.status_var.set(message)
            if peer_id and action_id:
                result_payload = {"ok": bool(ok), "result": str(message)[:12000]}
                if not str(action.get("kind", "")).startswith("akkps_"):
                    if isinstance(evidence, dict):
                        # Bind the fresh UIA observation to this exact authenticated command.
                        # The verifier rejects missing or mismatched correlation metadata.
                        evidence = {
                            **evidence,
                            "action_id": action_id,
                            "action_kind": str(action.get("kind", "")),
                        }
                    strict_response = windows_accessibility_command_response(
                        action_id, bool(ok), evidence, dispatched_at_ms,
                        action_kind=action.get("kind")
                    )
                    result_payload.update(strict_response)
                    # The shared protocol response is authoritative. A transport/local
                    # dispatch acknowledgement cannot override an unverified outcome.
                    result_payload["ok"] = strict_response.get("outcome") == "VERIFIED"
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
            return bool(ok), str(message), evidence
        except Exception as exc:
            message = f"Action failed: {str(exc)[:160]}"
            self.status_var.set(message)
            plan_state = self.pending_remote_plans.pop(action_id, None) if action_id else None
            if plan_state is not None:
                self.active_remote_plan_peers.pop(plan_state["peer_id"], None)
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
            return False, message, None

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
        # Never resume or replay an in-flight remote workflow after relay disconnect.
        # The last step may have executed even if its authenticated result was lost.
        for plan_state in self.active_remote_plan_peers.values():
            in_flight = bool(plan_state.get("in_flight_action_id"))
            try:
                self.remote_workflow_journal.checkpoint(
                    plan_state["workflow_id"], plan_state["peer_id"],
                    "uncertain" if in_flight else "interrupted",
                    plan_state["next_index"], plan_state["total"], in_flight
                )
            except Exception:
                # The previous durable checkpoint remains running/paused and will be
                # converted to interrupted/uncertain by recover() on next launch.
                pass
            plan_state["cancelled"] = True
            plan_state["in_flight_action_id"] = None
        self.pending_remote_plans.clear()
        self.active_remote_plan_peers.clear()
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
