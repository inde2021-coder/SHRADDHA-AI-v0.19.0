"""Narrow GitHub/Vercel API adapter with Windows Credential Manager tokens.

Read operations are explicit and bounded. Mutations are dispatched only through
WebsiteActionApprovalGate after a local UI has shown the exact preview.
"""
from __future__ import annotations

import json
import re
import urllib.error
import urllib.parse
import urllib.request
from typing import Any

try:
    import keyring
except Exception:  # pragma: no cover - setup error surfaced to caller
    keyring = None

try:
    from .website_action_gate import WebsiteActionApprovalGate
except ImportError:
    from website_action_gate import WebsiteActionApprovalGate

GITHUB_API = "https://api.github.com"
VERCEL_API = "https://api.vercel.com"
SERVICE = "ShraddhaAI-PC-Companion"
MAX_RESPONSE = 1_000_000
MAX_BODY = 100_000
REPO_RE = re.compile(r"^[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}$")
VERCEL_ID_RE = re.compile(r"^[A-Za-z0-9_-]{1,120}$")


class ProviderError(RuntimeError):
    pass


class _NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    """Provider credentials must never be forwarded to a redirect target."""
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class ProviderCredentialStore:
    """Store provider tokens in the OS credential vault via Python keyring."""
    @staticmethod
    def save(provider: str, token: str) -> None:
        if keyring is None:
            raise ProviderError("Windows Credential Manager/keyring उपलब्ध नहीं है।")
        if provider not in {"github", "vercel"}:
            raise ValueError("Unknown provider.")
        token = str(token).strip()
        if not token or len(token) > 4096 or any(ch.isspace() for ch in token):
            raise ValueError("Token format अमान्य है।")
        try:
            keyring.set_password(SERVICE, provider, token)
        except Exception as exc:
            raise ProviderError("Windows Credential Manager में token save नहीं हो सका।") from None

    @staticmethod
    def get(provider: str) -> str:
        if keyring is None:
            raise ProviderError("Windows Credential Manager/keyring उपलब्ध नहीं है।")
        try:
            token = keyring.get_password(SERVICE, provider)
        except Exception:
            raise ProviderError("Windows Credential Manager से token पढ़ा नहीं जा सका।") from None
        if not token:
            raise ProviderError(f"{provider.title()} token सेट नहीं है; Settings में user-owned token जोड़ें।")
        return token

    @staticmethod
    def delete(provider: str) -> None:
        if keyring is None:
            raise ProviderError("Windows Credential Manager/keyring उपलब्ध नहीं है।")
        try:
            keyring.delete_password(SERVICE, provider)
        except keyring.errors.PasswordDeleteError:
            pass
        except Exception:
            raise ProviderError("Windows Credential Manager से token delete नहीं हो सका।") from None


