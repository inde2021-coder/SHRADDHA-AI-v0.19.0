import socket
import unittest
from unittest.mock import patch

from pc_companion.web_page_reader import extract_page_facts, validate_page_url


class PublicWebsiteAddressValidationTests(unittest.TestCase):
    @patch("pc_companion.web_page_reader.socket.getaddrinfo")
    def test_rejects_hostname_resolving_to_private_address(self, getaddrinfo):
        getaddrinfo.return_value = [
            (socket.AF_INET, socket.SOCK_STREAM, 6, "", ("192.168.1.20", 443))
        ]
        with self.assertRaisesRegex(ValueError, "private or non-public"):
            validate_page_url("https://example.test")

    @patch("pc_companion.web_page_reader.socket.getaddrinfo")
    def test_rejects_mixed_public_and_private_dns_answers(self, getaddrinfo):
        getaddrinfo.return_value = [
            (socket.AF_INET, socket.SOCK_STREAM, 6, "", ("93.184.216.34", 443)),
            (socket.AF_INET, socket.SOCK_STREAM, 6, "", ("10.0.0.8", 443)),
        ]
        with self.assertRaisesRegex(ValueError, "private or non-public"):
            validate_page_url("https://example.test")

    @patch("pc_companion.web_page_reader.socket.getaddrinfo")
    def test_accepts_public_dns_answers(self, getaddrinfo):
        getaddrinfo.return_value = [
            (socket.AF_INET, socket.SOCK_STREAM, 6, "", ("93.184.216.34", 443))
        ]
        self.assertEqual(validate_page_url("https://example.test").hostname, "example.test")

    @patch("pc_companion.web_page_reader.socket.getaddrinfo", side_effect=OSError("DNS unavailable"))
    def test_fails_closed_when_hostname_cannot_be_verified(self, _getaddrinfo):
        with self.assertRaisesRegex(ValueError, "could not be verified"):
            validate_page_url("https://example.test")

    def test_rejects_literal_loopback_without_dns_lookup(self):
        with self.assertRaisesRegex(ValueError, "Private/local"):
            validate_page_url("https://127.0.0.1")


class PageFactExtractionTests(unittest.TestCase):
    def test_extracts_requested_visible_price_date_contact_and_links(self):
        page = {
            "title": "Event details",
            "url": "https://example.com/event",
            "text": "Ticket price ₹1,250\nEvent date: 30/11/2026\nEmail: info@example.com\nPhone: +91 98765 43210",
            "headings": ["Event details"],
            "links": [{"text": "Register", "url": "https://example.com/register"}],
        }
        result = extract_page_facts(page, ["price", "date", "contact", "links", "headings", "summary"])
        self.assertIn("₹1,250", result["extracted"]["price"])
        self.assertIn("30/11/2026", result["extracted"]["date"])
        self.assertIn("info@example.com", result["extracted"]["contact"])
        self.assertEqual(result["extracted"]["links"], page["links"])
        self.assertEqual(result["extracted"]["headings"], page["headings"])
        self.assertIn("Ticket price", result["extracted"]["summary"])

    def test_rejects_unknown_or_unbounded_topics(self):
        with self.assertRaises(ValueError):
            extract_page_facts({}, ["password"])
        with self.assertRaises(ValueError):
            extract_page_facts({}, [])
        with self.assertRaises(ValueError):
            extract_page_facts({}, ["price"] * 6)


if __name__ == "__main__":
    unittest.main()
