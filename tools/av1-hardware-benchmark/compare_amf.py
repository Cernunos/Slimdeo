#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""Compare the real CPU pipeline with a disposable AMF overlay and measured CPU fallback."""

import argparse
import json
import os
from pathlib import Path
import platform
import re
import subprocess
import sys
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / "tools/crf-search-benchmark"))
import compare_batches as batches
from compare_history import source_digests
from generate_corpus import generate

SOURCE = Path("src/main/java/cernunos/slimdeo/infrastructure/ffmpeg/FfmpegAv1Encoder.java")
TRIAL = "cernunos.slimdeo.infrastructure.ffmpeg.AmfTrial"
DEVICE = re.compile(r"Using device ([0-9a-f]{4}):([0-9a-f]{4}) \(([^\r\n]{1,120})\)", re.I)


def create_overlay(source, change, directory):
    directory = directory.resolve()
    generated = directory / SOURCE
    generated.parent.mkdir(parents=True)
    original = source.read_text(encoding="utf-8")
    generated.write_text(original, encoding="utf-8", newline="\n")
    # Normalize Windows CRLF inputs and keep patch paths relative to the generated source tree.
    patch_bytes = change.read_text(encoding="utf-8").encode("utf-8")
    environment = {**os.environ, "GIT_CEILING_DIRECTORIES": str(directory.parent)}
    subprocess.run(["git", "apply", "--no-index", "--include=" + SOURCE.as_posix(), "-"],
                   cwd=directory, env=environment, input=patch_bytes, check=True, timeout=30)
    if generated.read_text(encoding="utf-8") == original:
        raise batches.BenchError("The AMF patch did not modify the generated encoder")
    return generated


def prepare(args):
    args.java = batches.locate_tool(args.java)
    suffix = ".exe" if os.name == "nt" else ""
    ffmpeg = batches.locate_tool(args.media / ("ffmpeg" + suffix))
    ffprobe = batches.locate_tool(args.media / ("ffprobe" + suffix))
    args.media = ffmpeg.parent
    if ffprobe.parent != args.media:
        raise batches.BenchError("The qualified tools must come from the same directory")
    args.amf_ffmpeg = batches.locate_tool(args.amf_ffmpeg)
    if args.prepared:
        baseline, driver, overlay = (args.prepared / name for name in ("classes", "driver-classes", "amf-classes"))
        if not all(directory.is_dir() for directory in (baseline, driver, overlay)):
            raise batches.BenchError("The prepared qualification classes are incomplete")
    else:
        args.javac = batches.locate_tool(args.javac)
        baseline = args.classes.resolve()
        if not baseline.is_dir():
            raise batches.BenchError("Compile Slimdeo before running the qualification")
        driver, overlay = args.work / "driver-classes", args.work / "amf-classes"
        driver.mkdir()
        overlay.mkdir()
        generated = create_overlay(ROOT / SOURCE, HERE / "FfmpegAv1Encoder.patch", args.work / "amf-source")
        batches.run_compiler(args, baseline, driver, [batches.HERE / "MeasureCrfBatch.java"])
        classes = list((HERE / "src/main/java").rglob("*.java"))
        contracts = list((HERE / "src/test/java").rglob("*.java"))
        batches.run_compiler(args, baseline, overlay, [generated, *classes, *contracts])
    classpaths = {"cpu": os.pathsep.join(map(str, (driver, baseline))),
                  "amf": os.pathsep.join(map(str, (driver, overlay, baseline)))}
    subprocess.run([args.java, "-cp", classpaths["amf"],
                    "cernunos.slimdeo.infrastructure.ffmpeg.AmfTrialContract"],
                   check=True, timeout=30)
    grid = subprocess.check_output([args.java, "-cp", classpaths["amf"], TRIAL, "grid"],
                                   encoding="utf-8", timeout=30)
    args.grid = {int(slot): int(q_index) for slot, q_index in
                 (line.split("\t") for line in grid.splitlines())}
    versions = {"java": batches.first_line(args.java, "--version"),
                "proof_ffmpeg": batches.first_line(ffmpeg, "-version"),
                "proof_ffprobe": batches.first_line(ffprobe, "-version"),
                "amf_ffmpeg": batches.first_line(args.amf_ffmpeg, "-version")}
    return classpaths, versions, ffmpeg


