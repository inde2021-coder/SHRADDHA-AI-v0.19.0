"""Prepare blinded Marathi/Sanskrit language-quality review packets.

This tool does not claim expert approval or calculate linguistic quality. It
only enforces dataset provenance gates and produces a structured human-review
CSV. Run it on locally held, consented/licensed JSONL data.
"""
from __future__ import annotations

import argparse
import csv
from datetime import date
import json
import re
import sys
from collections import Counter
from pathlib import Path

LANGUAGES = {"mr", "sa"}
REQUIRED = ("sample_id", "language", "source_text", "reference_text",
            "candidate_text", "provenance", "license", "consent")
RATING_FIELDS = (
    "meaning_fidelity_1_5",
    "grammar_1_5",
    "naturalness_1_5",
    "terminology_1_5",
    "register_region_1_5",
    "issues",
    "reviewer_notes",
    "reviewer_id",
    "reviewer_qualification",
    "reviewer_consent",
    "reviewer_verdict",
    "corrected_text",
    "reviewer_date",
    "approval_reference",
    "model_version",
    "prompt_version",
)


class ReviewDataError(ValueError):
    pass


def _clean(value, field, limit=12000):
    if not isinstance(value, str):
        raise ReviewDataError(f"{field} must be a string")
    value = value.strip()
    if not value or len(value) > limit or "\x00" in value:
        raise ReviewDataError(f"{field} must contain 1–{limit} valid characters")
    return value


def load_records(path: Path):
    records = []
    seen = set()
    with path.open("r", encoding="utf-8") as source:
        for line_number, line in enumerate(source, 1):
            if not line.strip():
                continue
            try:
                item = json.loads(line)
            except json.JSONDecodeError as exc:
                raise ReviewDataError(f"line {line_number}: invalid JSON: {exc.msg}") from exc
            if not isinstance(item, dict):
                raise ReviewDataError(f"line {line_number}: each record must be an object")
            missing = [field for field in REQUIRED if field not in item]
            if missing:
                raise ReviewDataError(f"line {line_number}: missing fields: {', '.join(missing)}")
            sample_id = _clean(item["sample_id"], "sample_id", 120)
            if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.:-]{0,119}", sample_id):
                raise ReviewDataError(f"line {line_number}: sample_id contains unsupported characters")
            if sample_id in seen:
                raise ReviewDataError(f"line {line_number}: duplicate sample_id {sample_id}")
            seen.add(sample_id)
            language = _clean(item["language"], "language", 8).lower()
            if language not in LANGUAGES:
                raise ReviewDataError(f"line {line_number}: language must be mr or sa")
            record = {field: _clean(item[field], field) for field in REQUIRED if field != "language"}
            record["language"] = language
            # Explicit provenance/rights assertions are required before a sample
            # enters a human-review packet; the script cannot verify their truth.
            for field in ("provenance", "license", "consent"):
                if record[field].lower() in {"unknown", "none", "n/a", "not provided"}:
                    raise ReviewDataError(f"line {line_number}: {field} must be documented")
            records.append(record)
    if not records:
        raise ReviewDataError("input contains no reviewable records")
    return records


def prepare(input_path: Path, output_path: Path):
    records = load_records(input_path)
    fields = ["sample_id", "language", "source_text", "reference_text", "candidate_text", *RATING_FIELDS]
    output_path.parent.mkdir(parents=True, exist_ok=True)
    with output_path.open("w", encoding="utf-8-sig", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=fields, extrasaction="ignore")
        writer.writeheader()
        for record in records:
            writer.writerow({**record, **{field: "" for field in RATING_FIELDS}})
    counts = Counter(record["language"] for record in records)
    return len(records), counts


