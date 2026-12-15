#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Compare descending, bounded and historically advised CRF search on a chronological holdout."""

import argparse
from collections import defaultdict
import csv
from datetime import datetime, timedelta, timezone
import hashlib
import os
from pathlib import Path
import statistics
import subprocess
import sys
import time

import compare_batches as batches


STRATEGIES = ("baseline", "guarded", "advised")
COMPARISONS = (("guarded_vs_baseline", "baseline", "guarded"),
               ("advised_vs_guarded", "guarded", "advised"),
               ("advised_vs_baseline", "baseline", "advised"))
ADVICE_COLUMNS = ("id", "reason", "groups", "crf", "used", "elapsed_ms")
CHRONOLOGY_COLUMNS = ("group", "capture_order")
PROPERTY_PREFIX = "-Dslimdeo.benchmark.history."


def read_chronology(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        reader = csv.DictReader(stream, delimiter="\t")
        if tuple(reader.fieldnames or ()) != CHRONOLOGY_COLUMNS:
            raise batches.BenchError("Expected group and capture_order columns")
        chronology = {}
        for row in reader:
            try:
                if None in row:
                    raise ValueError
                group = batches.label(row["group"], batches.MANIFEST_LABEL)
                order = int(row["capture_order"])
            except (TypeError, ValueError):
                raise batches.BenchError("Malformed capture chronology") from None
            if group in chronology or not 0 <= order <= 2_147_483_647:
                raise batches.BenchError("Expected one finite capture rank per group")
            chronology[group] = order
    return chronology


def partition(cases, chronology):
    if set(chronology) != {case.group for case in cases}:
        raise batches.BenchError("The capture chronology must exactly cover the corpus groups")
    if {case.cohort for case in cases} != {"history", "reserve"}:
        raise batches.BenchError("The corpus needs older history and newer reserve sources")
    older = [case for case in cases if case.cohort == "history"]
    newer = [case for case in cases if case.cohort == "reserve"]
    if max(chronology[case.group] for case in older) >= min(chronology[case.group] for case in newer):
        raise batches.BenchError("History groups must be strictly older than reserve groups")
    return older, newer


def select_reserve(args, reserve):
    selectors = (("id", args.cases), ("profile", args.profiles))
    for field, selected in selectors:
        if selected and not set(selected).issubset({getattr(case, field) for case in reserve}):
            raise batches.BenchError("Unknown reserve selection")
    selected = [case for case in reserve
                if all(not labels or getattr(case, field) in labels for field, labels in selectors)]
    if not selected:
        raise batches.BenchError("The selection contains no reserve sources")
    return selected


def source_digests(cases, checkpoint=None):
    digests = {}
    for index, case in enumerate(cases, 1):
        print(f"Corpus fingerprint {index}/{len(cases)}: opening source", flush=True)
        if checkpoint:
            checkpoint.progress(f"SLIMDEO_PROGRESS row={index} state=RUNNING stage=CORPUS_FINGERPRINT "
                                "attempt=- fraction=- bytes=- total=- average_bps=- elapsed_ms=-")
            checkpoint.flush()
        batches.require_local_source(case.path)
        with case.path.open("rb") as source:
            expected = os.fstat(source.fileno()).st_size
            digest = hashlib.sha256()
            start = last_report = time.monotonic()
            read = 0
            buffer = bytearray(256 * 1024)
            view = memoryview(buffer)
            while count := source.readinto(buffer):
                digest.update(view[:count])
                read += count
                now = time.monotonic()
                if now - last_report >= 1:
                    print(f"Corpus fingerprint {index}/{len(cases)}: {read}/{expected} bytes; "
                          f"{read / (now - start):.0f} B/s average", flush=True)
                    if checkpoint:
                        fingerprint_progress(checkpoint, index, read, expected, now - start)
                    last_report = now
            if checkpoint:
                fingerprint_progress(checkpoint, index, read, expected, time.monotonic() - start)
                checkpoint.flush()
            print(f"Corpus fingerprint {index}/{len(cases)}: {read}/{expected} bytes read", flush=True)
            digests[case.id] = digest.digest()
    return digests


def fingerprint_progress(checkpoint, row, read, total, seconds):
    fraction = f"{read / total:.4f}" if total and read <= total else "-"
    rate = str(round(read / seconds)) if seconds >= 0.5 and read else "-"
    checkpoint.progress(f"SLIMDEO_PROGRESS row={row} state=RUNNING stage=CORPUS_FINGERPRINT "
                        f"attempt=- fraction={fraction} bytes={read} total={total} average_bps={rate} "
                        f"elapsed_ms={int(seconds * 1000)}")


def trial_order(scenario, repeat):
    direction = (scenario + repeat // 3) % 2
    cycle = STRATEGIES[::-1] if direction else STRATEGIES
    offset = (scenario + repeat) % 3
    return cycle[offset:] + cycle[:offset]


def seed(args, older, baseline, summary):
    directory = args.work / "calibration"
    directory.mkdir()
    manifest = directory / "input.private.tsv"
    batches.write_manifest(manifest, older)
    for target in args.targets:
        work = directory / str(target)
        work.mkdir()
        result = batches.run_condition(args, baseline, work, manifest, older, target, "baseline", keep_work=True)
        summary["calibration"].append({"target": target, **result})
        batches.write_summary(args.work, summary)
        if result["status"] != "complete" or any(batches.publish_issues(row, target) for row in result["rows"]):
            raise batches.BenchError("The older calibration batch was not completely verified")
    cutoff = datetime.now(timezone.utc) - timedelta(seconds=args.cutoff_lag_seconds)
    summary["cutoff"] = cutoff.isoformat().replace("+00:00", "Z")
    return directory, manifest


def advice_options(args, calibration, manifest, evaluation, target, report, cutoff):
    seed_work = calibration / str(target) / "baseline"
    values = {"state": seed_work / "state", "manifest": manifest, "evaluation": evaluation,
              "chronology": args.chronology.resolve(), "cutoff": cutoff, "report": report}
    return tuple(f"{PROPERTY_PREFIX}{key}={value}" for key, value in values.items())


def parse_advice(path, advised_rows):
    receipts = {}
    allowed = {row["id"]: row for row in advised_rows}
    if path.is_file():
        with path.open(encoding="utf-8", newline="") as stream:
            reader = csv.DictReader(stream, delimiter="\t")
            if tuple(reader.fieldnames or ()) != ADVICE_COLUMNS:
                raise batches.BenchError("Invalid history advice receipt")
            for record in reader:
                identity = record["id"]
                if identity not in allowed or identity in receipts or None in record or None in record.values():
                    raise batches.BenchError("A history receipt refers to an unknown or duplicate source")
                crf = batches.optional_number(record, "crf", int)
                groups = int(record["groups"])
                elapsed = batches.optional_number(record, "elapsed_ms")
                used = record["used"] == "true"
                if record["used"] not in ("true", "false") or groups < 0 or elapsed is None or elapsed < 0 \
                        or (crf is not None and not (1 <= crf <= 63 and groups >= 2)) or (used and crf is None):
                    raise batches.BenchError("Inconsistent history advice receipt")
                sampled = next((attempt for attempt in allowed[identity]["attempts"]
                                if attempt["scope"] == "EXCERPTS" and attempt["crf"] == crf), None)
                if used and sampled is None:
                    raise batches.BenchError("A reported history probe is absent from the sample journal")
                reason = batches.label(record["reason"], batches.MANIFEST_LABEL)
                receipts[identity] = {"id": identity, "reason": reason, "groups": groups, "crf": crf,
                                      "used": used, "elapsed_ms": elapsed, "requested": True,
                                      "available": crf is not None,
                                      "probe_passed": sampled["outcome"] == "PASSED" if used else None}
    for identity, row in allowed.items():
        if identity not in receipts:
            if row["excerpt_attempts"] > 2:
                raise batches.BenchError("A tail search has no history receipt")
            receipts[identity] = {"id": identity, "reason": "NOT_REQUESTED", "groups": 0, "crf": None,
                                  "used": False, "elapsed_ms": 0, "requested": False,
                                  "available": False, "probe_passed": None}
    return list(receipts.values())


def sample_order(row):
    return [attempt["crf"] for attempt in row["attempts"] if attempt["scope"] == "EXCERPTS"]


def assess_advice(receipts, baseline, guarded, advised):
    measurements = {name: {row["id"]: row for row in arm.get("rows", [])}
                    for name, arm in (("baseline", baseline), ("guarded", guarded), ("advised", advised))}
    for receipt in receipts:
        identity = receipt["id"]
        old = measurements["baseline"].get(identity)
        bounded = measurements["guarded"].get(identity)
        informed = measurements["advised"][identity]
        receipt["matches_baseline_crf"] = old["crf"] == receipt["crf"] \
            if old and old["state"] == "PUBLISHED" and receipt["available"] else None
        receipt["changes_order"] = sample_order(bounded) != sample_order(informed) if bounded else None


def measured_scenarios(args, selected):
    if args.mixed_only:
        return (("mixed_batch", tuple(selected), target) for target in args.targets)
    return batches.scenarios(selected, args.targets, args.mixed_batch)


def run_campaign(args, reserve, classpaths, calibration, seed_manifest, summary):
    for index, (kind, members, target) in enumerate(measured_scenarios(args, reserve)):
        scenario = args.work / "runs" / f"{index + 1:04d}"
        scenario.mkdir(parents=True)
        evaluation = scenario / "input.private.tsv"
        batches.write_manifest(evaluation, members)
        identities = [case.id for case in members]
        for repeat in range(args.repeats):
            work = scenario / f"{repeat + 1:02d}"
            work.mkdir()
            order = trial_order(index, repeat)
            triplet = {"kind": kind, "ids": identities, "target": target, "repeat": repeat + 1, "order": order,
                       "profile": members[0].profile if kind == "individual" else "mixed"}
            print(f"{kind} {' '.join(identities)} VMAF {target} round {repeat + 1}: {' then '.join(order)}", flush=True)
            summary["pending_triplet"] = triplet
            batches.write_summary(args.work, summary)
            for condition in order:
                report = work / "advice.private.tsv"
                options = advice_options(args, calibration, seed_manifest, evaluation, target, report,
                                         summary["cutoff"]) if condition == "advised" else ()
                classpath = classpaths["baseline"] if condition == "baseline" else classpaths["history"]
                arm = batches.run_condition(args, classpath, work, evaluation, members, target, condition,
                                            java_options=options)
                triplet[condition] = arm
                if condition == "advised" and arm["status"] == "complete":
                    try:
                        triplet["advice"] = parse_advice(report, arm["rows"])
                    except (batches.BenchError, OSError, TypeError, ValueError):
                        arm["status"] = "invalid_advice"
                batches.write_summary(args.work, summary)
            assess_advice(triplet.setdefault("advice", []), *(triplet[name] for name in STRATEGIES))
            triplet["comparisons"] = {name: batches.compare_pair(triplet[base], triplet[candidate], target)
                                      for name, base, candidate in COMPARISONS}
            summary["triplets"].append(triplet)
            summary.pop("pending_triplet", None)
            save_summary(args.work, summary)


def timing_summary(triplets, metric, independent_groups):
    values = [value for trial in triplets if (value := metric(trial)) is not None]
    distinct = defaultdict(list)
    for trial in triplets:
        if trial["kind"] == "individual" and (value := metric(trial)) is not None:
            distinct[independent_groups[trial["ids"][0]]].append(value)
    group_medians = [statistics.median(samples) for samples in distinct.values()]
    summary = batches.measurement_summary(values)
    summary["p90"] = batches.measurement_summary(group_medians)["p90"]
    summary["independent_groups"] = len(distinct)
    return summary


def advice_counts(triplets):
    receipts = [item for trial in triplets for item in trial["advice"]]
    reasons = defaultdict(int)
    for item in receipts:
        reasons[item["reason"]] += 1
    return {"source_trials": len(receipts), "requested": sum(item["requested"] for item in receipts),
            "available": sum(item["available"] for item in receipts), "used": sum(item["used"] for item in receipts),
            "probe_passed": sum(item["probe_passed"] is True for item in receipts),
            "matches_baseline_crf": sum(item["matches_baseline_crf"] is True for item in receipts),
            "baseline_crf_comparisons": sum(item["matches_baseline_crf"] is not None for item in receipts),
            "changes_order": sum(item["used"] and item["changes_order"] is True for item in receipts),
            "elapsed_ms": sum(item["elapsed_ms"] for item in receipts), "reasons": dict(reasons)}


def aggregate_triplets(triplets, source_groups):
    groups = defaultdict(list)
    for triplet in triplets:
        groups[(triplet["kind"], triplet["profile"], triplet["target"])].append(triplet)
        if triplet["kind"] == "individual":
            groups[(triplet["kind"], "all", triplet["target"])].append(triplet)
    aggregates = []
    for (kind, profile, target), trials in sorted(groups.items()):
        record = {"kind": kind, "profile": profile, "target": target, "rounds": len(trials),
                  "sources": len({identity for trial in trials for identity in trial["ids"]}),
                  "advice": advice_counts(trials), "comparisons": {}}
        for name, base, candidate in COMPARISONS:
            measured = [trial for trial in trials if trial["comparisons"][name]["wall_saved_ms"] is not None]
            use = [trial for trial in measured if kind == "individual"
                   and any(item["used"] for item in trial["advice"])]
            timing = lambda trial: trial["comparisons"][name]["wall_saved_percent"]
            result = {"rounds": len(measured),
                      "base_elapsed_ms": sum(trial[base]["batch"]["elapsed_ms"] for trial in measured),
                      "candidate_elapsed_ms": sum(trial[candidate]["batch"]["elapsed_ms"] for trial in measured),
                      "wall_saved_percent": timing_summary(measured, timing, source_groups),
                      "when_advice_used_percent": timing_summary(use, timing, source_groups)}
            for key in ("lost_publications", "added_publications", "larger_outputs", "extra_output_bytes",
                        "invariant_violations"):
                result[key] = sum(trial["comparisons"][name][key] for trial in measured)
            record["comparisons"][name] = result
        aggregates.append(record)
    return aggregates


def save_summary(work, summary):
    groups = {item["id"]: item["group"] for item in summary.get("sources", [])}
    summary["aggregates"] = aggregate_triplets(summary["triplets"], groups)
    batches.write_summary(work, summary)


def arguments():
    parser = argparse.ArgumentParser(description=__doc__)
    batches.add_common_arguments(parser, default_repeats=3)
    parser.add_argument("--chronology", type=Path, required=True, help="private TSV capture rank by group")
    parser.add_argument("--cutoff-lag-seconds", type=int, default=0,
                        help="move the frozen date back to test history cutoff sensitivity")
    mixed = parser.add_mutually_exclusive_group()
    mixed.add_argument("--mixed-batch", action="store_true", help="also measure the complete reserve as one batch")
    mixed.add_argument("--mixed-only", action="store_true", help="measure only the complete reserve")
    args = batches.parse_arguments(parser)
    if not 0 <= args.cutoff_lag_seconds <= 31_536_000:
        parser.error("--cutoff-lag-seconds must be between zero and one year")
    return args


def main():
    args = arguments()
    try:
        args.work.mkdir(parents=True)
    except OSError:
        print("Cannot create a fresh experiment directory", file=sys.stderr)
        return 2
    summary = {"schema": 1, "status": "in_progress", "targets": args.targets, "repeats": args.repeats,
               "cutoff_lag_seconds": args.cutoff_lag_seconds, "calibration": [], "triplets": [],
               "source_integrity_verified": False}
    checkpoint = args.checkpoint = batches.CampaignCheckpoint(args.work, summary)
    reason = None
    try:
        summary["host"] = batches.host_context(args.processors)
        checkpoint.phase("MANIFEST")
        older, reserve = partition(batches.manifest_cases(args.corpus), read_chronology(args.chronology))
        reserve = select_reserve(args, reserve)
        summary["sources"] = [case.public_labels() for case in reserve]
        checkpoint.phase("INITIAL_INTEGRITY")
        source_identities = source_digests([*older, *reserve], checkpoint)
        checkpoint.phase("PREPARING")
        classpaths, summary["versions"] = batches.prepare(args, "history", batches.HERE / "history/Av1SettingSearch.patch")
        calibration, manifest = seed(args, older, classpaths["baseline"], summary)
        checkpoint.phase("CAMPAIGN")
        run_campaign(args, reserve, classpaths, calibration, manifest, summary)
        checkpoint.phase("FINAL_INTEGRITY")
        if source_digests([*older, *reserve], checkpoint) != source_identities:
            raise batches.BenchError("The sources changed between the compared batches")
        summary["source_integrity_verified"] = True
        incomplete = any(trial[arm]["status"] != "complete" for trial in summary["triplets"] for arm in STRATEGIES)
        violated = any(item["invariant_violations"] for trial in summary["triplets"]
                       for item in trial["comparisons"].values())
        summary["status"] = "incomplete" if incomplete or violated else "complete"
        state = "INCOMPLETE" if incomplete or violated else "COMPLETE"
    except KeyboardInterrupt:
        summary["status"], state = "incomplete", "CANCELLED"
    except Exception as failure:
        summary["status"], state = "incomplete", "FAILED"
        reason = failure.reason if isinstance(failure, batches.SourceAvailabilityError) else None
        print("The benchmark could not complete its campaign", file=sys.stderr)
    save_summary(args.work, summary)
    checkpoint.finish(summary, state, reason)
    return 0 if state == "COMPLETE" else 1


if __name__ == "__main__":
    sys.exit(main())
