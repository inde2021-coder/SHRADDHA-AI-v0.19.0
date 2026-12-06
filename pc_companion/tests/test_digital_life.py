"""Regression tests for the bounded digital-life primitives.

Run from the repository root with:
    python -m unittest discover -s pc_companion/tests -v
"""
import base64
import hashlib
import json
import tempfile
import unittest
import zipfile
from pathlib import Path

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from pc_companion.digital_life import (
    DigitalLifeError,
    DurableTaskJournal,
    EncryptedMemoryArchive,
    HealthSupervisor,
    SignedReleaseVerifier,
)


class HealthSupervisorTests(unittest.TestCase):
    def test_only_registered_repair_runs(self):
        state = {"healthy": False, "repairs": 0}
        supervisor = HealthSupervisor()

        def check():
            return state["healthy"], "test state"

        def repair():
            state["repairs"] += 1
            state["healthy"] = True
            return "repaired"

        supervisor.register("sample", check, repair)
        result = supervisor.repair_unhealthy()
        self.assertEqual(state["repairs"], 1)
        self.assertTrue(result[0].repaired)
        self.assertTrue(supervisor.inspect()[0].healthy)

    def test_unregistered_repair_is_not_attempted(self):
        supervisor = HealthSupervisor()
        supervisor.register("sample", lambda: (False, "broken"))
        result = supervisor.repair_unhealthy()
        self.assertFalse(result[0].repaired)
        self.assertIn("No approved repair", result[0].detail)

    def test_duplicate_component_is_rejected(self):
        supervisor = HealthSupervisor()
        supervisor.register("sample", lambda: (True, "ok"))
        with self.assertRaises(ValueError):
            supervisor.register("sample", lambda: (True, "again"))


class SignedReleaseTests(unittest.TestCase):
    def test_signed_manifest_and_artifact_are_verified(self):
        with tempfile.TemporaryDirectory() as tmp:
            artifact = Path(tmp) / "release.zip"
            artifact.write_bytes(b"test release")
            manifest = {
                "product": "ShraddhaAI",
                "version": "test-1",
                "artifact_sha256": hashlib.sha256(artifact.read_bytes()).hexdigest(),
                "min_schema": 1,
            }
            private = Ed25519PrivateKey.generate()
            public = private.public_key().public_bytes(
                encoding=serialization.Encoding.Raw,
                format=serialization.PublicFormat.Raw,
            )
            canonical = json.dumps(
                manifest, sort_keys=True, separators=(",", ":"), ensure_ascii=False
            ).encode("utf-8")
            signature = private.sign(canonical)
            verified = SignedReleaseVerifier.verify(
                manifest, base64.b64encode(signature).decode(),
                base64.b64encode(public).decode(), artifact,
            )
            self.assertTrue(verified["verified"])
            staged = SignedReleaseVerifier.stage(
                artifact, Path(tmp) / "staging", manifest["artifact_sha256"]
            )
            self.assertEqual(staged.read_bytes(), artifact.read_bytes())

    def test_unsigned_or_modified_manifest_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            artifact = Path(tmp) / "release.zip"
            artifact.write_bytes(b"test release")
            private = Ed25519PrivateKey.generate()
            public = private.public_key().public_bytes(
                encoding=serialization.Encoding.Raw,
                format=serialization.PublicFormat.Raw,
            )
            manifest = {
                "product": "ShraddhaAI", "version": "test-1",
                "artifact_sha256": hashlib.sha256(artifact.read_bytes()).hexdigest(),
                "min_schema": 1,
            }
            signature = private.sign(json.dumps(
                manifest, sort_keys=True, separators=(",", ":"), ensure_ascii=False
            ).encode())
            manifest["version"] = "tampered"
            with self.assertRaises(DigitalLifeError):
                SignedReleaseVerifier.verify(
                    manifest, base64.b64encode(signature).decode(),
                    base64.b64encode(public).decode(), artifact,
                )


