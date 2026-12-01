import io
import unittest
import urllib.error
from unittest.mock import patch

from pc_companion.github_vercel_operator import (
    GitHubVercelOperator, ProviderCredentialStore, ProviderError,
)


class GitHubVercelValidationTests(unittest.TestCase):
    def test_repo_rejects_dot_path_segments(self):
        for value in (". /repo", "../repo", "owner/..", "owner/."):
            with self.subTest(value=value):
                with self.assertRaises(ValueError):
                    GitHubVercelOperator._repo(value)

    def test_repo_rejects_non_string(self):
        with self.assertRaises(ValueError):
            GitHubVercelOperator._repo({"owner": "repo"})

    def test_repo_accepts_normal_owner_and_name(self):
        self.assertEqual(GitHubVercelOperator._repo("owner-name/repo.name"),
                         "owner-name/repo.name")

    def test_vercel_rejects_non_string_project_id(self):
        operator = GitHubVercelOperator()
        with self.assertRaises(ValueError):
            operator.preview_vercel_deployment(
                ["project"], git_source={"type": "github", "repoId": "123", "ref": "main"}
            )

    def test_vercel_rejects_nested_repo_id_and_ref(self):
        operator = GitHubVercelOperator()
        invalid_sources = (
            {"type": "github", "repoId": {"id": "123"}, "ref": "main"},
            {"type": "github", "repoId": "123", "ref": ["main"]},
            {"type": "github", "repoId": "123", "ref": "x" * 256},
            {"type": "github", "repoId": "123", "ref": "main\\nInjected"},
        )
        for source in invalid_sources:
            with self.subTest(source=source), self.assertRaises(ValueError):
                operator.preview_vercel_deployment("prj_123", git_source=source)


    def test_credential_vault_save_and_read_failures_are_sanitized(self):
        with patch("pc_companion.github_vercel_operator.keyring") as vault:
            vault.set_password.side_effect = RuntimeError("sensitive vault internals")
            with self.assertRaisesRegex(ProviderError, "token save"):
                ProviderCredentialStore.save("github", "user-token")
            vault.get_password.side_effect = RuntimeError("sensitive vault internals")
            with self.assertRaisesRegex(ProviderError, "token"):
                ProviderCredentialStore.get("github")

    def test_credential_failure_consumes_and_cleans_approval_route(self):
        operator = GitHubVercelOperator()
        approval_id = "approval-once"
        operator._routes = {approval_id: ("POST", "github")}
        with patch.object(ProviderCredentialStore, "get",
                          side_effect=ProviderError("vault unavailable")):
            with self.assertRaises(ProviderError):
                operator.execute_approved(approval_id, approved=True)
        self.assertNotIn(approval_id, operator._routes)
        self.assertNotIn(approval_id, operator.approvals._pending)

    def test_authenticated_provider_requests_do_not_follow_redirects(self):
        class RedirectingOpener:
            def open(self, request, timeout):
                raise urllib.error.HTTPError(
                    request.full_url, 302, "Found", {},
                    io.BytesIO(b"redirect to another host")
                )

        with patch("pc_companion.github_vercel_operator.urllib.request.build_opener",
                   return_value=RedirectingOpener()) as build_opener:
            with self.assertRaises(ProviderError):
                GitHubVercelOperator._request(
                    "https://api.github.com/repos/owner/repo",
                    "user-owned-secret", provider="github"
                )
        self.assertTrue(build_opener.called)

    def test_vercel_accepts_bounded_source_and_passes_exact_values_to_preview(self):
        operator = GitHubVercelOperator()
        with patch.object(operator, "_preview", return_value={"ok": True}) as preview:
            result = operator.preview_vercel_deployment(
                "prj_123",
                git_source={"type": "github", "repoId": "123456", "ref": "feature/my-work"},
            )
        self.assertEqual(result, {"ok": True})
        payload = preview.call_args.args[4]
        self.assertEqual(payload["gitSource"]["repoId"], "123456")
        self.assertEqual(payload["gitSource"]["ref"], "feature/my-work")


if __name__ == "__main__":
    unittest.main()