def summarize(input_path: Path):
    totals = {language: Counter() for language in LANGUAGES}
    sample_reviewers = {language: {} for language in LANGUAGES}
    seen_reviews = set()
    incomplete_reviews = {language: 0 for language in LANGUAGES}
    required = {"sample_id", "language", "reviewer_id", *RATING_FIELDS[:5],\n                "reviewer_qualification", "reviewer_consent", "reviewer_verdict",\n                "reviewer_date", "approval_reference", "model_version", "prompt_version"}
    with input_path.open("r", encoding="utf-8-sig", newline="") as handle:
        reader = csv.DictReader(handle)
        if not reader.fieldnames or not required.issubset(set(reader.fieldnames)):
            raise ReviewDataError("scored CSV is missing sample, reviewer or rating columns")
        for row_number, row in enumerate(reader, 2):
            language = row.get("language", "").strip().lower()
            if language not in LANGUAGES:
                raise ReviewDataError(f"row {row_number}: invalid language")
            sample_id = row.get("sample_id", "").strip()
            reviewer_id = row.get("reviewer_id", "").strip()
            if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.:-]{0,119}", sample_id):
                raise ReviewDataError(f"row {row_number}: invalid sample_id")
            if not reviewer_id or len(reviewer_id) > 120 or "\x00" in reviewer_id:
                raise ReviewDataError(f"row {row_number}: reviewer_id is required for every review")
            # A reviewer must disclose relevant qualifications and explicitly consent
            # to the handling of their review. The tool checks declarations, not truth.
            qualification = row.get("reviewer_qualification", "").strip()
            consent = row.get("reviewer_consent", "").strip().casefold()
            if not qualification or len(qualification) > 1000:
                raise ReviewDataError(f"row {row_number}: reviewer_qualification is required")
            if consent not in {"yes", "true", "1", "consented"}:
                raise ReviewDataError(f"row {row_number}: explicit reviewer_consent is required")
            verdict = row.get("reviewer_verdict", "").strip().casefold()
            if verdict not in {"correct", "minor issue", "major issue", "unsafe"}:
                raise ReviewDataError(f"row {row_number}: reviewer_verdict must be correct/minor issue/major issue/unsafe")
            for field in ("reviewer_date", "approval_reference", "model_version", "prompt_version"):
                if not row.get(field, "").strip():
                    raise ReviewDataError(f"row {row_number}: {field} is required")
            reviewer_date = row["reviewer_date"].strip()
            if not re.fullmatch(r"\\d{4}-\\d{2}-\\d{2}", reviewer_date):
                raise ReviewDataError(f"row {row_number}: reviewer_date must use YYYY-MM-DD")
            try:
                parsed_date = date.fromisoformat(reviewer_date)
            except ValueError as exc:
                raise ReviewDataError(f"row {row_number}: reviewer_date must be a real calendar date") from exc
            if parsed_date > date.today():
                raise ReviewDataError(f"row {row_number}: reviewer_date cannot be in the future")
            if verdict in {"minor issue", "major issue", "unsafe"} and not row.get("issues", "").strip():
                raise ReviewDataError(f"row {row_number}: issues must describe non-correct verdicts")
            if verdict in {"major issue", "unsafe"} and not row.get("corrected_text", "").strip():
                raise ReviewDataError(f"row {row_number}: corrected_text is required for major issue/unsafe verdicts")
            review_key = (language, sample_id, reviewer_id)
            if review_key in seen_reviews:
                raise ReviewDataError(f"row {row_number}: duplicate review by the same reviewer for sample {sample_id}")
            seen_reviews.add(review_key)
            sample_reviewers[language].setdefault(sample_id, set()).add(reviewer_id)
            if any(not row.get(field, "").strip() for field in RATING_FIELDS[:5]):
                incomplete_reviews[language] += 1
            for field in RATING_FIELDS[:5]:
                raw = row.get(field, "").strip()
                if not raw:
                    continue
                try:
                    score = int(raw)
                except ValueError as exc:
                    raise ReviewDataError(f"row {row_number}: {field} must be 1–5") from exc
                if score < 1 or score > 5:
                    raise ReviewDataError(f"row {row_number}: {field} must be 1–5")
                totals[language][field] += score
                totals[language][field + "_count"] += 1
    if not seen_reviews:
        raise ReviewDataError("scored CSV contains no reviewer rows")
    for language in sorted(LANGUAGES):
        samples = sample_reviewers[language]
        covered = sum(len(reviewers) >= 2 for reviewers in samples.values())
        print(f"{language}: samples={len(samples)}, samples_with_2_independent_reviewers={covered}")
        for field in RATING_FIELDS[:5]:
            count = totals[language][field + "_count"]
            average = totals[language][field] / count if count else None
            print(f"  {field}: {average:.2f} (n={count})" if average is not None else f"  {field}: not rated")
        if not samples or covered != len(samples) or incomplete_reviews[language]:
            print(f"  GATE: pending — two reviewers per sample and complete ratings required (incomplete review rows={incomplete_reviews[language]})")
        else:
            print("  GATE: reviewer coverage and rating completeness met; qualification evidence, approval signatures and disagreement adjudication still require independent human verification")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    make = commands.add_parser("prepare", help="create a blinded review CSV from consented JSONL")
    make.add_argument("input", type=Path)
    make.add_argument("output", type=Path)
    report = commands.add_parser("summarize", help="summarize completed human ratings")
    report.add_argument("input", type=Path)
    args = parser.parse_args(argv)
    try:
        if args.command == "prepare":
            count, counts = prepare(args.input, args.output)
            print(f"Prepared {count} samples: " + ", ".join(f"{key}={counts[key]}" for key in sorted(LANGUAGES)))
            print("Review packet contains no model/provider identity; keep the source-to-candidate mapping under controlled access.")
        else:
            summarize(args.input)
    except (OSError, ReviewDataError) as exc:
        print(f"Review packet error: {exc}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
