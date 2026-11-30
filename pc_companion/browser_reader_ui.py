"""Tk UI for the read-only general browser reader."""
from __future__ import annotations

import json
from pathlib import Path
import tkinter as tk
from tkinter import ttk, messagebox

try:
    from .browser_reader import ReadOnlyBrowserReader
except ImportError:
    from browser_reader import ReadOnlyBrowserReader


class BrowserReaderWindow:
    def __init__(self, parent):
        self.window = tk.Toplevel(parent)
        self.window.title("Shraddha AI • Browser Reader")
        self.window.geometry("900x720")
        self.window.minsize(640, 480)
        self.reader = ReadOnlyBrowserReader(
            Path.home() / "AppData" / "Local" / "ShraddhaAI" / "BrowserReaderProfile"
        )
        self.url = tk.StringVar()
        self.query = tk.StringVar()
        self.status = tk.StringVar(value="केवल public HTTPS websites • Read-only mode")
        self._build()
        self.window.protocol("WM_DELETE_WINDOW", self.close)

    def _build(self):
        root = ttk.Frame(self.window, padding=14)
        root.pack(fill="both", expand=True)
        ttk.Label(root, text="BROWSER READER", font=("Segoe UI", 14, "bold")).pack(anchor="w")
        ttk.Label(
            root,
            text="Public website खोलें, headings, visible text और links पढ़ें। यह mode form नहीं भरता, button नहीं दबाता और record submit नहीं करता।",
            wraplength=840,
        ).pack(anchor="w", pady=(4, 10))
        nav = ttk.Frame(root)
        nav.pack(fill="x")
        ttk.Entry(nav, textvariable=self.url).pack(side="left", fill="x", expand=True)
        ttk.Button(nav, text="Open & Read", command=self.open_url).pack(side="left", padx=6)
        search = ttk.Frame(root)
        search.pack(fill="x", pady=(8, 8))
        ttk.Entry(search, textvariable=self.query).pack(side="left", fill="x", expand=True)
        ttk.Button(search, text="Search Web", command=self.search).pack(side="left", padx=6)
        ttk.Button(search, text="Read Current Page", command=self.read_current).pack(side="left")
        ttk.Label(root, textvariable=self.status, foreground="#146c43").pack(anchor="w", pady=(2, 8))
        self.output = tk.Text(root, wrap="word", height=30)
        self.output.pack(fill="both", expand=True)
        self.output.insert("end", "उदाहरण: https://github.com या https://vercel.com\n")
        self.output.configure(state="disabled")
        actions = ttk.Frame(root)
        actions.pack(fill="x", pady=(8, 0))
        ttk.Button(actions, text="Close Browser", command=self.close_browser).pack(side="left")
        ttk.Button(actions, text="Close Window", command=self.close).pack(side="right")

    def _show(self, result):
        self.output.configure(state="normal")
        self.output.delete("1.0", "end")
        self.output.insert("end", "TITLE\n" + result.get("title", "") + "\n\nURL\n" + result.get("url", ""))
        self.output.insert("end", "\n\nHEADINGS\n" + "\n".join("• " + item for item in result.get("headings", [])))
        self.output.insert("end", "\n\nVISIBLE PAGE TEXT\n" + result.get("text", ""))
        self.output.insert("end", "\n\nLINKS\n" + "\n".join(
            f"• {item.get('text', '')} — {item.get('url', '')}" for item in result.get("links", [])
        ))
        self.output.configure(state="disabled")

    def open_url(self):
        try:
            self.status.set("Website खोली जा रही है और visible text पढ़ा जा रहा है…")
            result = self.reader.open(self.url.get())
            self._show(result)
            self.status.set("Page पढ़ा गया • read-only • कोई form action नहीं हुआ")
        except Exception as exc:
            self.status.set("Browser action रोका गया")
            messagebox.showerror("Browser Reader", str(exc), parent=self.window)

    def search(self):
        try:
            self.status.set("Search page खोला जा रहा है…")
            result = self.reader.search(self.query.get())
            self.url.set(result.get("url", ""))
            self._show(result)
            self.status.set("Search results पढ़े गए • read-only")
        except Exception as exc:
            self.status.set("Search रोकी गई")
            messagebox.showerror("Browser Reader", str(exc), parent=self.window)

    def read_current(self):
        try:
            result = self.reader.read_page()
            self._show(result)
            self.status.set("Current page फिर से पढ़ा गया")
        except Exception as exc:
            messagebox.showerror("Browser Reader", str(exc), parent=self.window)

    def close_browser(self):
        self.reader.close()
        self.status.set("Browser बंद कर दिया गया")

    def close(self):
        self.reader.close()
        self.window.destroy()
