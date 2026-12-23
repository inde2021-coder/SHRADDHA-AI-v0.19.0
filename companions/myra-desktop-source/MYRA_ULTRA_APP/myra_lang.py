# -*- coding: utf-8 -*-
"""
MYRA languages — user apni language chune, MYRA usi language mein sunegi aur bolegi.

    import myra_lang as L
    L.current()                 # ("hi", "Hindi", "हिन्दी")  ya None (= Auto / Hinglish default)
    L.set_language("Spanish")   # naam, native naam ya code se
    L.prompt_block()            # system prompt ke liye saaf instruction ("" agar Auto)

Gemini Live voice dhai sau se zyada bhashaon ko samajhta hai (bol-chaal ki quality alag-alag hoti hai);
yahan sabse zyada bolne wali duniya ki bhashaon ki lambi list hai. Prefs key: "language".
"""
import re
import myra_prefs as prefs

AUTO = "auto"

# (code, English naam, native naam)
LANGUAGES = [
    # ── Bharat ──
    ("hi", "Hindi", "हिन्दी"), ("pav", "Powari", "पोवारी"), ("en-IN", "English (India)", "English (India)"), ("bn", "Bengali", "বাংলা"),
    ("te", "Telugu", "తెలుగు"), ("mr", "Marathi", "मराठी"), ("ta", "Tamil", "தமிழ்"), ("gu", "Gujarati", "ગુજરાતી"),
    ("kn", "Kannada", "ಕನ್ನಡ"), ("ml", "Malayalam", "മലയാളം"), ("pa", "Punjabi", "ਪੰਜਾਬੀ"), ("or", "Odia", "ଓଡ଼ିଆ"),
    ("as", "Assamese", "অসমীয়া"), ("ur", "Urdu", "اردو"), ("ne", "Nepali", "नेपाली"), ("sa", "Sanskrit", "संस्कृतम्"),
    ("sd", "Sindhi", "سنڌي"), ("ks", "Kashmiri", "کٲشُر"), ("kok", "Konkani", "कोंकणी"), ("mai", "Maithili", "मैथिली"),
    ("doi", "Dogri", "डोगरी"), ("mni", "Manipuri (Meitei)", "ꯃꯤꯇꯩꯂꯣꯟ"), ("brx", "Bodo", "बड़ो"), ("sat", "Santali", "ᱥᱟᱱᱛᱟᱲᱤ"),
    ("bho", "Bhojpuri", "भोजपुरी"), ("raj", "Rajasthani", "राजस्थानी"), ("hne", "Chhattisgarhi", "छत्तीसगढ़ी"),
    ("mag", "Magahi", "मगही"), ("awa", "Awadhi", "अवधी"), ("tcy", "Tulu", "ತುಳು"),
    # ── English & Europe ──
    ("en-US", "English (US)", "English (US)"), ("en-GB", "English (UK)", "English (UK)"), ("en-AU", "English (Australia)", "English (Australia)"),
    ("es", "Spanish", "Español"), ("es-MX", "Spanish (Mexico)", "Español (México)"), ("fr", "French", "Français"),
    ("fr-CA", "French (Canada)", "Français (Canada)"), ("de", "German", "Deutsch"), ("it", "Italian", "Italiano"),
    ("pt-BR", "Portuguese (Brazil)", "Português (Brasil)"), ("pt-PT", "Portuguese (Portugal)", "Português (Portugal)"),
    ("nl", "Dutch", "Nederlands"), ("sv", "Swedish", "Svenska"), ("da", "Danish", "Dansk"), ("no", "Norwegian", "Norsk"),
    ("fi", "Finnish", "Suomi"), ("is", "Icelandic", "Íslenska"), ("ru", "Russian", "Русский"), ("uk", "Ukrainian", "Українська"),
    ("pl", "Polish", "Polski"), ("cs", "Czech", "Čeština"), ("sk", "Slovak", "Slovenčina"), ("hu", "Hungarian", "Magyar"),
    ("ro", "Romanian", "Română"), ("bg", "Bulgarian", "Български"), ("el", "Greek", "Ελληνικά"), ("sr", "Serbian", "Српски"),
    ("hr", "Croatian", "Hrvatski"), ("bs", "Bosnian", "Bosanski"), ("sl", "Slovenian", "Slovenščina"), ("mk", "Macedonian", "Македонски"),
    ("sq", "Albanian", "Shqip"), ("lt", "Lithuanian", "Lietuvių"), ("lv", "Latvian", "Latviešu"), ("et", "Estonian", "Eesti"),
    ("be", "Belarusian", "Беларуская"), ("ca", "Catalan", "Català"), ("eu", "Basque", "Euskara"), ("gl", "Galician", "Galego"),
    ("ga", "Irish", "Gaeilge"), ("cy", "Welsh", "Cymraeg"), ("gd", "Scottish Gaelic", "Gàidhlig"), ("mt", "Maltese", "Malti"),
    ("lb", "Luxembourgish", "Lëtzebuergesch"), ("br", "Breton", "Brezhoneg"), ("la", "Latin", "Latina"), ("eo", "Esperanto", "Esperanto"),
    # ── Asia ──
    ("zh-CN", "Chinese (Mandarin, Simplified)", "简体中文"), ("zh-TW", "Chinese (Traditional)", "繁體中文"), ("yue", "Cantonese", "粵語"),
    ("ja", "Japanese", "日本語"), ("ko", "Korean", "한국어"), ("vi", "Vietnamese", "Tiếng Việt"), ("th", "Thai", "ไทย"),
    ("id", "Indonesian", "Bahasa Indonesia"), ("ms", "Malay", "Bahasa Melayu"), ("fil", "Filipino (Tagalog)", "Filipino"),
    ("my", "Burmese", "မြန်မာ"), ("km", "Khmer", "ខ្មែរ"), ("lo", "Lao", "ລາວ"), ("si", "Sinhala", "සිංහල"),
    ("mn", "Mongolian", "Монгол"), ("bo", "Tibetan", "བོད་སྐད།"), ("ug", "Uyghur", "ئۇيغۇرچە"), ("jv", "Javanese", "Basa Jawa"),
    ("su", "Sundanese", "Basa Sunda"), ("ceb", "Cebuano", "Cebuano"), ("ilo", "Ilocano", "Ilokano"), ("hmn", "Hmong", "Hmoob"),
    # ── Madhya Poorv, Central Asia, Caucasus ──
    ("ar", "Arabic", "العربية"), ("ar-EG", "Arabic (Egypt)", "العربية (مصر)"), ("he", "Hebrew", "עברית"), ("fa", "Persian (Farsi)", "فارسی"),
    ("tr", "Turkish", "Türkçe"), ("ku", "Kurdish", "Kurdî"), ("ps", "Pashto", "پښتو"), ("prs", "Dari", "دری"), ("az", "Azerbaijani", "Azərbaycanca"),
    ("hy", "Armenian", "Հայերեն"), ("ka", "Georgian", "ქართული"), ("kk", "Kazakh", "Қазақша"), ("uz", "Uzbek", "Oʻzbekcha"),
    ("ky", "Kyrgyz", "Кыргызча"), ("tg", "Tajik", "Тоҷикӣ"), ("tk", "Turkmen", "Türkmençe"), ("tt", "Tatar", "Татарча"),
    # ── Africa ──
    ("sw", "Swahili", "Kiswahili"), ("am", "Amharic", "አማርኛ"), ("ha", "Hausa", "Hausa"), ("yo", "Yoruba", "Yorùbá"), ("ig", "Igbo", "Igbo"),
    ("zu", "Zulu", "isiZulu"), ("xh", "Xhosa", "isiXhosa"), ("af", "Afrikaans", "Afrikaans"), ("st", "Sesotho", "Sesotho"),
    ("tn", "Tswana", "Setswana"), ("sn", "Shona", "chiShona"), ("so", "Somali", "Soomaali"), ("rw", "Kinyarwanda", "Ikinyarwanda"),
    ("mg", "Malagasy", "Malagasy"), ("ny", "Chichewa", "Chichewa"), ("wo", "Wolof", "Wolof"), ("ti", "Tigrinya", "ትግርኛ"),
    ("om", "Oromo", "Afaan Oromoo"), ("lg", "Luganda", "Luganda"), ("ln", "Lingala", "Lingála"), ("ff", "Fula", "Fulfulde"),
    ("ber", "Berber (Tamazight)", "ⵜⴰⵎⴰⵣⵉⵖⵜ"),
    # ── Americas & Pacific ──
    ("ht", "Haitian Creole", "Kreyòl ayisyen"), ("qu", "Quechua", "Runasimi"), ("gn", "Guarani", "Avañeʼẽ"), ("ay", "Aymara", "Aymar aru"),
    ("haw", "Hawaiian", "ʻŌlelo Hawaiʻi"), ("mi", "Maori", "Te Reo Māori"), ("sm", "Samoan", "Gagana Samoa"), ("to", "Tongan", "Lea faka-Tonga"),
    ("fj", "Fijian", "Vosa Vakaviti"), ("yi", "Yiddish", "ייִדיש"),
    # ── Mixed ──
    ("hi-Latn", "Hinglish (Hindi + English)", "Hinglish"),
]

