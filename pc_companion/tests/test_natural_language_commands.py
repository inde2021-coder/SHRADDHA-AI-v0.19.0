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


    def test_natural_website_navigation_expands_to_allowlisted_steps(self):
        self.assertEqual(
            parse_android_command_plan("इस वेबसाइट पर जाओ https://example.com/help"),
            [
                {"kind": "key_press", "chord": "ctrl+l"},
                {"kind": "type", "text": "https://example.com/help"},
                {"kind": "key_press", "chord": "enter"},
            ]
        )
        self.assertEqual(
            parse_android_command_plan("visit example.com"),
            [
                {"kind": "key_press", "chord": "ctrl+l"},
                {"kind": "type", "text": "https://example.com"},
                {"kind": "key_press", "chord": "enter"},
            ]
        )

    def test_browser_navigation_can_follow_app_launch_in_one_workflow(self):
        self.assertEqual(
            parse_android_command_plan("open Chrome then visit example.com"),
            [
                {"kind": "open_app", "appName": "Chrome"},
                {"kind": "key_press", "chord": "ctrl+l"},
                {"kind": "type", "text": "https://example.com"},
                {"kind": "key_press", "chord": "enter"},
            ]
        )

    def test_website_navigation_rejects_insecure_and_private_destinations(self):
        for command in (
            "visit http://example.com",
            "visit https://127.0.0.1",
            "visit https://user:secret@example.com",
            "visit https://192.168.1.1",
        ):
            with self.subTest(command=command):
                with self.assertRaises(ValueError):
                    parse_android_command_plan(command)

    def test_ambiguous_empty_steps_are_rejected(self):
        with self.assertRaises(ValueError):
            parse_android_command_plan("home फिर फिर back")
