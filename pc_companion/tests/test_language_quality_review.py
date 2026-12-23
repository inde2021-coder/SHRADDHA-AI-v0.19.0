import csv
import tempfile
import unittest
from pathlib import Path

from pc_companion.language_quality_review import ReviewDataError, summarize


FIELDS = [
    "sample_id", "language", "meaning_fidelity_1_5", "grammar_1_5",
    "naturalness_1_5", "terminology_1_5", "register_region_1_5",
    "reviewer_id",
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
            "register_region_1_5": "4",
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

    def test_reviewer_identity_is_required(self):
        with tempfile.TemporaryDirectory() as directory:
            path = self._write(directory, [self._row("")])
            with self.assertRaisesRegex(ReviewDataError, "reviewer_id is required"):
                summarize(path)


if __name__ == "__main__":
    unittest.main()
