import unittest

from pc_companion.command_parser import parse_android_command


class AndroidCommandParserTests(unittest.TestCase):
    def test_basic_commands(self):
        self.assertEqual(parse_android_command("home"), {"kind": "home"})
        self.assertEqual(parse_android_command("scroll down"), {"kind": "scroll", "amount": -5})
        self.assertEqual(parse_android_command("open Settings"), {"kind": "open_app", "appName": "Settings"})
        self.assertEqual(parse_android_command("type नमस्ते"), {"kind": "type", "text": "नमस्ते"})
        self.assertEqual(parse_android_command("read screen"), {"kind": "ocr"})
        self.assertEqual(parse_android_command("read page"), {"kind": "browser_read"})
        self.assertEqual(parse_android_command("वेबपेज पढ़ो"), {"kind": "browser_read"})
        self.assertEqual(parse_android_command("इस पेज से कीमत और तारीख निकालो"), {"kind": "browser_extract", "topics": ["price", "date"]})
        self.assertEqual(parse_android_command("find contact details from page"), {"kind": "browser_extract", "topics": ["contact"]})
        self.assertEqual(parse_android_command("इस पेज का सार बताओ"), {"kind": "browser_extract", "topics": ["summary"]})
        self.assertEqual(parse_android_command("स्क्रीन पढ़ो"), {"kind": "ocr"})
        self.assertEqual(parse_android_command("स्क्रीन पर क्या लिखा है"), {"kind": "ocr"})
        self.assertEqual(parse_android_command("  ＨＯＭＥ  "), {"kind": "home"})
        self.assertEqual(parse_android_command("ho\u200bme"), {"kind": "home"})
        self.assertEqual(parse_android_command("open\u202e Settings"), {"kind": "open_app", "appName": "Settings"})
        self.assertEqual(parse_android_command("click text Save"), {"kind": "click_text", "text": "Save"})
        self.assertEqual(parse_android_command("बटन दबाओ Submit"), {"kind": "click_text", "text": "Submit"})
        self.assertEqual(parse_android_command("press ctrl+l"), {"kind": "key_press", "chord": "ctrl+l"})
        self.assertEqual(parse_android_command("दबाओ Enter"), {"kind": "key_press", "chord": "enter"})
        self.assertEqual(parse_android_command("फाइल खोजो invoice"), {"kind": "find_file", "name": "invoice"})
        self.assertEqual(parse_android_command("list downloads"), {"kind": "list_folder", "folder": "Downloads"})
        self.assertEqual(parse_android_command("डेस्कटॉप की फाइलें दिखाओ"), {"kind": "list_folder", "folder": "Desktop"})
        self.assertEqual(parse_android_command("copy file Downloads/invoice.pdf to Documents/invoice.pdf"), {"kind": "copy_file", "source": "Downloads/invoice.pdf", "destination": "Documents/invoice.pdf"})
        self.assertEqual(parse_android_command('copy file "Downloads/annual report.pdf" to "Documents/annual report.pdf"'), {"kind": "copy_file", "source": "Downloads/annual report.pdf", "destination": "Documents/annual report.pdf"})
        self.assertEqual(parse_android_command("find file 'annual report'"), {"kind": "find_file", "name": "annual report"})
        self.assertEqual(parse_android_command("move file Downloads\\\\invoice.pdf to Documents\\\\invoice.pdf"), {"kind": "move_file", "source": "Downloads\\\\invoice.pdf", "destination": "Documents\\\\invoice.pdf"})

    def test_bounded_multi_step_command_plans(self):
        from pc_companion.command_parser import parse_android_command_plan
        self.assertEqual(
            parse_android_command_plan("open Chrome then press ctrl+l then type example.com"),
            [
                {"kind": "open_app", "appName": "Chrome"},
                {"kind": "key_press", "chord": "ctrl+l"},
                {"kind": "type", "text": "example.com"},
            ],
        )
        self.assertEqual(parse_android_command_plan("होम फिर स्क्रीन पढ़ो"),
                         [{"kind": "home"}, {"kind": "ocr"}])
        with self.assertRaises(ValueError):
            parse_android_command_plan("click text Submit then click text Submit")
        with self.assertRaises(ValueError):
            parse_android_command_plan("home then back then home then back then home then home")
        self.assertEqual(parse_android_command_plan("open Chrome and then press ctrl+l"),
                         [{"kind": "open_app", "appName": "Chrome"}, {"kind": "key_press", "chord": "ctrl+l"}])
        self.assertEqual(parse_android_command_plan("वेब पर खोजो tent house booking फिर read page"), [
            {"kind": "browser_workspace", "url": "https://www.google.com/search?q=tent+house+booking"},
            {"kind": "browser_read"},
        ])
        self.assertEqual(parse_android_command_plan("go to github.com then read page"), [
            {"kind": "browser_workspace", "url": "https://github.com"},
            {"kind": "browser_read"},
        ])
        self.assertEqual(parse_android_command_plan("website kholo https://example.com"), [
            {"kind": "browser_workspace", "url": "https://example.com"},
        ])
        self.assertEqual(
            parse_android_command_plan('fill field "Email address" with "alex@example.com"'),
            [{"kind": "browser_fill", "label": "Email address", "value": "alex@example.com"}],
        )
        self.assertEqual(
            parse_android_command_plan('फ़ील्ड "ईमेल पता" में "alex@example.com" लिखो'),
            [{"kind": "browser_fill", "label": "ईमेल पता", "value": "alex@example.com"}],
        )
        self.assertEqual(
            parse_android_command_plan('go to github.com then fill field "Search" with "booking software"'),
            [
                {"kind": "browser_workspace", "url": "https://github.com"},
                {"kind": "browser_fill", "label": "Search", "value": "booking software"},
            ],
        )
        for command in (
            'fill field "Password" with "example"',
            'fill field "Verification Code" with "123456"',
            'fill field "Email" with "OTP 123456"',
        ):
            with self.subTest(command=command), self.assertRaises(ValueError):
                parse_android_command_plan(command)
        for command in ("go to http://example.com", "go to https://127.0.0.1", "search for OTP 123456", "go to https://example.com/?access_token=secret", "go to https://example.com/?code=secret", "go to https://example.com/#session=secret"):
            with self.subTest(command=command), self.assertRaises(ValueError):
                parse_android_command_plan(command)
        self.assertEqual(parse_android_command_plan("go to desktop after that open Chrome"), [
            {"kind": "home"}, {"kind": "open_app", "appName": "Chrome"}
        ])
        self.assertEqual(parse_android_command_plan("list downloads and then copy file Downloads/invoice.pdf to Documents/invoice.pdf"), [
            {"kind": "list_folder", "folder": "Downloads"},
            {"kind": "copy_file", "source": "Downloads/invoice.pdf", "destination": "Documents/invoice.pdf"},
        ])
    def test_rejects_sensitive_and_unknown(self):
        for command in (
            "type my password 123", "type OTP 123456",
            "type my one time password 123", "type security code 1234",
            "type UPI PIN 1234", "टाइप करो ओटीपी 123456",
            "लिखो सुरक्षा कोड 1234", "लिख दो पासकोड 1234",
            "type o\u200btp 123456", "type o t p 123456",
            "type p a s s w o r d 123", "type U P I PIN 1234",
        ):
            with self.subTest(command=command), self.assertRaises(ValueError):
                parse_android_command(command)
        with self.assertRaises(ValueError):
            parse_android_command("do anything")

    def test_sensitive_guard_does_not_block_ordinary_typing_word(self):
        self.assertEqual(
            parse_android_command("type typing is useful"),
            {"kind": "type", "text": "typing is useful"}
        )

    def test_bounds_and_paths(self):
        with self.assertRaises(ValueError):
            parse_android_command("open C:/Windows")
        with self.assertRaises(ValueError):
            parse_android_command("x" * 501)


