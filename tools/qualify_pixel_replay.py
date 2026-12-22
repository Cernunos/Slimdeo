#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Check the December 22 Pixel replay against an exact candidate report."""

import argparse
from collections import Counter
from decimal import Decimal
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import sys


REFERENCE_REVISION = "29be4c7a78bc3420838546a85938908eda9da1ab"
ROW_COUNT = 44
REFERENCE_PUBLISHED = 34
TARGET = 95
REQUIRED_CHECKS = {"READABILITY", "DIMENSIONS", "TIMELINE", "COLOR", "CAMERA_ARCHIVE", "TRACKS"}
APPROVED_SETTINGS = {"target_vmaf": TARGET, "audio_mode": "AUTO", "lut_applied": False}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read_json(path):
    with path.open(encoding="utf-8-sig") as file:
        return json.load(file, parse_float=Decimal)


def is_positive_integer(value):
    return type(value) is int and value > 0


def publication_checks(row, result, source_size, label):
    score = result["vmaf"]
    require(isinstance(score, (int, Decimal)) and TARGET <= score <= 100
            and result["candidate_bytes"] < source_size
            and row["output_status"] == "MATCHES",
            f"{label} lacks a matching, smaller output with VMAF at least {TARGET}")
    proof = result["publication_receipt"]
    video_frames = [track["frame_count"] for track in row["source"]["tracks"]
                    if track["track_type"] == "video"]
    require(result["publication_proof_status"] == "COMPLETE"
            and proof["schema_version"] == 1
            and proof["policy"] == "full-file-vmaf-chroma-v1"
            and proof["scope"] == "FULL_FILE"
            and (proof["vmaf_model"], proof["vmaf_model_version"]) == ("vmaf", "vmaf_v0.6.1")
            and is_positive_integer(proof["expected_frames"])
            and video_frames == [str(proof["expected_frames"])]
            and proof["measured_frames"] == proof["expected_frames"],
            f"{label} lacks complete full-file proof")
    checks = proof["media_checks"]
    chroma = result["chroma"]
    require(REQUIRED_CHECKS <= checks.keys() and set(checks.values()) == {"PASSED"}
            and proof["chroma_check"] == "PASSED"
            and chroma["frame_count"] == proof["expected_frames"]
            and 20 <= chroma["required_psnr"] <= min(chroma["min_cb_psnr"], chroma["min_cr_psnr"]),
            f"{label} lacks complete media and chroma checks")
    recipe = proof["recipe"]
    require(all(recipe[key] == value for key, value in APPROVED_SETTINGS.items())
            and recipe["crf"] == result["crf"], f"{label} proof differs from its settings")


def search_trace_checks(result, label):
    trace = result["search_trace"]
    require(result["search_trace_status"] == "RECORDED" and trace["schema_version"] == 1
            and trace["origin"] in {"EXCERPTS", "HISTORY"} and bool(trace["stop_reason"]),
            f"{label} lacks an attributable CRF search trace")
    whole = [attempt for attempt in trace["attempts"] if attempt["scope"] == "FULL_FILE"]
    settings = [(attempt.get("encoder_recipe"), attempt["crf"]) for attempt in whole]
    require(settings and len(settings) == len(set(settings)) <= 10,
            f"{label} repeated a full-file recipe and CRF or exceeded its bounded search")
    measured = [attempt for attempt in whole if "candidate_bytes" in attempt]
    for attempt in measured:
        score = attempt.get("vmaf")
        quality = "UNKNOWN" if score is None else "MET" if score >= TARGET else "MISSED"
        size = "MET" if attempt["candidate_bytes"] < result["source_bytes"] else "MISSED"
        quality_unknown = attempt["quality"] == "UNKNOWN" and attempt["reason"] == "VERIFICATION_FAILED"
        require((attempt["quality"] == quality or quality_unknown) and attempt["size"] == size,
                f"{label} trace does not reflect the measured criteria")
    published_recipe = result.get("publication_receipt", {}).get("recipe", {}).get("encoder_recipe")
    tagged = any(attempt.get("encoder_recipe") for attempt in measured)
    require(any(attempt["crf"] == result["crf"] and attempt.get("vmaf") == result["vmaf"]
                and (not tagged or not published_recipe or attempt.get("encoder_recipe") == published_recipe)
                and attempt["candidate_bytes"] == result["candidate_bytes"] for attempt in measured),
            f"{label} selected CRF is absent from the measured trace")


def validated_rows(report, revision, *, require_trace=False):
    require(report["format"] == "slimdeo-batch-diagnostic" and report["schema_version"] == 1
            and report["application"]["version"] == "0.2.0"
            and report["application"]["revision"] == revision,
            "Report schema, version or exact Git revision differs")
    rows = report["rows"]
    require(len(rows) == ROW_COUNT == report["row_count"]
            and {row["row"] for row in rows} == set(range(1, ROW_COUNT + 1)),
            "Report must contain the 44 distinct Pixel rows")
    by_size = {}
    for row in rows:
        label = f"Row {row['row']}"
        source = row["source"]
        size = source["planned_size_bytes"]
        require(is_positive_integer(size) and size not in by_size
                and source["metadata_status"] == "CAPTURED_AT_PROCESSING"
                and source["video"]["codec"] == "hevc"
                and source["video"]["file_size_bytes"] == str(size),
                f"{label} has missing, ambiguous or non-Pixel source metadata")
        require(row["settings"] == APPROVED_SETTINGS, f"{label} approved VMAF, audio or treatment changed")
        result = row["result"]
        require(result["source_bytes"] == size and is_positive_integer(result["candidate_bytes"])
                and result["cleanup_warning"] is False,
                f"{label} has missing sizes or a cleanup warning")
        if row["state"] == "PUBLISHED":
            publication_checks(row, result, size, label)
        else:
            require(row["state"] == "REJECTED"
                    and row["reason"]["stage"] == "publication",
                    f"{label} ended in a failed, incomplete or unexpected state")
            code = row["reason"]["code"]
            score = result.get("vmaf")
            require((code == "NO_SIZE_GAIN" and result["candidate_bytes"] >= size)
                    or (code == "BELOW_QUALITY_TARGET"
                        and isinstance(score, (int, Decimal)) and 0 <= score < TARGET),
                    f"{label} lacks evidence for its publication refusal")
        if require_trace:
            search_trace_checks(result, label)
        by_size[size] = row
    require(Counter(row["state"] for row in rows) == report["state_counts"], "State counts differ from the rows")
    return by_size