_BY_KEY = {}
for _c, _e, _n in LANGUAGES:
    for _k in (_c, _e, _n):
        _BY_KEY.setdefault(re.sub(r"[^\w]+", "", _k.lower()), (_c, _e, _n))
_BY_KEY.update({"hinglish": ("hi-Latn", "Hinglish (Hindi + English)", "Hinglish"), "english": ("en-US", "English (US)", "English (US)"),
                "chinese": ("zh-CN", "Chinese (Mandarin, Simplified)", "简体中文"), "mandarin": ("zh-CN", "Chinese (Mandarin, Simplified)", "简体中文"),
                "portuguese": ("pt-BR", "Portuguese (Brazil)", "Português (Brasil)"), "farsi": ("fa", "Persian (Farsi)", "فارسی"),
                "tagalog": ("fil", "Filipino (Tagalog)", "Filipino"), "punjabi": ("pa", "Punjabi", "ਪੰਜਾਬੀ"),
                "arabic": ("ar", "Arabic", "العربية"), "french": ("fr", "French", "Français")})


def display(item) -> str:
    c, e, n = item
    return e if e == n else f"{e} — {n}"


def find(text):
    """Naam / native naam / code se language dhundo. Nahi mili to None."""
    k = re.sub(r"[^\w]+", "", str(text or "").lower())
    if not k or k in ("auto", "default"):
        return None
    if k in _BY_KEY:
        return _BY_KEY[k]
    for key, v in _BY_KEY.items():                      # "spanish language" / "in japanese" jaise
        if len(key) > 4 and key in k:
            return v
    return None


