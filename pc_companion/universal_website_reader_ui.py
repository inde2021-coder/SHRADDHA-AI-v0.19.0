"""Optional Tk front-end for the universal read-only website reader.

Run from the repository root with:
    py -m pc_companion.universal_website_reader_ui
"""
from __future__ import annotations

from dataclasses import asdict
from pathlib import Path
import json
import tkinter as tk
from tkinter import messagebox, simpledialog, ttk

try:
    from .universal_website_reader import UniversalWebsiteReader
    from .approved_website_actions import WebsiteActionApprovalGate
except ImportError:
    from universal_website_reader import UniversalWebsiteReader
    from approved_website_actions import WebsiteActionApprovalGate


class UniversalWebsiteReaderWindow:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("Shraddha AI • Website Reader")
        self.root.geometry("980x720")
        self.root.minsize(700, 520)
        self.reader = UniversalWebsiteReader(
            Path.home() / "AppData" / "Local" / "ShraddhaAI" / "UniversalBrowserProfile"
        )
        self.action_label = tk.StringVar()
        self.action_token = None
        self.action_gate = WebsiteActionApprovalGate(self.reader)
        self.url = tk.StringVar(value="https://github.com")
        self.status = tk.StringVar(value="Browser बंद है")
        self._build()

    def _build(self):
        outer = ttk.Frame(self.root, padding=12)
        outer.pack(fill="both", expand=True)
        ttk.Label(outer, text="UNIVERSAL WEBSITE READER",
                  font=("Segoe UI", 14, "bold")).pack(anchor="w")
        ttk.Label(
            outer,
            text=("GitHub, Vercel और सार्वजनिक HTTPS वेबसाइट पढ़ें। लॉगिन स्वयं visible browser में करें। "
                  "किसी button पर कार्रवाई से पहले exact preview और local confirmation जरूरी है।"),
            wraplength=920,
        ).pack(anchor="w", pady=(4, 10))
        bar = ttk.Frame(outer)
        bar.pack(fill="x")
        ttk.Entry(bar, textvariable=self.url).pack(side="left", fill="x", expand=True)
        ttk.Button(bar, text="Browser खोलें", command=self.start).pack(side="left", padx=4)
        ttk.Button(bar, text="पेज खोलें", command=self.open_page).pack(side="left", padx=4)
        ttk.Button(bar, text="पेज पढ़ें", command=self.inspect).pack(side="left", padx=4)
        ttk.Button(bar, text="Browser बंद करें", command=self.close).pack(side="left", padx=4)
        action_row = ttk.LabelFrame(outer, text="अनुमति-आधारित Website Action", padding=8)
        action_row.pack(fill="x", pady=(8, 0))
        ttk.Label(action_row, text="Exact visible button label:").pack(side="left")
        ttk.Entry(action_row, textvariable=self.action_label, width=32).pack(side="left", padx=6)
        ttk.Button(action_row, text="Action Preview", command=self.preview_action).pack(side="left", padx=4)
        ttk.Button(action_row, text="Approve & Click", command=self.execute_action).pack(side="left", padx=4)
        ttk.Label(action_row, text="हर click की पुष्टि होगी; high-impact/submit पर दूसरी typed confirmation भी।",
                  wraplength=880).pack(anchor="w", pady=(5, 0))
        ttk.Label(outer, textvariable=self.status).pack(anchor="w", pady=8)
        self.output = tk.Text(outer, wrap="word", height=32)
        self.output.pack(fill="both", expand=True)
        self.output.insert(
            "end",
            "1. Browser खोलें\n2. GitHub/Vercel में स्वयं sign in करें\n"
            "3. URL डालकर पेज खोलें\n4. पेज पढ़ें दबाएँ\n\n"
            "सुरक्षा: Password/OTP input values, cookies और browser storage नहीं पढ़े जाते।\n"
        )
        self.root.protocol("WM_DELETE_WINDOW", self.close)

    def _show(self, value):
        self.output.delete("1.0", "end")
        self.output.insert("end", json.dumps(value, ensure_ascii=False, indent=2)[:60_000])

    def start(self):
        try:
            self._show(self.reader.start())
            self.status.set("Visible browser चालू है। Login स्वयं करें।")
        except Exception as exc:
            messagebox.showerror("Browser error", str(exc), parent=self.root)

    def open_page(self):
        try:
            result = self.reader.open(self.url.get())
            self.status.set("पेज खुल गया। अब 'पेज पढ़ें' दबाएँ।")
            self._show(result)
        except Exception as exc:
            messagebox.showerror("URL नहीं खुला", str(exc), parent=self.root)

    def inspect(self):
        try:
            report = self.reader.inspect()
            self.status.set("Read-only पेज निरीक्षण पूरा। कोई कार्रवाई नहीं की गई।")
            self._show(asdict(report))
        except Exception as exc:
            messagebox.showerror("पेज पढ़ने में समस्या", str(exc), parent=self.root)

    def preview_action(self):
        try:
            preview = self.action_gate.preview_button(self.action_label.get())
            self.action_token = preview["approval_token"]
            self._show(preview)
            self.status.set("Action केवल preview हुई है; अभी click नहीं हुआ।")
        except Exception as exc:
            self.action_token = None
            messagebox.showerror("Action preview अस्वीकार", str(exc), parent=self.root)

    def execute_action(self):
        if not self.action_token:
            messagebox.showinfo("पहले preview करें", "किसी button को click करने से पहले Action Preview जरूरी है.", parent=self.root)
            return
        preview_token = self.action_token
        self.action_token = None
        try:
            def approve(details):
                return messagebox.askyesno(
                    "Website action की पुष्टि",
                    "यह exact button click होगा:\\n\\n" +
                    json.dumps(details, ensure_ascii=False, indent=2) +
                    "\\n\\nक्या अनुमति देते हैं?",
                    parent=self.root,
                )
            typed = ""
            if "CONFIRM " in self.output.get("1.0", "end"):
                # The authoritative phrase comes from the fresh preview, not free-form AI text.
                current = self.action_gate._pending.get(preview_token)
                if current and current.high_impact:
                    typed = simpledialog.askstring(
                        "दूसरी पुष्टि आवश्यक",
                        "यह high-impact/submit action है। यह exact phrase लिखें:\\nCONFIRM " + current.label,
                        parent=self.root,
                    ) or ""
            result = self.action_gate.execute(preview_token, approve, typed)
            self._show(result)
            self.status.set("Action का परिणाम verify करें; click होने से server-side success सिद्ध नहीं होती।")
        except Exception as exc:
            messagebox.showerror("Website action रोकी गई", str(exc), parent=self.root)

    def close(self):
        try:
            self.reader.close()
        finally:
            self.root.destroy()


def main():
    root = tk.Tk()
    UniversalWebsiteReaderWindow(root)
    root.mainloop()


if __name__ == "__main__":
    main()
