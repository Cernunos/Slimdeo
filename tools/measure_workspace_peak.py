#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Measure concurrent files and reported allocated blocks beside the actual MKV destination."""

import argparse
import concurrent.futures
import csv
import hashlib
import json
import os
import selectors
import shutil
import signal
import stat
import statistics
import subprocess
import time
from dataclasses import dataclass
from pathlib import Path


RESULT_FIELDS = (
    "source_bytes", "target_vmaf", "analysis_stage_peak", "mkv_center", "mkv_upper", "mkv_status",
    "sample_vmaf", "sample_crf", "analysis_stage_bytes", "analysis_error", "analysis_ms", "conversion_ms",
    "outcome", "candidate_bytes", "actual_vmaf", "actual_crf", "cleanup_warning", "conversion_stage_peak",
    "conversion_stage_bytes", "profile", "inspected_frames", "inspected_duration_ns", "inspected_width",
    "inspected_height", "prepared_bytes", "sampled_mkv_bytes", "forecast_work_peak", "forecast_retained_output",
)
CASE_FIELDS = ("split", "family", "scene", "source", "sha256", "audio_mode", "width", "height", "fps", "frames", "seed")
ORACLE_FIELDS = (
    "logical_peak", "allocated_peak", "peak_phase", "allocation_peak_phase", "prior_link_logical_bytes",
    "after_link_logical_bytes", "prior_link_allocated_bytes", "after_link_allocated_bytes", "link_proof",
    "valid_snapshots", "racing_snapshots", "max_sample_gap_ms", "oracle_agrees_with_stage_peak",
    "destination_device", "retained_allocated_bytes", "output_sha256",
)


@dataclass(frozen=True)
class Case:
    values: dict
    source: Path


def manifest_rows(root, split):
    with (root / split / "sources.tsv").open(encoding="utf-8", newline="") as manifest:
        rows = list(csv.DictReader(manifest, delimiter="\t"))
    if not rows or any(row.get("split") != split for row in rows):
        raise ValueError(f"Empty or incorrect split under {root / split}")
    return rows


def selected_cases(families, split, limit):
    cases = []
    for spec in families:
        family, separator, raw_path = spec.partition("=")
        if not separator or not family:
            raise ValueError("A source family must have the form FAMILY=CORPUS_DIRECTORY")
        root = Path(raw_path).resolve(strict=True)
        rows = [row for row in manifest_rows(root, split) if row["family"] == family]
        if not rows:
            raise ValueError(f"Unknown family {family} in {root / split}")
        if split != "edge":
            companion = "calibration" if split == "reserve" else "reserve"
            other_digests = {row["sha256"] for row in manifest_rows(root, companion)}
            if any(row["sha256"] in other_digests for row in rows):
                raise ValueError(f"Calibration and reserved sources share a digest for {family}")
        for row in rows[:limit]:
            directory = (root / split).resolve(strict=True)
            source = (directory / row["source"]).resolve(strict=True)
            if source.parent != directory or not source.is_file():
                raise ValueError(f"A source is outside the expected split: {source}")
            cases.append(Case(row, source))
    if len({case.values["sha256"] for case in cases}) != len(cases):
        raise ValueError("Expected distinct case digests within one run")
    return cases


def require_source(case):
    with case.source.open("rb") as source:
        digest = hashlib.file_digest(source, "sha256").hexdigest()
    if digest != case.values["sha256"]:
        raise AssertionError(f"Source digest changed: {case.source}")


def snapshot(case_directory):
    """Count each regular inode once. Allocated bytes include the staging directories."""
    files = {}
    visited = set()
    logical = allocated = 0
    pending = list(case_directory.glob(".slimdeo-*"))
    while pending:
        path = pending.pop()
        attributes = path.lstat()
        identity = attributes.st_dev, attributes.st_ino
        if identity in visited:
            continue
        visited.add(identity)
        allocated += attributes.st_blocks * 512
        if stat.S_ISDIR(attributes.st_mode):
            pending.extend(path.iterdir())
        elif stat.S_ISREG(attributes.st_mode):
            logical += attributes.st_size
            files[str(path.relative_to(case_directory))] = [attributes.st_size, attributes.st_blocks * 512]
        else:
            raise AssertionError(f"Unexpected object in the private workspace: {path}")
    return {"logical": logical, "allocated": allocated, "files": files}