def current():
    """Chuni hui language (code, English, native) — Auto ho to None."""
    return find(prefs.get("language", AUTO))


def set_language(text):
    """Language save karo. 'auto' se reset. Return: (code, English, native) / None (auto). Galat naam par ValueError."""
    k = str(text or "").strip().lower()
    if k in ("", "auto", "default", "reset"):
        prefs.set_("language", AUTO)
        return None
    it = find(text)
    if not it:
        raise ValueError(f"'{text}' language list mein nahi mili")
    prefs.set_("language", it[0])
    return it


def prompt_block() -> str:
    it = current()
    if not it:
        return (
            "\\n## LANGUAGE AUTO — SAME-LANGUAGE REPLY (highest priority)\\n"
            "- Detect the language of EACH new user message from its actual words, grammar and context; never infer a language from script alone.\\n"
            "- If the message is clearly in one language, answer entirely in that same language. Do not add Hindi, English or Hinglish unless the user used them.\\n"
            "- Mirror code-switching only when the user's own message genuinely mixes languages; preserve the approximate mixture and script. Romanized Hindi is Hinglish, not English.\\n"
            "- If the language is uncertain or a phrase is unfamiliar, preserve it as written and do not silently translate it into Hindi or English. Ask briefly only when language choice materially affects the answer.\\n"
            "- For Powari/Pawari, preserve the speaker's exact locality wording; do not claim standardized grammar, translation or dialect certainty without community-reviewed data.\\n"
            "- For Sanskrit, use forms only when reliable; state uncertainty rather than inventing grammar. Keep names, URLs and code unchanged."
        )
    c, e, n = it
    if c == "hi-Latn":
        return (
            "\\n## LANGUAGE (HIGHEST PRIORITY):\\n"
            "- Reply in natural Hinglish only when the user genuinely uses Hindi-English mixture or Romanized Hindi. Do not force English into a Hindi-only message. Mirror script and mixture."
        )
    if c == "pav":
        return (
            "\\n## LANGUAGE (HIGHEST PRIORITY):\\n"
            "- The user selected Powari/Pawari. Preserve the exact local wording and terms; do not replace it with Hindi or Marathi, invent standardized forms, or claim translation accuracy. Mark uncertainty and request locality clarification only when essential."
        )
    if c == "sa":
        return (
            "\\n## LANGUAGE (HIGHEST PRIORITY):\\n"
            "- Reply in Sanskrit when the requested content can be expressed reliably. Do not invent grammatical forms; state uncertainty plainly. Preserve names, URLs and code."
        )
    return (
        f"\\n## LANGUAGE (HIGHEST PRIORITY):\\n"
        f"- The user selected **{e} ({n})**. Reply only in {e}, using its natural grammar and appropriate script.\\n"
        f"- Understand other languages if needed, but do not switch away from {e} unless the user explicitly changes the preference.\\n"
        f"- Preserve names, app names, URLs and code unchanged."
    )
