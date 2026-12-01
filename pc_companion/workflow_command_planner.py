"""Conservative Hindi/English natural-language planner for approved local workflows.

The planner only converts explicit, unambiguous instructions into the existing
allow-listed workflow schema. It never executes actions or invents file paths.
"""
from __future__ import annotations

import re
from pathlib import PurePath
from typing import Any

MAX_COMMANDS = 12


def _clean(value: str) -> str:
    return " ".join(str(value).strip().split())


def _path(value: str) -> str:
    value = _clean(value).strip('"').strip("'")
    if not value or len(value) > 240:
        raise ValueError("फाइल/फोल्डर का पूरा relative path लिखें (अधिकतम 240 अक्षर)।")
    if "\n" in value or "\r" in value:
        raise ValueError("एक command में एक ही path दें।")
    return value


def parse_workflow_command(raw: str) -> dict[str, Any]:
    command = _clean(raw)
    if not command:
        raise ValueError("कमांड खाली है।")
    if len(command) > 1200:
        raise ValueError("कमांड 1200 अक्षरों से छोटी रखें।")

    patterns = [
        (r"^(?:read|open and read|show contents of)\s+(?:file\s+)?(.+)$", "read"),
        (r"^(?:फाइल पढ़ो|फ़ाइल पढ़ो|फाइल खोलकर पढ़ो|दस्तावेज पढ़ो|दस्तावेज़ पढ़ो)\s+(.+)$", "read"),
        (r"^(?:read|inspect)\s+(?:document|pdf|word|excel)\s+(.+)$", "read_document"),
        (r"^(?:document पढ़ो|पीडीएफ पढ़ो|वर्ड पढ़ो|एक्सेल पढ़ो)\s+(.+)$", "read_document"),
    ]
    for pattern, operation in patterns:
        match = re.match(pattern, command, re.IGNORECASE)
        if match:
            path = _path(match.group(1))
            suffix = PurePath(path).suffix.casefold()
            if operation == "read_document" or suffix in {".pdf", ".docx", ".xlsx"}:
                return {"operation": "read_document", "path": path}
            return {"operation": "read_text", "path": path}

    match = re.match(
        r"^(?:create|make)\s+(?:a\s+)?(?:folder|directory)\s+(.+)$", command, re.I
    ) or re.match(r"^(?:फोल्डर बनाओ|फ़ोल्डर बनाओ|डायरेक्टरी बनाओ)\s+(.+)$", command, re.I)
    if match:
        return {"operation": "make_directory", "path": _path(match.group(1))}

    match = re.match(
        r"^(?:create|write)\s+(?:a\s+)?(?:text\s+)?file\s+(.+?)\s+(?:with content|content|as)\s*[:=]?\s*(.+)$",
        command, re.I
    ) or re.match(
        r"^(?:फाइल बनाओ|फ़ाइल बनाओ|फाइल में लिखो|फ़ाइल में लिखो)\s+(.+?)\s+(?:content|सामग्री|लिखो)\s*[:=]?\s*(.+)$",
        command, re.I
    )
    if match:
        path, body = _path(match.group(1)), match.group(2).strip()
        if not body:
            raise ValueError("नई फाइल का content भी लिखें।")
        return {"operation": "create_text", "path": path, "content": body}

    match = re.match(
        r"^(copy|move)\s+(?:file\s+)?(.+?)\s+(?:to|into)\s+(.+)$", command, re.I
    ) or re.match(
        r"^(कॉपी करो|कॉपी)\s+(.+?)\s+(?:में|को)\s+(.+)$", command, re.I
    )
    if match:
        verb, source, destination = match.groups()
        operation = "copy_file" if verb.casefold() in {"copy", "कॉपी", "कॉपी करो"} else "move_file"
        return {"operation": operation, "source": _path(source), "destination": _path(destination)}

    match = re.match(r"^rename\s+(?:file\s+)?(.+?)\s+to\s+(.+)$", command, re.I)
    if match:
        return {"operation": "rename_file", "source": _path(match.group(1)), "new_path": _path(match.group(2))}

    match = re.match(r"^(?:फाइल का नाम बदलो|फ़ाइल का नाम बदलो)\s+(.+?)\s+(?:से|को)\s+(.+)$", command, re.I)
    if match:
        return {"operation": "rename_file", "source": _path(match.group(1)), "new_path": _path(match.group(2))}

    raise ValueError(
        "कमांड स्पष्ट नहीं है। उदाहरण: 'फाइल पढ़ो Reports/a.txt', "
        "'copy file A.txt to Backup/A.txt', या 'फोल्डर बनाओ Reports/2026'।"
    )


def plan_workflow_commands(raw: str) -> dict[str, Any]:
    """Parse one command per line; return no partial plan when any line is ambiguous."""
    if not isinstance(raw, str) or not raw.strip():
        raise ValueError("कम से कम एक command लिखें।")
    lines = [line.strip() for line in raw.splitlines() if line.strip()]
    if len(lines) > MAX_COMMANDS:
        raise ValueError(f"एक योजना में अधिकतम {MAX_COMMANDS} commands रख सकते हैं।")
    steps = []
    errors = []
    for line_number, line in enumerate(lines, start=1):
        try:
            steps.append(parse_workflow_command(line))
        except ValueError as exc:
            errors.append({"line": line_number, "command": line[:160], "error": str(exc)})
    if errors:
        raise ValueError("कुछ निर्देश स्पष्ट नहीं हैं: " + " | ".join(
            f"लाइन {item['line']}: {item['error']}" for item in errors
        ))
    return {
        "steps": steps,
        "count": len(steps),
        "approval_required": True,
        "note": "यह केवल योजना है। कोई file नहीं पढ़ी/बदली गई; preview और हर step की अलग PC अनुमति जरूरी है。",
    }
