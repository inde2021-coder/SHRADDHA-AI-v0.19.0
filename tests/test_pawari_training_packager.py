import csv
import tempfile
import unittest
import wave
from pathlib import Path

from tools.pawari_training_packager import package_training_data

HEADERS = [
    "record_id", "profile_id", "state", "district", "speaker_id", "dataset_split",
    "speaker_self_identified_variety", "preferred_script", "utterance_type",
    "transcript_original_script", "audio_filename", "audio_format", "sample_rate_hz",
    "bit_depth", "consent_transcription", "consent_research", "consent_public_release",
    "consent_commercial_training", "consent_voice_synthesis", "reviewer_1_status",
    "reviewer_2_status",
]


def row(record_id="record_0001", speaker="speaker_0001", split="train"):
    return {
        "record_id": record_id, "profile_id": "pawari-balaghat-mp",
        "state": "Madhya Pradesh", "district": "Balaghat",
        "speaker_id": speaker, "dataset_split": split,
        "speaker_self_identified_variety": "Pawari, speaker self-identified",
        "preferred_script": "Devanagari", "utterance_type": "read speech",
        "transcript_original_script": "नमूना वाक्य",
        "audio_filename": "recording.wav", "audio_format": "WAV",
        "sample_rate_hz": "16000", "bit_depth": "16",
        "consent_transcription": "YES", "consent_research": "YES",
        "consent_public_release": "NO", "consent_commercial_training": "YES",
        "consent_voice_synthesis": "NO", "reviewer_1_status": "APPROVED",
        "reviewer_2_status": "APPROVED",
    }


class PawariTrainingPackagerTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.audio = self.root / "source-audio"
        self.audio.mkdir()
        self.csv = self.root / "records.csv"
        self.output = self.root / "package"
        with wave.open(str(self.audio / "recording.wav"), "wb") as wav:
            wav.setnchannels(1)
            wav.setsampwidth(2)
            wav.setframerate(16000)
            wav.writeframes(b"\x00\x00" * 400)
        with self.csv.open("w", encoding="utf-8", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=HEADERS)
            writer.writeheader()
            writer.writerow(row())

    def tearDown(self):
        self.temp.cleanup()

    def test_packages_only_eligible_records_with_audio_hashes_and_split_tags(self):
        result = package_training_data(self.csv, self.audio, self.output)
        self.assertEqual(result["records_packaged"], 1)
        self.assertFalse(result["model_training_allowed"])
        self.assertTrue(result["training_blockers"])
        self.assertTrue((self.output / "audio/record_0001.wav").is_file())
        manifest = (self.output / "manifest.jsonl").read_text(encoding="utf-8")
        self.assertIn('"dataset_split": "train"', manifest)
        self.assertIn('"audio_sha256":', manifest)
        checksums = (self.output / "checksums.sha256").read_text(encoding="utf-8")
        self.assertIn("audio/record_0001.wav", checksums)
        summary = (self.output / "dataset-summary.json").read_text(encoding="utf-8")
        self.assertIn('"model_release_allowed": false', summary)

    def test_refuses_nonempty_output_directory(self):
        self.output.mkdir()
        (self.output / "keep.txt").write_text("existing")
        with self.assertRaisesRegex(ValueError, "new or empty"):
            package_training_data(self.csv, self.audio, self.output)
        self.assertTrue((self.output / "keep.txt").is_file())

    def test_refuses_output_inside_source_audio_tree(self):
        output = self.audio / "generated"
        with self.assertRaisesRegex(ValueError, "must not be inside"):
            package_training_data(self.csv, self.audio, output)

    def test_does_not_package_records_without_dual_review(self):
        with self.csv.open("w", encoding="utf-8", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=HEADERS)
            writer.writeheader()
            writer.writerow(row())
            writer.writerow(row("record_0002", "speaker_0002", "dev") | {"reviewer_2_status": "PENDING", "audio_filename": "recording.wav"})
        result = package_training_data(self.csv, self.audio, self.output)
        self.assertEqual(result["records_packaged"], 1)


    def test_rejects_symlinked_csv_entry_point(self):
        link = self.root / "records-link.csv"
        try:
            link.symlink_to(self.csv)
        except (OSError, NotImplementedError):
            self.skipTest("Symlinks are unavailable on this platform.")
        with self.assertRaisesRegex(ValueError, "symbolic links"):
            package_training_data(link, self.audio, self.output)

    def test_rejects_symlinked_source_audio_directory(self):
        link = self.root / "audio-link"
        try:
            link.symlink_to(self.audio, target_is_directory=True)
        except (OSError, NotImplementedError):
            self.skipTest("Symlinks are unavailable on this platform.")
        with self.assertRaisesRegex(ValueError, "symbolic links"):
            package_training_data(self.csv, link, self.output)

    def test_rejects_symlinked_output_directory(self):
        target = self.root / "existing-target"
        target.mkdir()
        link = self.root / "output-link"
        try:
            link.symlink_to(target, target_is_directory=True)
        except (OSError, NotImplementedError):
            self.skipTest("Symlinks are unavailable on this platform.")
        with self.assertRaisesRegex(ValueError, "symbolic links"):
            package_training_data(self.csv, self.audio, link)
        self.assertEqual(list(target.iterdir()), [])


if __name__ == "__main__":
    unittest.main()
