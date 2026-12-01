"""Local GitHub/Vercel dashboard with secret vault and action previews."""
from __future__ import annotations

import json
import tkinter as tk
from tkinter import ttk, messagebox

try:
    from .github_vercel_operator import GitHubVercelOperator, ProviderCredentialStore
except ImportError:
    from github_vercel_operator import GitHubVercelOperator, ProviderCredentialStore


class WebsiteOperatorWindow:
    def __init__(self, parent, initial_request=None):
        self.window = tk.Toplevel(parent)
        self.window.title("Shraddha AI • GitHub & Vercel")
        self.window.geometry("900x720")
        self.window.minsize(660, 520)
        self.operator = GitHubVercelOperator()
        self.pending_id = None
        self._build()
        if isinstance(initial_request, dict):
            self._apply_initial_request(initial_request)
        self.window.protocol("WM_DELETE_WINDOW", self.close)

    def _apply_initial_request(self, request):
        provider = request.get("provider")
        if provider == "github":
            self.repo.set(str(request.get("repo", ""))[:200])
            self.action.set(str(request.get("action", "create_issue")))
            self.payload.delete("1.0", "end")
            self.payload.insert("1.0", json.dumps(request.get("payload", {}), ensure_ascii=False, indent=2))
            self.status.set("Android voice request loaded. Review exact repository and payload, then preview locally.")
        elif provider == "vercel":
            self.project_id.set(str(request.get("project_id", ""))[:120])
            self.repo_id.set(str(request.get("repo_id", ""))[:120])
            self.git_ref.set(str(request.get("ref", "main"))[:200])
            self.deploy_target.set(str(request.get("target", "preview")))
            self.status.set("Android voice deployment request loaded. Review project, repository, ref and target, then preview locally.")

    def _build(self):
        root = ttk.Frame(self.window, padding=12)
        root.pack(fill="both", expand=True)
        ttk.Label(root, text="GITHUB & VERCEL OPERATOR", font=("Segoe UI", 14, "bold")).pack(anchor="w")
        ttk.Label(root, text="Read data, review exact changes, then approve locally. Tokens stay in Windows Credential Manager.",
                  wraplength=850).pack(anchor="w", pady=(2, 8))
        credentials = ttk.LabelFrame(root, text="User-owned API tokens • stored in Windows Credential Manager", padding=8)
        credentials.pack(fill="x")
        self.gh_token = tk.StringVar()
        self.vc_token = tk.StringVar()
        row = ttk.Frame(credentials); row.pack(fill="x", pady=2)
        ttk.Label(row, text="GitHub token", width=14).pack(side="left")
        ttk.Entry(row, textvariable=self.gh_token, show="•").pack(side="left", fill="x", expand=True)
        ttk.Button(row, text="Save", command=lambda: self.save_token("github")).pack(side="left", padx=5)
        row = ttk.Frame(credentials); row.pack(fill="x", pady=2)
        ttk.Label(row, text="Vercel token", width=14).pack(side="left")
        ttk.Entry(row, textvariable=self.vc_token, show="•").pack(side="left", fill="x", expand=True)
        ttk.Button(row, text="Save", command=lambda: self.save_token("vercel")).pack(side="left", padx=5)
        ttk.Label(credentials, text="Token केवल संबंधित provider पर आवश्यक read/write scopes के साथ बनाएँ। इसे chat में साझा न करें.",
                  wraplength=840).pack(anchor="w", pady=(4, 0))
        read = ttk.LabelFrame(root, text="Read-only inspection", padding=8)
        read.pack(fill="x", pady=8)
        self.repo = tk.StringVar(value="owner/repository")
        self.read_kind = tk.StringVar(value="repository")
        row = ttk.Frame(read); row.pack(fill="x")
        ttk.Entry(row, textvariable=self.repo, width=28).pack(side="left")
        ttk.Combobox(row, textvariable=self.read_kind, state="readonly",
                     values=("repository", "issues", "pull_requests", "branches", "workflows", "deployments", "releases"),
                     width=18).pack(side="left", padx=6)
        ttk.Button(row, text="Read GitHub", command=self.read_github).pack(side="left")
        self.vercel_kind = tk.StringVar(value="projects")
        ttk.Combobox(row, textvariable=self.vercel_kind, state="readonly",
                     values=("teams", "projects", "deployments"), width=14).pack(side="left", padx=6)
        ttk.Button(row, text="Read Vercel", command=self.read_vercel).pack(side="left")
        mutation = ttk.LabelFrame(root, text="Prepare a GitHub change • never submits without local approval", padding=8)
        mutation.pack(fill="x")
        self.action = tk.StringVar(value="create_issue")
        ttk.Combobox(mutation, textvariable=self.action, state="readonly",
                     values=("create_issue", "create_pull_request", "comment", "create_branch"), width=24).pack(anchor="w")
        ttk.Label(mutation, text="Payload JSON (branch: branch + full base commit sha; comment: number/body; PR: title/head/base)").pack(anchor="w", pady=(4, 2))
        self.payload = tk.Text(mutation, height=5, wrap="word")
        self.payload.pack(fill="x")
        self.payload.insert("1.0", json.dumps({"branch":"feature/my-change","sha":"0123456789abcdef0123456789abcdef01234567"}, ensure_ascii=False, indent=2))
        deploy = ttk.LabelFrame(root, text="Prepare Vercel deployment • preview + local approval", padding=8)
        deploy.pack(fill="x", pady=(8, 0))
        self.project_id = tk.StringVar()
        self.repo_id = tk.StringVar()
        self.git_ref = tk.StringVar(value="main")
        self.deploy_target = tk.StringVar(value="preview")
        drow = ttk.Frame(deploy); drow.pack(fill="x")
        ttk.Label(drow, text="Project ID").pack(side="left")
        ttk.Entry(drow, textvariable=self.project_id, width=22).pack(side="left", padx=4)
        ttk.Label(drow, text="GitHub repo ID").pack(side="left")
        ttk.Entry(drow, textvariable=self.repo_id, width=16).pack(side="left", padx=4)
        ttk.Label(drow, text="Ref").pack(side="left")
        ttk.Entry(drow, textvariable=self.git_ref, width=14).pack(side="left", padx=4)
        ttk.Combobox(drow, textvariable=self.deploy_target, state="readonly", values=("preview", "production"), width=12).pack(side="left", padx=4)
        ttk.Button(drow, text="Preview Vercel Deployment", command=self.preview_vercel).pack(side="left", padx=4)
        buttons = ttk.Frame(mutation); buttons.pack(fill="x", pady=5)
        ttk.Button(buttons, text="Preview GitHub Action", command=self.preview_github).pack(side="left")
        self.approve = ttk.Button(buttons, text="Approve & Execute Once", command=self.execute, state="disabled")
        self.approve.pack(side="left", padx=6)
        self.status = tk.StringVar(value="Read-only inspection does not change accounts. Mutations require preview and local approval.")
        ttk.Label(root, textvariable=self.status, wraplength=850).pack(anchor="w", pady=5)
        self.output = tk.Text(root, wrap="word")
        self.output.pack(fill="both", expand=True)
        self.output.configure(state="disabled")

    def _show(self, value):
        self.output.configure(state="normal")
        self.output.delete("1.0", "end")
        self.output.insert("end", json.dumps(value, ensure_ascii=False, indent=2)[:50000])
        self.output.configure(state="disabled")

    def save_token(self, provider):
        value = self.gh_token.get() if provider == "github" else self.vc_token.get()
        try:
            ProviderCredentialStore.save(provider, value)
            if provider == "github": self.gh_token.set("")
            else: self.vc_token.set("")
            self.status.set(f"{provider.title()} token Windows Credential Manager में सुरक्षित है; UI से साफ कर दिया गया।")
        except Exception as exc:
            messagebox.showerror("Credential storage", str(exc), parent=self.window)

    def read_github(self):
        try:
            result = self.operator.github_read(self.read_kind.get(), self.repo.get().strip())
            self._show(result)
            self.status.set("GitHub जानकारी पढ़ी गई; कोई बदलाव नहीं किया गया।")
        except Exception as exc:
            messagebox.showerror("GitHub read", str(exc), parent=self.window)

    def read_vercel(self):
        try:
            result = self.operator.vercel_read(self.vercel_kind.get())
            self._show(result)
            self.status.set("Vercel जानकारी पढ़ी गई; कोई deployment या बदलाव नहीं किया गया।")
        except Exception as exc:
            messagebox.showerror("Vercel read", str(exc), parent=self.window)

    def preview_github(self):
        try:
            payload = json.loads(self.payload.get("1.0", "end"))
            action = self.action.get()
            result = self.operator.preview_github_mutation(action, self.repo.get().strip(), payload)
            self.pending_id = result["approval_id"]
            self._show(result)
            self.approve.configure(state="normal")
            self.status.set("Exact provider, target और payload preview देखें। Approval केवल 120 सेकंड मान्य है।")
        except Exception as exc:
            self.pending_id = None
            self.approve.configure(state="disabled")
            messagebox.showerror("Action preview", str(exc), parent=self.window)

    def preview_vercel(self):
        try:
            source = {"type": "github", "repoId": self.repo_id.get().strip(), "ref": self.git_ref.get().strip()}
            result = self.operator.preview_vercel_deployment(self.project_id.get().strip(), git_source=source, target=self.deploy_target.get())
            self.pending_id = result["approval_id"]
            self._show(result)
            self.approve.configure(state="normal")
            self.status.set("Vercel deployment preview तैयार है। Production deployment स्पष्ट रूप से चुनने पर ही प्रस्तावित होगा।")
        except Exception as exc:
            self.pending_id = None
            self.approve.configure(state="disabled")
            messagebox.showerror("Vercel deployment preview", str(exc), parent=self.window)

    def execute(self):
        if not self.pending_id: return
        if not messagebox.askyesno("Final local approval",
                "क्या ऊपर दिखाए गए exact GitHub action और payload को अभी execute करना है?\\n"
                "यह one-time approval है। गलत या अनजान बदलाव के लिए No चुनें.",
                parent=self.window):
            token, self.pending_id = self.pending_id, None
            self.operator.execute_approved(token, approved=False)
            self.approve.configure(state="disabled")
            self.status.set("Action रद्द; कोई बदलाव नहीं किया गया।")
            return
        token, self.pending_id = self.pending_id, None
        self.approve.configure(state="disabled")
        try:
            result = self.operator.execute_approved(token, approved=True)
            self._show(result)
            self.status.set("Provider response मिला। कृपया record को provider page पर दोबारा खोलकर verify करें।")
        except Exception as exc:
            messagebox.showerror("Provider action", str(exc), parent=self.window)
            self.status.set("Action failed or uncertain; provider page पर स्थिति जाँचें, blind retry न करें।")

    def close(self):
        self.pending_id = None
        self.window.destroy()