def engine_identity(prepared=None):
    if prepared:
        metadata = json.loads((prepared / "revision.json").read_text(encoding="utf-8"))
        revision = metadata.get("revision", "")
        if not re.fullmatch(r"[0-9a-f]{40}", revision):
            raise batches.BenchError("The prepared engine revision is invalid")
        return {"revision": revision, "prepared": True}
    revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, encoding="ascii", timeout=30).strip()
    tracked_changes = subprocess.check_output(["git", "status", "--porcelain", "--untracked-files=no"],
                                               cwd=ROOT, timeout=30)
    return {"revision": revision, "tracked_worktree_clean": not tracked_changes.strip()}


def native(args, command, timeout=30):
    return subprocess.run([str(args.amf_ffmpeg), *command], stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT, encoding="utf-8", errors="replace", timeout=timeout)


def driver_inventory():
    command = ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
               "Get-CimInstance Win32_VideoController | Select-Object Name,DriverVersion | ConvertTo-Json -Compress"]
    result = subprocess.run(command, capture_output=True, encoding="utf-8", errors="replace", timeout=30, check=True)
    records = json.loads(result.stdout)
    return [records] if isinstance(records, dict) else records


def windows_host_details():
    if platform.system() != "Windows":
        return {}
    command = ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
               "$cpu = @(Get-CimInstance Win32_Processor | Select-Object Name,NumberOfCores,NumberOfLogicalProcessors); "
               "$ram = (Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory; "
               "@{processors=$cpu; memory_bytes=$ram} | ConvertTo-Json -Compress"]
    try:
        result = subprocess.run(command, capture_output=True, encoding="utf-8", errors="replace", timeout=30, check=True)
        facts = json.loads(result.stdout)
        processors = [{"model": row["Name"].strip(), "cores": int(row["NumberOfCores"]),
                       "logical_processors": int(row["NumberOfLogicalProcessors"])} for row in facts["processors"]]
        return {"processors": processors, "memory_bytes": int(facts["memory_bytes"])}
    except (OSError, subprocess.SubprocessError, ValueError, TypeError, KeyError, AttributeError):
        return {"inventory_status": "UNAVAILABLE"}