class Observer:
    def __init__(self, path):
        self.path = path
        self.phase = "BEFORE_ANALYSIS"
        self.logical_peak = {"logical": 0}
        self.allocated_peak = {"allocated": 0}
        self.phase_peaks = {}
        self.before = {}
        self.after = {}
        self.link_identity = None
        self.valid = self.racing = 0
        self.previous_sample = None
        self.max_gap_ms = 0.0
        self.events = []

    def observe(self, boundary=None):
        now = time.monotonic()
        try:
            observed = snapshot(self.path)
        except FileNotFoundError:
            if boundary is not None:
                raise
            self.racing += 1
            return None
        self.valid += 1
        if observed["files"] and self.previous_sample is not None:
            self.max_gap_ms = max(self.max_gap_ms, (now - self.previous_sample) * 1000)
        self.previous_sample = now
        observed["phase"] = self.phase
        if observed["logical"] > self.logical_peak["logical"]:
            self.logical_peak = observed
        if observed["allocated"] > self.allocated_peak["allocated"]:
            self.allocated_peak = observed
        phase = self.phase_peaks.setdefault(self.phase, {"logical": {"logical": 0}, "allocated": {"allocated": 0}})
        for field in ("logical", "allocated"):
            if observed[field] > phase[field][field]:
                phase[field] = observed
        if boundary is not None:
            self.events.append(observed | {"event": boundary})
        return observed

    def boundary(self, request):
        label, _, candidate = request.partition("\t")
        observed = self.observe(label)
        if label.startswith("STAGE_"):
            self.phase = label.removeprefix("STAGE_")
        elif label in {"BEFORE_LINK", "AFTER_LINK"}:
            staged = Path(candidate)
            if not staged.relative_to(self.path).parts[0].startswith(".slimdeo-"):
                raise AssertionError("Publication uses an unexpected workspace")
            attributes = staged.lstat()
            destination = self.path / "output.mkv"
            identity = attributes.st_dev, attributes.st_ino
            if label == "BEFORE_LINK":
                if destination.exists() or attributes.st_nlink != 1:
                    raise AssertionError("The candidate is already linked before publication")
                self.link_identity = identity
                self.before = observed
            else:
                published = destination.lstat()
                if (identity != self.link_identity or identity != (published.st_dev, published.st_ino)
                        or attributes.st_nlink != 2 or published.st_size != attributes.st_size):
                    raise AssertionError("The two names do not identify one unchanged inode")
                self.after = observed

    def measurements(self, result):
        published = result["outcome"] == "PUBLISHED"
        retained = 0
        if published:
            final = (self.path / "output.mkv").lstat()
            if (not self.before or not self.after or self.link_identity != (final.st_dev, final.st_ino)
                    or final.st_nlink != 1):
                raise AssertionError("A publication was missing its two observations or failed to clean its staging link")
            retained = final.st_blocks * 512
        if list(self.path.glob(".slimdeo-*")):
            raise AssertionError(f"The conversion workspace was not cleaned in {self.path}")
        if published and self.logical_peak["logical"] < int(result["candidate_bytes"]):
            raise AssertionError("The independent observer missed the candidate")
        return {
            "logical_peak": self.logical_peak["logical"], "allocated_peak": self.allocated_peak["allocated"],
            "peak_phase": self.logical_peak.get("phase", ""),
            "allocation_peak_phase": self.allocated_peak.get("phase", ""),
            "prior_link_logical_bytes": self.before.get("logical", ""),
            "after_link_logical_bytes": self.after.get("logical", ""),
            "prior_link_allocated_bytes": self.before.get("allocated", ""),
            "after_link_allocated_bytes": self.after.get("allocated", ""),
            "link_proof": "ONE_INODE" if published else "NO_PUBLICATION",
            "valid_snapshots": self.valid, "racing_snapshots": self.racing,
            "max_sample_gap_ms": round(self.max_gap_ms, 3),
            "oracle_agrees_with_stage_peak": self.logical_peak["logical"] >= int(result["conversion_stage_peak"]),
            "destination_device": self.path.stat().st_dev, "retained_allocated_bytes": retained,
        }


