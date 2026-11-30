import unittest

from pc_companion.command_parser import parse_android_command, parse_android_command_plan


class NaturalLanguageCommandRegressionTests(unittest.TestCase):
    def test_hindi_open_and_type_variants(self):
        self.assertEqual(parse_android_command("क्रोम खोलो"), {"kind": "open_app", "appName": "क्रोम"})
        self.assertEqual(parse_android_command("खोलो Settings"), {"kind": "open_app", "appName": "Settings"})
        self.assertEqual(parse_android_command("लिखें नमस्ते"), {"kind": "type", "text": "नमस्ते"})
        self.assertEqual(parse_android_command("टाइप करें hello"), {"kind": "type", "text": "hello"})

    def test_hindi_connectors_and_preserve_and_inside_text(self):
        self.assertEqual(
            parse_android_command_plan("क्रोम खोलो और फिर दबाओ Enter"),
            [{"kind": "open_app", "appName": "क्रोम"}, {"kind": "key_press", "chord": "enter"}]
        )
        self.assertEqual(parse_android_command("लिखो bread and butter"),
                         {"kind": "type", "text": "bread and butter"})

    def test_ambiguous_empty_steps_are_rejected(self):
        with self.assertRaises(ValueError):
            parse_android_command_plan("home फिर फिर back")