def capability(args):
    start = time.perf_counter_ns()
    report = {"encoder_listed": False, "device": None, "driver_version": args.driver_version,
              "adapter_index": args.adapter, "decoding": "CPU", "status": "ENCODER_LIST_FAILED"}
    try:
        encoders = native(args, ["-hide_banner", "-nostdin", "-encoders"])
        if encoders.returncode:
            return report
        report["encoder_listed"] = any(re.match(r"^\s*V\S*\s+av1_amf\s", line)
                                       for line in encoders.stdout.splitlines())
        if not report["encoder_listed"]:
            report["status"] = "ENCODER_NOT_IN_BUILD"
            return report
        if platform.system() != "Windows":
            report["status"] = "WINDOWS_DEVICE_UNAVAILABLE"
            # Opening an encoder on this host is a separate observation, without qualifying a Windows adapter.
            session = native(args, ["-hide_banner", "-nostdin", "-v", "error", "-f", "lavfi",
                                    "-i", "testsrc2=size=1280x720:rate=12", "-frames:v", "1",
                                    "-c:v", "av1_amf", "-rc", "cqp", "-qp_i", "100", "-qp_p", "100",
                                    "-f", "null", "-"])
            report["native_session"] = "OPENED" if session.returncode == 0 else "FAILED"
            return report
        opened = native(args, ["-hide_banner", "-nostdin", "-v", "verbose", "-init_hw_device",
                               f"d3d11va=slimdeo:{args.adapter}", "-f", "lavfi", "-i", "color=size=16x16:rate=1",
                               "-frames:v", "1", "-f", "null", "-"])
        devices = DEVICE.findall(opened.stdout)
        if opened.returncode or len(devices) != 1:
            report["status"] = "DEVICE_OPEN_FAILED"
            return report
        vendor, device, model = devices[0]
        if vendor.lower() != "1002":
            report["status"] = "ADAPTER_NOT_AMD"
            return report
        report["device"] = {"vendor_id": vendor, "device_id": device, "model": model}
        if args.expected_gpu and args.expected_gpu.casefold() != model.casefold():
            report["status"] = "ADAPTER_MODEL_MISMATCH"
            return report
        inventory = driver_inventory()
        report["driver_confirmed"] = any(row.get("Name", "").casefold() == model.casefold()
                                         and row.get("DriverVersion") == args.driver_version for row in inventory)
        report["adapter_count"] = len(inventory)
        report["status"] = "DEVICE_OPENED" if report["driver_confirmed"] else "DRIVER_UNCONFIRMED"
        return report
    except (OSError, subprocess.TimeoutExpired, subprocess.CalledProcessError, ValueError, TypeError):
        report["status"] = "NATIVE_PROBE_FAILED"
        return report
    finally:
        report["elapsed_ms"] = (time.perf_counter_ns() - start) / 1e6


def transfer_roundtrip(args, probes):
    receipts = []
    convert = "scale=iw:ih:flags=neighbor:in_range=tv:out_range=tv,format=nv12"
    filters = {"cpu": convert, "roundtrip": convert + ",hwupload,hwdownload,format=nv12"}
    device = ["-init_hw_device", f"d3d11va=slimdeo:{args.adapter}", "-filter_hw_device", "slimdeo"]
    for case in probes:
        for repeat in range(2):
            for mode in ("cpu", "roundtrip") if repeat == 0 else ("roundtrip", "cpu"):
                command = ["-hide_banner", "-nostdin", "-v", "error", "-xerror"]
                if mode == "roundtrip":
                    command.extend(device)
                command.extend(["-i", str(case.path), "-map", "0:V:0", "-an", "-vf", filters[mode], "-f", "null", "-"])
                start = time.perf_counter_ns()
                try:
                    result = native(args, command, timeout=120)
                    status = "complete" if result.returncode == 0 else "failed"
                except (OSError, subprocess.TimeoutExpired):
                    status = "failed"
                receipts.append({"profile": case.profile, "repeat": repeat + 1, "mode": mode,
                                 "elapsed_ms": (time.perf_counter_ns() - start) / 1e6,
                                 "status": status})
    return receipts


def profile(args, classpath, case):
    command = [args.java, f"-Dslimdeo.media.dir={args.media}", "-cp", classpath, TRIAL, "eligible", case.path]
    try:
        result = subprocess.run(command, capture_output=True, encoding="utf-8", errors="replace", timeout=120)
    except (OSError, subprocess.TimeoutExpired):
        return "INSPECTION_FAILED"
    value = result.stdout.strip()
    return value if result.returncode == 0 and value in ("ELIGIBLE", "PROFILE_OUTSIDE_TRIAL") else "INSPECTION_FAILED"


def translate_settings(result, grid):
    for row in result.get("rows", []):
        row["amf_q_index"] = grid[row.pop("crf")] if row["crf"] is not None else None
        row.pop("crf", None)
        for attempt in row["attempts"]:
            attempt["amf_q_index"] = grid[attempt.pop("crf")]
    for row in result.get("diagnostic", {}).get("rows", []):
        outcome = row.get("result", {})
        if "crf" in outcome:
            slot = outcome.pop("crf")
            outcome["amf_q_index"] = grid[slot] if slot is not None else None
    if "diagnostic" in result:
        result["diagnostic"]["experimental_encoder"] = "AMF_CQP"
    return result


