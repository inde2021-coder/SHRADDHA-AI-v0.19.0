import csv
import tempfile
import unittest
from pathlib import Path

from pc_companion.language_quality_review import ReviewDataError, summarize


FIELDS = [
    "sample_id", "language", "meaning_fidelity_1_5", "grammar_1_5",
    "naturalness_1_5", "terminology_1_5", "register_region_1_5",
    "reviewer_id", "reviewer_qualification", "reviewer_consent",
    "reviewer_verdict", "corrected_text", "reviewer_date", "approval_reference",
    "model_version", "prompt_version",
]


class LanguageQualityReviewTests(unittest.TestCase):
    def _write(self, directory, rows):
        path = Path(directory) / "scored.csv"
        with path.open("w", encoding="utf-8", newline="") as handle:
            writer = csv.DictWriter(handle, fieldnames=FIELDS)
            writer.writeheader()
            writer.writerows(rows)
        return path

    def _row(self, reviewer, sample="mr-001", language="mr", **overrides):
        row = {
            "sample_id": sample, "language": language, "reviewer_id": reviewer,
            "meaning_fidelity_1_5": "5", "grammar_1_5": "5",
            "naturalness_1_5": "4", "terminology_1_5": "5",
            "register_region_1_5": "4", "reviewer_qualification": "Qualified language reviewer",
            "reviewer_consent": "yes", "reviewer_verdict": "correct",
            "corrected_text": "", "reviewer_date": "2026-12-23",
            "approval_reference": "approval-ref-001", "model_version": "shraddha-test-model-v1",
            "prompt_version": "prompt-v1",
        }
        row.update(overrides)
        return row

    def test_reviewer_coverage_is_counted_per_sample(self):
        with tempfile.TemporaryDirectory() as directory:
            path = self._write(directory, [
                self._row("reviewer-a", sample="mr-001"),
                self._row("reviewer-b", sample="mr-001"),
                self._row("reviewer-a", sample="mr-002"),
            ])
            from contextlib import redirect_stdout
            import io
            output = io.StringIO()
            with redirect_stdout(output):
                summarize(path)
            self.assertIn("samples_with_2_independent_reviewers=1", output.getvalue())
            self.assertIn("GATE: pending", output.getvalue())

    def test_duplicate_reviewer_for_same_sample_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            path = self._write(directory, [
                self._row("reviewer-a"), self._row("reviewer-a")
            ])
            with self.assertRaisesRegex(ReviewDataError, "duplicate review"):
                summarize(path)

    def test_every_rating_dimension_is_required_for_completed_review(self):
        with tempfile.TemporaryDirectory() as directory:
            path = self._write(directory, [
                self._row("reviewer-a", naturalness_1_5=""),
                self._row("reviewer-b"),
            ])
            from contextlib import redirect_stdout
            import io
            output = io.StringIO()
            with redirect_stdout(output):
                summarize(path)
            self.assertIn("incomplete review rows=1", output.getvalue())
            self.assertIn("GATE: pending", output.getvalue())

    def test_reviewer_qualification_is_required(self):
        with tempfile.TemporaryDirectory() as directory:
            path = self._write(directory, [self._row("reviewer-a", reviewer_qualification="")])
            from contextlib import redirect_stdout
            import io
            output = io.StringIO()
            with redirect_stdout(output):
                with self.assertRaisesRegex(ReviewDataError, "reviewer_qualification is required"):
                    summarize(path)

    def test_explicit_reviewer_consent_is_required(self):
        with tempfile.TemporaryDirectory() as directory:
            path = self._write(directory, [self._row("reviewer-a", reviewer_consent="no")])
            from contextlib import redirect_stdout
            import io
            output = io.StringIO()
            with redirect_stdout(output):
                with self.assertRaisesRegex(ReviewDataError, "reviewer_consent"):
                    summarize(path)

    def test_reviewer_date_must_be_iso_formatted(self):
        with tempfile.TemporaryDirectory() as directory:
            path = self._write(directory, [self._row("reviewer-a", reviewer_date="23/12/2026")])
            with self.assertRaisesRegex(ReviewDataError, "reviewer_date must use YYYY-MM-DD"):
                summarize(path)

    def test_compact_date_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            path = self._write(directory, [self._row("reviewer-a", reviewer_date="20261223")])
            with self.assertRaisesRegex(ReviewDataError, "reviewer_date must use YYYY-MM-DD"):
                summarize(path)

    def test_future_review_date_is_rejected(self):
        from datetime import date, timedelta
        future = (date.today() + timedelta(days=1)).isoformat()
        with tempfile.TemporaryDirectory() as directory:
            path = self._write(directory, [self._row("reviewer-a", reviewer_date=future)])
            with self.assertRaisesRegex(ReviewDataError, "reviewer_date cannot be in the future"):
                summarize(path)

    def test_major_issue_requires_corrected_text(self):
        with tempfile.TemporaryDirectory() as directory:
            path = self._write(directory, [
                self._row("reviewer-a", reviewer_verdict="major issue", issues="Meaning reversal", corrected_text=""),
            ])
            with self.assertRaisesRegex(ReviewDataError, "corrected_text is required"):
                summarize(path)

    def test_non_correct_verdict_requires_issue_notes(self):
        with tempfile.TemporaryDirectory() as directory:
            path = self._write(directory, [
                self._row("reviewer-a", reviewer_verdict="minor issue", issues=""),
            ])
            with self.assertRaisesRegex(ReviewDataError, "issues must describe"):
                summarize(path)

    def test_reviewer_identity_is_required(self):
        with tempfile.TemporaryDirectory() as directory:
            path = self._write(directory, [self._row("")])
            with self.assertRaisesRegex(ReviewDataError, "reviewer_id is required"):
                summarize(path)


if __name__ == "__main__":
    unittest.main()
