import unittest

from pc_companion.web_page_reader import extract_page_facts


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
