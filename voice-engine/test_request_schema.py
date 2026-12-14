import unittest

from pydantic import ValidationError

from request_schema import SpeechRequest


class SpeechRequestSchemaTests(unittest.TestCase):
    def test_requires_an_explicit_language(self):
        with self.assertRaises(ValidationError):
            SpeechRequest(text="hello")

    def test_accepts_only_configured_hindi_and_english_models(self):
        self.assertEqual(SpeechRequest(text="नमस्ते", language="hi").language, "hi")
        self.assertEqual(SpeechRequest(text="hello", language="en").language, "en")
        for language in ("mr", "sa", "pwr", "unknown", ""):
            with self.subTest(language=language):
                with self.assertRaises(ValidationError):
                    SpeechRequest(text="hello", language=language)

    def test_bounds_and_normalizes_text_and_preserves_audio_contract(self):
        with self.assertRaises(ValidationError):
            SpeechRequest(text="x" * 6001, language="en")
        with self.assertRaises(ValidationError):
            SpeechRequest(text="   ", language="en")
        request = SpeechRequest(text=" hello ", language="en")
        self.assertEqual(request.text, "hello")
        self.assertEqual(request.format, "pcm_s16le")
        self.assertEqual(request.sample_rate, 24000)
        self.assertEqual(request.channels, 1)


if __name__ == "__main__":
    unittest.main()
