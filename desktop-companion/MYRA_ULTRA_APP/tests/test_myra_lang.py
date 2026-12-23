import unittest
from unittest.mock import patch

import myra_lang


class MyraLanguagePromptTests(unittest.TestCase):
    def test_auto_mode_enforces_same_language_for_each_turn(self):
        with patch.object(myra_lang.prefs, "get", return_value="auto"):
            prompt = myra_lang.prompt_block()
        self.assertIn("Detect the language of EACH new user message", prompt)
        self.assertIn("answer entirely in that same language", prompt)
        self.assertIn("Mirror code-switching only", prompt)
        self.assertIn("preserve the speaker's exact locality wording", prompt)

    def test_powari_is_selectable_but_not_claimed_as_validated(self):
        with patch.object(myra_lang.prefs, "get", return_value="pav"):
            selected = myra_lang.current()
            prompt = myra_lang.prompt_block()
        self.assertEqual(selected[0], "pav")
        self.assertIn("do not replace it with Hindi or Marathi", prompt)
        self.assertIn("community-reviewed data", prompt)

    def test_hinglish_selection_does_not_force_english_into_hindi_only_turns(self):
        with patch.object(myra_lang.prefs, "get", return_value="hi-Latn"):
            prompt = myra_lang.prompt_block()
        self.assertIn("Do not force English into a Hindi-only message", prompt)

    def test_sanskrit_selection_requires_reliable_grammar(self):
        with patch.object(myra_lang.prefs, "get", return_value="sa"):
            prompt = myra_lang.prompt_block()
        self.assertIn("Do not invent grammatical forms", prompt)


if __name__ == "__main__":
    unittest.main()
