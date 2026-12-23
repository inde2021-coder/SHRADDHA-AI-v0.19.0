import hashlib
import json
import os
import tempfile
import zipfile
import unittest
from unittest.mock import patch
from pathlib import Path

from pc_companion.model_library import (
    SCHEMA,
    install_pack,
    list_installed,
    remove_pack,
    runtime_environment,
    apply_runtime_environment,
    deactivate_pack_runtime,
    export_pack,
    install_pack_archive,
    public_status_snapshot,
)


class ModelLibraryTests(unittest.TestCase):
    def _make_pack(self, root: Path, pack_id="hi-asr-test", language="hi"):
        root.mkdir(parents=True, exist_ok=True)
        model = root / "model.int8.onnx"
        tokens = root / "tokens.txt"
        model.write_bytes(b"onnx model fixture")
        tokens.write_text("token fixture\n", encoding="utf-8")
        manifest = {
            "schema": SCHEMA,
            "id": pack_id,
            "name": f"{language.upper()} ASR test pack",
            "task": "asr",
            "language": language,
            "engine": "sherpa-onnx-nemo-ctc",
            "version": "test-1",
            "license": "MIT",
            "source_url": "https://example.org/model-release",
            "files": {
                "model.int8.onnx": hashlib.sha256(model.read_bytes()).hexdigest(),
                "tokens.txt": hashlib.sha256(tokens.read_bytes()).hexdigest(),
            },
        }
        (root / "shraddha-model-pack.json").write_text(json.dumps(manifest), encoding="utf-8")
        return manifest

    def test_import_list_and_runtime_environment(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            library = base / "library"
            self._make_pack(source)
            installed = install_pack(source, library)
            self.assertTrue(installed["verified"])
            self.assertIn("file_digests", installed)
            self.assertEqual(installed["file_digests"]["model.int8.onnx"], hashlib.sha256((library / "hi-asr-test" / "model.int8.onnx").read_bytes()).hexdigest())
            entries = list_installed(library)
            self.assertEqual(len(entries), 1)
            self.assertTrue(entries[0]["verified"])
            environment = runtime_environment(entries[0], library_root=library)
            self.assertEqual(Path(environment["SHRADDHA_ASR_MODEL_HI"]), library / "hi-asr-test" / "model.int8.onnx")
            self.assertEqual(Path(environment["SHRADDHA_ASR_TOKENS_INDIC"]), library / "hi-asr-test" / "tokens.txt")

    def test_public_status_snapshot_is_bounded_and_does_not_expose_local_paths(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            library = base / "library"
            self._make_pack(source)
            install_pack(source, library)
            snapshot = public_status_snapshot(library)
            self.assertEqual(snapshot["schema"], "shraddha-library-status/v1")
            self.assertEqual(snapshot["totalInstalled"], 1)
            self.assertFalse(snapshot["truncated"])
            self.assertEqual(len(snapshot["packs"]), 1)
            pack = snapshot["packs"][0]
            self.assertEqual(pack["id"], "hi-asr-test")
            self.assertTrue(pack["verified"])
            self.assertEqual(pack["status"], "verified")
            self.assertNotIn("path", pack)
            self.assertNotIn("file_digests", pack)
            self.assertNotIn(str(library), json.dumps(snapshot))

    def test_public_status_snapshot_reports_integrity_failure_without_paths(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            library = base / "library"
            self._make_pack(source)
            install_pack(source, library)
            (library / "hi-asr-test" / "tokens.txt").write_text("tampered", encoding="utf-8")
            snapshot = public_status_snapshot(library)
            self.assertFalse(snapshot["packs"][0]["verified"])
            self.assertEqual(snapshot["packs"][0]["status"], "integrity_failed")

    def test_public_status_snapshot_rejects_unbounded_limits(self):
        with self.assertRaisesRegex(ValueError, "between 1 and 64"):
            public_status_snapshot("/unused", limit=65)

    def test_import_never_overwrites_existing_pack_id(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            library = base / "library"
            self._make_pack(source)
            install_pack(source, library)
            with self.assertRaises(FileExistsError):
                install_pack(source, library)

    def test_modified_installed_file_is_reported_invalid(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            library = base / "library"
            self._make_pack(source)
            install_pack(source, library)
            (library / "hi-asr-test" / "tokens.txt").write_text("tampered", encoding="utf-8")
            entries = list_installed(library)
            self.assertFalse(entries[0]["verified"])
            self.assertIn("SHA-256", entries[0]["error"])

    def test_path_traversal_is_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            manifest = self._make_pack(source)
            manifest["files"]["../outside.txt"] = "a" * 64
            (source / "shraddha-model-pack.json").write_text(json.dumps(manifest), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "relative file path"):
                install_pack(source, base / "library")

    def test_undeclared_file_is_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            self._make_pack(source)
            (source / "unlisted.txt").write_text("not declared", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "Undeclared file"):
                install_pack(source, base / "library")

    def test_indictrans_pack_requires_a_supported_direction(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            manifest = self._make_pack(source)
            manifest["task"] = "translation"
            manifest["engine"] = "indictrans2"
            manifest["direction"] = "unknown"
            (source / "shraddha-model-pack.json").write_text(json.dumps(manifest), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "direction"):
                install_pack(source, base / "library")


    def test_english_asr_pack_has_runtime_route(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            library = base / "library"
            self._make_pack(source, pack_id="en-asr-test", language="en")
            install_pack(source, library)
            pack = list_installed(library)[0]
            environment = runtime_environment(pack, library_root=library)
            self.assertEqual(
                Path(environment["SHRADDHA_ASR_MODEL_EN"]),
                library / "en-asr-test" / "model.int8.onnx",
            )
            self.assertEqual(
                Path(environment["SHRADDHA_ASR_TOKENS_EN"]),
                library / "en-asr-test" / "tokens.txt",
            )

    def test_sanskrit_asr_pack_is_stored_but_not_activated_on_pc(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            library = base / "library"
            self._make_pack(source, pack_id="sa-asr-test", language="sa")
            install_pack(source, library)
            pack = list_installed(library)[0]
            with self.assertRaisesRegex(ValueError, "no active PC runtime adapter"):
                runtime_environment(pack, library_root=library)



    def test_translation_packs_route_each_direction_to_its_own_runtime_key(self):
        expected_keys = {
            "en-indic": "SHRADDHA_TRANSLATION_EN_INDIC_MODEL_DIR",
            "indic-en": "SHRADDHA_TRANSLATION_INDIC_EN_MODEL_DIR",
            "indic-indic": "SHRADDHA_TRANSLATION_INDIC_INDIC_MODEL_DIR",
        }
        for direction, expected_key in expected_keys.items():
            with self.subTest(direction=direction), tempfile.TemporaryDirectory() as temp:
                base = Path(temp)
                source = base / "source"
                library = base / "library"
                manifest = self._make_pack(source, pack_id="translation-test")
                manifest.update(task="translation", engine="indictrans2", direction=direction)
                (source / "shraddha-model-pack.json").write_text(json.dumps(manifest), encoding="utf-8")
                install_pack(source, library)
                pack = list_installed(library)[0]
                environment = runtime_environment(pack, library_root=library)
                self.assertEqual(set(environment), {expected_key})
                self.assertEqual(Path(environment[expected_key]), library / "translation-test")


    def test_runtime_activation_rejects_pack_outside_trusted_library_root(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            outside = base / "outside"
            library = base / "library"
            self._make_pack(outside)
            pack = install_pack(outside, library)
            pack["path"] = str(outside)
            with self.assertRaisesRegex(ValueError, "trusted Library root"):
                runtime_environment(pack, library_root=library)


    def test_activation_preserves_other_languages_and_translation_directions(self):
        environment = {
            "SHRADDHA_TRANSLATION_INDIC_EN_MODEL_DIR": "/models/indic-en",
            "SHRADDHA_ASR_MODEL_HI": "/models/hindi/model.onnx",
            "SHRADDHA_INDICF5_MODEL_DIR": "/models/tts",
        }
        active = {"SHRADDHA_TRANSLATION_EN_INDIC_MODEL_DIR": "/models/en-indic"}
        apply_runtime_environment(active, environment)
        self.assertEqual(environment["SHRADDHA_TRANSLATION_INDIC_EN_MODEL_DIR"], "/models/indic-en")
        self.assertEqual(environment["SHRADDHA_TRANSLATION_EN_INDIC_MODEL_DIR"], "/models/en-indic")
        self.assertEqual(environment["SHRADDHA_ASR_MODEL_HI"], "/models/hindi/model.onnx")
        self.assertEqual(environment["SHRADDHA_INDICF5_MODEL_DIR"], "/models/tts")

    def test_activation_replaces_only_the_exact_language_route(self):
        environment = {
            "SHRADDHA_ASR_MODEL_HI": "/models/old-hindi/model.onnx",
            "SHRADDHA_ASR_MODEL_MR": "/models/marathi/model.onnx",
        }
        apply_runtime_environment({"SHRADDHA_ASR_MODEL_HI": "/models/new-hindi/model.onnx"}, environment)
        self.assertEqual(environment["SHRADDHA_ASR_MODEL_HI"], "/models/new-hindi/model.onnx")
        self.assertEqual(environment["SHRADDHA_ASR_MODEL_MR"], "/models/marathi/model.onnx")

    def test_activation_rejects_unmanaged_environment_keys(self):
        with self.assertRaisesRegex(ValueError, "unsupported key"):
            apply_runtime_environment({"PATH": "/tmp/untrusted"})


    def test_removing_activated_pack_clears_only_its_runtime_route(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            library = base / "library"
            self._make_pack(source)
            install_pack(source, library)
            pack = list_installed(library)[0]
            active = runtime_environment(pack, library_root=library)
            environment = dict(active)
            environment["SHRADDHA_ASR_MODEL_EN"] = "/models/other/model.onnx"
            deactivate_pack_runtime(library / "hi-asr-test", environment)
            self.assertNotIn("SHRADDHA_ASR_MODEL_HI", environment)
            self.assertEqual(environment["SHRADDHA_ASR_MODEL_EN"], "/models/other/model.onnx")


    def test_removal_requires_explicit_confirmation(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            library = base / "library"
            self._make_pack(source)
            install_pack(source, library)
            with self.assertRaises(PermissionError):
                remove_pack("hi-asr-test", library)
            active_model = str(library / "hi-asr-test" / "model.int8.onnx")
            with patch.dict(os.environ, {"SHRADDHA_ASR_MODEL_HI": active_model}):
                remove_pack("hi-asr-test", library, confirm=True)
                self.assertNotIn("SHRADDHA_ASR_MODEL_HI", os.environ)
            self.assertEqual(list_installed(library), [])


    def test_portable_archive_round_trip_preserves_verified_pack(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            library_a = base / "library-a"
            library_b = base / "library-b"
            archive = base / "transfer.zip"
            self._make_pack(source)
            install_pack(source, library_a)
            export_pack("hi-asr-test", archive, library_a)
            imported = install_pack_archive(archive, library_b)
            self.assertTrue(imported["verified"])
            self.assertEqual(imported["id"], "hi-asr-test")
            self.assertEqual(
                (library_a / "hi-asr-test" / "model.int8.onnx").read_bytes(),
                (library_b / "hi-asr-test" / "model.int8.onnx").read_bytes(),
            )

    def test_portable_archive_rejects_traversal_before_install(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            archive = base / "malicious.zip"
            library = base / "library"
            with zipfile.ZipFile(archive, "w") as output:
                output.writestr("../outside.txt", "not allowed")
            with self.assertRaisesRegex(ValueError, "invalid relative file path"):
                install_pack_archive(archive, library)
            self.assertFalse((base / "outside.txt").exists())

    def test_export_requires_a_verified_installed_pack(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            library = base / "library"
            archive = base / "transfer.zip"
            self._make_pack(source)
            install_pack(source, library)
            (library / "hi-asr-test" / "tokens.txt").write_text("tampered", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "SHA-256 verification failed"):
                export_pack("hi-asr-test", archive, library)
            self.assertFalse(archive.exists())


if __name__ == "__main__":
    unittest.main()
