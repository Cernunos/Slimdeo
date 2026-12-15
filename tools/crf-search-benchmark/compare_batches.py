#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Run the descending and experimental CRF searches in paired, fresh Slimdeo batches."""

import argparse
from collections import defaultdict
import csv
from dataclasses import dataclass
import itertools
import json
import math
import os
from pathlib import Path
import platform
import re
import shutil
import signal
import statistics
import subprocess
import sys
import time


HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
DRIVER = "cernunos.slimdeo.bootstrap.MeasureCrfBatch"
TARGETS = (95, 97, 99)
STRATEGIES = ("baseline", "adaptive")
MANIFEST_COLUMNS = ("id", "group", "path", "profile", "cohort")
LABEL = re.compile(r"[A-Za-z0-9._-]{1,120}\Z")
REASON_LABEL = re.compile(r"(?=.{1,120}\Z)[A-Za-z0-9._-]+(?::[A-Za-z0-9._-]+)*\Z")
MANIFEST_LABEL = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]{0,63}\Z")
ROW_INTEGERS = ("source_bytes", "candidate_bytes", "published_bytes", "crf",
                "peak_temporary_bytes", "chroma_frames")
ROW_NUMBERS = ("full_vmaf", "validation_ms", "sampling_ms", "encoding_ms", "verification_ms", "publication_ms",
               "chroma_min_cb_psnr", "chroma_min_cr_psnr", "chroma_required_psnr")
BATCH_INTEGERS = ("target", "rows", "ready", "published", "source_bytes_total", "source_bytes_published",
                  "published_bytes", "saved_bytes")
BATCH_NUMBERS = ("elapsed_ms", "planning_ms", "conversion_ms", "restore_ms", "report_ms")
UNFINISHED_STATES = {"PENDING", "RUNNING", "PREPARED", "NOT_RUN", "INTERRUPTED", "FAILED"}


class BenchError(Exception):
    """A benchmark contract failure that can be reported without revealing paths."""


@dataclass(frozen=True)
class Case:
    id: str
    group: str
    path: Path
    profile: str
    cohort: str

    def public_labels(self):
        return {key: getattr(self, key) for key in ("id", "group", "profile", "cohort")}


def label(value, pattern=LABEL):
    if not pattern.fullmatch(value):
        raise BenchError("Expected an anonymous, single-token label")
    return value


