import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from pc_companion.model_library import (
    SCHEMA,
    install_pack,
    list_installed,
    remove_pack,
    runtime_environment,
)


class ModelLibraryTests(unittest.TestCase):
    def _make_pack(self, root: Path, pack_id="hi-asr-test"):
        root.mkdir(parents=True, exist_ok=True)
        model = root / "model.int8.onnx"
        tokens = root / "tokens.txt"
        model.write_bytes(b"onnx model fixture")
        tokens.write_text("token fixture\n", encoding="utf-8")
        manifest = {
            "schema": SCHEMA,
            "id": pack_id,
            "name": "Hindi ASR test pack",
            "task": "asr",
            "language": "hi",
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
            entries = list_installed(library)
            self.assertEqual(len(entries), 1)
            self.assertTrue(entries[0]["verified"])
            environment = runtime_environment(entries[0])
            self.assertEqual(Path(environment["SHRADDHA_ASR_MODEL_HI"]), library / "hi-asr-test" / "model.int8.onnx")
            self.assertEqual(Path(environment["SHRADDHA_ASR_TOKENS_INDIC"]), library / "hi-asr-test" / "tokens.txt")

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

    def test_removal_requires_explicit_confirmation(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            library = base / "library"
            self._make_pack(source)
            install_pack(source, library)
            with self.assertRaises(PermissionError):
                remove_pack("hi-asr-test", library)
            remove_pack("hi-asr-test", library, confirm=True)
            self.assertEqual(list_installed(library), [])


if __name__ == "__main__":
    unittest.main()
