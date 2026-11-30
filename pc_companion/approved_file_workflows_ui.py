"""Tk UI for previewing and approving multi-step file/document workflows."""
from __future__ import annotations

import json
from pathlib import Path
import tkinter as tk
from tkinter import filedialog, messagebox, ttk

try:
    from .approved_file_workflows import ApprovedWindowsFileWorkflow
    from .workflow_command_planner import plan_workflow_commands
except ImportError:
    from approved_file_workflows import ApprovedWindowsFileWorkflow
    from workflow_command_planner import plan_workflow_commands


EXAMPLE = [
    {"operation": "read_text", "path": "Notes/todo.md"},
    {"operation": "copy_file", "source": "Reports/monthly.csv", "destination": "Archive/monthly-copy.csv"},
    {"operation": "create_text", "path": "Reports/summary.md", "content": "# Summary\n\nReviewed by Shraddha AI.\n"}
]


class ApprovedFileWorkflowWindow:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("Shraddha AI • Windows File Workflows")
        self.root.geometry("980x760")
        self.root.minsize(720, 560)
        self.workflow = None
        self.approval_token = None
        self.folder = tk.StringVar()
        self.status = tk.StringVar(value="पहले एक अनुमत root folder चुनें")
        self._build()

    def _build(self):
        outer = ttk.Frame(self.root, padding=12)
        outer.pack(fill="both", expand=True)
        ttk.Label(outer, text="APPROVED WINDOWS FILE WORKFLOWS",
                  font=("Segoe UI", 14, "bold")).pack(anchor="w")
        ttk.Label(
            outer,
            text=("एक ही selected folder के अंदर कई file/document steps की योजना बनाएँ। "
                  "Preview के बाद हर step को अलग से approve करना होगा। Delete, shell और overwrite उपलब्ध नहीं हैं।"),
            wraplength=920,
        ).pack(anchor="w", pady=(4, 10))
        folder_row = ttk.Frame(outer)
        folder_row.pack(fill="x")
        ttk.Entry(folder_row, textvariable=self.folder).pack(side="left", fill="x", expand=True)
        ttk.Button(folder_row, text="Root Folder चुनें", command=self.choose_folder).pack(side="left", padx=5)
        ttk.Label(outer, text="सामान्य हिंदी / English निर्देश (हर लाइन में एक काम, अधिकतम 12):").pack(anchor="w", pady=(10, 4))
        self.natural = tk.Text(outer, height=4, wrap="word")
        self.natural.pack(fill="x")
        self.natural.insert("1.0", "फाइल पढ़ो Notes/todo.md\\ncopy file Reports/monthly.csv to Archive/monthly-copy.csv\\nफोल्डर बनाओ Reports/Reviewed")
        ttk.Button(outer, text="निर्देश से योजना बनाएँ", command=self.plan_natural).pack(anchor="w", pady=(5, 8))
        ttk.Label(outer, text="Advanced Workflow JSON (अधिकतम 12 steps):").pack(anchor="w", pady=(4, 4))
        self.plan = tk.Text(outer, height=13, wrap="word")
        self.plan.pack(fill="x")
        self.plan.insert("1.0", json.dumps(EXAMPLE, ensure_ascii=False, indent=2))
        buttons = ttk.Frame(outer)
        buttons.pack(fill="x", pady=8)
        ttk.Button(buttons, text="Preview Workflow", command=self.preview).pack(side="left")
        ttk.Button(buttons, text="Approve & Run Steps", command=self.execute).pack(side="left", padx=6)
        ttk.Label(outer, textvariable=self.status).pack(anchor="w", pady=5)
        self.output = tk.Text(outer, wrap="word")
        self.output.pack(fill="both", expand=True)
        self.output.insert("end", "Supported: read_text, read_document, create_text, create_document, copy_file, move_file, rename_file, make_directory\n")
        self.output.insert("end", "Paths must be relative to the selected root. Existing files are never overwritten. PDF/DOCX/XLSX read and create are supported.\n")
        self.root.protocol("WM_DELETE_WINDOW", self.root.destroy)

    def plan_natural(self):
        try:
            result = plan_workflow_commands(self.natural.get("1.0", "end"))
            self.plan.delete("1.0", "end")
            self.plan.insert("1.0", json.dumps(result["steps"], ensure_ascii=False, indent=2))
            self.status.set(f"{result['count']} निर्देशों की योजना बनी। अब Preview Workflow दबाएँ; अभी कोई काम नहीं हुआ।")
            self._show(result)
        except Exception as exc:
            self.approval_token = None
            self.workflow = None
            messagebox.showerror("निर्देश स्पष्ट नहीं हैं", str(exc), parent=self.root)

    def choose_folder(self):
        selected = filedialog.askdirectory(parent=self.root, title="Select one approved workflow folder")
        if selected:
            self.folder.set(selected)
            self.workflow = None
            self.approval_token = None
            self.status.set("Folder selected. Preview a new workflow.")

    def _show(self, value):
        self.output.delete("1.0", "end")
        self.output.insert("end", json.dumps(value, ensure_ascii=False, indent=2)[:60_000])

    def preview(self):
        try:
            if not self.folder.get().strip():
                raise ValueError("पहले root folder चुनें।")
            steps = json.loads(self.plan.get("1.0", "end").strip())
            self.workflow = ApprovedWindowsFileWorkflow(self.folder.get())
            result = self.workflow.preview(steps)
            self.approval_token = result["approval_token"]
            self._show(result)
            self.status.set("Preview तैयार है। अभी कोई file बदली नहीं गई।")
        except Exception as exc:
            self.workflow = None
            self.approval_token = None
            messagebox.showerror("Preview अस्वीकार", str(exc), parent=self.root)

    def execute(self):
        if not self.workflow or not self.approval_token:
            messagebox.showinfo("पहले Preview करें", "Run से पहले Workflow Preview जरूरी है।", parent=self.root)
            return

        def approve(step):
            summary = json.dumps(step, ensure_ascii=False, indent=2)
            return messagebox.askyesno(
                f"Step {step.get('step')} की अनुमति दें?",
                "यह exact step चलाया जाएगा:\n\n" + summary + "\n\nक्या अनुमति देते हैं?",
                parent=self.root,
            )

        try:
            token = self.approval_token
            self.approval_token = None
            result = self.workflow.execute(token, approve)
            self._show(result)
            self.status.set("Workflow रुका/पूरा हुआ। परिणाम ऊपर देखें।")
        except Exception as exc:
            self.status.set("Workflow सुरक्षित रूप से रोक दिया गया।")
            messagebox.showerror("Workflow error", str(exc), parent=self.root)

    def run(self):
        self.root.mainloop()


def main():
    root = tk.Tk()
    ApprovedFileWorkflowWindow(root).run()


if __name__ == "__main__":
    main()
