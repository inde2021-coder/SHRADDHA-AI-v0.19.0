"""Local UI for previewed, explicitly approved Windows file workflows."""
from __future__ import annotations

import json
import tkinter as tk
from tkinter import ttk, messagebox

try:
    from .file_workflows import WindowsFileWorkflow
except ImportError:
    from file_workflows import WindowsFileWorkflow


class FileWorkflowWindow:
    def __init__(self, parent):
        self.window = tk.Toplevel(parent)
        self.window.title("Shraddha AI • Windows File Workflows")
        self.window.geometry("940x760")
        self.window.minsize(680, 520)
        self.engine = WindowsFileWorkflow()
        self.pending_id = None
        self._build()
        self.window.protocol("WM_DELETE_WINDOW", self.close)

    def _build(self):
        root = ttk.Frame(self.window, padding=12)
        root.pack(fill="both", expand=True)
        ttk.Label(root, text="WINDOWS FILE WORKFLOWS", font=("Segoe UI", 14, "bold")).pack(anchor="w")
        ttk.Label(root, text="केवल Documents / Downloads / Desktop • कोई delete, overwrite, shell या network path नहीं",
                  wraplength=880).pack(anchor="w", pady=(3, 8))
        search = ttk.Frame(root)
        search.pack(fill="x")
        self.folder = tk.StringVar(value="Documents")
        self.query = tk.StringVar()
        ttk.Entry(search, textvariable=self.folder, width=28).pack(side="left")
        ttk.Entry(search, textvariable=self.query).pack(side="left", fill="x", expand=True, padx=6)
        ttk.Button(search, text="Search Files", command=self.search).pack(side="left")
        ttk.Label(root, text="Document path (example: Documents/notes.md)").pack(anchor="w", pady=(8, 2))
        self.read_path = tk.StringVar()
        readrow = ttk.Frame(root)
        readrow.pack(fill="x")
        ttk.Entry(readrow, textvariable=self.read_path).pack(side="left", fill="x", expand=True)
        ttk.Button(readrow, text="Read Text", command=self.read).pack(side="left", padx=6)
        ttk.Label(root, text="Multi-step plan JSON • copy/move/rename/create_folder/write_text").pack(anchor="w", pady=(10, 2))
        self.plan = tk.Text(root, height=10, wrap="word")
        self.plan.pack(fill="x")
        self.plan.insert("1.0", json.dumps([{"op":"copy","source":"Documents/source.txt","destination":"Documents/copy.txt"}], ensure_ascii=False, indent=2))
        actions = ttk.Frame(root)
        actions.pack(fill="x", pady=8)
        ttk.Button(actions, text="Preview Workflow", command=self.preview).pack(side="left")
        self.execute_button = ttk.Button(actions, text="Execute Approved Workflow", command=self.execute, state="disabled")
        self.execute_button.pack(side="left", padx=6)
        self.status = tk.StringVar(value="पहले preview देखें; फिर Windows PC पर Yes/No approval दें।")
        ttk.Label(root, textvariable=self.status, wraplength=880).pack(anchor="w", pady=(0, 6))
        self.output = tk.Text(root, wrap="word")
        self.output.pack(fill="both", expand=True)
        self.output.configure(state="disabled")

    def _show(self, value):
        self.output.configure(state="normal")
        self.output.delete("1.0", "end")
        self.output.insert("end", json.dumps(value, ensure_ascii=False, indent=2)[:40000])
        self.output.configure(state="disabled")

    def search(self):
        try:
            result = self.engine.search(self.folder.get(), self.query.get())
            self._show(result)
            self.status.set(f"{len(result)} matching item(s); कोई file बदली नहीं गई।")
        except Exception as exc:
            messagebox.showerror("File Search", str(exc), parent=self.window)

    def read(self):
        try:
            result = self.engine.read(self.read_path.get())
            self._show(result)
            self.status.set("Text document पढ़ा गया; content केवल इस local window में दिखाया गया।")
        except Exception as exc:
            messagebox.showerror("Read Document", str(exc), parent=self.window)

    def preview(self):
        try:
            steps = json.loads(self.plan.get("1.0", "end"))
            result = self.engine.preview(steps)
            self.pending_id = result["approval_id"]
            self._show(result)
            self.execute_button.configure(state="normal")
            self.status.set("Preview तैयार है। Exact steps पढ़कर ही Execute दबाएँ।")
        except Exception as exc:
            self.pending_id = None
            self.execute_button.configure(state="disabled")
            messagebox.showerror("Workflow Preview", str(exc), parent=self.window)

    def execute(self):
        if not self.pending_id:
            return
        if not messagebox.askyesno("Shraddha AI • Local Approval",
                "क्या आप ऊपर दिखाए गए exact file operations की अनुमति देते हैं?\\n\\n"
                "यह approval एक बार ही इस्तेमाल होगा। Existing files overwrite नहीं होंगी।",
                parent=self.window):
            try:
                self.engine.execute_approved(self.pending_id, approved=False)
            finally:
                self.pending_id = None
                self.execute_button.configure(state="disabled")
                self.status.set("Workflow रद्द; कोई operation execute नहीं हुआ।")
            return
        token, self.pending_id = self.pending_id, None
        self.execute_button.configure(state="disabled")
        try:
            result = self.engine.execute_approved(token, approved=True)
            self._show(result)
            self.status.set("Workflow पूरा हुआ; हर step का local परिणाम दिखाया गया है।")
        except Exception as exc:
            self.status.set("Workflow रुका; आगे के steps execute नहीं किए गए।")
            messagebox.showerror("Workflow Execution", str(exc), parent=self.window)

    def close(self):
        self.pending_id = None
        self.window.destroy()