def measure(case, number, output, options):
    require_source(case)
    if shutil.disk_usage(output).free < options.min_free_gib * 1024 ** 3:
        raise OSError(f"Not enough free space to start another measurement in {output}")
    directory = output / f"{number:03d}"
    directory.mkdir()
    observer = Observer(directory)
    command = [options.java, "-XX:-UsePerfData", f"-Dslimdeo.media.dir={options.media_dir}", "-cp", options.classpath,
               "MeasureWorkspacePeak", str(case.source), str(directory), case.values["target_vmaf"],
               case.values["audio_mode"]]
    result = None
    with (directory / "worker.stderr").open("w", encoding="utf-8") as errors, selectors.DefaultSelector() as selector:
        worker = subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=errors,
                                  text=True, encoding="utf-8", start_new_session=True)
        try:
            selector.register(worker.stdout, selectors.EVENT_READ)
            expires = time.monotonic() + options.timeout
            while selector.get_map():
                if time.monotonic() > expires:
                    raise TimeoutError(f"Conversion exceeded the benchmark deadline: {case.source}")
                observer.observe()
                for key, _ in selector.select(options.sample_ms / 1000):
                    line = key.fileobj.readline()
                    if not line:
                        selector.unregister(key.fileobj)
                        continue
                    channel, _, payload = line.rstrip("\n").partition("\t")
                    if channel == "SNAP":
                        observer.boundary(payload)
                        worker.stdin.write("continue\n")
                        worker.stdin.flush()
                    elif channel == "RESULT":
                        result = dict(zip(RESULT_FIELDS, payload.split("\t"), strict=True))
                    else:
                        raise ValueError(f"Unrecognized worker message: {line}")
            if worker.wait(timeout=5) != 0 or result is None:
                raise RuntimeError(f"Conversion worker failed. See {directory / 'worker.stderr'}")
        finally:
            if worker.poll() is None:
                os.killpg(worker.pid, signal.SIGKILL)
                worker.wait(timeout=5)
            worker.stdin.close()
            worker.stdout.close()
    require_source(case)
    readings = observer.measurements(result)
    published = directory / "output.mkv"
    readings["output_sha256"] = ""
    if result["outcome"] == "PUBLISHED":
        with published.open("rb") as media:
            readings["output_sha256"] = hashlib.file_digest(media, "sha256").hexdigest()
        if options.prune_published:
            published.unlink()
    with (directory / "peaks-and-boundaries.json").open("x", encoding="utf-8") as details:
        json.dump({"logical_peak": observer.logical_peak, "allocated_peak": observer.allocated_peak,
                   "phase_peaks": observer.phase_peaks, "boundaries": observer.events},
                  details, ensure_ascii=False, indent=2)
    return {field: case.values[field] for field in CASE_FIELDS} | result | readings


def qualify(rows):
    report = {}
    for family in dict.fromkeys(row["family"] for row in rows):
        cases = [row for row in rows if row["family"] == family]
        published = [row for row in cases if row["outcome"] == "PUBLISHED"]
        eligible = [row for row in published if int(row["forecast_work_peak"]) > 0]
        ratios = [int(row["forecast_work_peak"]) / row["allocated_peak"] for row in eligible]
        logical = [int(row["forecast_work_peak"]) / row["logical_peak"] for row in eligible]
        covered = sum(ratio >= 1 for ratio in ratios)
        coverage = covered / len(eligible) if eligible else 0
        median = statistics.median(ratios) if ratios else None
        usable = all(row["oracle_agrees_with_stage_peak"] for row in eligible)
        report[family] = {
            "sources": len(cases), "published": len(published), "with_forecast": len(eligible),
            "published_without_forecast": len(published) - len(eligible),
            "refused_or_failed": len(cases) - len(published), "covered_allocated_peaks": covered,
            "allocated_coverage": coverage, "allocated_median_ratio": median,
            "allocated_ratio_range": [min(ratios), max(ratios)] if ratios else [],
            "logical_coverage": sum(ratio >= 1 for ratio in logical) / len(logical) if logical else 0,
            "logical_median_ratio": statistics.median(logical) if logical else None,
            "uncovered_scenes": [row["scene"] for row, ratio in zip(eligible, ratios, strict=True) if ratio < 1],
            "oracle_agrees_with_diagnostics": usable,
            "meets_thresholds": usable and len(eligible) >= 12 and coverage >= 0.9 and median <= 1.5,
        }
    return report


