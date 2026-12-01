import io
import unittest
import urllib.error
from unittest.mock import patch

from pc_companion.github_vercel_operator import GitHubVercelOperator, ProviderError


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
