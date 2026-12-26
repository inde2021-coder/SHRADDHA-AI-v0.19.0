"""Small allow-listed text command parser for PC-to-Android control."""
import re
import unicodedata
import ipaddress
import urllib.parse


# Remote typing must never be used to enter authentication or payment secrets.
# Include common Hindi spellings and English transliterations used in voice commands.
_SENSITIVE_INPUT = re.compile(
    r"(?i)(?:"
    r"\b(?:pass(?:word|code)?|pass\s*word|otp|one[- ]?time\s*(?:password|code|pin)?|"
    r"verification\s*code|security\s*code|secret\s*key|recovery\s*(?:phrase|code)|"
    r"cvv|cvc|bank\s*pin|upi\s*pin|pin)\b"
    r"|पासवर्ड|पासकोड|ओटीपी|ओ टी पी|वन टाइम पासवर्ड|सत्यापन कोड|सुरक्षा कोड|"
    r"गुप्त कुंजी|रिकवरी वाक्यांश|रिकवरी कोड|सीवीवी|यूपीआई पिन|बैंक पिन|पिन"
    r")"
)


_SENSITIVE_COMPACT = re.compile(
    r"(?i)(?:password|passcode|one_time_password|onetimepassword|otp|"
    r"verificationcode|securitycode|secretkey|recoveryphrase|recoverycode|"
    r"upi_pin|upipin|bank_pin|bankpin|cvv|cvc)"
)


def _contains_sensitive_input(value):
    # Drop invisible format controls (zero-width and bidi characters) before
    # applying the secret guard; NFKC alone does not remove these characters.
    visible = "".join(
        char for char in unicodedata.normalize("NFKC", value)
        if unicodedata.category(char) != "Cf"
    )
    if _SENSITIVE_INPUT.search(visible):
        return True
    # Catch common voice/transcription spacing such as "o t p" and
    # "p a s s w o r d" without treating ordinary words like "typing" as PINs.
    compact = re.sub(r"[^a-z0-9]+", "", visible.casefold())
    if _SENSITIVE_COMPACT.search(compact):
        return True
    tokens = re.findall(r"[a-z]+|[0-9]+", visible.casefold())
    return any(
        "".join(tokens[index:index + count]) in {"pin", "upipin", "bankpin"}
        for index in range(len(tokens))
        for count in (1, 2, 3, 4)
    )


def _normalise_command(raw):
    # Remove invisible formatting controls (including bidi overrides and zero-width
    # separators) before token matching so they cannot split allow-listed commands.
    visible = "".join(
        char for char in str(raw)
        if unicodedata.category(char) != "Cf"
    )
    normalized = unicodedata.normalize("NFKC", visible)
    # Reject non-whitespace control characters instead of passing them to UI actions.
    if any(unicodedata.category(char) == "Cc" and not char.isspace() for char in normalized):
        raise ValueError("Command contains unsupported control characters.")
    return " ".join(normalized.strip().split())


def _website_navigation_steps(command):
    """Expand natural website-navigation and web-search phrases into safe keystrokes."""
    search = re.match(r"^(?:search(?: the web)? for|google|वेब पर खोजो|गूगल पर खोजो|खोजो|ढूंढो)\s+(.+)$", command, re.I)
    if search:
        query = search.group(1).strip()
        if not query or len(query) > 300 or _contains_sensitive_input(query):
            raise ValueError("Search text is empty, too long, or contains sensitive information.")
        url = "https://www.google.com/search?q=" + urllib.parse.quote_plus(query)
        return [{"kind": "browser_workspace", "url": url}]
    match = re.match(
        r"^(?:go to|visit|open website|open url|website kholo|वेबसाइट खोलो|इस वेबसाइट पर जाओ|ब्राउज़र में खोलो|browser me kholo|browser mein kholo)\s+(.+)$",
        command, re.I
    )
    if not match:
        return None
    candidate = match.group(1).strip().rstrip(".,;")
    if len(candidate) > 500 or any(ch.isspace() for ch in candidate):
        raise ValueError("Website address must be one complete URL.")
    if "://" not in candidate:
        candidate = "https://" + candidate
    try:
        parsed = urllib.parse.urlsplit(candidate)
        host = parsed.hostname
        if (parsed.scheme != "https" or not host or parsed.username or parsed.password or
                parsed.port not in (None, 443) or parsed.fragment and len(parsed.fragment) > 200):
            raise ValueError
        # Block loopback, private, link-local, and reserved literal IP destinations.
        try:
            address = ipaddress.ip_address(host)
        except ValueError:
            address = None
        if address is not None and not address.is_global:
            raise ValueError
        if not re.fullmatch(r"[A-Za-z0-9.-]+", host) or host.startswith(".") or host.endswith(".") or ".." in host:
            raise ValueError
    except ValueError:
        raise ValueError("Only a valid public HTTPS website address can be opened.")
    sensitive_query_keys = {
        "token", "access_token", "refresh_token", "id_token", "api_key", "apikey",
        "client_secret", "secret", "password", "passcode", "otp", "code", "auth",
        "authorization", "session", "sessionid", "signature", "sig"
    }
    if any(key.casefold() in sensitive_query_keys
           for key, _value in urllib.parse.parse_qsl(parsed.query, keep_blank_values=True) +
           urllib.parse.parse_qsl(parsed.fragment, keep_blank_values=True)):
        raise ValueError("Website address contains a credential or session parameter; open the site without it and sign in manually.")
    if _contains_sensitive_input(parsed.query) or _contains_sensitive_input(parsed.fragment):
        raise ValueError("Website address appears to contain sensitive credentials.")
    safe_url = urllib.parse.urlunsplit(parsed)
    if _contains_sensitive_input(safe_url):
        raise ValueError("Website address appears to contain sensitive credentials.")
    return [{"kind": "browser_workspace", "url": safe_url}]


