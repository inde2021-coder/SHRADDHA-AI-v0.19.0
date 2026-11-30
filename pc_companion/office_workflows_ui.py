"""Tk UI for PDF/Word/Excel/PowerPoint multi-step workflows."""
from __future__ import annotations
import json
import tkinter as tk
from tkinter import ttk, messagebox
try:
    from .office_workflows import OfficeWorkflow
except ImportError:
    from office_workflows import OfficeWorkflow

class OfficeWorkflowWindow:
    def __init__(self, parent, initial_plan=None, on_result=None, initial_recovery_id=None, initial_recovery_list=False, on_progress=None, on_recovery_preview=None):
        self.on_result = on_result
        self.on_progress = on_progress
        self.on_recovery_preview = on_recovery_preview
        self.initial_recovery_id = initial_recovery_id
        self.initial_recovery_list = bool(initial_recovery_list)
        self.result_sent = False
        self.window = tk.Toplevel(parent)
        self.window.title("Shraddha AI • Office Documents")
        self.window.geometry("980x760")
        self.window.minsize(700, 540)
        self.engine = OfficeWorkflow()
        self.pending_id = None
        self.pending_resume_info = None
        if isinstance(initial_recovery_id, str):
            existing = next((item for item in self.engine.list_recoverable()
                             if item.get("recovery_id") == initial_recovery_id), None)
            if existing:
                self.pending_resume_info = {
                    "recovery_id": initial_recovery_id,
                    "completed_steps": existing.get("completed_steps", 0),
                    "total_steps": existing.get("total_steps", 0),
                }
        self._build()
        if isinstance(initial_plan, list):
            self.plan.delete("1.0", "end")
            self.plan.insert("1.0", json.dumps(initial_plan, ensure_ascii=False, indent=2))
        self.window.protocol("WM_DELETE_WINDOW", self.close)
        if self.initial_recovery_list:
            self.window.after(200, self.recover)
        elif isinstance(initial_recovery_id, str) and initial_recovery_id:
            self.window.after(200, self.recover)
        else:
            # Reconnect/restart recovery is discoverable as soon as the Office
            # window opens. This only offers a review; it never resumes by itself.
            self.window.after(350, self._offer_recovery_on_reopen)

    def _build(self):
        root = ttk.Frame(self.window, padding=12); root.pack(fill="both", expand=True)
        ttk.Label(root, text="PDF • WORD • EXCEL • POWERPOINT", font=("Segoe UI", 14, "bold")).pack(anchor="w")
        ttk.Label(root, text="Read, search and prepare multi-step edits. Content edits create new files; move/rename relocate originals. Existing destinations are never overwritten.", wraplength=900).pack(anchor="w", pady=(3,8))
        row = ttk.Frame(root); row.pack(fill="x")
        self.folder = tk.StringVar(value="Documents"); self.query = tk.StringVar()
        ttk.Entry(row, textvariable=self.folder, width=25).pack(side="left")
        ttk.Entry(row, textvariable=self.query).pack(side="left", fill="x", expand=True, padx=6)
        ttk.Button(row, text="Search Office Files", command=self.search).pack(side="left")
        readrow = ttk.Frame(root); readrow.pack(fill="x", pady=(8,4))
        self.path = tk.StringVar()
        ttk.Entry(readrow, textvariable=self.path).pack(side="left", fill="x", expand=True)
        ttk.Button(readrow, text="Read Document", command=self.read).pack(side="left", padx=6)
        ttk.Label(root, text="Workflow JSON • chained sources: @step:N • PDF extract/merge/rotate/text • Word create/append/replace/format/table/page layout/header-footer/page number • Excel create/cell/formula/sheets/range, sheet layout and advanced charts • PowerPoint create/slide/layout/text/table/notes/background/image/format • copy/move/rename").pack(anchor="w", pady=(8,3))
        self.plan = tk.Text(root, height=13, wrap="word"); self.plan.pack(fill="x")
        self.plan.insert("1.0", json.dumps([{"op":"pdf_extract_pages","source":"Documents/source.pdf","destination":"Documents/extracted.pdf","pages":[1]},{"op":"pdf_to_text","source":"@step:1","destination":"Documents/extracted-text.txt"}], ensure_ascii=False, indent=2))
        buttons = ttk.Frame(root); buttons.pack(fill="x", pady=7)
        ttk.Button(buttons, text="Preview Full Workflow", command=self.preview).pack(side="left")
        ttk.Button(buttons, text="Recover / Resume", command=self.recover).pack(side="left", padx=6)
        self.execute_button = ttk.Button(buttons, text="Execute After PC Approval", command=self.execute, state="disabled"); self.execute_button.pack(side="left", padx=6)
        self.status = tk.StringVar(value="Preview/Resume के बाद exact steps पढ़कर Windows PC पर approval दें।")
        ttk.Label(root, textvariable=self.status, wraplength=900).pack(anchor="w", pady=4)
        self.output = tk.Text(root, wrap="word"); self.output.pack(fill="both", expand=True); self.output.configure(state="disabled")

    def show(self, value):
        self.output.configure(state="normal"); self.output.delete("1.0","end")
        self.output.insert("end", json.dumps(value, ensure_ascii=False, indent=2)[:50000]); self.output.configure(state="disabled")

    def _notify_result(self, payload):
        if self.result_sent:
            return
        self.result_sent = True
        if callable(self.on_result):
            try:
                self.on_result(payload)
            except Exception as exc:
                self.status.set("Android result callback failed: " + str(exc)[:160])

    def _notify_progress(self, event, payload):
        if callable(self.on_progress):
            try:
                self.on_progress(event, payload)
            except Exception:
                # Progress delivery is best-effort and must not block local work.
                pass
    def search(self):
        try:
            result=self.engine.search(self.folder.get(),self.query.get()); self.show(result)
            self.status.set(f"{len(result)} Office files मिलीं; कोई बदलाव नहीं हुआ।")
        except Exception as exc: messagebox.showerror("Office Search",str(exc),parent=self.window)
    def read(self):
        try:
            result=self.engine.read(self.path.get()); self.show(result)
            self.status.set("Document text निकाला गया; कोई file बदली नहीं गई।")
        except Exception as exc: messagebox.showerror("Read Office Document",str(exc),parent=self.window)
    def preview(self):
        try:
            result=self.engine.preview(json.loads(self.plan.get("1.0","end")))
            self.pending_id=result["approval_id"]; self.show(result); self.execute_button.configure(state="normal")
            self.status.set("Preview तैयार है। Exact output paths और steps जाँचें; approval 3 मिनट में expire होगा।")
        except Exception as exc:
            self.pending_id=None; self.execute_button.configure(state="disabled")
            messagebox.showerror("Office Workflow Preview",str(exc),parent=self.window)
    def _offer_recovery_on_reopen(self):
        if not self.window.winfo_exists() or self.initial_recovery_id:
            return
        try:
            items = self.engine.list_recoverable()
        except Exception as exc:
            self.status.set("Recovery journal scan failed: " + str(exc)[:140])
            return
        if not items:
            return
        latest = items[0]
        count = len(items)
        message = (
            f"{count} resumable Office workflow(s) मिले।\n\n"
            f"Available run: {latest.get('recovery_id', '')[:12]}…\n"
            f"Status: {latest.get('state', 'unknown')} • "
            f"{latest.get('completed_steps', 0)}/{latest.get('total_steps', 0)} steps पूरे।\n\n"
            "क्या आप recovery list खोलकर workflow inspect करना चाहते हैं? "
            "कोई step अपने-आप execute नहीं होगा।"
        )
        if messagebox.askyesno("Shraddha AI • Workflow Recovery Available", message, parent=self.window):
            self.recover()
        else:
            self.status.set(f"{count} recoverable workflow(s) उपलब्ध हैं। Recover / Resume से बाद में खोल सकते हैं।")

    def recover(self):
        try:
            items = self.engine.list_recoverable()
            if self.initial_recovery_id:
                items = [item for item in items if item.get("recovery_id") == self.initial_recovery_id]
                if not items:
                    missing_id = self.initial_recovery_id
                    self.initial_recovery_id = None
                    self._notify_result({"status": "unavailable", "completed_steps": 0, "total_steps": 0,
                                         "remaining_steps": 0, "run_id": missing_id, "recovery_id": missing_id,
                                         "recoverable": False,
                                         "message": "The requested recovery ID is not present in the local Windows recovery journal."})
                    messagebox.showerror("Office Recovery", "यह exact recovery ID इस PC पर उपलब्ध नहीं है।", parent=self.window)
                    return
            if not items:
                if callable(self.on_recovery_preview):
                    self.on_recovery_preview({"status": "empty"})
                messagebox.showinfo("Office Recovery", "कोई interrupted workflow उपलब्ध नहीं है।", parent=self.window)
                return
            dialog = tk.Toplevel(self.window)
            dialog.title("Select workflow to recover")
            dialog.geometry("720x360")
            dialog.transient(self.window)
            dialog.grab_set()
            ttk.Label(dialog, text="Workflow चुनें — completed steps दोबारा नहीं चलेंगे।").pack(anchor="w", padx=12, pady=(12, 6))
            listing = tk.Listbox(dialog, height=12, exportselection=False)
            listing.pack(fill="both", expand=True, padx=12, pady=6)
            for item in items:
                active = f", बीच में रुका step {item.get('active_step')}" if item.get("active_step") is not None else ""
                listing.insert("end", f"{item['recovery_id'][:12]}… | {item['state']} | {item['completed_steps']}/{item['total_steps']} पूरे | अगला: {item.get('next_operation') or '—'}{active}")
            detail = tk.StringVar(value="")
            ttk.Label(dialog, textvariable=detail, wraplength=680).pack(anchor="w", padx=12, pady=(0, 6))
            def show_selected(_event=None):
                selection = listing.curselection()
                if not selection:
                    detail.set("Workflow चुनें।")
                    return
                item = items[selection[0]]
                detail.set(
                    f"Recovery ID: {item['recovery_id']}\n"
                    f"स्थिति: {item['state']} • बाकी: {item.get('remaining_steps', max(0, item['total_steps'] - item['completed_steps']))} steps\n"
                    f"अगला operation: {item.get('next_operation') or '—'}"
                    + (f"\nरुका हुआ step: {item['active_step']} — resume से पहले output manually inspect करना जरूरी है।"
                       if item.get("requires_inspection") else "")
                    + (f"\nपिछली त्रुटि: {item['error']}" if item.get("error") else "")
                )
            listing.selection_set(0)
            listing.bind("<<ListboxSelect>>", show_selected)
            show_selected()
            def select_workflow():
                selection = listing.curselection()
                if not selection:
                    messagebox.showwarning("Office Recovery", "पहले workflow चुनें।", parent=dialog)
                    return
                item = items[selection[0]]
                retry = False
                if item.get("requires_inspection"):
                    retry = messagebox.askyesno(
                        "Inspect interrupted step",
                        f"Step {item.get('active_step')} बीच में रुका था। पहले output manually जाँचें और partial output हटाएँ।\n\nक्या आपने यह जाँच कर ली है और सुरक्षित retry करना चाहते हैं?",
                        parent=dialog,
                    )
                    if not retry:
                        return
                try:
                    result = self.engine.prepare_resume(item["recovery_id"], retry_interrupted_step=retry)
                    self.pending_resume_info = {"recovery_id": result["recovery_id"], "completed_steps": result["completed_steps"], "total_steps": result.get("total_steps", 0)}
                    self.pending_id = result["approval_id"]
                    if callable(self.on_recovery_preview):
                        total = result.get("total_steps", 0)
                        completed = result.get("completed_steps", 0)
                        next_operation = item.get("next_operation") or ""
                        safe_operation = next_operation if isinstance(next_operation, str) and __import__("re").fullmatch(r"[a-z0-9_]{1,48}", next_operation) else ""
                        try:
                            self.on_recovery_preview({
                                "recovery_id": str(result.get("recovery_id", ""))[:64],
                                "state": str(item.get("state", ""))[:24],
                                "completed_steps": completed if type(completed) is int and 0 <= completed <= 30 else 0,
                                "total_steps": total if type(total) is int and 0 <= total <= 30 else 0,
                                "remaining_steps": max(0, total - completed) if type(total) is int and type(completed) is int and 0 <= completed <= total <= 30 else 0,
                                "next_operation": safe_operation,
                                "requires_inspection": item.get("requires_inspection") is True,
                                "execution_approved": False,
                            })
                        except Exception:
                            self.status.set("Preview local PC पर तैयार है; Android को metadata भेजना असफल रहा।")
                    self.show(result)
                    self.execute_button.configure(state="normal")
                    self.status.set("Recovery preview तैयार है। केवल शेष steps चलेंगे; PC पर फिर से approval आवश्यक है।")
                    dialog.destroy()
                except Exception as exc:
                    self.pending_id = None
                    self.execute_button.configure(state="disabled")
                    messagebox.showerror("Office Recovery", str(exc), parent=dialog)
            actions = ttk.Frame(dialog); actions.pack(fill="x", padx=12, pady=10)
            ttk.Button(actions, text="Selected Workflow Resume Preview", command=select_workflow).pack(side="left")
            ttk.Button(actions, text="Cancel", command=dialog.destroy).pack(side="right")
            listing.bind("<Double-Button-1>", lambda _event: select_workflow())
        except Exception as exc:
            self.pending_id = None
            self.execute_button.configure(state="disabled")
            messagebox.showerror("Office Recovery", str(exc), parent=self.window)

    def execute(self):
        if not self.pending_id: return
        if not messagebox.askyesno("Shraddha AI • Office Approval","क्या ऊपर दिखाए गए सभी document operations execute करने हैं?\\n\\nहर output नई file होगी; source files सुरक्षित रहेंगी.",parent=self.window):
            self.engine.execute_approved(self.pending_id,approved=False); self.pending_id=None
            self.execute_button.configure(state="disabled"); self.status.set("Workflow रद्द किया गया।")
            resume_info = self.pending_resume_info or {}
            self._notify_result({"status": "cancelled", "completed_steps": resume_info.get("completed_steps", 0),
                                 "total_steps": resume_info.get("total_steps", 0),
                                 "remaining_steps": max(0, resume_info.get("total_steps", 0) - resume_info.get("completed_steps", 0)),
                                 "run_id": resume_info.get("recovery_id", ""), "recovery_id": resume_info.get("recovery_id", ""),
                                 "recoverable": bool(resume_info.get("recovery_id")),
                                 "message": "Windows PC user cancelled before continuing; no remaining Office steps were run."})
            return
        token,self.pending_id=self.pending_id,None; self.execute_button.configure(state="disabled")
        try:
            result=self.engine.execute_approved(token,approved=True,progress_callback=self._notify_progress); self.show(result)
            self.status.set(f"पूरा: {result['completed_steps']} steps; output files verify हुईं।")
            self._notify_result({"status": "completed", "completed_steps": result["completed_steps"],
                                 "total_steps": result.get("total_steps", result["completed_steps"]),
                                 "remaining_steps": 0, "next_step": None,
                                 "run_id": result.get("run_id", result.get("recovery_id", "")),
                                 "recovery_id": result.get("recovery_id", ""), "recoverable": False,
                                 "results": result.get("results", []),
                                 "message": "All Office workflow steps completed and output verification returned successfully."})
        except Exception as exc:
            self.status.set("Workflow बीच में रुक गया; पहले से पूरी हुई files सुरक्षित हैं।")
            recoverable = next((item for item in self.engine.list_recoverable()
                                if item.get("recovery_id") == self.engine.last_run_id), None)
            self._notify_result({"status": "interrupted", "completed_steps": recoverable.get("completed_steps", 0) if recoverable else 0,
                                 "total_steps": recoverable.get("total_steps", 0) if recoverable else 0,
                                 "remaining_steps": max(0, recoverable.get("total_steps", 0) - recoverable.get("completed_steps", 0)) if recoverable else 0,
                                 "next_step": recoverable.get("next_operation") if recoverable else None,
                                 "active_step": recoverable.get("active_step") if recoverable else None,
                                 "run_id": self.engine.last_run_id or "", "recovery_id": self.engine.last_run_id or "",
                                 "recoverable": bool(recoverable), "error": str(exc)[:900],
                                 "message": "Workflow stopped with an error. Completed steps are preserved; inspect and resume from the Windows recovery list."})
            messagebox.showerror("Office Workflow",str(exc),parent=self.window)
    def close(self):
        if self.pending_id:
            try:
                self.engine.execute_approved(self.pending_id, approved=False)
            except Exception:
                pass
            self.pending_id = None
        resume_info = self.pending_resume_info or {}
        self._notify_result({"status": "cancelled", "completed_steps": resume_info.get("completed_steps", 0),
                             "total_steps": resume_info.get("total_steps", 0),
                             "remaining_steps": max(0, resume_info.get("total_steps", 0) - resume_info.get("completed_steps", 0)),
                             "run_id": resume_info.get("recovery_id", ""), "recovery_id": resume_info.get("recovery_id", ""),
                             "recoverable": bool(resume_info.get("recovery_id")),
                             "message": "Office workflow window closed before execution was completed; no completion is being claimed."})
        self.window.destroy()
