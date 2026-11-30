import unittest

from pc_companion.recovery_preview_protocol import safe_recovery_preview


class RecoveryPreviewProtocolTests(unittest.TestCase):
    def test_preview_contains_only_bounded_metadata(self):
        item = {
            "state": "interrupted",
            "next_operation": "excel_add_chart",
            "requires_inspection": True,
            "error": "PRIVATE ERROR WITH C:\\Users\\person\\secret.docx",
            "source": "PRIVATE DOCUMENT CONTENT",
        }
        result = safe_recovery_preview(
            item,
            {"recovery_id": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "completed_steps": 2, "total_steps": 5},
        )
        self.assertEqual(result["remaining_steps"], 3)
        self.assertFalse(result["execution_approved"])
        self.assertNotIn("error", result)
        self.assertNotIn("source", result)
        self.assertNotIn("path", result)

    def test_rejects_invalid_ids_and_step_counts(self):
        with self.assertRaises(ValueError):
            safe_recovery_preview({}, {"recovery_id": "../aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "completed_steps": 0, "total_steps": 1})
        with self.assertRaises(ValueError):
            safe_recovery_preview({}, {"recovery_id": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "completed_steps": 4, "total_steps": 2})


if __name__ == "__main__":
    unittest.main()
