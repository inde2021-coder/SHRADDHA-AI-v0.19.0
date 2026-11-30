from __future__ import annotations

import os
import tempfile
import unittest
from unittest.mock import patch
from pathlib import Path

from docx import Document
from openpyxl import load_workbook
from pptx import Presentation

from pc_companion.office_workflows import OfficeWorkflow, read_document


class OfficeWorkflowTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.home = Path(self.temp.name)
        self.local_app_data = patch.dict(os.environ, {"LOCALAPPDATA": str(self.home / "LocalAppData")})
        self.local_app_data.start()
        for folder in ("Documents", "Downloads", "Desktop"):
            (self.home / folder).mkdir()
        self.workflow = OfficeWorkflow(self.home)

    def tearDown(self):
        self.local_app_data.stop()
        self.temp.cleanup()

    def approve(self, steps):
        preview = self.workflow.preview(steps)
        self.assertTrue(preview["requires_local_approval"])
        result = self.workflow.execute_approved(preview["approval_id"], approved=True)
        self.assertTrue(result["ok"])
        return result

    def test_preview_requires_local_approval_and_approval_is_one_use(self):
        preview = self.workflow.preview([{
            "op": "docx_create",
            "destination": "Documents/approved.docx",
            "title": "Approved",
            "paragraphs": ["Created only after approval"],
        }])
        self.assertTrue(preview["requires_local_approval"])
        self.assertFalse((self.home / "Documents/approved.docx").exists())
        result = self.workflow.execute_approved(preview["approval_id"], approved=True)
        self.assertTrue(result["ok"])
        with self.assertRaises(PermissionError):
            self.workflow.execute_approved(preview["approval_id"], approved=True)

    def test_declined_approval_is_consumed_without_writing(self):
        preview = self.workflow.preview([{
            "op": "docx_create",
            "destination": "Documents/declined.docx",
            "title": "No",
            "paragraphs": [],
        }])
        result = self.workflow.execute_approved(preview["approval_id"], approved=False)
        self.assertTrue(result["cancelled"])
        self.assertFalse((self.home / "Documents/declined.docx").exists())
        with self.assertRaises(PermissionError):
            self.workflow.execute_approved(preview["approval_id"], approved=True)

    def test_path_traversal_and_absolute_paths_are_rejected(self):
        for path in ("../outside.docx", "Documents/../../outside.docx", "/tmp/outside.docx", "C:/Windows/win.ini"):
            with self.subTest(path=path):
                with self.assertRaises((ValueError, FileNotFoundError)):
                    self.workflow.preview([{
                        "op": "docx_create",
                        "destination": path,
                        "title": "Blocked",
                        "paragraphs": [],
                    }])

    def test_existing_destination_and_duplicate_destinations_are_rejected(self):
        existing = self.home / "Documents/existing.docx"
        existing.write_bytes(b"keep")
        with self.assertRaises(FileExistsError):
            self.workflow.preview([{
                "op": "docx_create",
                "destination": "Documents/existing.docx",
                "title": "No overwrite",
                "paragraphs": [],
            }])
        with self.assertRaises(ValueError):
            self.workflow.preview([
                {"op": "docx_create", "destination": "Documents/same.docx", "title": "A", "paragraphs": []},
                {"op": "docx_create", "destination": "Documents/same.docx", "title": "B", "paragraphs": []},
            ])
        self.assertEqual(existing.read_bytes(), b"keep")

    def test_plan_size_and_unknown_operations_are_rejected(self):
        with self.assertRaises(ValueError):
            self.workflow.preview([{"op": "unsupported"}])
        with self.assertRaises(ValueError):
            self.workflow.preview([
                {"op": "docx_create", "destination": f"Documents/out-{i}.docx", "title": "x", "paragraphs": []}
                for i in range(31)
            ])

    def test_expired_approval_cannot_write_a_document(self):
        from unittest.mock import patch

        preview = self.workflow.preview([{
            "op": "docx_create",
            "destination": "Documents/expired.docx",
            "title": "Expired",
            "paragraphs": ["Must not be written"],
        }])
        with patch("pc_companion.office_workflows.time.monotonic", return_value=10**9):
            with self.assertRaises(PermissionError):
                self.workflow.execute_approved(preview["approval_id"], approved=True)
        self.assertFalse((self.home / "Documents/expired.docx").exists())

    def test_excel_formula_external_data_is_rejected_during_preview(self):
        with self.assertRaises(ValueError):
            self.workflow.preview([
                {
                    "op": "xlsx_create",
                    "destination": "Documents/formula-source.xlsx",
                    "sheet": "Sheet1",
                    "rows": [["Value", 1]],
                },
                {
                    "op": "xlsx_set_formula",
                    "source": "@step:1",
                    "destination": "Documents/formula-output.xlsx",
                    "sheet": "Sheet1",
                    "cell": "A2",
                    "formula": '=WEBSERVICE("https://example.invalid")',
                },
            ])

    def test_execution_emits_monotonic_content_free_progress_checkpoints(self):
        preview = self.workflow.preview([{
            "op": "docx_create",
            "destination": "Documents/progress.docx",
            "title": "Progress",
            "paragraphs": ["Local output"],
        }])
        events = []
        result = self.workflow.execute_approved(
            preview["approval_id"], approved=True,
            progress_callback=lambda event, snapshot: events.append((event, dict(snapshot))),
        )
        self.assertTrue(result["ok"])
        self.assertEqual(
            ["PLAN_SNAPSHOT", "STEP_STARTED", "STEP_RESULT", "CHECKPOINT"],
            [event for event, _ in events],
        )
        revisions = [snapshot["revision"] for _, snapshot in events]
        self.assertEqual([0, 1, 2, 3], revisions)
        self.assertTrue(all(len(snapshot["run_id"]) == 64 for _, snapshot in events))
        self.assertEqual("completed", events[-1][1]["status"])
        self.assertEqual("progress.docx", events[-1][1]["outputs"][0]["file_name"])
        self.assertNotIn("paragraphs", events[-1][1])

    def test_progress_callback_failure_never_interrupts_approved_local_work(self):
        preview = self.workflow.preview([{
            "op": "docx_create",
            "destination": "Documents/progress-offline.docx",
            "title": "Offline progress",
            "paragraphs": ["Local execution must continue"],
        }])

        def disconnected_phone(_event, _snapshot):
            raise ConnectionError("relay disconnected")

        result = self.workflow.execute_approved(
            preview["approval_id"], approved=True, progress_callback=disconnected_phone,
        )
        self.assertTrue(result["ok"])
        self.assertTrue((self.home / "Documents/progress-offline.docx").is_file())
        self.assertEqual("completed", result["state"])

    def test_word_create_and_readback(self):
        self.approve([{
            "op": "docx_create",
            "destination": "Documents/report.docx",
            "title": "Monthly report",
            "paragraphs": ["Revenue summary", "Prepared locally"],
        }])
        result = read_document(self.home / "Documents/report.docx")
        self.assertEqual(result["format"], "DOCX")
        self.assertIn("Monthly report", result["text"])
        self.assertIn("Revenue summary", result["text"])

    def test_excel_create_then_update_created_workbook(self):
        self.approve([
            {
                "op": "xlsx_create",
                "destination": "Documents/sales.xlsx",
                "sheet": "Sales",
                "rows": [["Item", "Amount"], ["Tent", 100]],
            },
            {
                "op": "xlsx_set_cell",
                "source": "@step:1",
                "destination": "Documents/sales-updated.xlsx",
                "sheet": "Sales",
                "cell": "B2",
                "value": 250,
            },
        ])
        book = load_workbook(self.home / "Documents/sales-updated.xlsx", data_only=True)
        try:
            self.assertEqual(book["Sales"]["B2"].value, 250)
        finally:
            book.close()

    def test_powerpoint_create_and_readback(self):
        self.approve([{
            "op": "pptx_create",
            "destination": "Documents/briefing.pptx",
            "title": "Project briefing",
            "slides": [{"title": "Status", "body": "All work is local"}],
        }])
        deck = Presentation(self.home / "Documents/briefing.pptx")
        visible = " ".join(
            shape.text for slide in deck.slides for shape in slide.shapes
            if getattr(shape, "has_text_frame", False)
        )
        self.assertIn("Project briefing", visible)
        self.assertIn("Status", visible)
        self.assertIn("All work is local", visible)


    def test_word_workflow_chains_create_append_and_replace(self):
        self.approve([
            {
                "op": "docx_create",
                "destination": "Documents/draft.docx",
                "title": "Draft",
                "paragraphs": ["Initial content"],
            },
            {
                "op": "docx_append",
                "source": "@step:1",
                "destination": "Documents/appended.docx",
                "text": "Second stage content",
            },
            {
                "op": "docx_replace_text",
                "source": "@step:2",
                "destination": "Documents/final.docx",
                "find": "Draft",
                "replace": "Final report",
            },
        ])
        result = read_document(self.home / "Documents/final.docx")
        self.assertIn("Final report", result["text"])
        self.assertIn("Initial content", result["text"])
        self.assertIn("Second stage content", result["text"])

    def test_powerpoint_workflow_chains_create_and_add_slide(self):
        self.approve([
            {
                "op": "pptx_create",
                "destination": "Documents/first.pptx",
                "title": "Project overview",
                "slides": [{"title": "Plan", "body": "Stage one"}],
            },
            {
                "op": "pptx_add_slide",
                "source": "@step:1",
                "destination": "Documents/complete.pptx",
                "title": "Delivery",
                "body": "Stage two",
            },
        ])
        deck = Presentation(self.home / "Documents/complete.pptx")
        self.assertEqual(len(deck.slides), 3)
        visible = " ".join(
            shape.text for slide in deck.slides for shape in slide.shapes
            if getattr(shape, "has_text_frame", False)
        )
        self.assertIn("Project overview", visible)
        self.assertIn("Plan", visible)
        self.assertIn("Delivery", visible)
        self.assertIn("Stage two", visible)


    def test_word_headers_footers_and_page_number(self):
        self.approve([
            {"op": "docx_create", "destination": "Documents/header-source.docx", "title": "Header test", "paragraphs": ["Body"]},
            {"op": "docx_set_header_footer", "source": "@step:1", "destination": "Documents/header-final.docx",
             "header": "Shraddha AI report", "footer": "Confidential", "alignment": "center", "bold": True, "include_page_number": True},
        ])
        doc = Document(self.home / "Documents/header-final.docx")
        self.assertIn("Shraddha AI report", doc.sections[0].header.paragraphs[0].text)
        self.assertIn("Confidential", doc.sections[0].footer.paragraphs[0].text)
        self.assertIn("PAGE", doc.sections[0].footer._element.xml)

    def test_excel_advanced_chart_options(self):
        self.approve([
            {"op": "xlsx_create", "destination": "Documents/chart-source.xlsx", "sheet": "Sales",
             "rows": [["Month", "Revenue"], ["Jan", 10], ["Feb", 20], ["Mar", 30]]},
            {"op": "xlsx_add_chart", "source": "@step:1", "destination": "Documents/chart-final.xlsx",
             "sheet": "Sales", "chart_type": "line", "data_range": "B1:B4", "categories_range": "A2:A4",
             "anchor": "D2", "title": "Monthly revenue", "style": 13, "width": 18, "height": 10,
             "legend_position": "b", "x_axis_title": "Month", "y_axis_title": "Revenue"},
        ])
        import zipfile
        output = self.home / "Documents/chart-final.xlsx"
        book = load_workbook(output)
        try:
            chart = book["Sales"]._charts[0]
            self.assertEqual(chart.title.tx.rich.p[0].r[0].t, "Monthly revenue")
            # Reloaded ChartBase.width/height remain class defaults; the saved
            # drawing extent is the authoritative persisted size in EMUs.
            from openpyxl.utils.units import cm_to_EMU
            self.assertEqual(chart.anchor.ext.cx, cm_to_EMU(18))
            self.assertEqual(chart.anchor.ext.cy, cm_to_EMU(10))
            self.assertEqual(chart.legend.position, "b")
        finally:
            book.close()
        with zipfile.ZipFile(output) as archive:
            chart_xml = archive.read("xl/charts/chart1.xml").decode("utf-8")
        self.assertIn('<style val="13"/>', chart_xml)

    def test_powerpoint_selectable_layout_slide(self):
        self.approve([
            {"op": "pptx_create", "destination": "Documents/layout-source.pptx", "title": "Layouts",
             "slides": [{"title": "First", "body": "Intro"}]},
            {"op": "pptx_add_layout_slide", "source": "@step:1", "destination": "Documents/layout-final.pptx",
             "layout_index": 5, "title": "Comparison", "body": "Left and right content"},
        ])
        deck = Presentation(self.home / "Documents/layout-final.pptx")
        self.assertEqual(len(deck.slides), 3)
        self.assertEqual(deck.slides[-1].slide_layout.name, deck.slide_layouts[5].name)
        self.assertEqual(deck.slides[-1].slide_layout.name, "Title Only")




    def test_source_removed_after_preview_emits_interrupted_checkpoint(self):
        source = self.home / "Documents/source.txt"
        source.write_text("source", encoding="utf-8")
        preview = self.workflow.preview([{
            "op": "copy", "source": "Documents/source.txt",
            "destination": "Documents/copied.txt",
        }])
        source.unlink()
        events = []
        with self.assertRaises(FileNotFoundError):
            self.workflow.execute_approved(
                preview["approval_id"], approved=True,
                progress_callback=lambda event, payload: events.append((event, dict(payload))),
            )
        self.assertEqual(
            [event for event, _ in events],
            ["PLAN_SNAPSHOT", "STEP_STARTED", "CHECKPOINT"],
        )
        self.assertEqual(events[-1][1]["status"], "interrupted")
        self.assertEqual(events[-1][1]["active_step"], 1)
        self.assertTrue(events[-1][1]["recoverable"])
        recoverable = self.workflow.list_recoverable()
        self.assertEqual(len(recoverable), 1)
        self.assertEqual(recoverable[0]["completed_steps"], 0)
        self.assertEqual(recoverable[0]["remaining_steps"], 1)

    def test_progress_callback_emits_monotonic_journaled_step_events(self):
        events = []
        preview = self.workflow.preview([{
            "op": "docx_create",
            "destination": "Documents/progress.docx",
            "title": "Progress",
            "paragraphs": ["Checkpoint test"],
        }])
        result = self.workflow.execute_approved(
            preview["approval_id"], approved=True,
            progress_callback=lambda event, payload: events.append((event, dict(payload))),
        )
        self.assertTrue(result["ok"])
        self.assertEqual(
            [event for event, _ in events],
            ["PLAN_SNAPSHOT", "STEP_STARTED", "STEP_RESULT", "CHECKPOINT"],
        )
        revisions = [payload["revision"] for _, payload in events]
        self.assertEqual(revisions, sorted(revisions))
        self.assertEqual(len(revisions), len(set(revisions)))
        self.assertEqual(events[-1][1]["status"], "completed")
        self.assertEqual(events[-1][1]["completed_steps"], 1)
        self.assertEqual(events[-1][1]["next_step"], None)
        self.assertTrue(all(payload["run_id"] == result["run_id"] for _, payload in events))

    def test_progress_callback_failure_never_interrupts_local_workflow(self):
        preview = self.workflow.preview([{
            "op": "docx_create",
            "destination": "Documents/progress-safe.docx",
            "title": "Progress safe",
            "paragraphs": ["Local execution must continue"],
        }])
        result = self.workflow.execute_approved(
            preview["approval_id"], approved=True,
            progress_callback=lambda _event, _payload: (_ for _ in ()).throw(RuntimeError("relay offline")),
        )
        self.assertTrue(result["ok"])
        self.assertTrue((self.home / "Documents/progress-safe.docx").exists())

    def test_recovery_journal_is_atomically_written_and_flushes_file(self):
        import json
        journal = {
            "state": "interrupted",
            "run_id": "a" * 64,
            "digest": "b" * 64,
            "steps": [{"op": "docx_create"}],
            "completed_steps": 0,
            "active_step": 1,
        }
        target = self.workflow.recovery_dir / ("a" * 64 + ".json")
        self.workflow._write_recovery(target, journal)
        self.assertEqual(json.loads(target.read_text(encoding="utf-8")), journal)
        self.assertFalse(target.with_suffix(".tmp").exists())

    def test_recovery_index_ignores_corrupt_or_identity_mismatched_journals(self):
        import json
        import hashlib

        self.workflow.recovery_dir.mkdir(parents=True, exist_ok=True)
        valid_steps = [{"op": "docx_create", "destination": "Documents/ignored.docx", "title": "Ignored", "paragraphs": []}]
        digest = hashlib.sha256(json.dumps(valid_steps, ensure_ascii=False, sort_keys=True).encode()).hexdigest()
        valid_journal = {
            "state": "interrupted", "steps": valid_steps, "completed_steps": 0,
            "active_step": None, "digest": digest, "run_id": digest,
        }
        (self.workflow.recovery_dir / (digest + ".json")).write_text(json.dumps(valid_journal), encoding="utf-8")
        (self.workflow.recovery_dir / ("a" * 64 + ".json")).write_text(
            json.dumps({**valid_journal, "run_id": "b" * 64}), encoding="utf-8"
        )
        (self.workflow.recovery_dir / ("bad-id.json")).write_text(json.dumps(valid_journal), encoding="utf-8")
        (self.workflow.recovery_dir / ("c" * 64 + ".json")).write_text("{broken", encoding="utf-8")

        items = self.workflow.list_recoverable()
        self.assertEqual([item["recovery_id"] for item in items], [digest])
        self.assertEqual(items[0]["remaining_steps"], 1)

    def test_recovery_resumes_only_unfinished_steps_with_unique_run_id(self):
        from unittest.mock import patch
        import pc_companion.office_workflows as office_module

        steps = [
            {"op": "docx_create", "destination": "Documents/recovery-first.docx", "title": "First", "paragraphs": ["Done once"]},
            {"op": "docx_append", "source": "@step:1", "destination": "Documents/recovery-second.docx", "text": "Second stage"},
        ]
        preview = self.workflow.preview(steps)
        first_progress = []
        with patch.object(office_module, "_verify_output_file", side_effect=[{"format": "DOCX"}, RuntimeError("simulated interruption")]):
            with self.assertRaises(RuntimeError):
                self.workflow.execute_approved(
                    preview["approval_id"], approved=True,
                    progress_callback=lambda event, payload: first_progress.append((event, dict(payload))),
                )
        recoverable = self.workflow.list_recoverable()
        self.assertEqual(len(recoverable), 1)
        recovery_id = recoverable[0]["recovery_id"]
        self.assertEqual(len(recovery_id), 64)
        self.assertTrue((self.home / "Documents/recovery-first.docx").exists())
        resume = self.workflow.prepare_resume(recovery_id)
        self.assertEqual(resume["completed_steps"], 1)
        self.assertEqual(resume["total_steps"], 2)
        self.assertEqual(resume["remaining_steps"], 1)
        self.assertEqual(resume["next_operation"], "docx_append")
        self.assertIsNone(resume["active_step"])
        resumed_progress = []
        result = self.workflow.execute_approved(
            resume["approval_id"], approved=True,
            progress_callback=lambda event, payload: resumed_progress.append((event, dict(payload))),
        )
        self.assertTrue(result["ok"])
        self.assertGreater(resumed_progress[0][1]["revision"], first_progress[-1][1]["revision"])
        self.assertTrue(all(payload["run_id"] == recovery_id for _, payload in first_progress + resumed_progress))
        self.assertEqual(result["completed_steps"], 2)
        self.assertEqual(result["total_steps"], 2)
        self.assertEqual(result["remaining_steps"], 0)
        self.assertEqual(result["run_id"], recovery_id)
        self.assertEqual(result["recovery_id"], recovery_id)
        self.assertEqual(result["state"], "completed")
        final = Document(self.home / "Documents/recovery-second.docx")
        self.assertIn("Done once", "\\n".join(p.text for p in final.paragraphs))
        self.assertIn("Second stage", "\\n".join(p.text for p in final.paragraphs))
        self.assertEqual(self.workflow.list_recoverable(), [])


if __name__ == "__main__":
    unittest.main()
    def test_constructor_progress_callback_emits_content_free_checkpoints(self):
        events = []
        workflow = OfficeWorkflow(self.home, progress_callback=lambda event, snapshot: events.append((event, dict(snapshot))))
        preview = workflow.preview([{
            "op": "docx_create",
            "destination": "Documents/constructor-progress.docx",
            "title": "Private title",
            "paragraphs": ["Private body"],
        }])
        result = workflow.execute_approved(preview["approval_id"], approved=True)
        self.assertTrue(result["ok"])
        self.assertTrue(events)
        self.assertEqual("completed", events[-1][1]["status"])
        self.assertNotIn("Private title", str(events))
        self.assertNotIn("Private body", str(events))
