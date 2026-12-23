"""Unit coverage for the fail-closed Powari corpus intake preflight."""
import csv
import tempfile
import unittest
from pathlib import Path

from pc_companion.powari_corpus_intake import validate


HEADERS = [
    "entry_id", "locality_id", "district", "state", "tehsil", "village",
    "source_text_language", "source_text", "powari_text",
    "pronunciation_ipa", "gloss_hindi", "grammar_tag", "usage_context",
    "source_title", "source_url", "contributor_name_or_code",
    "contributor_consent_id", "licence_id", "commercial_use_allowed",
    "model_training_allowed", "offline_redistribution_allowed",
    "audio_asset_id", "audio_consent_id", "reviewer_code", "review_status",
    "collected_at", "verified_at", "notes",
]


def valid_row(**overrides):
    row = {key: "" for key in HEADERS}
    row.update({
        "entry_id": "BAL-0001",
        "locality_id": "BALAGHAT_MP",
        "district": "Balaghat",
        "state": "MP",
        "source_text_language": "hi",
        "source_text": "नमूना",
        "powari_text": "speaker supplied form",
        "gloss_hindi": "नमूना अर्थ",
        "usage_context": "speaker described context",
        "source_title": "Recorded interview",
        "contributor_consent_id": "CONSENT-01",
        "licence_id": "LICENCE-01",
        "commercial_use_allowed": "yes",
        "model_training_allowed": "yes",
        "offline_redistribution_allowed": "yes",
        "reviewer_code": "REV-01",
        "review_status": "approved",
    })
    row.update(overrides)
    return row


class PowariCorpusIntakeTests(unittest.TestCase):
    def write_tsv(self, rows):
        handle = tempfile.NamedTemporaryFile("w", encoding="utf-8", newline="", suffix=".tsv", delete=False)
        self.addCleanup(Path(handle.name).unlink, missing_ok=True)
        with handle:
            writer = csv.DictWriter(handle, fieldnames=HEADERS, delimiter="\t")
            writer.writeheader()
            writer.writerows(rows)
        return Path(handle.name)

    def test_valid_reviewed_row_passes_preflight_but_never_authorizes_import(self):
        report = validate(self.write_tsv([valid_row()]))
        self.assertTrue(report["ok"])
        self.assertFalse(report["production_import_authorized"])

    def test_missing_one_independent_permission_blocks_row(self):
        report = validate(self.write_tsv([valid_row(model_training_allowed="no")]))
        self.assertFalse(report["ok"])
        self.assertTrue(any(x["field"] == "model_training_allowed" for x in report["errors"]))

    def test_wrong_district_for_locality_is_blocked(self):
        report = validate(self.write_tsv([valid_row(district="Seoni")]))
        self.assertFalse(report["ok"])
        self.assertTrue(any(x["field"] == "district" for x in report["errors"]))

    def test_wrong_state_for_locality_is_blocked(self):
        report = validate(self.write_tsv([valid_row(state="MH")]))
        self.assertFalse(report["ok"])
        self.assertTrue(any(x["field"] == "state" for x in report["errors"]))

    def test_unreviewed_entry_is_blocked(self):
        report = validate(self.write_tsv([valid_row(review_status="pending")]))
        self.assertFalse(report["ok"])

    def test_duplicate_entry_ids_are_blocked(self):
        report = validate(self.write_tsv([valid_row(), valid_row()]))
        self.assertFalse(report["ok"])
        self.assertTrue(any("Duplicate" in x["issue"] for x in report["errors"]))

    def test_audio_without_separate_consent_is_blocked(self):
        report = validate(self.write_tsv([valid_row(audio_asset_id="AUDIO-01")]))
        self.assertFalse(report["ok"])
        self.assertTrue(any(x["field"] == "audio_consent_id" for x in report["errors"]))

    def test_unsafe_consent_and_licence_references_are_blocked(self):
        report = validate(self.write_tsv([valid_row(contributor_consent_id="../consent", licence_id="bad licence")]))
        self.assertFalse(report["ok"])
        fields = {item["field"] for item in report["errors"]}
        self.assertIn("contributor_consent_id", fields)
        self.assertIn("licence_id", fields)

    def test_audio_asset_and_consent_references_must_be_safe(self):
        report = validate(self.write_tsv([valid_row(audio_asset_id="../audio", audio_consent_id="consent/1")]))
        self.assertFalse(report["ok"])
        fields = {item["field"] for item in report["errors"]}
        self.assertIn("audio_asset_id", fields)
        self.assertIn("audio_consent_id", fields)

    def test_required_text_fields_are_length_bounded(self):
        report = validate(self.write_tsv([valid_row(powari_text="x" * 20001)]))
        self.assertFalse(report["ok"])
        self.assertTrue(any(item["field"] == "powari_text" and "length" in item["issue"] for item in report["errors"]))

    def test_header_only_template_is_not_a_corpus(self):
        report = validate(self.write_tsv([]))
        self.assertFalse(report["ok"])


if __name__ == "__main__":
    unittest.main()