def _browser_fill_step(command):
    """Parse explicit exact-label browser field entry without submitting a form."""
    match = re.match(
        r"^(?:fill|enter|type|write)\s+(?:the\s+)?field\s+(.+?)\s+(?:with|as)\s+(.+)$",
        command, re.I
    )
    if not match:
        match = re.match(
            r"^(?:फ़ील्ड|फील्ड)\s+(.+?)\s+में\s+(.+?)\s+(?:लिखो|भरो)$",
            command, re.I
        )
    if not match:
        return None

    def unquote(value):
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in {'"', "'"}:
            return value[1:-1].strip()
        return value

    label, value = unquote(match.group(1)), unquote(match.group(2))
    sensitive_label = re.compile(
        r"(?i)\b(password|passcode|otp|code|secret|token|authorization|payment|card|cvv|pin|captcha|bank)\b|पासवर्ड|ओटीपी|कैप्चा|भुगतान|पिन"
    )
    if not label or len(label) > 100 or sensitive_label.search(label) or _contains_sensitive_input(label):
        raise ValueError("Sensitive or ambiguous browser field labels cannot be filled.")
    if not value or len(value) > 2000 or _contains_sensitive_input(value):
        raise ValueError("Browser field text is empty, too long, or contains sensitive information.")
    return {"kind": "browser_fill", "label": label, "value": value}


def parse_android_command_plan(raw, max_steps=5):
    """Parse a bounded sequence of allow-listed Android actions."""
    command = _normalise_command(raw)
    if not command:
        raise ValueError("Type a command first.")
    if len(command) > 1200:
        raise ValueError("Workflow command is too long.")
    parts = re.split(r"\s*(?:\band\s+then\b|\bthen\b|\bafter that\b|\bnext\b|\band\s+(?=(?:open|launch|press|press key|type|click|click text|click button|read|scroll|go to|visit|home|back|find (?:a )?file|search for file|copy(?: file)?|move(?: file)?|list|show|फ़ाइल ढूंढो|फाइल खोजो|फाइल कॉपी करो|फ़ाइल कॉपी करो|फाइल स्थानांतरित करो|फ़ाइल स्थानांतरित करो|फाइल ले जाओ|डाउनलोड्स|डाउनलोड|डॉक्यूमेंट्स|दस्तावेज़|डेस्कटॉप|खोलो|खोल|दबाओ|कुंजी दबाओ|लिखो|लिखें|टाइप करो|बटन दबाओ|स्क्रीन|ऊपर|नीचे))|;|फिर|उसके बाद|और फिर|इसके बाद|इसके बाद में|फिर से)\s*", command, flags=re.I)
    if len(parts) < 2:
        fill_step = _browser_fill_step(command)
        if fill_step is not None:
            return [fill_step]
        website_steps = _website_navigation_steps(command)
        return website_steps if website_steps is not None else [parse_android_command(command)]
    if len(parts) > max_steps or any(not part.strip() for part in parts):
        raise ValueError(f"A workflow must contain 2-{max_steps} clear steps.")
    actions = []
    for part in parts:
        segment = part.strip()
        fill_step = _browser_fill_step(segment)
        desktop_aliases = {"go to desktop", "show desktop", "डेस्कटॉप दिखाओ", "डेस्कटॉप पर जाओ", "home", "होम", "home screen"}
        website_steps = None if segment.casefold() in desktop_aliases else _website_navigation_steps(segment)
        if fill_step is not None:
            actions.append(fill_step)
        elif website_steps is not None:
            actions.extend(website_steps)
        else:
            actions.append(parse_android_command(segment))
        if len(actions) > max_steps:
            raise ValueError(f"A workflow must contain 2-{max_steps} clear steps.")
    replay_sensitive = [
        repr(sorted(action.items()))
        for action in actions
        if action.get("kind") in {"type", "click_text"}
    ]
    if len(replay_sensitive) != len(set(replay_sensitive)):
        raise ValueError("A repeated typing or click action was blocked to prevent duplicate side effects.")
    return actions