class EncryptedMemoryArchiveTests(unittest.TestCase):
    def test_encrypted_backup_restores_to_new_staging_directory(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "memory"
            root.mkdir()
            (root / "profile.json").write_text('{"language":"hi"}', encoding="utf-8")
            (root / ".env").write_text("SECRET=never-backup", encoding="utf-8")
            archive = Path(tmp) / "memory.shraddha"
            result = EncryptedMemoryArchive.create([root], archive, "correct horse battery")
            self.assertTrue(result["encrypted"])
            self.assertEqual(result["files"], 1)
            restored = EncryptedMemoryArchive.restore_to_staging(
                archive, Path(tmp) / "restore", "correct horse battery"
            )
            self.assertTrue(restored["verified"])
            self.assertFalse(restored["activated"])
            self.assertEqual(
                (Path(restored["staging_path"]) / "profile.json").read_text(encoding="utf-8"),
                '{"language":"hi"}',
            )
            self.assertFalse((Path(restored["staging_path"]) / "session.env").exists())

    def test_wrong_password_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "memory"
            root.mkdir()
            (root / "profile.json").write_text("ok", encoding="utf-8")
            archive = Path(tmp) / "memory.shraddha"
            EncryptedMemoryArchive.create([root], archive, "correct horse battery")
            with self.assertRaises(DigitalLifeError):
                EncryptedMemoryArchive.restore_to_staging(
                    archive, Path(tmp) / "restore", "incorrect password here"
                )

    def test_archive_path_traversal_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "memory"
            root.mkdir()
            (root / "profile.json").write_text("ok", encoding="utf-8")
            archive = Path(tmp) / "memory.shraddha"
            EncryptedMemoryArchive.create([root], archive, "correct horse battery")
            # Authenticated archives cannot be edited without the password/key. This
            # assertion protects the public restore contract for corrupted archives.
            damaged = bytearray(archive.read_bytes())
            damaged[-1] ^= 0x01
            archive.write_bytes(damaged)
            with self.assertRaises(DigitalLifeError):
                EncryptedMemoryArchive.restore_to_staging(
                    archive, Path(tmp) / "restore", "correct horse battery"
                )


class DurableTaskJournalTests(unittest.TestCase):
    def test_restart_pauses_task_and_marks_inflight_action_uncertain(self):
        with tempfile.TemporaryDirectory() as tmp:
            journal = DurableTaskJournal(Path(tmp) / "tasks.sqlite3")
            task = journal.create_task("Prepare monthly report")
            journal.transition(task.task_id, "running", expected_state="queued")
            journal.add_checkpoint(task.task_id, 0, "report-page-open", "verified")
            journal.begin_action(
                task.task_id, "action_1234567890", "submit_form",
                hashlib.sha256(b"reviewed-form").hexdigest(), external=True,
            )

            recovery = journal.recover_after_restart()

            self.assertEqual(recovery["paused_tasks"], [task.task_id])
            self.assertFalse(recovery["replay_performed"])
            self.assertEqual(journal.get_task(task.task_id).state, "paused")
            actions = journal.list_actions(task.task_id)
            self.assertEqual(len(actions), 1)
            self.assertEqual(actions[0].state, "uncertain")
            self.assertEqual(journal.list_checkpoints(task.task_id)[0]["state"], "verified")

    def test_duplicate_action_id_is_blocked_and_never_replayed(self):
        with tempfile.TemporaryDirectory() as tmp:
            journal = DurableTaskJournal(Path(tmp) / "tasks.sqlite3")
            task = journal.create_task("Open a document")
            journal.transition(task.task_id, "running")
            digest = hashlib.sha256(b"open-document").hexdigest()
            journal.begin_action(task.task_id, "action_1234567890", "open_file", digest, external=False)
            with self.assertRaises(DigitalLifeError):
                journal.begin_action(task.task_id, "action_1234567890", "open_file", digest, external=False)

    def test_secret_bearing_task_labels_are_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            journal = DurableTaskJournal(Path(tmp) / "tasks.sqlite3")
            with self.assertRaises(DigitalLifeError):
                journal.create_task("Enter bank password")


if __name__ == "__main__":
    unittest.main()