def local_originals(directory, sizes):
    files = {}
    for path in directory.iterdir():
        attributes = path.lstat()
        if stat.S_ISREG(attributes.st_mode) and attributes.st_size in sizes:
            require(attributes.st_size not in files,
                    "Two files in the chosen directory have one expected size")
            files[attributes.st_size] = path
    require(files.keys() == sizes, "Missing local originals. Use the same nonrecursive 44-file selection")
    return files


def original_snapshot(baseline, directory):
    directory = directory.resolve(strict=True)
    observed = {}
    for size, path in local_originals(directory, baseline.keys()).items():
        with path.open("rb") as file:
            digest = hashlib.file_digest(file, "sha256").hexdigest()
        require(path.lstat().st_size == size, "An original changed during fingerprinting")
        row = str(baseline[size]["row"])
        observed[row] = {"name": path.name, "bytes": size, "sha256": digest}
    return {"reference_revision": REFERENCE_REVISION, "directory": str(directory), "originals": observed}


def stage_milliseconds(rows):
    elapsed = Counter()
    for row in rows.values():
        for stage in row["result"].get("stage_costs", []):
            value = stage["elapsed_ms"]
            require(isinstance(value, (int, Decimal)) and value >= 0, "Invalid stage duration")
            elapsed[stage["stage"]] += value
    return {stage: round(value) for stage, value in elapsed.items()}


def compare_reports(baseline, candidate):
    require(baseline.keys() == candidate.keys(), "Candidate inputs differ from the baseline's 44 Pixel sources")
    require(all(row["source"] == candidate[size]["source"] for size, row in baseline.items()),
            "Captured source metadata differs between the paired reports")
    reference_publications = {size for size, row in baseline.items() if row["state"] == "PUBLISHED"}
    require(len(reference_publications) == REFERENCE_PUBLISHED, "Reference publication count differs from 34")
    candidate_publications = {size for size, row in candidate.items() if row["state"] == "PUBLISHED"}
    lost = sorted(baseline[size]["row"] for size in reference_publications - candidate_publications)
    require(not lost, f"Reference publications lost on row(s) {lost}")
    prior_bytes = sum(baseline[size]["result"]["candidate_bytes"] for size in reference_publications)
    current_bytes = sum(candidate[size]["result"]["candidate_bytes"] for size in reference_publications)
    require(current_bytes <= prior_bytes, "The retained 34 publications are larger in aggregate")
    return {
        "result": "PASS",
        "matched_sources": len(baseline),
        "reference_stage_ms": stage_milliseconds(baseline),
        "candidate_stage_ms": stage_milliseconds(candidate),
        "reference_publications_retained": len(reference_publications),
        "newly_published_reference_rows": sorted(
            baseline[size]["row"] for size in candidate_publications - reference_publications
        ),
        "reference_output_bytes": prior_bytes,
        "retained_output_bytes": current_bytes,
        "candidate_potential_savings_bytes": sum(
            size - candidate[size]["result"]["candidate_bytes"] for size in candidate_publications
        ),
    }


def main():
    parser = argparse.ArgumentParser(
        description=__doc__,
        epilog="Snapshot before a replay on the selected local copies. Keep its file private. "
               "Refresh output status and export the completed candidate report before comparison.",
    )
    commands = parser.add_subparsers(dest="command", required=True)
    for command in ("snapshot", "compare"):
        sub = commands.add_parser(command)
        sub.add_argument("baseline", type=Path)
        sub.add_argument("source_directory", type=Path)
        sub.add_argument("private_snapshot", type=Path)
    compare = commands.choices["compare"]
    compare.add_argument("candidate_report", type=Path)
    compare.add_argument("--revision", required=True, help="Full Git revision from the qualified installer")
    args = parser.parse_args()
    try:
        baseline = validated_rows(read_json(args.baseline), REFERENCE_REVISION)
        if args.command == "snapshot":
            snapshot = original_snapshot(baseline, args.source_directory)
            handle = os.open(args.private_snapshot, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
            with os.fdopen(handle, "w", encoding="utf-8") as file:
                json.dump(snapshot, file, indent=2)
                file.write("\n")
            print(f"Recorded {ROW_COUNT} private original fingerprints.")
        else:
            require(re.fullmatch(r"[a-f0-9]{40}", args.revision) is not None
                    and args.revision != REFERENCE_REVISION, "Supply the new candidate's exact revision")
            candidate = validated_rows(read_json(args.candidate_report), args.revision, require_trace=True)
            summary = compare_reports(baseline, candidate)
            snapshot = original_snapshot(baseline, args.source_directory)
            require(snapshot == read_json(args.private_snapshot), "An original is missing, renamed or changed")
            print(json.dumps(summary | {"originals_unchanged": True, "candidate_revision": args.revision}, indent=2))
    except (OSError, KeyError, TypeError, json.JSONDecodeError):
        sys.exit("Gate blocked by unreadable input or missing report data. Check the private receipt locally.")
    except ValueError as failure:
        sys.exit(str(failure))


if __name__ == "__main__":
    main()