def _clean_file_path(value):
    """Remove one matching pair of surrounding quotes without altering path text."""
    value = value.strip()
    if len(value) >= 2 and value[0] == value[-1] and value[0] in {'"', "'"}:
        value = value[1:-1].strip()
    return value


def parse_android_command(raw):
    command = _normalise_command(raw)
    if not command:
        raise ValueError("Type a command first.")
    if len(command) > 500:
        raise ValueError("Command is too long.")
    lower = command.casefold()
    akkps_modules = {
        "open akkps farmers": "farmers", "open akkps farmer": "farmers",
        "open akkps plots": "plots", "open akkps plot": "plots",
        "open akkps awd reports": "awd reports", "open akkps profile": "profile",
        "open akkps data sync": "data sync", "akkps किसान खोलो": "farmers",
        "akkps प्लॉट खोलो": "plots", "akkps एडब्ल्यूडी रिपोर्ट खोलो": "awd reports",
    }
    if lower in akkps_modules:
        return {"kind": "akkps_module", "module": akkps_modules[lower]}
    if lower in {"open akkps", "open terramark", "akkps खोलो", "टेरामार्क खोलो"}:
        return {"kind": "akkps_open"}
    if lower in {"open akkps runner", "akkps runner खोलो", "runner खोलो"}:
        return {"kind": "akkps_runner"}
    if lower in {"inspect akkps", "inspect runner", "akkps जांचो", "runner जांचो"}:
        return {"kind": "akkps_inspect"}
    if lower in {"home", "होम", "home screen", "go to desktop", "show desktop", "डेस्कटॉप दिखाओ", "डेस्कटॉप पर जाओ"}:
        return {"kind": "home"}
    if lower in {"back", "go back", "वापस", "पीछे जाओ"}:
        return {"kind": "back"}
    if lower in {"scroll up", "ऊपर scroll", "ऊपर स्क्रॉल"}:
        return {"kind": "scroll", "amount": 5}
    if lower in {"scroll down", "नीचे scroll", "नीचे स्क्रॉल"}:
        return {"kind": "scroll", "amount": -5}
    match = re.match(r"^(?:find (?:a )?file|search for file|file ढूंढो|फ़ाइल ढूंढो|फाइल खोजो|फ़ाइल खोजो)\s+(.+)$", command, re.I)
    if match:
        name = _clean_file_path(match.group(1))
        if not name or len(name) > 120 or _contains_sensitive_input(name):
            raise ValueError("File search name is invalid or sensitive.")
        return {"kind": "find_file", "name": name}
    match = re.match(r"^(?:copy file|copy|फाइल कॉपी करो|फ़ाइल कॉपी करो)\s+(.+?)\s+(?:to|में|से)\s+(.+)$", command, re.I)
    if match:
        source, destination = _clean_file_path(match.group(1)), _clean_file_path(match.group(2))
        if not source or not destination:
            raise ValueError("Both source and destination paths are required.")
        return {"kind": "copy_file", "source": source, "destination": destination}
    match = re.match(r"^(?:move file|move|फाइल स्थानांतरित करो|फ़ाइल स्थानांतरित करो|फाइल ले जाओ)\s+(.+?)\s+(?:to|में|से)\s+(.+)$", command, re.I)
    if match:
        source, destination = _clean_file_path(match.group(1)), _clean_file_path(match.group(2))
        if not source or not destination:
            raise ValueError("Both source and destination paths are required.")
        return {"kind": "move_file", "source": source, "destination": destination}
    match = re.match(r"^(?:list|show) (?:files in )?(downloads|documents|desktop)$", command, re.I)
    if not match:
        match = re.match(r"^(downloads|documents|desktop|डाउनलोड्स|डाउनलोड|डॉक्यूमेंट्स|दस्तावेज़|डेस्कटॉप) (?:दिखाओ|की फाइलें दिखाओ|की files दिखाओ)$", command, re.I)
    if match:
        folder_name = match.group(1).casefold()
        folder = "Downloads" if folder_name in {"downloads", "डाउनलोड्स", "डाउनलोड"} else "Documents" if folder_name in {"documents", "डॉक्यूमेंट्स", "दस्तावेज़"} else "Desktop"
        return {"kind": "list_folder", "folder": folder}
    match = re.match(r"^(?:open|launch|खोलो|खोल|चालू करो|शुरू करो)\s+(.+)$", command, re.I)
    if not match:
        match = re.match(r"^(.+?)\s+(?:खोलो|खोल दें|खोल दो|चालू करो)$", command, re.I)
    if match:
        name = match.group(1).strip()
        if len(name) > 80 or any(ch in name for ch in "\\\\/:") or ".." in name:
            raise ValueError("App name is invalid.")
        return {"kind": "open_app", "appName": name}
    match = re.match(r"^(?:press|press key|दबाओ|कुंजी दबाओ)\s+(ctrl\+l|ctrl\+f|ctrl\+s|ctrl\+a|ctrl\+c|ctrl\+v|ctrl\+x|ctrl\+z|alt\+tab|alt\+left|alt\+right|shift\+tab|enter|escape|tab)$", command, re.I)
    if match:
        return {"kind": "key_press", "chord": match.group(1).lower()}
    match = re.match(r"^(?:type|लिखो|लिखें|टाइप करें|टाइप करो|लिख दो|टाइप)\s+(.+)$", command, re.I)
    if match:
        text = match.group(1)
        if _contains_sensitive_input(text):
            raise ValueError("Sensitive password, OTP, PIN or security text cannot be typed remotely.")
        return {"kind": "type", "text": text}
    if lower in {"read page", "read current page", "read website", "extract page text", "वेबपेज पढ़ो", "वेबसाइट पढ़ो", "पेज का टेक्स्ट निकालो", "इस पेज को पढ़ो"}:
        return {"kind": "browser_read"}
    topic_aliases = {
        "price": ("price", "prices", "cost", "amount", "कीमत", "दाम", "मूल्य", "रेट"),
        "date": ("date", "dates", "deadline", "तारीख", "दिनांक", "अंतिम तिथि"),
        "contact": ("contact", "email", "phone", "mobile", "संपर्क", "ईमेल", "फोन", "मोबाइल"),
        "links": ("links", "link", "लिंक", "कड़ियां"),
        "headings": ("headings", "titles", "शीर्षक", "हेडिंग"),
        "summary": ("summary", "summarize", "सार", "संक्षेप", "सारांश"),
    }
    if re.search(r"(?:extract|find|get|निकालो|बताओ|ढूंढो|खोजो)", lower):
        requested = [topic for topic, aliases in topic_aliases.items()
                     if any(alias in lower for alias in aliases)]
        if requested:
            return {"kind": "browser_extract", "topics": requested}
    if lower in {
        "read screen", "read this screen", "screen ocr", "ocr",
        "स्क्रीन पढ़ो", "स्क्रीन का टेक्स्ट पढ़ो", "स्क्रीन से टेक्स्ट निकालो",
        "स्क्रीन पर क्या लिखा है", "यह स्क्रीन पढ़ो"
    }:
        return {"kind": "ocr"}
    match = re.match(r"^(?:click text|click button|press button|बटन दबाओ|टेक्स्ट पर क्लिक करो)\s+(.+)$", command, re.I)
    if match:
        label = match.group(1).strip()
        if not label or len(label) > 120:
            raise ValueError("Button text must contain 1-120 characters.")
        return {"kind": "click_text", "text": label}
    if lower in {"tap center", "tap", "बीच में टैप"}:
        return {"kind": "tap", "x": 0.5, "y": 0.5}
    if lower in {"swipe up", "ऊपर swipe"}:
        return {"kind": "swipe", "x1": 0.5, "y1": 0.75, "x2": 0.5, "y2": 0.25}
    raise ValueError("Command not understood. Try: home, back, open Settings, read screen, read page, click text Save, scroll down, type Hello.")