def arm(args, classpaths, parent, cases, name, hardware=False):
    parent.mkdir()
    manifest = parent / "input.private.tsv"
    batches.write_manifest(manifest, cases)
    options = (f"-Dslimdeo.trial.amf={args.amf_ffmpeg}", f"-Dslimdeo.trial.adapter={args.adapter}") if hardware else ()
    transform = (lambda result: translate_settings(result, args.grid)) if hardware else None
    return batches.run_condition(args, classpaths["amf" if hardware else "cpu"], parent,
                                 manifest, cases, 95, name, java_options=options, include_diagnostic=True,
                                 receipt_transform=transform)


def valid_publications(result):
    return result["status"] == "complete" and all(row["state"] == "PUBLISHED"
               and not batches.publish_issues(row, 95) for row in result["rows"])


def short_proofs(args, classpaths, probes):
    receipts = []
    for case in probes:
        trial = arm(args, classpaths, args.work / ("proof-" + case.id), [case], "amf", hardware=True)
        receipts.append({"profile": case.profile, "result": trial})
        if trial["status"] != "complete":
            break
    return receipts


def hardware_allowed(receipts):
    return len(receipts) == 2 and all(valid_publications(receipt["result"]) for receipt in receipts)


def retryable(row):
    if not row["original_unchanged"] or row["published_bytes"]:
        return False
    if row["state"] == "REJECTED":
        return True
    return row["state"] == "FAILED" and bool(re.fullmatch(
        r"FAILURE:(SAMPLING|ENCODING|VERIFYING):(PROCESSING|VIDEO_DECODE|MEDIA_TRACKS)",
        row["reason"] or ""))


def candidate(args, classpaths, parent, cases, status, *, exercise_session_loss=False):
    started = time.perf_counter_ns()
    parent.mkdir()
    checks = {}
    for case in cases:
        check_start = time.perf_counter_ns()
        eligibility = profile(args, classpaths["amf"], case)
        checks[case.id] = {"profile_check": eligibility,
                           "elapsed_ms": (time.perf_counter_ns() - check_start) / 1e6}
    hardware_cases = [case for case in cases if (status == "PROVEN" or exercise_session_loss)
                      and checks[case.id]["profile_check"] == "ELIGIBLE"]
    fallback_reasons = {case.id: (status if checks[case.id]["profile_check"] == "ELIGIBLE"
                                  else checks[case.id]["profile_check"])
                        for case in cases if case not in hardware_cases}
    hardware = None
    accepted = []
    safe = True
    if hardware_cases:
        hardware = arm(args, classpaths, parent / "hardware", hardware_cases, "amf", hardware=True)
        safe = hardware["status"] == "complete"
        for row in hardware.get("rows", []):
            if row["state"] == "PUBLISHED" and not batches.publish_issues(row, 95):
                accepted.append(row)
            elif retryable(row):
                fallback_reasons[row["id"]] = row["reason"] or "HARDWARE_NOT_PUBLISHED"
            else:
                safe = False
    fallback_cases = [case for case in cases if case.id in fallback_reasons]
    fallback = None
    if safe and fallback_cases:
        checkpoint = getattr(args, "checkpoint", None)
        if checkpoint is not None:
            checkpoint.cpu_fallback(fallback_reasons[case.id] for case in fallback_cases)
        fallback = arm(args, classpaths, parent / "software", fallback_cases, "cpu")
        safe = fallback["status"] == "complete"
        accepted.extend(fallback.get("rows", []))
    by_id = {row["id"]: row for row in accepted}
    return {"status": "complete" if safe and len(by_id) == len(cases) else "incomplete",
            "checks": checks, "hardware": hardware, "fallback": fallback, "fallback_reasons": fallback_reasons,
            "rows": [by_id[case.id] for case in cases if case.id in by_id],
            "elapsed_ms": (time.perf_counter_ns() - started) / 1e6}