def manifest_cases(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        reader = csv.DictReader(stream, delimiter="\t")
        if tuple(reader.fieldnames or ()) != MANIFEST_COLUMNS:
            raise BenchError("Expected manifest columns " + " ".join(MANIFEST_COLUMNS))
        cases = []
        group_cohorts = {}
        for row in reader:
            if None in row or any(value is None for value in row.values()):
                raise BenchError("Malformed manifest row")
            source = (path.parent / row["path"]).resolve()
            if not row["path"] or not source.is_file() or any(char in str(source) for char in "\t\r\n"):
                raise BenchError("A manifest source is unavailable or cannot be represented in TSV")
            identity, group, profile, cohort = (
                label(row[key], MANIFEST_LABEL) for key in ("id", "group", "profile", "cohort"))
            case = Case(identity, group, source, profile, cohort)
            if group_cohorts.setdefault(case.group, case.cohort) != case.cohort:
                raise BenchError("A capture group belongs to two cohorts")
            cases.append(case)
    if len({case.id for case in cases}) != len(cases) or len({case.path for case in cases}) != len(cases):
        raise BenchError("Give each source and anonymous ID once")
    return cases


def selected_cases(args):
    full = manifest_cases(args.corpus)
    selectors = (("id", args.cases), ("profile", args.profiles), ("cohort", args.cohorts))
    for field, selected in selectors:
        if selected and not set(selected).issubset({getattr(case, field) for case in full}):
            raise BenchError("Unknown corpus selection")
    cases = [case for case in full
             if all(not selected or getattr(case, field) in selected for field, selected in selectors)]
    if not cases:
        raise BenchError("The selection contains no sources")
    return cases


def write_manifest(path, cases):
    with path.open("w", encoding="utf-8", newline="") as stream:
        stream.write("\t".join(MANIFEST_COLUMNS) + "\n")
        for case in cases:
            stream.write("\t".join(str(getattr(case, key)) for key in MANIFEST_COLUMNS) + "\n")


def rows(path, delimiter="\t"):
    with path.open(encoding="utf-8", newline="") as stream:
        return list(csv.DictReader(stream, delimiter=delimiter))


def optional_number(row, field, convert=float):
    raw = row[field]
    if raw == "":
        return None
    value = convert(raw)
    if not math.isfinite(value):
        raise BenchError("A metric is not finite")
    return value


def parse_attempts(path, case_count):
    attempts = defaultdict(list)
    if path.is_file():
        for raw in rows(path, delimiter=","):
            index = int(raw["row_index"])
            if not 0 <= index < case_count:
                raise BenchError("An attempt refers to an unknown input row")
            attempts[index].append({
                "scope": label(raw["scope"]),
                "crf": int(raw["crf"]),
                "outcome": label(raw["outcome"]),
                "reason": label(raw["outcome_code"], REASON_LABEL) if raw["outcome_code"] else None,
                "elapsed_ms": optional_number(raw, "elapsed_ms"),
                "vmaf": optional_number(raw, "vmaf_score"),
                "coverage": label(raw["vmaf_coverage"]) if raw["vmaf_coverage"] else None,
                "frames": optional_number(raw, "frames", int),
            })
    return attempts


def parse_run(work, cases, target):
    raw_rows = rows(work / "metrics.tsv")
    (raw_batch,) = rows(work / "batch.tsv")
    batch = {key: int(raw_batch[key]) for key in BATCH_INTEGERS}
    batch.update({key: optional_number(raw_batch, key) for key in BATCH_NUMBERS})
    if batch["rows"] != len(cases) or batch["target"] != target or len(raw_rows) != len(cases):
        raise BenchError("The driver returned metrics for a different lot")
    if not batch["elapsed_ms"] or batch["elapsed_ms"] < 0:
        raise BenchError("The driver did not measure batch wall time")
    attempts = parse_attempts(work / "attempts.csv", len(cases))
    results = []
    for index, (case, raw) in enumerate(zip(cases, raw_rows, strict=True)):
        labels = case.public_labels()
        if any(expected != raw[key] for key, expected in labels.items()):
            raise BenchError("The driver returned metrics in a different order")
        result = {**labels, "state": label(raw["state"]),
                  "reason": label(raw["reason"], REASON_LABEL) if raw["reason"] else None}
        result.update({key: optional_number(raw, key, int) for key in ROW_INTEGERS})
        result.update({key: optional_number(raw, key) for key in ROW_NUMBERS})
        result["original_unchanged"] = raw["original_unchanged"] == "true"
        result["attempts"] = attempts[index]
        result["excerpt_attempts"] = sum(attempt["scope"] == "EXCERPTS" for attempt in attempts[index])
        result["full_attempts"] = sum(attempt["scope"] == "FULL_FILE" for attempt in attempts[index])
        results.append(result)
    return batch, results


def verified_frames(row):
    return next((attempt["frames"] for attempt in reversed(row["attempts"])
                 if attempt["coverage"] == "FULL_FILE" and attempt["outcome"] == "PASSED"), None)


def publish_issues(row, target):
    issues = []
    if row["state"] in UNFINISHED_STATES:
        issues.append("unsuccessful_driver_row")
    if not row["original_unchanged"]:
        issues.append("source_identity")
    if row["state"] == "PUBLISHED":
        if row["full_vmaf"] is None or row["full_vmaf"] < target:
            issues.append("publication_quality")
        size = row["published_bytes"]
        if size is None or row["source_bytes"] is None or not 0 < size < row["source_bytes"]:
            issues.append("publication_size")
        frame_count = verified_frames(row)
        if frame_count is None or frame_count < 1:
            issues.append("publication_coverage")
        chroma = (row["chroma_min_cb_psnr"], row["chroma_min_cr_psnr"], row["chroma_required_psnr"])
        if frame_count is None or frame_count < 1 or row["chroma_frames"] != frame_count \
                or None in chroma or min(chroma[:2]) < chroma[2]:
            issues.append("publication_chroma")
    return issues


def compare_pair(baseline, adaptive, target):
    comparison = {"rows": [], "lost_publications": 0, "added_publications": 0, "larger_outputs": 0,
                  "extra_output_bytes": 0, "invariant_violations": 0, "wall_saved_ms": None,
                  "wall_saved_percent": None}
    if baseline["status"] != "complete" or adaptive["status"] != "complete":
        return comparison
    for old, new in zip(baseline["rows"], adaptive["rows"], strict=True):
        old_published = old["state"] == "PUBLISHED"
        new_published = new["state"] == "PUBLISHED"
        lost = old_published and not new_published
        added = new_published and not old_published
        sized = old_published and new_published and None not in (old["published_bytes"], new["published_bytes"])
        larger = sized and new["published_bytes"] > old["published_bytes"]
        extra = new["published_bytes"] - old["published_bytes"] if larger else 0
        issues = {"baseline": publish_issues(old, target), "adaptive": publish_issues(new, target)}
        if old["source_bytes"] != new["source_bytes"]:
            issues["adaptive"].append("different_source_bytes")
        if old_published and new_published and (verified_frames(old) != verified_frames(new)
                                               or old["chroma_frames"] != new["chroma_frames"]):
            issues["adaptive"].append("different_measurement_coverage")
        comparison["rows"].append({"id": old["id"], "lost_publication": lost, "added_publication": added,
                                   "larger_output": larger, "extra_output_bytes": extra, "issues": issues})
        comparison["lost_publications"] += lost
        comparison["added_publications"] += added
        comparison["larger_outputs"] += larger
        comparison["extra_output_bytes"] += extra
        comparison["invariant_violations"] += sum(map(len, issues.values()))
    base_ms = baseline["batch"]["elapsed_ms"]
    comparison["wall_saved_ms"] = base_ms - adaptive["batch"]["elapsed_ms"]
    comparison["wall_saved_percent"] = 100 * comparison["wall_saved_ms"] / base_ms
    return comparison


def measurement_summary(values):
    if not values:
        return {"n": 0, "median": None, "p90": None}
    values = sorted(values)
    return {"n": len(values), "median": statistics.median(values),
            "p90": values[math.ceil(0.9 * len(values)) - 1] if len(values) >= 10 else None}


def cohort_aggregates(pairs):
    groups = defaultdict(list)
    for pair in pairs:
        groups[(pair["kind"], pair["profile"], pair["cohort"], pair["target"])].append(pair)
    aggregates = []
    for (kind, profile, cohort, target), group in sorted(groups.items()):
        measured = [pair for pair in group if pair["comparison"]["wall_saved_ms"] is not None]
        aggregate = {"kind": kind, "profile": profile, "cohort": cohort, "target": target,
                     "pairs_requested": len(group), "pairs_measured": len(measured),
                     "distinct_sources": len({case for pair in group for case in pair["ids"]}),
                     "wall_saved_percent": measurement_summary([p["comparison"]["wall_saved_percent"] for p in measured])}
        for condition in STRATEGIES:
            aggregate[f"{condition}_elapsed_ms"] = measurement_summary(
                [p[condition]["batch"]["elapsed_ms"] for p in measured])
        for key in ("lost_publications", "added_publications", "larger_outputs", "extra_output_bytes",
                    "invariant_violations"):
            aggregate[key] = sum(p["comparison"][key] for p in measured)
        aggregates.append(aggregate)
    return aggregates


def pair_order(scenario, repeat):
    return STRATEGIES if (scenario + repeat) % 2 == 0 else STRATEGIES[::-1]


def locate_tool(value):
    located = shutil.which(str(value))
    if not located:
        raise BenchError("A required executable is unavailable")
    return Path(located).resolve()


def first_line(executable, flag):
    result = subprocess.run([executable, flag], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            encoding="utf-8", errors="replace", timeout=20, check=True)
    return result.stdout.splitlines()[0]


def prepare(args, variant="adaptive", patch=None):
    args.java = locate_tool(args.java)
    args.javac = locate_tool(args.javac)
    suffix = ".exe" if os.name == "nt" else ""
    ffmpeg = locate_tool(args.media / ("ffmpeg" + suffix) if args.media else "ffmpeg")
    ffprobe = locate_tool(args.media / ("ffprobe" + suffix) if args.media else "ffprobe")
    if ffmpeg.parent != ffprobe.parent:
        raise BenchError("Use FFmpeg and ffprobe from the same qualified build directory")
    args.media = ffmpeg.parent
    baseline = args.classes.resolve()
    if not baseline.is_dir():
        raise BenchError("Compile the application before comparing searches")
    tools = args.work / "driver-classes"
    experimental_classes = args.work / f"{variant}-classes"
    tools.mkdir()
    experimental_classes.mkdir()
    experimental = HERE / variant
    preparation = [sys.executable, HERE / "adaptive/prepare.py", "--output", args.work / f"{variant}-source"]
    if patch is not None:
        preparation.extend(("--patch", patch))
    compiled_source = subprocess.run(preparation, cwd=ROOT, timeout=60, encoding="utf-8",
                                     stdout=subprocess.PIPE, check=True).stdout.strip()
    generated = Path(compiled_source).resolve()
    if not generated.is_relative_to(args.work) or not generated.is_file():
        raise BenchError("The adaptive preparation did not return its generated source")
    run_compiler(args, baseline, tools, [HERE / "MeasureCrfBatch.java"])
    overlays = sorted((experimental / "src/main/java").rglob("*.java"))
    if not overlays:
        raise BenchError("The experimental search sources are missing")
    run_compiler(args, baseline, experimental_classes, [generated, *overlays])
    classpaths = {"baseline": os.pathsep.join(map(str, (tools, baseline))),
                  variant: os.pathsep.join(map(str, (tools, experimental_classes, baseline)))}
    versions = {"java": first_line(args.java, "--version"), "ffmpeg": first_line(ffmpeg, "-version"),
                "ffprobe": first_line(ffprobe, "-version")}
    return classpaths, versions


def run_compiler(args, baseline, destination, sources):
    subprocess.run([args.javac, "-encoding", "UTF-8", "-cp", str(baseline), "-d", destination, *sources],
                   check=True, timeout=120)


def stop_process_tree(process):
    if os.name == "nt":
        subprocess.run(["taskkill", "/F", "/T", "/PID", str(process.pid)],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=15, check=False)
    else:
        try:
            os.killpg(process.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
    process.wait(timeout=15)


# Mirror only the anonymous, fixed-schema progress records; native diagnostics may contain private paths.
PROGRESS_RECORD = re.compile(rb"SLIMDEO_PROGRESS row=[0-9]+ state=(?:RUNNING|PUBLISHED|REJECTED|CONFLICT|FAILED|INTERRUPTED|NOT_RUN) "
                             rb"stage=(?:VALIDATING|SAMPLING|ENCODING|VERIFYING|PUBLISHING|CORPUS_FINGERPRINT|-) "
                             rb"attempt=(?:[0-9]+|-) fraction=(?:[01]\.[0-9]{4}|-) "
                             rb"bytes=(?:[0-9]+|-) total=(?:[0-9]+|-) average_bps=(?:[0-9]+|-) elapsed_ms=(?:[0-9]+|-)"
                             rb"(?: max_attempts=(?:[0-9]+|-) encoder=(?:libsvtav1|libaom-av1|av1_amf|-) "
                             rb"setting_kind=(?:CRF|Q_INDEX|-) setting=(?:[0-9]+|-))?"
                             rb"(?: batch_ms=[0-9]+ row_ms=[0-9]+ stage_ms=[0-9]+ since_change_ms=[0-9]+ "
                             rb"activity=(?:MEASURED|UNMEASURED|NO_RECENT_PROGRESS|ENDED) eta_ms=(?:[0-9]+|-) heartbeat=[01])?\r?\n")


def mirror_progress(log):
    while True:
        start = log.tell()
        line = log.readline(4096)
        if not line.endswith(b"\n") and len(line) < 4096:
            log.seek(start)
            return
        if PROGRESS_RECORD.fullmatch(line):
            print(line.decode("ascii").strip(), flush=True)


def wait_with_progress(process, log_path, timeout):
    deadline = time.monotonic() + timeout
    with log_path.open("rb") as reader:
        while True:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise subprocess.TimeoutExpired(process.args, timeout)
            try:
                code = process.wait(timeout=min(1, remaining))
            except subprocess.TimeoutExpired:
                mirror_progress(reader)
                continue
            mirror_progress(reader)
            return code


def run_condition(args, classpath, parent, manifest, cases, target, condition, *, java_options=(), keep_work=None, include_diagnostic=False):
    work = parent / condition
    command = [args.java, "-XX:-UsePerfData", f"-XX:ActiveProcessorCount={args.processors}",
               f"-Dslimdeo.media.dir={args.media}", *java_options, "-cp", classpath, DRIVER, work, str(target), manifest]
    log_path = parent / f"{condition}.log"
    print(f"Starting condition: {condition}", flush=True)
    with log_path.open("wb") as log:
        start = time.perf_counter_ns()
        with subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT,
                              start_new_session=os.name != "nt") as process:
            try:
                code = wait_with_progress(process, log_path, args.timeout_seconds)
            except subprocess.TimeoutExpired:
                stop_process_tree(process)
                return {"status": "timeout"}
            except BaseException:
                stop_process_tree(process)
                raise
        process_ms = (time.perf_counter_ns() - start) / 1e6
    if code != 0:
        return {"status": "driver_exit", "returncode": code, "process_ms": process_ms}
    try:
        batch, results = parse_run(work, cases, target)
        diagnostic = json.loads((work / "report.json").read_text(encoding="utf-8")) if include_diagnostic else None
        if diagnostic is not None and (diagnostic.get("format") != "slimdeo-batch-diagnostic"
                                       or diagnostic.get("row_count") != len(cases)):
            raise BenchError("Diagnostic report does not match the batch")
    except (OSError, KeyError, TypeError, ValueError, BenchError):
        return {"status": "invalid_metrics", "process_ms": process_ms}
    if not (args.keep_work if keep_work is None else keep_work):
        shutil.rmtree(work)
        (parent / f"{condition}.log").unlink()
    receipt = {"status": "complete", "process_ms": process_ms, "batch": batch, "rows": results}
    if diagnostic is not None:
        receipt["diagnostic"] = diagnostic
    return receipt


def scenarios(cases, targets, mixed_batch):
    yield from (("individual", (case,), target) for case, target in itertools.product(cases, targets))
    if mixed_batch and len(cases) > 1:
        yield from (("mixed_batch", tuple(cases), target) for target in targets)


def run_campaign(args, cases, classpaths, summary):
    for index, (kind, members, target) in enumerate(scenarios(cases, args.targets, args.mixed_batch)):
        scenario = args.work / "runs" / f"{index + 1:04d}"
        scenario.mkdir(parents=True)
        manifest = scenario / "input.private.tsv"
        write_manifest(manifest, members)
        labels = [case.id for case in members]
        for repeat in range(args.repeats):
            working = scenario / f"{repeat + 1:02d}"
            working.mkdir()
            order = pair_order(index, repeat)
            pair = {"kind": kind, "ids": labels, "target": target, "repeat": repeat + 1, "order": order,
                    "profile": members[0].profile if kind == "individual" else "mixed",
                    "cohort": members[0].cohort if kind == "individual" else "mixed"}
            print(f"{kind} {' '.join(labels)} VMAF {target} pair {repeat + 1}: {' then '.join(order)}", flush=True)
            for condition in order:
                pair[condition] = run_condition(args, classpaths[condition], working, manifest, members, target, condition)
            pair["comparison"] = compare_pair(pair["baseline"], pair["adaptive"], target)
            summary["pairs"].append(pair)
            save_summary(args.work, summary)


def write_summary(work, summary):
    temporary = work / "summary.tmp.json"
    temporary.write_text(json.dumps(summary, indent=2, allow_nan=False) + "\n", encoding="utf-8")
    temporary.replace(work / "summary.json")


def save_summary(work, summary):
    summary["aggregates"] = cohort_aggregates(summary["pairs"])
    write_summary(work, summary)


def positive_integer(raw):
    try:
        value = int(raw)
    except ValueError as error:
        raise argparse.ArgumentTypeError("Expected a positive integer") from error
    if value < 1:
        raise argparse.ArgumentTypeError("Expected a positive integer")
    return value


def add_common_arguments(parser, default_repeats=2):
    parser.add_argument("work", type=Path, help="new directory for the experiment and its anonymized summary")
    parser.add_argument("--corpus", type=Path, required=True, help="private TSV manifest")
    parser.add_argument("--classes", type=Path, default=ROOT / "target/classes")
    parser.add_argument("--media", type=Path)
    parser.add_argument("--java", default="java")
    parser.add_argument("--javac", default="javac")
    parser.add_argument("--targets", type=int, nargs="+", choices=TARGETS, default=TARGETS)
    parser.add_argument("--repeats", type=positive_integer, default=default_repeats)
    parser.add_argument("--processors", type=positive_integer, default=min(4, os.cpu_count() or 1))
    parser.add_argument("--timeout-seconds", type=positive_integer, default=1800)
    parser.add_argument("--cases", nargs="+")
    parser.add_argument("--profiles", nargs="+")
    parser.add_argument("--keep-work", action="store_true", help="retain successful arms and private native logs locally")


def parse_arguments(parser):
    args = parser.parse_args()
    args.targets = list(dict.fromkeys(args.targets))
    args.work = args.work.resolve()
    return args


def arguments():
    parser = argparse.ArgumentParser(description=__doc__)
    add_common_arguments(parser)
    parser.add_argument("--cohorts", nargs="+")
    parser.add_argument("--mixed-batch", action="store_true", help="also measure all selected sources in a single batch")
    return parse_arguments(parser)


def host_context(processors):
    processor = platform.processor()
    if not processor and platform.system() == "Linux":
        try:
            for line in Path("/proc/cpuinfo").read_text(encoding="utf-8").splitlines():
                key, _, value = line.partition(":")
                if key.strip() == "model name":
                    processor = value.strip()
                    break
        except OSError:
            pass
    return {"os": platform.system(), "release": platform.release(), "architecture": platform.machine(),
            "processor": processor or None, "logical_cpus": os.cpu_count(), "java_active_processors": processors}


def main():
    args = arguments()
    summary = {"schema": 1, "status": "in_progress", "targets": args.targets, "repeats": args.repeats,
               "host": host_context(args.processors), "pairs": []}
    try:
        cases = selected_cases(args)
        args.work.mkdir(parents=True)
    except (BenchError, OSError):
        print("Cannot open the selected manifest or create a fresh experiment directory", file=sys.stderr)
        return 2
    try:
        classpaths, versions = prepare(args)
        summary["versions"] = versions
        summary["sources"] = [case.public_labels() for case in cases]
        run_campaign(args, cases, classpaths, summary)
        incomplete = any(arm["status"] != "complete"
                         for pair in summary["pairs"] for arm in (pair["baseline"], pair["adaptive"]))
        violated = any(pair["comparison"]["invariant_violations"] for pair in summary["pairs"])
        summary["status"] = "incomplete" if incomplete or violated else "complete"
    except (BenchError, OSError, subprocess.SubprocessError, KeyboardInterrupt):
        summary["status"] = "incomplete"
        print("The benchmark could not complete its planned campaign", file=sys.stderr)
    save_summary(args.work, summary)
    return 0 if summary["status"] == "complete" else 1


if __name__ == "__main__":
    sys.exit(main())