class AkkpsCommandTests(unittest.TestCase):
    def test_akkps_commands(self):
        from pc_companion.command_parser import parse_android_command
        self.assertEqual(parse_android_command("open AKKPS")["kind"], "akkps_open")
        self.assertEqual(parse_android_command("open AKKPS Runner")["kind"], "akkps_runner")
        self.assertEqual(parse_android_command("inspect runner")["kind"], "akkps_inspect")
        self.assertEqual(parse_android_command("AKKPS खोलो")["kind"], "akkps_open")
        self.assertEqual(parse_android_command("Runner खोलो")["kind"], "akkps_runner")
        self.assertEqual(parse_android_command("AKKPS जांचो")["kind"], "akkps_inspect")
        self.assertEqual(parse_android_command("open AKKPS Farmers"), {"kind": "akkps_module", "module": "farmers"})
        self.assertEqual(parse_android_command("open AKKPS Plots"), {"kind": "akkps_module", "module": "plots"})
        self.assertEqual(parse_android_command("AKKPS किसान खोलो"), {"kind": "akkps_module", "module": "farmers"})
        self.assertEqual(parse_android_command("open AKKPS AWD Reports"), {"kind": "akkps_module", "module": "awd reports"})
        self.assertEqual(parse_android_command("open AKKPS Profile"), {"kind": "akkps_module", "module": "profile"})
        self.assertEqual(parse_android_command("open AKKPS Data Sync"), {"kind": "akkps_module", "module": "data sync"})


if __name__ == "__main__":
    unittest.main()
