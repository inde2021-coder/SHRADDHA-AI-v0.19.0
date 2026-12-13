#!/usr/bin/env python3
"""Validate consent, provenance and split hygiene in the Pawari field CSV.

This validator checks metadata only by default. It never uploads data or starts training.
Run: python validate_pawari_dataset.py PAWARI-FIELD-COLLECTION-TEMPLATE.csv
Optional audio check: --audio-root /path/to/private/audio
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import re
import sys
from pathlib import Path

PROFILES = {
    "pawari-balaghat-mp": ("Madhya Pradesh", "Balaghat"),
    "pawari-seoni-mp": ("Madhya Pradesh", "Seoni"),
    "powari-gondia-mh": ("Maharashtra", "Gondia"),
    "powari-bhandara-mh": ("Maharashtra", "Bhandara"),
}
CONSENT_FIELDS = (
    "consent_transcription",
    "consent_research",
    "consent_public_release",
    "consent_model_training",
    "consent_commercial_training",
    "consent_voice_synthesis",
)
ALLOWED_CONSENT = {"YES", "NO", "WITHDRAWN"}
ALLOWED_SPLITS = {"train", "dev", "test"}
ALLOWED_REVIEW = {"APPROVED", "REJECTED", "PENDING", "NOT_REVIEWED"}
SHA256_RE = re.compile(r"^[a-fA-F0-9]{64}$")
SAFE_ID_RE = re.compile(r"^[A-Za-z0-9_-]{8,80}$")
REQUIRED_COLUMNS = {
    "record_id", "profile_id", "state", "district", "speaker_id",
    "dataset_split", "speaker_self_identified_variety", "preferred_script", "status",
    "utterance_type", "transcript_original_script", "audio_filename",
    "audio_sha256", *CONSENT_FIELDS, "reviewer_1_status", "reviewer_2_status",
}

def digest_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()

def validate(csv_path: Path, audio_root: Path | None) -> list[str]:
    errors: list[str] = []
    seen_records: set[str] = set()
    speaker_splits: dict[str, set[str]] = {}
    speaker_profiles: dict[str, set[str]] = {}
    row_count = 0
    try:
        stream = csv_path.open("r", encoding="utf-8-sig", newline="")
    except OSError as exc:
        return [f"Cannot open CSV: {exc}"]

    with stream:
        reader = csv.DictReader(stream)
        columns = set(reader.fieldnames or [])
        missing = sorted(REQUIRED_COLUMNS - columns)
        if missing:
            return ["Missing required columns: " + ", ".join(missing)]

        for line, row in enumerate(reader, start=2):
            row_count += 1
            def value(name: str) -> str:
                return (row.get(name) or "").strip()

            record_id = value("record_id")
            profile = value("profile_id")
            speaker_id = value("speaker_id")
            split = value("dataset_split").lower()

            if not record_id or not SAFE_ID_RE.fullmatch(record_id):
                errors.append(f"Line {line}: record_id must be a random non-identifying ID (8–80 safe characters).")
            elif record_id in seen_records:
                errors.append(f"Line {line}: duplicate record_id.")
            seen_records.add(record_id)

            if profile not in PROFILES:
                errors.append(f"Line {line}: unknown profile_id.")
            else:
                expected_state, expected_district = PROFILES[profile]
                if value("state").casefold() != expected_state.casefold():
                    errors.append(f"Line {line}: state does not match profile_id.")
                if value("district").casefold() != expected_district.casefold():
                    errors.append(f"Line {line}: district does not match profile_id.")

            if not speaker_id or not SAFE_ID_RE.fullmatch(speaker_id):
                errors.append(f"Line {line}: speaker_id must be a random pseudonymous ID, not a name or contact detail.")
            elif profile in PROFILES:
                speaker_profiles.setdefault(speaker_id, set()).add(profile)
                if split in ALLOWED_SPLITS:
                    speaker_splits.setdefault(speaker_id, set()).add(split)

            if split not in ALLOWED_SPLITS:
                errors.append(f"Line {line}: dataset_split must be train, dev or test.")
            if not value("speaker_self_identified_variety"):
                errors.append(f"Line {line}: speaker self-identified variety is required.")
            if not value("preferred_script") or not value("transcript_original_script"):
                errors.append(f"Line {line}: preferred_script and original-script transcript are required.")

            for field in CONSENT_FIELDS:
                consent = value(field).upper()
                if consent not in ALLOWED_CONSENT:
                    errors.append(f"Line {line}: {field} must be YES, NO or WITHDRAWN; blank is not consent.")
            training_ready = value("status").upper() in {"TRAINING_READY", "APPROVED_FOR_TRAINING"}
            if training_ready and value("consent_model_training").upper() != "YES":
                errors.append(f"Line {line}: training-ready status requires explicit model-training consent.")
            if training_ready and (not value("audio_filename") or not SHA256_RE.fullmatch(value("audio_sha256"))):
                errors.append(f"Line {line}: training-ready record requires an audio filename and SHA-256 digest.")
            if value("consent_commercial_training").upper() == "YES" and value("consent_model_training").upper() != "YES":
                errors.append(f"Line {line}: commercial training consent cannot replace model-training consent.")

            for field in ("reviewer_1_status", "reviewer_2_status"):
                if value(field).upper() not in ALLOWED_REVIEW:
                    errors.append(f"Line {line}: {field} has an unsupported status.")
            if value("status").upper() in {"TRAINING_READY", "APPROVED_FOR_TRAINING"}:
                if value("reviewer_1_status").upper() != "APPROVED" or value("reviewer_2_status").upper() != "APPROVED":
                    errors.append(f"Line {line}: training-ready record requires two independent APPROVED reviews.")
                if any(value(field).upper() != "YES" for field in
                       ("consent_transcription", "consent_research", "consent_model_training")):
                    errors.append(f"Line {line}: training-ready record lacks required affirmative consent.")

            audio_name = value("audio_filename")
            audio_hash = value("audio_sha256")
            if audio_name and not SHA256_RE.fullmatch(audio_hash):
                errors.append(f"Line {line}: audio file requires a 64-character SHA-256 digest.")
            if audio_root is not None and audio_name:
                if any(ord(char) < 32 or ord(char) == 127 for char in audio_name) or ":" in audio_name:
                    errors.append(f"Line {line}: audio_filename contains unsupported control or drive characters.")
                    continue
                relative = Path(audio_name)
                if relative.is_absolute() or ".." in relative.parts or "\\" in audio_name:
                    errors.append(f"Line {line}: audio_filename must be a safe relative path.")
                else:
                    root = audio_root.resolve()
                    audio_path = (root / relative).resolve()
                    try:
                        audio_path.relative_to(root)
                    except ValueError:
                        errors.append(f"Line {line}: audio path escapes the configured audio root.")
                        continue
                    if not audio_path.is_file():
                        errors.append(f"Line {line}: referenced audio file is missing.")
                    elif SHA256_RE.fullmatch(audio_hash):
                        try:
                            if digest_file(audio_path).casefold() != audio_hash.casefold():
                                errors.append(f"Line {line}: audio SHA-256 does not match.")
                        except OSError:
                            errors.append(f"Line {line}: audio file could not be read for hash verification.")

    if row_count == 0:
        errors.append("Dataset CSV contains no collection records.")

    for speaker, profiles in speaker_profiles.items():
        if len(profiles) > 1:
            errors.append("Locality leakage: one speaker ID appears under multiple locality profiles.")
    for speaker, splits in speaker_splits.items():
        if len(splits) > 1:
            errors.append("Speaker leakage: one speaker appears in multiple dataset splits.")
    return errors

def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv_file", type=Path)
    parser.add_argument("--audio-root", type=Path, default=None,
                        help="Optional private audio directory; checks file presence and SHA-256.")
    args = parser.parse_args()
    errors = validate(args.csv_file, args.audio_root)
    if errors:
        print(f"FAILED: {len(errors)} validation issue(s)")
        for error in errors:
            print(f"- {error}")
        return 1
    print("PASS: metadata satisfies the configured consent, locality and split checks.")
    print("This does not grant a licence, prove speaker identity, validate transcripts, or approve model release.")
    return 0

if __name__ == "__main__":
    sys.exit(main())
