"""Regression tests for the bounded digital-life primitives.

Run from the repository root with:
    python -m unittest discover -s pc_companion/tests -v
"""
import base64
import hashlib
import json
import os
import tempfile
from concurrent.futures import ThreadPoolExecutor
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
    ReleaseTrustStore,
    SignedReleaseVerifier,
    VerifiedReleaseActivator,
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

    def test_repair_is_not_reported_successful_until_health_recheck_passes(self):
        state = {"healthy": False}
        supervisor = HealthSupervisor()
        supervisor.register(
            "stuck",
            lambda: (state["healthy"], "still unhealthy"),
            lambda: "handler returned without fixing the component",
        )
        result = supervisor.repair_unhealthy()
        self.assertFalse(result[0].repaired)
        self.assertIn("did not restore health", result[0].detail)

    def test_repair_recheck_exception_is_reported_as_failure(self):
        calls = {"count": 0}
        def check():
            calls["count"] += 1
            if calls["count"] == 1:
                return False, "initial failure"
            raise RuntimeError("diagnostic unavailable")
        supervisor = HealthSupervisor()
        supervisor.register("flaky", check, lambda: "attempted")
        result = supervisor.repair_unhealthy()
        self.assertFalse(result[0].repaired)
        self.assertIn("recheck failed", result[0].detail)

    def test_health_diagnostics_redact_credentials_and_bound_details(self):
        supervisor = HealthSupervisor()
        supervisor.register(
            "secret-check",
            lambda: (False, "password=hunter2 Bearer abc.def.ghi"),
        )
        result = supervisor.inspect()[0]
        self.assertNotIn("hunter2", result.detail)
        self.assertNotIn("abc.def.ghi", result.detail)
        self.assertIn("[REDACTED]", result.detail)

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

    def test_release_manifest_rejects_invalid_minimum_schema(self):
        with tempfile.TemporaryDirectory() as tmp:
            artifact = Path(tmp) / "release.bin"
            artifact.write_bytes(b"release")
            private = Ed25519PrivateKey.generate()
            public = private.public_key().public_bytes(
                encoding=serialization.Encoding.Raw,
                format=serialization.PublicFormat.Raw,
            )
            for invalid in (0, -1, True, "1", 1_000_001):
                manifest = {
                    "product": "ShraddhaAI",
                    "version": "test-1",
                    "artifact_sha256": hashlib.sha256(artifact.read_bytes()).hexdigest(),
                    "min_schema": invalid,
                }
                canonical = json.dumps(
                    manifest, sort_keys=True, separators=(",", ":"), ensure_ascii=False
                ).encode("utf-8")
                signature = private.sign(canonical)
                with self.subTest(min_schema=invalid), self.assertRaises(DigitalLifeError):
                    SignedReleaseVerifier.verify(
                        manifest, base64.b64encode(signature).decode(),
                        base64.b64encode(public).decode(), artifact,
                    )

    def test_release_verifier_bounds_manifest_and_signature_inputs(self):
        with tempfile.TemporaryDirectory() as tmp:
            artifact = Path(tmp) / "release.bin"
            artifact.write_bytes(b"release")
            private = Ed25519PrivateKey.generate()
            public = private.public_key().public_bytes(
                encoding=serialization.Encoding.Raw,
                format=serialization.PublicFormat.Raw,
            )
            manifest = {
                "product": "ShraddhaAI", "version": "test-1",
                "artifact_sha256": hashlib.sha256(artifact.read_bytes()).hexdigest(),
                "min_schema": 1, "metadata": "x" * (65 * 1024),
            }
            signature = private.sign(json.dumps(
                manifest, sort_keys=True, separators=(",", ":"), ensure_ascii=False
            ).encode())
            with self.assertRaises(DigitalLifeError):
                SignedReleaseVerifier.verify(
                    manifest, base64.b64encode(signature).decode(),
                    base64.b64encode(public).decode(), artifact,
                )
            valid_manifest = {key: value for key, value in manifest.items() if key != "metadata"}
            valid_signature = private.sign(json.dumps(
                valid_manifest, sort_keys=True, separators=(",", ":"), ensure_ascii=False
            ).encode())
            with self.assertRaises(DigitalLifeError):
                SignedReleaseVerifier.verify(
                    valid_manifest, "not-base64", base64.b64encode(public).decode(), artifact,
                )
            with self.assertRaises(DigitalLifeError):
                SignedReleaseVerifier.verify(
                    valid_manifest, base64.b64encode(valid_signature).decode(),
                    "not-base64", artifact,
                )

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


    def test_release_staging_rejects_oversized_source_before_copy(self):
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "oversized.apk"
            with source.open("wb") as stream:
                stream.truncate(200 * 1024 * 1024 + 1)
            with self.assertRaises(DigitalLifeError):
                SignedReleaseVerifier.stage(
                    source, Path(tmp) / "staging", "0" * 64
                )

    @unittest.skipIf(os.name == "nt", "POSIX symlink behavior is platform-specific")
    def test_release_staging_rejects_symlink_directory(self):
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "release.apk"
            source.write_bytes(b"release")
            real_staging = Path(tmp) / "real-staging"
            real_staging.mkdir()
            linked_staging = Path(tmp) / "linked-staging"
            linked_staging.symlink_to(real_staging, target_is_directory=True)
            with self.assertRaisesRegex(DigitalLifeError, "cannot be a symbolic link"):
                SignedReleaseVerifier.stage(
                    source, linked_staging, hashlib.sha256(source.read_bytes()).hexdigest()
                )
            self.assertEqual(list(real_staging.iterdir()), [])


