import tempfile
import unittest
import wave
from unittest.mock import patch
from pathlib import Path

from pc_companion.language_runtime import (
    IndicConformerRuntime, LanguageRuntimeError, _read_pcm16_mono,
    require_reference_voice_consent, SUPPORTED_TRANSLATION,
)


class LanguageRuntimeTests(unittest.TestCase):
    def test_pawari_is_not_silently_mapped_to_hindi_or_marathi(self):
        with self.assertRaises(LanguageRuntimeError):
            IndicConformerRuntime("pav")

    def test_unknown_asr_language_fails_before_loading_models(self):
        with self.assertRaises(LanguageRuntimeError):
            IndicConformerRuntime("xx")

    def test_unverified_sanskrit_asr_is_disabled(self):
        with self.assertRaises(LanguageRuntimeError):
            IndicConformerRuntime("sa")

    def test_sanskrit_hindi_marathi_english_translation_routes_are_advertised(self):
        self.assertEqual(SUPPORTED_TRANSLATION["hi"], "hin_Deva")
        self.assertEqual(SUPPORTED_TRANSLATION["mr"], "mar_Deva")
        self.assertEqual(SUPPORTED_TRANSLATION["sa"], "san_Deva")
        self.assertEqual(SUPPORTED_TRANSLATION["en"], "eng_Latn")
        self.assertNotIn("pav", SUPPORTED_TRANSLATION)

    def test_sanskrit_translation_tag_is_supported(self):
        self.assertEqual(SUPPORTED_TRANSLATION["sa"], "san_Deva")

    def test_translation_requires_direction_specific_local_checkpoints(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name in ("en-indic", "indic-en", "indic-indic"):
                (root / name).mkdir()
                (root / name / "config.json").write_text("{}", encoding="utf-8")
            runtime = __import__("pc_companion.language_runtime", fromlist=["IndicTrans2Runtime"]).IndicTrans2Runtime(root)
            self.assertEqual(runtime._checkpoint_dir("en-indic"), root / "en-indic")
            self.assertEqual(runtime._checkpoint_dir("indic-en"), root / "indic-en")
            self.assertEqual(runtime._checkpoint_dir("indic-indic"), root / "indic-indic")

    def test_translation_does_not_guess_missing_direction_model(self):
        with tempfile.TemporaryDirectory() as directory:
            runtime = __import__("pc_companion.language_runtime", fromlist=["IndicTrans2Runtime"]).IndicTrans2Runtime(directory)
            with self.assertRaisesRegex(LanguageRuntimeError, "en-indic"):
                runtime._checkpoint_dir("en-indic")

    def test_translation_normalizes_language_codes_and_same_language_is_identity(self):
        from pc_companion.language_runtime import IndicTrans2Runtime
        runtime = IndicTrans2Runtime()
        self.assertEqual(runtime.translate(" नमस्ते ", " HI ", "hi"), "नमस्ते")

    def test_translation_rejects_nul_and_invalid_language_without_loading_model(self):
        from pc_companion.language_runtime import IndicTrans2Runtime
        runtime = IndicTrans2Runtime()
        with self.assertRaisesRegex(LanguageRuntimeError, "valid characters"):
            runtime.translate("hello\\x00world", "en", "hi")
        with self.assertRaises(LanguageRuntimeError):
            runtime.translate("hello", "unknown", "hi")

    def test_voice_synthesis_requires_explicit_owner_consent(self):
        with self.assertRaises(LanguageRuntimeError):
            require_reference_voice_consent(False)
        self.assertIsNone(require_reference_voice_consent(True))

    def test_pcm16_mono_wav_is_read_at_16khz(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "sample.wav"
            with wave.open(str(path), "wb") as output:
                output.setnchannels(1)
                output.setsampwidth(2)
                output.setframerate(16000)
                output.writeframes(b"\x00\x00" * 320)
            samples, rate = _read_pcm16_mono(path)
            self.assertEqual(rate, 16000)
            self.assertEqual(len(samples), 320)
            self.assertTrue(all(sample == 0.0 for sample in samples))

    def test_wrong_sample_rate_fails_with_actionable_error(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "sample.wav"
            with wave.open(str(path), "wb") as output:
                output.setnchannels(1)
                output.setsampwidth(2)
                output.setframerate(8000)
                output.writeframes(b"\x00\x00" * 160)
            with self.assertRaisesRegex(LanguageRuntimeError, "16 kHz"):
                _read_pcm16_mono(path)


    def test_indicf5_requires_an_explicit_local_checkpoint_directory(self):
        with patch.dict("os.environ", {}, clear=True):
            with self.assertRaisesRegex(LanguageRuntimeError, "SHRADDHA_INDICF5_MODEL_DIR"):
                from pc_companion.language_runtime import IndicF5Runtime
                IndicF5Runtime()
        with tempfile.TemporaryDirectory() as directory:
            with patch.dict("os.environ", {"SHRADDHA_INDICF5_MODEL_DIR": directory}):
                from pc_companion.language_runtime import IndicF5Runtime
                with self.assertRaisesRegex(LanguageRuntimeError, "missing or empty"):
                    IndicF5Runtime()

if __name__ == "__main__":
    unittest.main()
