import tempfile
import unittest
import wave
from unittest.mock import patch
from pathlib import Path

from pc_companion.language_runtime import (
    IndicConformerRuntime, LanguageRuntimeError, _read_pcm16_mono,
    require_reference_voice_consent, SUPPORTED_TRANSLATION, _atomic_write_wav,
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

    def test_auto_source_detection_requires_clear_language_evidence(self):
        from pc_companion.language_runtime import detect_language
        self.assertEqual(detect_language("mujhe madad chahiye"), "hinglish")
        self.assertEqual(detect_language("mala pani pahije"), "mr")
        self.assertEqual(detect_language("mala pani pahije nahi"), "mr")
        self.assertEqual(detect_language("hello please help me"), "en")
        self.assertEqual(detect_language("अहम् विद्यालयं गच्छामि"), "sa")
        self.assertEqual(detect_language("नमस्ते"), "hi")
        self.assertEqual(detect_language("नमस्ते hello"), "hinglish")
        self.assertEqual(detect_language("मुझे please help"), "hinglish")
        self.assertEqual(detect_language("मला please help"), None)
        self.assertEqual(detect_language("unfamiliar roman words"), None)
        self.assertEqual(detect_language("पावरी अज्ञात वाक्य"), None)
        self.assertEqual(detect_language("नमस्ते, मुझे मदद चाहिए"), "hi")
        self.assertEqual(detect_language("मला मदत पाहिजे"), "mr")
        self.assertEqual(detect_language("hello bhai please help"), "hinglish")
        # Android/PC parity vectors: uncommon but configured markers and NFC.
        self.assertEqual(detect_language("theek ho mujhe batao"), "hinglish")
        self.assertEqual(detect_language("tumhe kya chahiye"), "hinglish")
        self.assertEqual(detect_language("आहेत आणि मला"), "mr")
        self.assertEqual(detect_language("भवति गच्छामि"), "sa")
        self.assertEqual(detect_language("नमस्ते hello"), "hinglish")
        self.assertEqual(detect_language("मला please help"), None)
        self.assertEqual(detect_language(""), None)
        self.assertEqual(detect_language("hello " * 1001), None)
        # Match Android: unsupported scripts keep the whole turn unresolved, even if an English token is present.
        self.assertEqual(detect_language("こんにちは hello"), None)
        self.assertEqual(detect_language("مرحبا please help"), None)
        self.assertEqual(detect_language("hello नमस्ते привет"), None)
        self.assertEqual(detect_language("નમસ્તે તમે કેમ છો"), None)
        self.assertEqual(detect_language("ਸਤ ਸ੍ਰੀ ਅਕਾਲ"), None)
        self.assertEqual(detect_language("வணக்கம் எப்படி இருக்கிறீர்கள்"), None)
        self.assertEqual(detect_language("నమస్కారం మీరు ఎలా ఉన్నారు"), None)
        self.assertEqual(detect_language("hola gracias por favor"), None)
        self.assertEqual(detect_language("bonjour merci vous"), None)
        self.assertEqual(detect_language("hallo danke bitte"), None)
        self.assertEqual(detect_language("मला पाणी पाहिजे नाही"), "mr")
        self.assertEqual(detect_language("तुम्ही कुठे आहात"), "mr")
        self.assertEqual(detect_language("तत् अस्ति"), "sa")
        self.assertEqual(detect_language("मी सोताहा टिकट आनुन"), None)
        self.assertEqual(detect_language("नमस्ते hello"), "hinglish")

    def test_language_aliases_and_same_language_reply_policy(self):
        from pc_companion.language_runtime import (
            normalize_language, resolve_reply_language, same_language_reply_instruction
        )
        self.assertEqual(normalize_language("mr-Deva-IN"), "mr")
        self.assertEqual(normalize_language("hi_Latn_IN"), "hi")
        self.assertEqual(normalize_language("en-AU"), "en")
        self.assertEqual(normalize_language("hin"), "hi")
        self.assertEqual(normalize_language("san"), "sa")
        self.assertEqual(normalize_language("hindi+english"), "hinglish")
        self.assertEqual(normalize_language("Powari"), "pav")
        self.assertEqual(normalize_language("pwr"), "pav")
        self.assertIsNone(normalize_language("xx-ZZ"))
        self.assertEqual(resolve_reply_language("नमस्ते", "auto"), "hi")
        self.assertEqual(resolve_reply_language("मला मदत पाहिजे", "auto"), "mr")
        self.assertEqual(resolve_reply_language("hello please help", "auto"), "en")
        self.assertEqual(resolve_reply_language("अहम् विद्यालयं गच्छामि", "auto"), "sa")
        self.assertEqual(resolve_reply_language("मुझे please help", "auto"), "hinglish")
        self.assertIn("Reply in Marathi", same_language_reply_instruction("hello", "mr"))
        self.assertIn("Reply in Sanskrit", same_language_reply_instruction("hello", "sa"))
        self.assertIn("Preserve the user's Powari wording", same_language_reply_instruction("माझे शब्द", "pav"))
        self.assertIn("do not guess a single language", same_language_reply_instruction("unclear words", "auto"))

    def test_same_language_policy_adapter_preserves_existing_provider_instructions(self):
        from pc_companion.language_runtime import apply_same_language_reply_policy
        original = [
            {"role": "system", "content": "Follow safety policy."},
            {"role": "developer", "content": "Be concise."},
            {"role": "user", "content": "मला मदत पाहिजे"},
        ]
        result = apply_same_language_reply_policy(original, "मला मदत पाहिजे")
        self.assertEqual(result[0], original[0])
        self.assertEqual(result[1], original[1])
        self.assertIn("Reply in Marathi", result[2]["content"])
        self.assertEqual(result[3], original[2])
        self.assertEqual(len(original), 3)

    def test_same_language_policy_adapter_rejects_invalid_provider_messages(self):
        from pc_companion.language_runtime import apply_same_language_reply_policy
        with self.assertRaises(ValueError):
            apply_same_language_reply_policy([{"role": "tool", "content": "bad"}], "hello")
        with self.assertRaises(ValueError):
            apply_same_language_reply_policy([{"role": "user", "content": 42}], "hello")
        with self.assertRaises(ValueError):
            apply_same_language_reply_policy([], "")

    def test_pawari_translation_is_explicitly_unavailable(self):
        from pc_companion.language_runtime import IndicTrans2Runtime
        with self.assertRaisesRegex(LanguageRuntimeError, "Pawari remains disabled"):
            IndicTrans2Runtime().translate("माझे शब्द", "pav", "hi")

    def test_translation_auto_source_fails_closed_for_mixed_or_unknown_text(self):
        from pc_companion.language_runtime import IndicTrans2Runtime
        runtime = IndicTrans2Runtime()
        with self.assertRaisesRegex(LanguageRuntimeError, "mixed, ambiguous"):
            runtime.translate("नमस्ते hello", "auto", "en")
        with self.assertRaisesRegex(LanguageRuntimeError, "mixed, ambiguous"):
            runtime.translate("hello bhai please help", "auto", "mr")
        with self.assertRaisesRegex(LanguageRuntimeError, "mixed, ambiguous"):
            runtime.translate("mujhe madad chahiye", "auto", "en")
        with self.assertRaisesRegex(LanguageRuntimeError, "mixed, ambiguous"):
            runtime.translate("unfamiliar roman words", "auto", "hi")


    def test_translation_requires_direction_specific_local_checkpoints(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name in ("en-indic", "indic-en", "indic-indic"):
                (root / name).mkdir()
                (root / name / "config.json").write_text("{}", encoding="utf-8")
                (root / name / "model.safetensors").write_bytes(b"safe-weights")
            runtime = __import__("pc_companion.language_runtime", fromlist=["IndicTrans2Runtime"]).IndicTrans2Runtime(root)
            self.assertEqual(runtime._checkpoint_dir("en-indic"), (root / "en-indic").resolve())
            self.assertEqual(runtime._checkpoint_dir("indic-en"), (root / "indic-en").resolve())
            self.assertEqual(runtime._checkpoint_dir("indic-indic"), (root / "indic-indic").resolve())

    def test_indictrans2_loads_only_local_safe_weights_and_switches_model_to_eval(self):
        import sys
        from types import ModuleType
        from unittest.mock import MagicMock, patch
        from pc_companion.language_runtime import IndicTrans2Runtime

        with tempfile.TemporaryDirectory() as directory:
            checkpoint = Path(directory) / "en-indic"
            checkpoint.mkdir()
            (checkpoint / "config.json").write_text("{}", encoding="utf-8")
            (checkpoint / "model.safetensors").write_bytes(b"safe-weights")
            torch = MagicMock()
            torch.cuda.is_available.return_value = False
            model = MagicMock()
            model.to.return_value = model
            auto_model = MagicMock()
            auto_model.from_pretrained.return_value = model
            auto_tokenizer = MagicMock()
            toolkit = ModuleType("IndicTransToolkit")
            toolkit.IndicProcessor = MagicMock()
            transformers = ModuleType("transformers")
            transformers.AutoModelForSeq2SeqLM = auto_model
            transformers.AutoTokenizer = auto_tokenizer
            modules = {
                "torch": torch,
                "transformers": transformers,
                "IndicTransToolkit": toolkit,
            }
            runtime = IndicTrans2Runtime(directory)
            with patch.dict(sys.modules, modules):
                runtime._load_direction("en-indic")
            auto_tokenizer.from_pretrained.assert_called_once_with(
                str(checkpoint.resolve()), local_files_only=True
            )
            auto_model.from_pretrained.assert_called_once_with(
                str(checkpoint.resolve()), local_files_only=True, use_safetensors=True
            )
            model.eval.assert_called_once_with()
            self.assertEqual(runtime._loaded_key, f"en-indic:{checkpoint.resolve()}")

    def test_translation_does_not_guess_missing_direction_model(self):
        from pc_companion.language_runtime import IndicTrans2Runtime
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            runtime = IndicTrans2Runtime(root)
            with self.assertRaisesRegex(LanguageRuntimeError, "en-indic"):
                runtime._checkpoint_dir("en-indic")
            checkpoint = root / "en-indic"
            checkpoint.mkdir()
            (checkpoint / "config.json").write_text("{}", encoding="utf-8")
            with self.assertRaisesRegex(LanguageRuntimeError, "safetensors"):
                runtime._checkpoint_dir("en-indic")

    def test_translation_rejects_symlinked_checkpoint_directory(self):
        import os
        from pc_companion.language_runtime import IndicTrans2Runtime
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            actual = root / "actual"
            actual.mkdir()
            (actual / "config.json").write_text("{}", encoding="utf-8")
            (actual / "model.safetensors").write_bytes(b"safe-weights")
            link = root / "en-indic"
            try:
                os.symlink(actual, link, target_is_directory=True)
            except (OSError, NotImplementedError):
                self.skipTest("Directory symlinks are unavailable on this platform.")
            runtime = IndicTrans2Runtime(root)
            with self.assertRaisesRegex(LanguageRuntimeError, "symbolic link"):
                runtime._checkpoint_dir("en-indic")

    def test_translation_rejects_symlinked_nested_tokenizer_assets(self):
        import os
        from pc_companion.language_runtime import IndicTrans2Runtime
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            checkpoint = root / "en-indic"
            tokenizer = checkpoint / "tokenizer"
            tokenizer.mkdir(parents=True)
            (checkpoint / "config.json").write_text("{}", encoding="utf-8")
            (checkpoint / "model.safetensors").write_bytes(b"safe-weights")
            external = root / "external-tokenizer.json"
            external.write_text("{}", encoding="utf-8")
            try:
                os.symlink(external, tokenizer / "tokenizer.json")
            except (OSError, NotImplementedError):
                self.skipTest("File symlinks are unavailable on this platform.")
            runtime = IndicTrans2Runtime(root)
            with self.assertRaisesRegex(LanguageRuntimeError, "symbolic links"):
                runtime._checkpoint_dir("en-indic")

    def test_translation_normalizes_language_codes_and_same_language_is_identity(self):
        from pc_companion.language_runtime import IndicTrans2Runtime
        runtime = IndicTrans2Runtime()
        self.assertEqual(runtime.translate(" नमस्ते ", " HI ", "hi"), "नमस्ते")

    def test_translation_rejects_nul_and_invalid_language_without_loading_model(self):
        from pc_companion.language_runtime import IndicTrans2Runtime
        runtime = IndicTrans2Runtime()
        with self.assertRaisesRegex(LanguageRuntimeError, "valid characters"):
            runtime.translate("hello\x00world", "en", "hi")
        with self.assertRaises(LanguageRuntimeError):
            runtime.translate("hello", "unknown", "hi")

    def test_atomic_wav_write_preserves_existing_output_when_writer_fails(self):
        from types import SimpleNamespace
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / "voice.wav"
            target.write_bytes(b"previous-valid-output")
            def fail_write(path, audio, samplerate):
                Path(path).write_bytes(b"partial")
                raise OSError("simulated disk failure")
            writer = SimpleNamespace(write=fail_write)
            with self.assertRaisesRegex(OSError, "simulated disk failure"):
                _atomic_write_wav(writer, target, b"audio")
            self.assertEqual(target.read_bytes(), b"previous-valid-output")
            self.assertEqual(list(Path(directory).glob(".voice.*.wav")), [])

    def test_atomic_wav_write_publishes_only_complete_file(self):
        from types import SimpleNamespace
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / "voice.wav"
            def write_complete(path, audio, samplerate):
                Path(path).write_bytes(b"RIFF" + b"x" * 64)
            writer = SimpleNamespace(write=write_complete)
            result = _atomic_write_wav(writer, target, b"audio")
            self.assertEqual(result, target)
            self.assertGreater(target.stat().st_size, 44)
            self.assertEqual(list(Path(directory).glob(".voice.*.wav")), [])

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
            self.assertEqual(samples.typecode, "f")
            self.assertTrue(all(sample == 0.0 for sample in samples))

    def test_stereo_pcm_is_downmixed_to_packed_float32_mono(self):
        import array
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "stereo.wav"
            frames = array.array("h", [32767, -32768, 16384, 16384])
            with wave.open(str(path), "wb") as output:
                output.setnchannels(2)
                output.setsampwidth(2)
                output.setframerate(16000)
                output.writeframes(frames.tobytes())
            samples, rate = _read_pcm16_mono(path)
            self.assertEqual(rate, 16000)
            self.assertEqual(samples.typecode, "f")
            self.assertEqual(len(samples), 2)
            self.assertAlmostEqual(samples[0], -1.0 / 65536.0, places=6)
            self.assertAlmostEqual(samples[1], 0.5, places=6)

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


    def test_asr_model_file_rejects_symbolic_link_before_resolving(self):
        import os
        from pc_companion.language_runtime import _required_file
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            actual = root / "actual-model.onnx"
            actual.write_bytes(b"model")
            link = root / "linked-model.onnx"
            try:
                os.symlink(actual, link)
            except (OSError, NotImplementedError):
                self.skipTest("File symlinks are unavailable on this platform.")
            with patch.dict("os.environ", {"SHRADDHA_ASR_MODEL_HI": str(link)}):
                with self.assertRaisesRegex(LanguageRuntimeError, "symbolic link"):
                    _required_file("SHRADDHA_ASR_MODEL_HI")

    def test_indicf5_rejects_symlinked_model_directory(self):
        import os
        from pc_companion.language_runtime import IndicF5Runtime
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            actual = root / "actual-model"
            actual.mkdir()
            (actual / "config.json").write_text("{}", encoding="utf-8")
            link = root / "linked-model"
            try:
                os.symlink(actual, link, target_is_directory=True)
            except (OSError, NotImplementedError):
                self.skipTest("Directory symlinks are unavailable on this platform.")
            with patch.dict("os.environ", {"SHRADDHA_INDICF5_MODEL_DIR": str(link)}):
                with self.assertRaisesRegex(LanguageRuntimeError, "symbolic link"):
                    IndicF5Runtime()

    def test_indicf5_rejects_nested_model_asset_symlinks(self):
        import os
        from pc_companion.language_runtime import IndicF5Runtime
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            model = root / "model"
            model.mkdir()
            external = root / "external-config.json"
            external.write_text("{}", encoding="utf-8")
            try:
                os.symlink(external, model / "config.json")
            except (OSError, NotImplementedError):
                self.skipTest("File symlinks are unavailable on this platform.")
            with patch.dict("os.environ", {"SHRADDHA_INDICF5_MODEL_DIR": str(model)}):
                with self.assertRaisesRegex(LanguageRuntimeError, "symbolic links"):
                    IndicF5Runtime()

    def test_pc_language_aliases_match_android_web_locale_aliases(self):
        from pc_companion.language_runtime import normalize_language
        cases = {
            "hi": "hi", "hin": "hi", "Hindi": "hi", "hi_IN": "hi", "hi-Latn-IN": "hi",
            "en": "en", "eng": "en", "English": "en", "en-US": "en", "en-AU": "en",
            "mr": "mr", "mar": "mr", "mr_MH": "mr",
            "sa": "sa", "san": "sa", "Sanskrit": "sa",
            "hindi-english": "hinglish", "hindi+english": "hinglish",
            "Powari": "pav", "Pawari": "pav",
        }
        for raw, expected in cases.items():
            with self.subTest(raw=raw):
                self.assertEqual(normalize_language(raw), expected)
        self.assertIsNone(normalize_language("xx-unknown"))

    def test_invalid_explicit_pc_language_preference_does_not_fall_back_to_detection(self):
        from pc_companion.language_runtime import resolve_reply_language
        self.assertIsNone(resolve_reply_language("hello please help", "xx"))
        self.assertIsNone(resolve_reply_language("mala madat pahije", "unsupported"))
        self.assertEqual(resolve_reply_language("hello please help", "auto"), "en")
        self.assertEqual(resolve_reply_language("hello please help", "mr-IN"), "mr")

    def test_pc_conformance_vectors_match_android_web_auto_detection_contract(self):
        from pc_companion.language_runtime import detect_language
        vectors = [
            ("मुझे मदद चाहिए", "hi"),
            ("मला मदत पाहिजे", "mr"),
            ("अहम् विद्यालयं गच्छामि", "sa"),
            ("hello please help", "en"),
            ("mujhe madad chahiye", "hinglish"),
            ("नमस्ते hello", "hinglish"),
            ("मुझे please help", "hinglish"),
            ("मला please help", None),
            ("hello bhai please help", "hinglish"),
            ("mala hello", None),
            ("अस्पष्ट देवनागरी पाठ", None),
            ("मोर घर", None),
            ("पावरी अज्ञात वाक्य", None),
        ]
        for text, expected in vectors:
            with self.subTest(text=text):
                self.assertEqual(detect_language(text), expected)

    def test_explicit_pc_reply_preference_overrides_detected_source(self):
        from pc_companion.language_runtime import resolve_reply_language
        self.assertEqual(resolve_reply_language("hello please help", "mr-IN"), "mr")
        self.assertEqual(resolve_reply_language("मुझे मदद चाहिए", "en-US"), "en")
        self.assertEqual(resolve_reply_language("hello", "hindi-english"), "hinglish")

    def test_pc_same_language_reply_policy_preserves_language_and_mixture(self):
        from pc_companion.language_runtime import same_language_reply_instruction, resolve_reply_language
        self.assertIn("Hindi", same_language_reply_instruction("मुझे मदद चाहिए"))
        self.assertIn("Hinglish", same_language_reply_instruction("mujhe madad chahiye"))
        self.assertIn("English", same_language_reply_instruction("hello please help"))
        self.assertIn("Marathi", same_language_reply_instruction("मला मदत पाहिजे"))
        self.assertIn("Sanskrit", same_language_reply_instruction("अहम् विद्यालयं गच्छामि"))
        self.assertIn("Hinglish", same_language_reply_instruction("hello", "hindi-english"))
        self.assertIn("Hinglish", same_language_reply_instruction("मुझे please help"))
        self.assertIn("Powari", same_language_reply_instruction("मोर घर", "pav"))
        self.assertIn("uncertain", same_language_reply_instruction("unfamiliar words only"))
        self.assertEqual(resolve_reply_language("नमस्ते hello"), "hinglish")
        self.assertEqual(resolve_reply_language("मुझे please help"), "hinglish")
        self.assertEqual(resolve_reply_language("hello bhai please help"), "hinglish")
        self.assertEqual(resolve_reply_language("मला मदत पाहिजे"), "mr")
        self.assertEqual(resolve_reply_language("अहम् विद्यालयं गच्छामि"), "sa")


if __name__ == "__main__":
    unittest.main()