def compare(cpu, mixed, detection_ms, count):
    if cpu["status"] != "complete" or mixed["status"] != "complete" or len(mixed["rows"]) != count:
        return {"status": "INCOMPLETE"}
    rows = mixed["rows"]
    chosen = {"status": "complete", "rows": rows, "batch": {"elapsed_ms": mixed["elapsed_ms"] + detection_ms}}
    comparison = batches.compare_pair(cpu, chosen, 95)
    return {**comparison, "status": "complete",
            "publication_issues": comparison["invariant_violations"],
            "hardware_publications": sum(row["state"] == "PUBLISHED"
                                         for row in (mixed["hardware"] or {}).get("rows", [])),
            "cpu_publications": cpu["batch"]["published"],
            "candidate_publications": sum(row["state"] == "PUBLISHED" for row in rows),
            "cpu_saved_bytes": cpu["batch"]["saved_bytes"],
            "candidate_saved_bytes": sum(row["source_bytes"] - row["published_bytes"] for row in rows
                                         if row["state"] == "PUBLISHED"),
            "cpu_process_ms": cpu["process_ms"], "candidate_process_ms": mixed["elapsed_ms"] + detection_ms,
            "wall_saved_ms": cpu["process_ms"] - mixed["elapsed_ms"] - detection_ms,
            "wall_saved_percent": 100 * (cpu["process_ms"] - mixed["elapsed_ms"] - detection_ms) / cpu["process_ms"]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("work", type=Path)
    parser.add_argument("--corpus", type=Path, help="Anonymous manifest of additional sources")
    parser.add_argument("--media", type=Path, required=True)
    parser.add_argument("--amf-ffmpeg", type=Path, required=True)
    parser.add_argument("--adapter", type=int, required=True)
    parser.add_argument("--expected-gpu", help="Expected DXGI adapter model for this qualification")
    parser.add_argument("--driver-version", required=True, help="Display driver version, e.g. 32.0.22013.1005")
    parser.add_argument("--classes", type=Path, default=ROOT / "target/classes")
    parser.add_argument("--prepared", type=Path, help="Use the precompiled qualification kit without Git or a JDK")
    parser.add_argument("--java", default="java")
    parser.add_argument("--javac", default="javac")
    parser.add_argument("--processors", type=batches.positive_integer, default=min(4, os.cpu_count() or 1))
    parser.add_argument("--repeats", type=batches.positive_integer, default=2)
    parser.add_argument("--timeout-seconds", type=batches.positive_integer, default=3600)
    parser.add_argument("--keep-work", action="store_true")
    args = parser.parse_args()
    if args.adapter < 0 or not re.fullmatch(r"[A-Za-z0-9._-]{1,40}", args.driver_version):
        parser.error("Adapter index and driver version must be explicit technical values")
    args.work = args.work.resolve()
    args.work.mkdir()
    summary = {"schema": 1, "status": "in_progress",
               "target": 95, "trials": [], "source_integrity_verified": False}
    checkpoint = args.checkpoint = batches.CampaignCheckpoint(args.work, summary)
    reason = None
    try:
        checkpoint.phase("PREPARING")
        summary["host"] = batches.host_context(args.processors)
        summary["engine"] = engine_identity(args.prepared)
        summary["host"].update(windows_host_details())
        classpaths, summary["versions"], ffmpeg = prepare(args)
        summary["amf_q_indices"] = list(args.grid.values())
        checkpoint.phase("FIXTURES")
        generate(args.work / "fixtures", ffmpeg)
        checkpoint.phase("MANIFEST")
        fixtures = batches.manifest_cases(args.work / "fixtures/corpus.tsv")
        probes = [case for case in fixtures if case.cohort == "probe"]
        cases = [case for case in fixtures if case.cohort == "reserve"]
        if args.corpus:
            cases.extend(batches.manifest_cases(args.corpus.resolve()))
        if len({case.id for case in cases + probes}) != len(cases + probes):
            raise batches.BenchError("Duplicate anonymous source ID")
        summary["sources"] = [case.public_labels() for case in cases]
        batches.write_summary(args.work, summary)
        checkpoint.phase("INITIAL_INTEGRITY")
        identities = source_digests(cases + probes, checkpoint)
        checkpoint.phase("CAPABILITY")
        report = capability(args)
        qualification_start = time.perf_counter_ns()
        summary["capability"] = report
        if report["status"] == "DEVICE_OPENED":
            checkpoint.phase("PROOFS")
            summary["short_proofs"] = short_proofs(args, classpaths, probes)
            report["status"] = "PROVEN" if hardware_allowed(summary["short_proofs"]) else "ENCODE_OR_PROOF_FAILED"
            if report["status"] == "PROVEN":
                summary["transfer_roundtrip"] = transfer_roundtrip(args, probes)
        summary["qualification_experiment_ms"] = (time.perf_counter_ns() - qualification_start) / 1e6
        fault_passed = True
        if report["status"] == "WINDOWS_DEVICE_UNAVAILABLE" and report.get("native_session") == "FAILED":
            # There is no D3D11 session on this host. Deliberately route one disposable synthetic source
            # through the experimental encoder to exercise a real native failure and CPU restart.
            failed = candidate(args, classpaths, args.work / "session-loss", probes[:1], report["status"],
                               exercise_session_loss=True)
            fault_passed = (failed["status"] == "complete" and failed["hardware"] is not None
                            and failed["hardware"]["rows"][0]["state"] == "FAILED"
                            and failed["fallback"] is not None and valid_publications(failed["fallback"]))
            summary["session_loss_check"] = {"passed": fault_passed, "result": failed}
        for repeat in range(args.repeats):
            pair = args.work / f"pair-{repeat + 1}"
            pair.mkdir()
            trial = {"repeat": repeat + 1, "order": ["cpu", "candidate"] if repeat % 2 == 0 else ["candidate", "cpu"]}
            summary["pending_trial"] = trial
            batches.write_summary(args.work, summary)
            for name in trial["order"]:
                if name == "cpu":
                    trial["cpu"] = arm(args, classpaths, pair / "baseline", cases, "cpu")
                else:
                    trial["candidate"] = candidate(args, classpaths, pair / "candidate", cases, report["status"])
                batches.write_summary(args.work, summary)
            trial["comparison"] = compare(trial["cpu"], trial["candidate"], report["elapsed_ms"], len(cases))
            summary["trials"].append(trial)
            summary.pop("pending_trial", None)
            batches.write_summary(args.work, summary)
        if report["status"] == "PROVEN":
            after = capability(args)
            summary["capability_after"] = after
            summary["qualification_status"] = ("MEASURED_ON_DEVICE" if after["status"] == "DEVICE_OPENED"
                                                and after["device"] == report["device"] else "DEVICE_CHANGED")
        else:
            summary["qualification_status"] = "CPU_FALLBACK_ONLY"
        checkpoint.phase("FINAL_INTEGRITY")
        summary["source_integrity_verified"] = identities == source_digests(cases + probes, checkpoint)
        summary["status"] = ("complete" if summary["source_integrity_verified"] and fault_passed
                             and summary["qualification_status"] != "DEVICE_CHANGED"
                             and all(t["comparison"]["status"] == "complete"
                                     and t["comparison"]["publication_issues"] == 0 for t in summary["trials"])
                             else "incomplete")
        state = "COMPLETE" if summary["status"] == "complete" else "INCOMPLETE"
    except KeyboardInterrupt:
        summary["status"], state = "incomplete", "CANCELLED"
    except Exception as failure:
        summary["status"], state = "incomplete", "FAILED"
        reason = failure.reason if isinstance(failure, batches.SourceAvailabilityError) else None
        print("The qualification could not complete its campaign", file=sys.stderr)
    checkpoint.finish(summary, state, reason)
    return 0 if state == "COMPLETE" else 1


if __name__ == "__main__":
    sys.exit(main())
