"""Validate a speaker-reviewed Powari corpus batch before production import.

This tool never imports, trains, or publishes data. It fails closed unless each
row has explicit independent rights, locality provenance, and reviewer approval.
"""
from __future__ import annotations

import argparse
import csv
import json
import re
import sys
from pathlib import Path

LOCALITIES = {
    "BALAGHAT_MP": ("Balaghat", "MP"),
    "SEONI_MP": ("Seoni", "MP"),
    "GONDIA_MH": ("Gondia", "MH"),
    "BHANDARA_MH": ("Bhandara", "MH"),
}
REQUIRED = {
    "entry_id", "locality_id", "district", "state", "source_text_language",
    "source_text", "powari_text", "gloss_hindi", "usage_context",
    "source_title", "contributor_consent_id", "licence_id",
    "commercial_use_allowed", "model_training_allowed",
    "offline_redistribution_allowed", "reviewer_code", "review_status",
}
PERMISSIONS = (
    "commercial_use_allowed", "model_training_allowed",
    "offline_redistribution_allowed",
)
YES = {"yes", "true", "1"}
NO = {"no", "false", "0"}
SAFE_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._:-]{0,95}$")


def validate(path: Path) -> dict:
    errors: list[dict] = []
    warnings: list[dict] = []
    if not path.is_file():
        return {"ok": False, "rows": 0, "errors": [{"line": 0, "field": "file", "issue": "Input file not found."}], "warnings": []}

    with path.open("r", encoding="utf-8-sig", newline="") as handle:
        reader = csv.DictReader(handle, delimiter="\t")
        headers = reader.fieldnames or []
        missing = sorted(REQUIRED - set(headers))
        if missing:
            return {"ok": False, "rows": 0, "errors": [{"line": 1, "field": "header", "issue": "Missing columns: " + ", ".join(missing)}], "warnings": []}

        seen: set[str] = set()
        rows = 0
        for line, row in enumerate(reader, start=2):
            rows += 1
            entry_id = (row.get("entry_id") or "").strip()
            locality = (row.get("locality_id") or "").strip()
            def error(field: str, issue: str) -> None:
                errors.append({"line": line, "entry_id": entry_id or None, "field": field, "issue": issue})

            if not entry_id or not SAFE_ID.fullmatch(entry_id):
                error("entry_id", "A stable, safe entry identifier is required.")
            elif entry_id in seen:
                error("entry_id", "Duplicate entry identifier.")
            else:
                seen.add(entry_id)

            if locality not in LOCALITIES:
                error("locality_id", "Use one exact locality partition: " + ", ".join(LOCALITIES))
            else:
                expected_district, expected_state = LOCALITIES[locality]
                district = (row.get("district") or "").strip().casefold()
                if district != expected_district.casefold():
                    error("district", f"District must match {expected_district} for {locality}.")
                state = (row.get("state") or "").strip().casefold()
                if state != expected_state.casefold():
                    error("state", f"State must match {expected_state} for {locality}.")
                village = (row.get("village") or "").strip()
                if not village:
                    warnings.append({"line": line, "entry_id": entry_id or None, "field": "village", "issue": "Village not supplied; locality review must confirm partition."})

            bounded_fields = (
                "source_text_language", "source_text", "powari_text", "gloss_hindi",
                "usage_context", "source_title", "contributor_consent_id",
                "licence_id", "reviewer_code",
            )
            for field in bounded_fields:
                value = (row.get(field) or "").strip()
                if not value:
                    error(field, "Required provenance/content field is blank.")
                elif len(value) > (64 if field == "source_text_language" else 20000):
                    error(field, "Field exceeds the permitted length.")
                elif any(ord(char) < 32 and char not in "\t\n\r" for char in value):
                    error(field, "Field contains a forbidden control character.")

            for field in ("contributor_consent_id", "licence_id", "reviewer_code"):
                value = (row.get(field) or "").strip()
                if value and not SAFE_ID.fullmatch(value):
                    error(field, "Use a stable, safe evidence/reviewer identifier.")

            for field in PERMISSIONS:
                value = (row.get(field) or "").strip().casefold()
                if value not in YES:
                    error(field, "Explicit affirmative permission is required; unknown/no is not importable.")

            if (row.get("review_status") or "").strip().casefold() != "approved":
                error("review_status", "Each row must be explicitly approved by a local reviewer.")

            audio_id = (row.get("audio_asset_id") or "").strip()
            audio_consent_id = (row.get("audio_consent_id") or "").strip()
            if audio_id and not audio_consent_id:
                error("audio_consent_id", "Audio asset supplied without separate audio consent.")
            if audio_id and not SAFE_ID.fullmatch(audio_id):
                error("audio_asset_id", "Use a stable, safe audio asset identifier.")
            if audio_consent_id and not SAFE_ID.fullmatch(audio_consent_id):
                error("audio_consent_id", "Use a stable, safe audio consent evidence identifier.")
            if audio_id and audio_consent_id and not (row.get("pronunciation_ipa") or "").strip():
                warnings.append({"line": line, "entry_id": entry_id or None, "field": "pronunciation_ipa", "issue": "Audio row has no IPA transcription; human review recommended."})

    if rows == 0:
        errors.append({"line": 2, "field": "rows", "issue": "No corpus entries found; header-only template is not a corpus."})
    return {"ok": not errors, "rows": rows, "errors": errors, "warnings": warnings,
            "production_import_authorized": False,
            "note": "Validation is a preflight only. A separate rights-holder/community release approval and human batch sign-off are still required."}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tsv", type=Path, help="Speaker-reviewed TSV batch")
    parser.add_argument("--json", action="store_true", help="Print machine-readable JSON")
    args = parser.parse_args()
    report = validate(args.tsv)
    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(f"Rows: {report['rows']} | preflight: {'PASS' if report['ok'] else 'BLOCKED'}")
        for item in report["errors"]:
            print(f"ERROR line {item['line']} [{item['field']}]: {item['issue']}")
        for item in report["warnings"]:
            print(f"WARNING line {item['line']} [{item['field']}]: {item['issue']}")
        print(report["note"])
    return 0 if report["ok"] else 2


if __name__ == "__main__":
    raise SystemExit(main())