def volume_sequence(rows):
    """Use measured peaks and retained inodes in execution order, once per destination device."""
    volumes = {}
    for row in rows:
        volume = volumes.setdefault(row["destination_device"], {"actual_peak": 0, "actual_retained": 0,
                                                               "forecast_peak": 0, "forecast_retained": 0,
                                                               "partial_forecast": False, "operations": []})
        previous = volume["actual_retained"]
        predicted_previous = volume["forecast_retained"]
        volume["actual_peak"] = max(volume["actual_peak"], previous + row["allocated_peak"])
        volume["actual_retained"] += row["retained_allocated_bytes"]
        forecast_peak = int(row["forecast_work_peak"])
        if forecast_peak and not volume["partial_forecast"]:
            volume["forecast_peak"] = max(volume["forecast_peak"], predicted_previous + forecast_peak)
            volume["forecast_retained"] += int(row["forecast_retained_output"])
        else:
            volume["partial_forecast"] = True
        volume["operations"].append({
            "source": row["scene"], "family": row["family"], "outcome": row["outcome"],
            "prior_retained": previous, "current_peak": row["allocated_peak"],
            "cumulative_demand": previous + row["allocated_peak"], "retained_output": row["retained_allocated_bytes"],
        })
    return volumes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="New directory on the measured destination volume")
    parser.add_argument("split", choices=("calibration", "reserve", "edge"))
    parser.add_argument("--source", action="append", required=True, metavar="FAMILY=PATH")
    parser.add_argument("--classpath", required=True, help="Slimdeo's compiled classes and the compiled Java worker")
    parser.add_argument("--media-dir", type=Path, required=True)
    parser.add_argument("--java", default="java")
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--timeout", type=int, default=300)
    parser.add_argument("--sample-ms", type=float, default=2)
    parser.add_argument("--limit", type=int, help="Optional per-family limit for an instrument check")
    parser.add_argument("--qualify", action="store_true", help="Check the reserved-corpus thresholds after measuring")
    parser.add_argument("--volume", type=Path, action="append",
                        help="Existing destination volume root, repeat to use round-robin assignment")
    parser.add_argument("--min-free-gib", type=float, default=0,
                        help="Stop before a new measurement when its destination has less remaining space")
    parser.add_argument("--prune-published", action="store_true",
                        help="Remove newly published bench outputs after capturing their metrics and SHA-256")
    options = parser.parse_args()
    if not 1 <= options.sample_ms <= 20 or options.workers < 1 or options.timeout < 1:
        parser.error("Expected 1–20 ms between samples and positive worker and timeout values")
    if options.qualify and (options.split != "reserve" or options.limit is not None):
        parser.error("Qualification requires the complete reserved split")
    if options.volume and options.workers != 1:
        parser.error("A multi-volume sequence requires exactly one worker")
    if options.prune_published and options.workers == 1:
        parser.error("A recorded volume sequence requires previous publications to stay on disk")
    if options.min_free_gib < 0:
        parser.error("The free-space floor must be nonnegative")
    options.media_dir = options.media_dir.resolve(strict=True)
    output = options.output.resolve()
    output.mkdir()
    destinations = [output]
    if options.volume:
        destinations = [root.resolve(strict=True) / f"workspace-bench-{output.name}" for root in options.volume]
        for destination in destinations:
            destination.mkdir()
    cases = selected_cases(options.source, options.split, options.limit)
    print(f"{options.split}: {len(cases)} sources, {options.workers} workers, {options.sample_ms:g} ms between samples, "
          f"{options.media_dir}", flush=True)
    rows = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=options.workers) as workers, \
            (output / "measurements.tsv").open("x", encoding="utf-8", newline="") as report:
        writer = csv.DictWriter(report, fieldnames=CASE_FIELDS + RESULT_FIELDS + ORACLE_FIELDS,
                                delimiter="\t", lineterminator="\n")
        writer.writeheader()
        tasks = [workers.submit(measure, case, number, destinations[(number - 1) % len(destinations)], options)
                 for number, case in enumerate(cases, 1)]
        for task in tasks:
            result = task.result()
            writer.writerow(result)
            report.flush()
            rows.append(result)
            print(f"{result['family']} {result['scene']} {result['outcome']} "
                  f"logical {result['logical_peak']}, allocated {result['allocated_peak']}", flush=True)
    if options.workers == 1:
        (output / "volume-sequence.json").write_text(json.dumps(volume_sequence(rows), indent=2) + "\n", encoding="utf-8")
    if options.qualify:
        qualification = qualify(rows)
        encoded = json.dumps(qualification, ensure_ascii=False, indent=2)
        (output / "qualification.json").write_text(encoded + "\n", encoding="utf-8")
        print(encoded, flush=True)
        if not all(report["meets_thresholds"] for report in qualification.values()):
            raise SystemExit(1)


if __name__ == "__main__":
    main()