class GitHubVercelOperator:
    def __init__(self):
        self.approvals = WebsiteActionApprovalGate()

    @staticmethod
    def _request(url: str, token: str, *, provider: str,
                 method: str = "GET", payload: dict[str, Any] | None = None) -> dict[str, Any]:
        body = None
        headers = {"Accept": "application/vnd.github+json" if provider == "github" else "application/json",
                   "User-Agent": "ShraddhaAI-PC-Companion/1.0"}
        if provider == "github":
            headers["Authorization"] = f"Bearer {token}"
            headers["X-GitHub-Api-Version"] = "2022-11-28"
        else:
            headers["Authorization"] = f"Bearer {token}"
        if payload is not None:
            body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            if len(body) > MAX_BODY:
                raise ValueError("API payload 100 KB से बड़ा है।")
            headers["Content-Type"] = "application/json"
        request = urllib.request.Request(url, data=body, headers=headers, method=method)
        try:
            # Do not follow redirects: even same-provider redirects can change
            # origin/path semantics, and credentials must never reach a new host.
            opener = urllib.request.build_opener(_NoRedirectHandler)
            with opener.open(request, timeout=20) as response:
                raw = response.read(MAX_RESPONSE + 1)
                if len(raw) > MAX_RESPONSE:
                    raise ProviderError("Provider response size limit पार हुआ।")
                text = raw.decode("utf-8", errors="replace")
                if not text:
                    return {"status": response.status}
                try:
                    parsed = json.loads(text)
                except json.JSONDecodeError:
                    parsed = {"text": text[:4000]}
                return {"status": response.status, "data": parsed}
        except urllib.error.HTTPError as exc:
            detail = exc.read(4000).decode("utf-8", errors="replace")
            # Do not include request headers/tokens in error details.
            raise ProviderError(f"{provider.title()} API HTTP {exc.code}: {detail}") from None
        except (urllib.error.URLError, TimeoutError) as exc:
            raise ProviderError(f"{provider.title()} API connection failed: {exc}") from None

    @staticmethod
    def _repo(repo: str) -> str:
        if not isinstance(repo, str) or not REPO_RE.fullmatch(repo):
            raise ValueError("Repository owner/name format अमान्य है।")
        owner, name = repo.split("/", 1)
        if owner in {".", ".."} or name in {".", ".."}:
            raise ValueError("Repository owner/name path segment अमान्य है।")
        return repo

    def github_read(self, kind: str, repo: str, *, number: int | None = None,
                    per_page: int = 20) -> dict[str, Any]:
        repo = self._repo(repo)
        per_page = max(1, min(int(per_page), 50))
        paths = {
            "repository": f"/repos/{repo}",
            "issues": f"/repos/{repo}/issues?state=all&per_page={per_page}",
            "pull_requests": f"/repos/{repo}/pulls?state=all&per_page={per_page}",
            "branches": f"/repos/{repo}/branches?per_page={per_page}",
            "workflows": f"/repos/{repo}/actions/workflows",
            "deployments": f"/repos/{repo}/deployments?per_page={per_page}",
            "releases": f"/repos/{repo}/releases?per_page={per_page}",
        }
        if kind in {"issue", "pull_request"}:
            if number is None or not 1 <= int(number) <= 2_147_483_647:
                raise ValueError("Valid issue/PR number आवश्यक है।")
            endpoint = "issues" if kind == "issue" else "pulls"
            paths[kind] = f"/repos/{repo}/{endpoint}/{int(number)}"
        if kind not in paths:
            raise ValueError("Unsupported GitHub read operation.")
        return self._request(GITHUB_API + paths[kind], ProviderCredentialStore.get("github"), provider="github")

    def vercel_read(self, kind: str, *, project_id: str | None = None,
                    limit: int = 20) -> dict[str, Any]:
        limit = max(1, min(int(limit), 50))
        if kind == "teams":
            path = "/v2/teams"
        elif kind == "projects":
            path = f"/v9/projects?limit={limit}"
        elif kind == "deployments":
            path = f"/v6/deployments?limit={limit}"
        elif kind == "project":
            if not project_id or not VERCEL_ID_RE.fullmatch(project_id):
                raise ValueError("Valid Vercel project ID आवश्यक है।")
            path = "/v9/projects/" + urllib.parse.quote(project_id, safe="")
        else:
            raise ValueError("Unsupported Vercel read operation.")
        return self._request(VERCEL_API + path, ProviderCredentialStore.get("vercel"), provider="vercel")

    def preview_github_mutation(self, action: str, repo: str,
                                payload: dict[str, Any]) -> dict[str, Any]:
        repo = self._repo(repo)
        routes = {
            "create_issue": ("POST", f"/repos/{repo}/issues"),
            "create_pull_request": ("POST", f"/repos/{repo}/pulls"),
            "comment": ("POST", f"/repos/{repo}/issues/{self._positive_number(payload.get('number'))}/comments"),
            "create_branch": ("POST", f"/repos/{repo}/git/refs"),
        }
        if action not in routes:
            raise ValueError("Unsupported GitHub mutation.")
        method, path = routes[action]
        safe_payload = dict(payload)
        safe_payload.pop("number", None)
        self._validate_github_payload(action, safe_payload)
        return self._preview(action, GITHUB_API + path, method, "github", safe_payload,
                             f"GitHub {action.replace('_',' ')} on {repo}")

    @staticmethod
    def _positive_number(value: Any) -> int:
        try:
            number = int(value)
        except (TypeError, ValueError):
            raise ValueError("Issue/PR number आवश्यक है।")
        if not 1 <= number <= 2_147_483_647:
            raise ValueError("Issue/PR number invalid.")
        return number

    @staticmethod
    def _validate_github_payload(action: str, payload: dict[str, Any]) -> None:
        if action == "create_branch":
            if set(payload) != {"branch", "sha"}:
                raise ValueError("Branch creation के लिए केवल branch और base commit SHA दें।")
            branch = payload.get("branch")
            sha = payload.get("sha")
            if (not isinstance(branch, str) or len(branch) > 200 or
                    not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._/-]*", branch) or
                    branch.endswith(("/", ".")) or "//" in branch or ".." in branch or
                    "@{" in branch or any(part.startswith(".") or part.endswith(".lock")
                                           for part in branch.split("/"))):
                raise ValueError("Git branch name invalid है।")
            if not isinstance(sha, str) or not re.fullmatch(r"[0-9a-fA-F]{40}", sha):
                raise ValueError("Base commit का पूरा 40-character SHA आवश्यक है।")
            payload["ref"] = "refs/heads/" + branch
            payload.pop("branch")
            return
        required = {"create_issue": {"title"}, "create_pull_request": {"title", "head", "base"},
                    "comment": {"body"}}[action]
        if not required.issubset(payload):
            raise ValueError("GitHub action के required fields missing हैं।")
        if action == "create_pull_request" and not all(isinstance(payload[k], str) and payload[k].strip()
                                                        for k in ("head", "base", "title")):
            raise ValueError("PR title, head और base branch स्पष्ट होने चाहिए।")
        for key, value in payload.items():
            if key not in {"title", "body", "head", "base", "draft", "maintainer_can_modify"}:
                raise ValueError("अनुमति-प्राप्त GitHub payload field नहीं है।")
            if key == "draft" or key == "maintainer_can_modify":
                if not isinstance(value, bool):
                    raise ValueError(f"{key} boolean होना चाहिए।")
            elif not isinstance(value, str) or len(value) > 20_000:
                raise ValueError(f"{key} text 20,000 characters से कम होना चाहिए।")

    def preview_vercel_deployment(self, project_id: str, *,
                                  git_source: dict[str, Any],
                                  target: str = "preview") -> dict[str, Any]:
        if not isinstance(project_id, str) or not VERCEL_ID_RE.fullmatch(project_id):
            raise ValueError("Vercel project ID invalid.")
        if target not in {"preview", "production"}:
            raise ValueError("Deployment target preview या production होना चाहिए।")
        if not isinstance(git_source, dict) or set(git_source) - {"type", "repoId", "ref", "sha"}:
            raise ValueError("Only reviewed Git source fields are accepted.")
        repo_id = git_source.get("repoId")
        ref = git_source.get("ref")
        sha = git_source.get("sha")
        if (git_source.get("type") != "github" or
                not isinstance(repo_id, str) or not repo_id or len(repo_id) > 64 or
                not re.fullmatch(r"[A-Za-z0-9_-]+", repo_id) or
                not isinstance(ref, str) or not ref or len(ref) > 255 or
                not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._/-]*", ref) or
                "\\" in ref or any(ord(char) < 32 or ord(char) == 127 for char in ref) or
                ref.endswith(("/", ".")) or "//" in ref or ".." in ref or
                any(part.startswith(".") or part.endswith(".lock") for part in ref.split("/"))):
            raise ValueError("GitHub repoId और bounded ref string आवश्यक हैं।")
        if sha is not None and (not isinstance(sha, str) or
                                not re.fullmatch(r"[0-9a-fA-F]{40}", sha)):
            raise ValueError("Optional Git source SHA 40-character commit SHA होना चाहिए।")
        payload = {"name": "shraddha-approved-deployment",
                   "target": "production" if target == "production" else None,
                   "gitSource": git_source}
        # Remove absent target instead of sending null as an ambiguous override.
        if payload["target"] is None:
            payload.pop("target")
        return self._preview("deploy", VERCEL_API + "/v13/deployments?projectId=" + urllib.parse.quote(project_id, safe=""), "POST", "vercel",
                             payload, f"Create Vercel {target} deployment for project {project_id}")

    def _preview(self, action: str, url: str, method: str, provider: str,
                 payload: dict[str, Any], summary: str) -> dict[str, Any]:
        # Keep method/provider out of user-controlled payload; bind them to approval ID internally.
        preview = self.approvals.preview(action, url, summary, payload)
        # Store only non-secret routing metadata alongside gate ID.
        if not hasattr(self, "_routes"):
            self._routes = {}
        self._routes[preview.approval_id] = (method, provider)
        return {"approval_id": preview.approval_id, "provider": provider,
                "action": action, "target": preview.target_url, "summary": preview.summary,
                "payload_sha256": preview.payload_sha256,
                "expires_in_seconds": preview.expires_in_seconds,
                "requires_local_approval": True, "payload_preview": payload}

    def execute_approved(self, approval_id: str, *, approved: bool) -> Any:
        route = getattr(self, "_routes", {}).pop(str(approval_id), None)
        if route is None:
            raise PermissionError("Approval route missing, expired or already consumed.")
        method, provider = route
        if not approved:
            return self.approvals.execute_once(approval_id, approved=False, adapter=lambda *_: None)
        try:
            token = ProviderCredentialStore.get(provider)
        except Exception:
            # The route has already been consumed; invalidate the paired payload
            # approval too, so a failed credential lookup cannot leave an orphan.
            self.approvals.discard(approval_id)
            raise

        def dispatch(action: str, target: str, payload: dict[str, Any]):
            if provider == "github":
                if not target.startswith(GITHUB_API + "/repos/"):
                    raise PermissionError("GitHub target path rejected.")
            elif provider == "vercel":
                parsed = urllib.parse.urlparse(target)
                query = urllib.parse.parse_qs(parsed.query)
                if parsed.path != "/v13/deployments" or parsed.netloc != "api.vercel.com" or set(query) != {"projectId"} or not VERCEL_ID_RE.fullmatch(query["projectId"][0]):
                    raise PermissionError("Vercel target path rejected.")
            else:
                raise PermissionError("Unknown provider.")
            return self._request(target, token, provider=provider, method=method, payload=payload)

        return self.approvals.execute_once(approval_id, approved=approved, adapter=dispatch)
