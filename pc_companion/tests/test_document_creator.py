import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from pc_companion.document_creator import create_document


class DocumentCreatorAtomicWriteTests(unittest.TestCase):
    def test_successfully_creates_generated_payload_without_overwriting(self):
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / "report.pdf"

            def render(output, _document):
                output.write(b"%PDF-test-payload")

            with patch("pc_companion.document_creator._create_pdf", side_effect=render):
                result = create_document(target, {"title": "Report"})

            self.assertTrue(result["created"])
            self.assertEqual(target.read_bytes(), b"%PDF-test-payload")
            self.assertEqual(result["size_bytes"], len(b"%PDF-test-payload"))

    def test_existing_destination_is_preserved_and_renderer_is_not_called(self):
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / "report.docx"
            target.write_bytes(b"original")

            with patch("pc_companion.document_creator._create_docx") as render:
                with self.assertRaises(FileExistsError):
                    create_document(target, {"title": "replacement"})

            render.assert_not_called()
            self.assertEqual(target.read_bytes(), b"original")

    def test_destination_created_during_render_is_not_overwritten(self):
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / "report.xlsx"

            def render(output, _document):
                output.write(b"generated workbook")
                # Simulate another process creating the destination after the
                # initial existence check but before atomic publication.
                target.write_bytes(b"created by another process")

            with patch("pc_companion.document_creator._create_xlsx", side_effect=render):
                with self.assertRaises(FileExistsError):
                    create_document(target, {"sheets": []})

            self.assertEqual(target.read_bytes(), b"created by another process")
            self.assertEqual(list(Path(directory).glob(".report.xlsx.*.tmp")), [])

    def test_failed_atomic_publish_leaves_no_partial_destination_or_temp_file(self):
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / "report.pdf"

            with patch("pc_companion.document_creator._create_pdf", side_effect=lambda output, _doc: output.write(b"complete payload")):
                with patch("pc_companion.document_creator.os.link", side_effect=OSError("hard-link publication unavailable")):
                    with self.assertRaises(OSError):
                        create_document(target, {"title": "Report"})

            self.assertFalse(target.exists())
            self.assertEqual(list(Path(directory).glob(".report.pdf.*.tmp")), [])

    def test_invalid_document_payload_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / "report.pdf"
            with self.assertRaises(ValueError):
                create_document(target, ["not", "an", "object"])
            self.assertFalse(target.exists())

    def test_unsupported_format_is_rejected_without_creating_destination(self):
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / "report.txt"
            with self.assertRaises(ValueError):
                create_document(target, {"title": "Report"})
            self.assertFalse(target.exists())


if __name__ == "__main__":
    unittest.main()
