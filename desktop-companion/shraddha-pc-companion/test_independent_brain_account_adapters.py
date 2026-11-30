"""Focused regression tests for official account adapter validation and readiness."""
import unittest
from unittest.mock import call, patch

import independent_brain_account_adapters as adapters


class AccountAdapterValidationTests(unittest.TestCase):
    def test_email_subject_rejects_actual_carriage_return_and_newline(self):
        for subject in ("hello\rBcc: attacker@example.com", "hello\nBcc: attacker@example.com"):
            with self.subTest(subject=repr(subject)):
                with self.assertRaises(ValueError):
                    adapters._validate_email_fields("user@example.com", subject, "body", "Email")

    def test_email_validation_accepts_normal_single_line_subject(self):
        adapters._validate_email_fields("user@example.com", "Monthly report", "body", "Gmail")

    def test_instagram_image_url_rejects_unsafe_url_forms(self):
        unsafe = (
            "http://cdn.example.com/photo.jpg",
            "https://user:pass@cdn.example.com/photo.jpg",
            "https://cdn.example.com:8443/photo.jpg",
            "https://cdn.example.com/photo.jpg#fragment",
            "https://cdn.example.com:bad/photo.jpg",
        )
        for url in unsafe:
            with self.subTest(url=url):
                self.assertFalse(adapters._instagram_image_url_is_safe(url))

    def test_instagram_image_url_accepts_https_signed_url(self):
        self.assertTrue(adapters._instagram_image_url_is_safe(
            "https://cdn.example.com/photo.jpg?signature=abc123"
        ))

    @patch("independent_brain_account_adapters.time.sleep")
    @patch("independent_brain_account_adapters._get")
    def test_container_waits_until_meta_reports_finished(self, get, sleep):
        get.side_effect = [
            {"status_code": "IN_PROGRESS"},
            {"status_code": "FINISHED"},
        ]
        adapters._wait_for_instagram_container("12345", "token", "https://graph.facebook.com/v23.0")
        self.assertEqual(get.call_count, 2)
        sleep.assert_called_once_with(2.0)

    @patch("independent_brain_account_adapters._get", return_value={"status_code": "ERROR", "status": "Invalid image"})
    def test_container_error_stops_before_publish(self, _get):
        with self.assertRaisesRegex(RuntimeError, "ERROR: Invalid image"):
            adapters._wait_for_instagram_container("12345", "token", "https://graph.facebook.com/v23.0")

    @patch("independent_brain_account_adapters._get", return_value={"status_code": "UNKNOWN"})
    def test_unknown_container_state_fails_closed(self, _get):
        with self.assertRaisesRegex(RuntimeError, "unknown processing state"):
            adapters._wait_for_instagram_container("12345", "token", "https://graph.facebook.com/v23.0")

    @patch("independent_brain_account_adapters.time.sleep")
    @patch("independent_brain_account_adapters._get", return_value={"status_code": "IN_PROGRESS"})
    def test_container_timeout_does_not_publish(self, _get, sleep):
        with self.assertRaisesRegex(RuntimeError, "did not reach FINISHED"):
            adapters._wait_for_instagram_container(
                "12345", "token", "https://graph.facebook.com/v23.0",
                attempts=3, poll_interval=0.01
            )
        self.assertEqual(sleep.call_args_list, [call(0.01), call(0.01)])


if __name__ == "__main__":
    unittest.main()
