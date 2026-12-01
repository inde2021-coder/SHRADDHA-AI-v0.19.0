"""Optional Tk front-end for the universal read-only website reader.

Run from the repository root with:
    py -m pc_companion.universal_website_reader_ui
"""
from __future__ import annotations

from dataclasses import asdict
from pathlib import Path
import json
import tkinter as tk
from tkinter import messagebox, ttk

try:
    from .universal_website_reader import UniversalWebsiteReader
except ImportError:
    from universal_website_reader import UniversalWebsiteReader


class UniversalWebsiteReaderWindow:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("Shraddha AI • Website Reader")
        self.root.geometry("980x720")
        self.root.minsize(700, 520)
        self.reader = UniversalWebsiteReader(
            Path.home() / "AppData" / "Local" / "ShraddhaAI" / "UniversalBrowserProfile"
        )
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
                  "यह टूल केवल पढ़ता है—क्लिक, submit, edit या deployment नहीं करता।"),
            wraplength=920,
        ).pack(anchor="w", pady=(4, 10))
        bar = ttk.Frame(outer)
        bar.pack(fill="x")
        ttk.Entry(bar, textvariable=self.url).pack(side="left", fill="x", expand=True)
        ttk.Button(bar, text="Browser खोलें", command=self.start).pack(side="left", padx=4)
        ttk.Button(bar, text="पेज खोलें", command=self.open_page).pack(side="left", padx=4)
        ttk.Button(bar, text="पेज पढ़ें", command=self.inspect).pack(side="left", padx=4)
        ttk.Button(bar, text="Browser बंद करें", command=self.close).pack(side="left", padx=4)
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
