"""Local preview and approval UI for generic multi-site browser workflows."""
from __future__ import annotations

import json
import hashlib
import time
import tkinter as tk
from tkinter import ttk, messagebox
from pathlib import Path

try:
    from .browser_workflows import BrowserWorkflowJournal, MultiSiteBrowserWorkflow, validate_browser_plan
except ImportError:
    from browser_workflows import BrowserWorkflowJournal, MultiSiteBrowserWorkflow, validate_browser_plan


class BrowserWorkflowWindow:
    def __init__(self, parent, initial_plan, on_result=None, on_progress=None):
        self.window = tk.Toplevel(parent)
        self.window.title("Shraddha AI • Multi-site Browser Workflow")
        self.window.geometry("900x700")
        self.window.minsize(680, 520)
        self.plan = validate_browser_plan(initial_plan)
        self.on_result = on_result
        self.on_progress = on_progress
        self.operator = None
        self._reported = False
        self._build()
        self.window.protocol("WM_DELETE_WINDOW", self.close)

    def _build(self):
        root = ttk.Frame(self.window, padding=12)
        root.pack(fill="both", expand=True)
        ttk.Label(root, text="MULTI-SITE BROWSER WORKFLOW", font=("Segoe UI", 14, "bold")).pack(anchor="w")
        ttk.Label(
            root,
            text="Visible Edge session • exact-label actions • no scripts • local approval before each click/fill/dropdown change",
            wraplength=840,
        ).pack(anchor="w", pady=(4, 8))
        summary = {
            "approved_hosts": self.plan["hosts"],
            "ordered_steps": [
                {"step": i + 1, "operation": item["op"],
                 "target": (f"{item['label']} → {item['option']}" if item["op"] == "select"
                            else item.get("url", item.get("label", item.get("text", "")))),
                 **({"timeout_ms": item["timeout_ms"]} if item["op"] == "wait_for" else {})}
                for i, item in enumerate(self.plan["steps"])
            ],
        }
        ttk.Label(root, text="Review the exact host list and ordered steps before starting:").pack(anchor="w")
        self.preview = tk.Text(root, height=12, wrap="word")
        self.preview.pack(fill="both", expand=True, pady=6)
        self.preview.insert("1.0", json.dumps(summary, ensure_ascii=False, indent=2))
        self.preview.configure(state="disabled")
        self.status = tk.StringVar(value="Not started. Nothing has been executed.")
        ttk.Label(root, textvariable=self.status, wraplength=840).pack(anchor="w", pady=6)
        self.output = tk.Text(root, height=9, wrap="word")
        self.output.pack(fill="both", expand=True, pady=4)
        actions = ttk.Frame(root)
        actions.pack(fill="x", pady=(8, 0))
        ttk.Button(actions, text="Start / Resume", command=self.run).pack(side="left")
        ttk.Button(actions, text="Close", command=self.close).pack(side="right")

    def run(self):
        if self.operator is not None:
            messagebox.showinfo("Browser workflow", "This workflow window is already running.", parent=self.window)
            return
        if not messagebox.askyesno(
            "Confirm browser workflow",
            "Start the visible browser workflow with the exact hosts and steps shown? "
            "Every click, form fill and dropdown change will ask for a separate local approval. "
            "Passwords, OTPs, CAPTCHA and payment secrets are not supported.",
            parent=self.window,
        ):
            return
        import os
        profile = Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "ShraddhaAI" / "BrowserWorkflowProfile"
        plan_bytes = json.dumps(self.plan, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")
        plan_key = hashlib.sha256(plan_bytes).hexdigest()[:20]
        journal = BrowserWorkflowJournal(profile.parent / f"browser-workflow-{plan_key}.json")
        resume = journal.load()
        if resume and resume.status in {"paused", "failed", "running"}:
            detail = (
                "The previous action may have partially completed. Inspect the visible website state first; "
                "the same step will only be retried after a fresh local approval."
                if resume.status in {"failed", "running"} else
                "Continue from the next uncompleted step?"
            )
            if not messagebox.askyesno("Resume browser workflow", detail, parent=self.window):
                resume = None
        elif resume and resume.status == "completed":
            journal = BrowserWorkflowJournal(profile.parent / f"browser-workflow-{plan_key}-{int(time.time())}.json")
            resume = None

        def approve(summary):
            return messagebox.askyesno("Approve exact browser action", summary + "\n\nAllow this one action?", parent=self.window)

        self.operator = MultiSiteBrowserWorkflow(profile, journal, approve, self.on_progress)
        try:
            self.status.set("Running in visible Microsoft Edge…")
            self.window.update_idletasks()
            checkpoint = self.operator.run(self.plan, resume=resume)
            self.status.set(f"Workflow {checkpoint.status} • step {checkpoint.next_step}/{len(self.plan['steps'])}")
            self.output.delete("1.0", "end")
            self.output.insert("1.0", json.dumps({
                "run_id": checkpoint.run_id, "revision": checkpoint.revision,
                "next_step": checkpoint.next_step, "status": checkpoint.status,
                "outputs": checkpoint.outputs,
            }, ensure_ascii=False, indent=2))
            if self.on_result:
                self._reported = True
                self.on_result(checkpoint)
        except Exception as exc:
            self.status.set("Workflow failed; completed steps remain checkpointed.")
            self.output.insert("end", "\n" + str(exc)[:500])
            if self.on_result:
                self._reported = True
                self.on_result({"status": "failed", "error": str(exc)[:400]})
        finally:
            if self.operator:
                self.operator.close()
                self.operator = None

    def close(self):
        if self.on_result and not self._reported:
            self._reported = True
            self.on_result({"status": "cancelled"})
        if self.operator:
            self.operator.close()
            self.operator = None
        self.window.destroy()