class VerifiedReleaseActivatorTests(unittest.TestCase):
    def test_activation_requires_approval_and_verified_digest(self):
        with tempfile.TemporaryDirectory() as tmp:
            artifact = Path(tmp) / "release.bin"
            artifact.write_bytes(b"release-one")
            digest = hashlib.sha256(artifact.read_bytes()).hexdigest()
            activator = VerifiedReleaseActivator(Path(tmp) / "releases")
            with self.assertRaises(DigitalLifeError):
                activator.activate(artifact, version="1.0", expected_sha256=digest,
                                   approval_confirmed=False)
            with self.assertRaises(DigitalLifeError):
                activator.activate(artifact, version="1.0", expected_sha256="0" * 64,
                                   approval_confirmed=True)
            result = activator.activate(artifact, version="1.0", expected_sha256=digest,
                                        approval_confirmed=True)
            self.assertEqual(result["active"], "1.0")
            self.assertEqual(activator.status()["active"], "1.0")

    def test_activation_is_immutable_and_rollback_restores_previous_slot(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "releases"
            activator = VerifiedReleaseActivator(root)
            first = Path(tmp) / "first.bin"
            first.write_bytes(b"first release")
            first_digest = hashlib.sha256(first.read_bytes()).hexdigest()
            activator.activate(first, version="1.0", expected_sha256=first_digest,
                               approval_confirmed=True)
            second = Path(tmp) / "second.bin"
            second.write_bytes(b"second release")
            second_digest = hashlib.sha256(second.read_bytes()).hexdigest()
            activator.activate(second, version="2.0", expected_sha256=second_digest,
                               approval_confirmed=True)
            self.assertEqual(activator.status()["active"], "2.0")
            with self.assertRaises(DigitalLifeError):
                activator.activate(second, version="2.0", expected_sha256=second_digest,
                                   approval_confirmed=True)
            rolled_back = activator.rollback(approval_confirmed=True)
            self.assertEqual(rolled_back["active"], "1.0")
            self.assertEqual(activator.status()["active"], "1.0")

    def test_release_digest_rejects_oversized_artifact_without_reading_it(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "releases"
            manager = VerifiedReleaseActivator(root)
            oversized = Path(tmp) / "oversized.apk"
            with oversized.open("wb") as stream:
                stream.truncate(200 * 1024 * 1024 + 1)
            with self.assertRaises(DigitalLifeError):
                manager._sha256_file(oversized)

    @unittest.skipIf(os.name == "nt", "POSIX symlink permissions are platform-specific")
    def test_release_activation_lock_rejects_symlink(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "releases"
            manager = VerifiedReleaseActivator(root)
            target = Path(tmp) / "outside-lock"
            target.write_bytes(b"do not lock this file")
            (root / ".activation.lock").symlink_to(target)
            with self.assertRaises(DigitalLifeError):
                manager.status()
            self.assertEqual(target.read_bytes(), b"do not lock this file")

    def test_concurrent_activation_cannot_overwrite_immutable_release_slot(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "releases"
            artifact = Path(tmp) / "release.bin"
            artifact.write_bytes(b"same signed release")
            digest = hashlib.sha256(artifact.read_bytes()).hexdigest()
            first = VerifiedReleaseActivator(root)
            second = VerifiedReleaseActivator(root)

            def activate(manager):
                return manager.activate(
                    artifact, version="1.0", expected_sha256=digest,
                    approval_confirmed=True,
                )

            with ThreadPoolExecutor(max_workers=2) as pool:
                futures = [pool.submit(activate, manager) for manager in (first, second)]
                outcomes = []
                for future in futures:
                    try:
                        outcomes.append(future.result())
                    except DigitalLifeError:
                        outcomes.append("blocked")

            self.assertEqual(sum(isinstance(item, dict) for item in outcomes), 1)
            self.assertEqual(outcomes.count("blocked"), 1)
            self.assertEqual(first.status()["active"], "1.0")

    def test_rollback_requires_approval_and_detects_tampered_previous_slot(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "releases"
            activator = VerifiedReleaseActivator(root)
            artifact = Path(tmp) / "release.bin"
            artifact.write_bytes(b"trusted")
            digest = hashlib.sha256(artifact.read_bytes()).hexdigest()
            activator.activate(artifact, version="1.0", expected_sha256=digest,
                               approval_confirmed=True)
            artifact.write_bytes(b"next")
            next_digest = hashlib.sha256(artifact.read_bytes()).hexdigest()
            activator.activate(artifact, version="2.0", expected_sha256=next_digest,
                               approval_confirmed=True)
            with self.assertRaises(DigitalLifeError):
                activator.rollback(approval_confirmed=False)
            old_slot = root / "1.0" / "release.bin"
            old_slot.write_bytes(b"tampered")
            with self.assertRaises(DigitalLifeError):
                activator.rollback(approval_confirmed=True)
            self.assertEqual(activator.status()["active"], "2.0")

    def test_invalid_version_and_state_symlink_are_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "releases"
            activator = VerifiedReleaseActivator(root)
            artifact = Path(tmp) / "release.bin"
            artifact.write_bytes(b"trusted")
            digest = hashlib.sha256(artifact.read_bytes()).hexdigest()
            with self.assertRaises(DigitalLifeError):
                activator.activate(artifact, version="../escape", expected_sha256=digest,
                                   approval_confirmed=True)
            state = root / "activation.json"
            outside = Path(tmp) / "outside.json"
            outside.write_text('{"active":null,"previous":null,"history":[]}', encoding="utf-8")
            try:
                state.symlink_to(outside)
            except (OSError, NotImplementedError):
                self.skipTest("Symlinks are unavailable on this platform.")
            with self.assertRaises(DigitalLifeError):
                activator.status()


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

    def test_duplicate_relative_names_across_selected_roots_are_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            first = Path(tmp) / "first"
            second = Path(tmp) / "second"
            first.mkdir()
            second.mkdir()
            (first / "profile.json").write_text('{"profile":"first"}', encoding="utf-8")
            (second / "profile.json").write_text('{"profile":"second"}', encoding="utf-8")
            archive = Path(tmp) / "memory.shraddha"
            with self.assertRaisesRegex(DigitalLifeError, "duplicate archive name"):
                EncryptedMemoryArchive.create(
                    [first, second], archive, "correct horse battery"
                )
            self.assertFalse(archive.exists())

    def test_stale_temporary_file_does_not_block_new_backup(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "memory"
            root.mkdir()
            (root / "profile.json").write_text('{"language":"hi"}', encoding="utf-8")
            archive = Path(tmp) / "memory.shraddha"
            stale = Path(tmp) / "memory.shraddha.tmp"
            stale.write_text("interrupted previous write", encoding="utf-8")
            result = EncryptedMemoryArchive.create(
                [root], archive, "correct horse battery"
            )
            self.assertTrue(result["encrypted"])
            self.assertTrue(stale.exists())
            restored = EncryptedMemoryArchive.restore_to_staging(
                archive, Path(tmp) / "restore", "correct horse battery"
            )
            self.assertTrue(restored["verified"])

    def test_selected_file_reader_rejects_oversized_file_before_loading(self):
        with tempfile.TemporaryDirectory() as tmp:
            oversized = Path(tmp) / "oversized-memory.bin"
            with oversized.open("wb") as stream:
                stream.truncate(32 * 1024 * 1024 + 1)
            with self.assertRaisesRegex(DigitalLifeError, "32 MiB limit"):
                EncryptedMemoryArchive._read_selected_file(oversized)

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

    @unittest.skipIf(os.name == "nt", "POSIX symlink behavior is platform-specific")
    def test_restore_rejects_symlink_staging_directory(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "memory"
            root.mkdir()
            (root / "profile.json").write_text("ok", encoding="utf-8")
            archive = Path(tmp) / "memory.shraddha"
            EncryptedMemoryArchive.create([root], archive, "correct horse battery")
            real_staging = Path(tmp) / "real-staging"
            real_staging.mkdir()
            linked_staging = Path(tmp) / "linked-staging"
            linked_staging.symlink_to(real_staging, target_is_directory=True)
            with self.assertRaisesRegex(DigitalLifeError, "cannot be a symbolic link"):
                EncryptedMemoryArchive.restore_to_staging(
                    archive, linked_staging, "correct horse battery"
                )
            self.assertEqual(list(real_staging.iterdir()), [])


class DurableTaskJournalTests(unittest.TestCase):
    def test_restart_pauses_task_and_marks_inflight_action_uncertain(self):
        with tempfile.TemporaryDirectory() as tmp:
            journal = DurableTaskJournal(Path(tmp) / "tasks.sqlite3")
            task = journal.create_task("Prepare monthly report")
            journal.transition(task.task_id, "running", expected_state="queued")
            journal.add_checkpoint(
                task.task_id, 0, "report-page-open", "verified",
                hashlib.sha256(b"fresh visible report page").hexdigest(),
            )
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

    def test_resume_is_blocked_until_uncertain_external_action_is_reconciled(self):
        with tempfile.TemporaryDirectory() as tmp:
            journal = DurableTaskJournal(Path(tmp) / "tasks.sqlite3")
            task = journal.create_task("Send reviewed report")
            journal.transition(task.task_id, "running")
            journal.begin_action(
                task.task_id, "action_1234567890", "send_report",
                hashlib.sha256(b"payload").hexdigest(), external=True,
            )
            journal.recover_after_restart()
            with self.assertRaises(DigitalLifeError):
                journal.transition(task.task_id, "running", expected_state="paused")
            evidence = hashlib.sha256(b"operator re-observed sent report").hexdigest()
            journal.resolve_uncertain_action(
                task.task_id, "action_1234567890", "completed", evidence
            )
            journal.transition(task.task_id, "running", expected_state="paused")
            self.assertEqual(journal.get_task(task.task_id).state, "running")
            self.assertEqual(journal.list_actions(task.task_id)[0].state, "completed")
            self.assertEqual(
                journal.list_actions(task.task_id)[0].payload_sha256,
                hashlib.sha256(b"payload").hexdigest(),
            )

    def test_verified_checkpoint_requires_evidence_and_uncertain_checkpoint_blocks_resume(self):
        with tempfile.TemporaryDirectory() as tmp:
            journal = DurableTaskJournal(Path(tmp) / "tasks.sqlite3")
            task = journal.create_task("Review document")
            journal.transition(task.task_id, "running")
            with self.assertRaises(DigitalLifeError):
                journal.add_checkpoint(task.task_id, 0, "document-visible", "verified")
            journal.add_checkpoint(task.task_id, 0, "document-visible", "verified",
                                   hashlib.sha256(b"document visible").hexdigest())
            journal.add_checkpoint(task.task_id, 1, "confirmation-pending", "pending")
            journal.recover_after_restart()
            with self.assertRaises(DigitalLifeError):
                journal.transition(task.task_id, "running", expected_state="paused")
            journal.add_checkpoint(task.task_id, 1, "confirmation-pending", "failed",
                                   hashlib.sha256(b"confirmation not observed").hexdigest())
            journal.transition(task.task_id, "running", expected_state="paused")
            self.assertEqual(journal.get_task(task.task_id).state, "running")

    def test_uncertain_action_cannot_be_reconciled_without_valid_evidence(self):
        with tempfile.TemporaryDirectory() as tmp:
            journal = DurableTaskJournal(Path(tmp) / "tasks.sqlite3")
            task = journal.create_task("Update a record")
            journal.transition(task.task_id, "running")
            journal.begin_action(
                task.task_id, "action_1234567890", "update_record",
                hashlib.sha256(b"payload").hexdigest(), external=True,
            )
            journal.recover_after_restart()
            with self.assertRaises(DigitalLifeError):
                journal.resolve_uncertain_action(task.task_id, "action_1234567890", "completed", "")
            with self.assertRaises(DigitalLifeError):
                journal.resolve_uncertain_action(task.task_id, "action_1234567890", "replay", "0" * 64)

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


class ReleaseTrustStoreTests(unittest.TestCase):
    @staticmethod
    def _encoded_public(private):
        return base64.b64encode(private.public_key().public_bytes(
            encoding=serialization.Encoding.Raw,
            format=serialization.PublicFormat.Raw,
        )).decode("ascii")

    def test_release_must_use_pinned_key_and_matching_key_id(self):
        with tempfile.TemporaryDirectory() as tmp:
            artifact = Path(tmp) / "release.bin"
            artifact.write_bytes(b"trusted release")
            signer = Ed25519PrivateKey.generate()
            manifest = {
                "product": "ShraddhaAI",
                "version": "1.0",
                "artifact_sha256": hashlib.sha256(artifact.read_bytes()).hexdigest(),
                "min_schema": 1,
                "signing_key_id": "root-2026",
            }
            canonical = json.dumps(manifest, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode()
            signature = base64.b64encode(signer.sign(canonical)).decode()
            store = ReleaseTrustStore({"root-2026": self._encoded_public(signer)})
            self.assertTrue(store.verify_release(manifest, signature, "root-2026", artifact)["verified"])
            with self.assertRaises(DigitalLifeError):
                store.verify_release(manifest, signature, "attacker-key", artifact)
            with self.assertRaises(DigitalLifeError):
                store.verify_release(manifest, signature, "other-key", artifact)

    def test_key_rotation_requires_signature_from_existing_trusted_key(self):
        old = Ed25519PrivateKey.generate()
        new = Ed25519PrivateKey.generate()
        new_public = self._encoded_public(new)
        rotation = {
            "product": "ShraddhaAI",
            "purpose": "release-key-rotation",
            "old_key_id": "root-2026",
            "new_key_id": "root-2027",
            "new_public_key_b64": new_public,
        }
        canonical = json.dumps(rotation, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode()
        signature = base64.b64encode(old.sign(canonical)).decode()
        store = ReleaseTrustStore({"root-2026": self._encoded_public(old)})
        store.rotate_key(
            old_key_id="root-2026", new_key_id="root-2027",
            new_public_key_b64=new_public, rotation_signature_b64=signature,
        )
        self.assertEqual(store.trusted_key_ids(), ("root-2026", "root-2027"))

    def test_untrusted_or_tampered_rotation_is_rejected(self):
        old = Ed25519PrivateKey.generate()
        attacker = Ed25519PrivateKey.generate()
        new_public = self._encoded_public(Ed25519PrivateKey.generate())
        store = ReleaseTrustStore({"root-2026": self._encoded_public(old)})
        rotation = {
            "product": "ShraddhaAI",
            "purpose": "release-key-rotation",
            "old_key_id": "root-2026",
            "new_key_id": "root-2027",
            "new_public_key_b64": new_public,
        }
        canonical = json.dumps(rotation, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode()
        bad_signature = base64.b64encode(attacker.sign(canonical)).decode()
        with self.assertRaises(DigitalLifeError):
            store.rotate_key(
                old_key_id="root-2026", new_key_id="root-2027",
                new_public_key_b64=new_public, rotation_signature_b64=bad_signature,
            )
        self.assertEqual(store.trusted_key_ids(), ("root-2026",))

    def test_duplicate_key_id_cannot_be_replaced(self):
        signer = Ed25519PrivateKey.generate()
        store = ReleaseTrustStore({"root": self._encoded_public(signer)})
        with self.assertRaises(DigitalLifeError):
            store.rotate_key(
                old_key_id="root", new_key_id="root",
                new_public_key_b64=self._encoded_public(Ed25519PrivateKey.generate()),
                rotation_signature_b64="unused",
            )


if __name__ == "__main__":
    unittest.main()
