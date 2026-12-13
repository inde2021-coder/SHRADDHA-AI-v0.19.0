"""Unit tests for the Pawari field metadata validator.

These tests are authored with the validator but are intentionally not run during
the implementation phase.
"""
from __future__ import annotations

import csv
import importlib.util
import tempfile
import unittest
from pathlib import Path

VALIDATOR_PATH = Path(__file__).with_name("validate_pawari_dataset.py")
SPEC = importlib.util.spec_from_file_location("validate_pawari_dataset", VALIDATOR_PATH)
assert SPEC and SPEC.loader
validator = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(validator)


class PawariDatasetValidatorTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.csv_path = Path(self.temp.name) / "collection.csv"
        self.row = {
            "record_id": "record_0001",
            "profile_id": "pawari-balaghat-mp",
            "state": "Madhya Pradesh",
            "district": "Balaghat",
            "speaker_id": "speaker_0001",
            "dataset_split": "train",
            "speaker_self_identified_variety": "Balaghat Pawari",
            "preferred_script": "Devanagari",
            "utterance_type": "conversation",
            "transcript_original_script": "speaker supplied transcript",
            "audio_filename": "speaker_0001/record_0001.wav",
            "audio_sha256": "a" * 64,
            "consent_transcription": "YES",
            "consent_research": "YES",
            "consent_public_release": "NO",
            "consent_model_training": "YES",
            "consent_commercial_training": "NO",
            "consent_voice_synthesis": "NO",
            "reviewer_1_status": "APPROVED",
            "reviewer_2_status": "APPROVED",
            "status": "TRAINING_READY",
        }

    def tearDown(self) -> None:
        self.temp.cleanup()

    def write_rows(self, rows: list[dict[str, str]]) -> None:
        with self.csv_path.open("w", encoding="utf-8", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=list(self.row))
            writer.writeheader()
            writer.writerows(rows)

    def validate_rows(self, rows: list[dict[str, str]]) -> list[str]:
        self.write_rows(rows)
        return validator.validate(self.csv_path, None)

    def test_fully_consented_and_reviewed_record_is_metadata_valid(self) -> None:
        self.assertEqual([], self.validate_rows([self.row.copy()]))

    def test_empty_dataset_is_rejected(self) -> None:
        errors = self.validate_rows([])
        self.assertTrue(any("contains no collection records" in error for error in errors))

    def test_audio_path_parent_traversal_is_rejected(self) -> None:
        row = self.row.copy()
        row["audio_filename"] = "../outside.wav"
        self.write_rows([row])
        errors = validator.validate(self.csv_path, Path(self.temp.name) / "audio")
        self.assertTrue(any("safe relative path" in error for error in errors))

    def test_audio_path_control_characters_are_rejected(self) -> None:
        row = self.row.copy()
        row["audio_filename"] = "speaker_0001/record_\x00.wav"
        self.write_rows([row])
        errors = validator.validate(self.csv_path, Path(self.temp.name) / "audio")
        self.assertTrue(any("control or drive characters" in error for error in errors))

    def test_blank_consent_is_not_treated_as_permission(self) -> None:
        row = self.row.copy()
        row["consent_voice_synthesis"] = ""
        errors = self.validate_rows([row])
        self.assertTrue(any("consent_voice_synthesis" in error for error in errors))

    def test_training_ready_requires_audio_hash_and_two_reviews(self) -> None:
        row = self.row.copy()
        row["audio_sha256"] = ""
        row["reviewer_2_status"] = "PENDING"
        errors = self.validate_rows([row])
        self.assertTrue(any("audio filename and SHA-256" in error for error in errors))
        self.assertTrue(any("two independent APPROVED reviews" in error for error in errors))

    def test_speaker_must_not_cross_dataset_splits_or_localities(self) -> None:
        first = self.row.copy()
        second = self.row.copy()
        second.update({
            "record_id": "record_0002",
            "profile_id": "pawari-seoni-mp",
            "district": "Seoni",
            "dataset_split": "test",
        })
        errors = self.validate_rows([first, second])
        self.assertTrue(any("Speaker leakage" in error for error in errors))

    def test_speaker_id_cannot_be_reused_across_localities_in_same_split(self) -> None:
        first = self.row.copy()
        second = self.row.copy()
        second.update({
            "record_id": "record_0002",
            "profile_id": "pawari-seoni-mp",
            "district": "Seoni",
            "dataset_split": "train",
        })
        errors = self.validate_rows([first, second])
        self.assertTrue(any("Locality leakage" in error for error in errors))


if __name__ == "__main__":
    unittest.main()
