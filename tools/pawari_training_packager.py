#!/usr/bin/env python3
"""Package only consented, dual-reviewed Pawari records for local research/evaluation.

This tool does not train a model or grant release approval. It copies eligible WAV
files, writes a metadata JSONL and SHA-256 manifest, and preserves district/split tags.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import shutil
from pathlib import Path

from tools.pawari_dataset_validator import PROFILES, validate_csv


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def package_training_data(csv_path: Path, audio_dir: Path, output_dir: Path) -> dict:
    # Reject symlink entry points before resolving paths.
    if csv_path.is_symlink() or audio_dir.is_symlink() or output_dir.is_symlink():
        raise ValueError("CSV, source audio directory and output directory must not be symbolic links.")
    csv_path, audio_dir, output_dir = csv_path.resolve(), audio_dir.resolve(), output_dir.resolve()
    if not csv_path.is_file():
        raise ValueError("Dataset CSV does not exist or is not a regular file.")
    if not audio_dir.is_dir():
        raise ValueError("Audio directory does not exist or is not a directory.")
    if output_dir.exists() and not output_dir.is_dir():
        raise ValueError("Output path exists but is not a directory.")
    output_audio = output_dir / "audio"
    if output_audio == audio_dir or output_audio.is_relative_to(audio_dir):
        raise ValueError("Output audio directory must not be inside the source audio directory.")
    if output_dir.exists() and any(output_dir.iterdir()):
        raise ValueError("Output directory must be new or empty.")
    report = validate_csv(csv_path, audio_dir)
    if not report["ok"]:
        raise ValueError("Dataset validation failed; fix all CSV/audio errors before packaging.")
    eligible = set(report["eligible_record_ids"])
    with csv_path.open("r", encoding="utf-8-sig", newline="") as source:
        rows = list(csv.DictReader(source))
    selected = [row for row in rows if row["record_id"].strip() in eligible]
    if len(selected) != len(eligible):
        raise ValueError("Eligible record IDs did not map one-to-one to source CSV rows.")
    output_audio.mkdir(parents=True, exist_ok=True)
    manifest_path = output_dir / "manifest.jsonl"
    checksum_path = output_dir / "checksums.sha256"
    checksums: list[str] = []
    try:
        with manifest_path.open("w", encoding="utf-8", newline="\n") as manifest:
            for row in selected:
                record_id = row["record_id"].strip()
                source_audio = audio_dir / row["audio_filename"].strip()
                target_audio = output_audio / f"{record_id}.wav"
                # Re-check immediately before copying to reduce the validation/copy
                # race window and prevent a swapped symlink from escaping the source.
                if source_audio.is_symlink() or not source_audio.is_file():
                    raise ValueError(f"Audio disappeared or became a symbolic link during packaging: {row['audio_filename']}")
                if source_audio.resolve().parent != audio_dir:
                    raise ValueError(f"Audio path escaped the approved source directory: {row['audio_filename']}")
                shutil.copyfile(source_audio, target_audio)
                digest = sha256(target_audio)
                checksums.append(f"{digest}  audio/{target_audio.name}")
                item = {
                    "record_id": record_id,
                    "profile_id": row["profile_id"].strip(),
                    "state": row["state"].strip(),
                    "district": row["district"].strip(),
                    "speaker_id": row["speaker_id"].strip(),
                    "dataset_split": row["dataset_split"].strip().lower(),
                    "speaker_self_identified_variety": row["speaker_self_identified_variety"].strip(),
                    "preferred_script": row["preferred_script"].strip(),
                    "utterance_type": row["utterance_type"].strip(),
                    "transcript_original_script": row["transcript_original_script"].strip(),
                    "audio": f"audio/{target_audio.name}",
                    "audio_sha256": digest,
                    "sample_rate_hz": int(row["sample_rate_hz"]),
                    "bit_depth": int(row["bit_depth"]),
                    "consent_scope": {
                        key: row[key].strip().upper()
                        for key in ("consent_transcription", "consent_research", "consent_commercial_training")
                    },
                    "review_status": [row["reviewer_1_status"].strip().upper(), row["reviewer_2_status"].strip().upper()],
                }
                manifest.write(json.dumps(item, ensure_ascii=False, sort_keys=True) + "\n")
        checksum_path.write_text("\n".join(checksums) + ("\n" if checksums else ""), encoding="utf-8")
        eligible_speakers_by_split = {
            split: len({row["speaker_id"].strip() for row in selected if row["dataset_split"].strip().lower() == split})
            for split in ("train", "dev", "test")
        }
        training_blockers = []
        if not report["collection_minimum_met"]:
            training_blockers.append("At least 100 dual-reviewed, consented eligible utterances are required in each district profile.")
        missing_splits = [split for split, count in eligible_speakers_by_split.items() if count == 0]
        if missing_splits:
            training_blockers.append("Eligible speaker-disjoint records are missing from splits: " + ", ".join(missing_splits))
        package_summary = {
            "records_packaged": len(selected),
            "eligible_profile_counts": report["eligible_profile_counts"],
            "split_speaker_counts": report["split_speaker_counts"],
            "collection_minimum_met": report["collection_minimum_met"],
            "speaker_split_coverage": report["speaker_split_coverage"],
            "eligible_speaker_counts_by_split": eligible_speakers_by_split,
            "model_training_allowed": bool(selected) and not training_blockers,
            "training_blockers": training_blockers,
            "model_release_allowed": False,
            "release_blocker": "Community sign-off, dataset licence review and held-out native-speaker evaluation are still mandatory.",
            "source_validation": {"ok": report["ok"], "rows": report["rows"], "warnings": report["warnings"]},
        }
        (output_dir / "dataset-summary.json").write_text(
            json.dumps(package_summary, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
            encoding="utf-8",
        )
        return package_summary
    except Exception:
        shutil.rmtree(output_dir, ignore_errors=True)
        raise


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv", type=Path)
    parser.add_argument("--audio-dir", required=True, type=Path)
    parser.add_argument("--output-dir", required=True, type=Path)
    args = parser.parse_args()
    try:
        result = package_training_data(args.csv, args.audio_dir, args.output_dir)
    except Exception as error:
        parser.error(str(error))
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
