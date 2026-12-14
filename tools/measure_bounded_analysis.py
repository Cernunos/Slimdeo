#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Alternate warmed main/candidate analyses, then measure source reads separately."""

import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import tempfile


HERE = Path(__file__).resolve().parent
FIELDS = (
    "elapsed_ms", "verdict", "crf", "vmaf", "mkv_estimate", "bounded_preflight", "jvm_source_bytes",
    "validating_ms", "validating_temporary_bytes", "sampling_ms", "sampling_temporary_bytes",
)
NATIVE_FIELDS = (
    "ffprobe_source_bytes", "ffprobe_source_seeks", "ffmpeg_source_bytes", "ffmpeg_source_seeks",
    "ffmpeg_decoded_source_frames", "ffprobe_reported_source_frames",
)
AVIO_READ = re.compile(rb"Statistics: (\d+) bytes read, (\d+) seeks")
VIDEO_DECODED = re.compile(rb"Input stream #\d+:\d+ \(video\): [^\r\n]*? (\d+) frames decoded;")
FRAME_XML = re.compile(rb"<frame(?:\s[^>]*|)>")


def command_input(args, source):
    """Source instrumentation covers the app commands that read one local input."""
    if str(source) not in args:
        return False
    inputs = [args[i + 1] for i, item in enumerate(args[:-1]) if item == "-i"]
    if inputs and inputs != [str(source)]:
        raise ValueError(f"Native source measurement requires a single input: {inputs}")
    return True


def logging_flags(args):
    return [index + 1 for index, value in enumerate(args[:-1]) if value in ("-v", "-loglevel")]


def verbose(args):
    result = list(args)
    flags = logging_flags(args)
    if not flags:
        result[:0] = ["-loglevel", "verbose"]
    for index in flags:
        result[index] = "verbose"
    return result


def measure_native(tool, args):
    binary = Path(os.environ["SLIMDEO_BENCH_NATIVE"]) / tool
    source = Path(os.environ["SLIMDEO_BENCH_SOURCE"])
    if not command_input(args, source):
        os.execv(binary, [str(binary), *args])
    probe_frames = tool == "ffprobe" and any(
        item == "-show_frames" or "frame=" in item for item in args)
    with tempfile.TemporaryFile() as diagnostic:
        process = subprocess.Popen(
            [str(binary), *verbose(args)],
            stdout=subprocess.PIPE if probe_frames else None,
            stderr=diagnostic)
        reported_frames = 0
        if probe_frames:
            with process.stdout as stdout:
                for line in stdout:
                    reported_frames += sum(
                        b'media_type=' not in frame or b'media_type="video"' in frame
                        for frame in FRAME_XML.findall(line))
                    sys.stdout.buffer.write(line)
                sys.stdout.buffer.flush()
        status = process.wait()
        diagnostic.seek(0)
        recorded = diagnostic.read()
        avio = AVIO_READ.findall(recorded)
        frames = sum(int(value) for value in VIDEO_DECODED.findall(recorded))
        with Path(os.environ["SLIMDEO_BENCH_NATIVE_LOG"]).open("a", encoding="utf-8") as log:
            log.write(json.dumps({
                "tool": tool,
                "input_reads": [int(bytes_read) for bytes_read, _ in avio],
                "input_seeks": [int(seeks) for _, seeks in avio],
                "ffmpeg_decoded_frames": frames,
                "ffprobe_reported_frames": reported_frames,
                "status": status,
                "command": args,
            }, ensure_ascii=False) + "\n")
        flags = logging_flags(args)
        if flags and args[flags[-1]] == "verbose":
            # A bounded excerpt command uses these diagnostics to make its own budget decision.
            sys.stderr.buffer.write(recorded)
        elif status != 0:
            sys.stderr.buffer.write(recorded[-4000:])
        return status


def instrumented_path(work):
    path = work / "native"
    path.mkdir()
    for tool in ("ffmpeg", "ffprobe"):
        wrapper = path / tool
        args = shlex.join((sys.executable, str(Path(__file__).resolve()), "--native-tool", tool))
        wrapper.write_text(f'#!/bin/sh\nexec {args} "$@"\n', encoding="utf-8")
        wrapper.chmod(0o755)
    return path


class AnalysisSession:
    def __init__(self, java, classes, media, source, audio, work, instrumentation=None):
        self.diagnostic = (work / "java.log").open("w+", encoding="utf-8")
        self.process = subprocess.Popen(
            [str(java), "-XX:-UsePerfData", f"-Dslimdeo.media.dir={media}", "-cp", str(classes),
             str(HERE / "MeasureBoundedAnalysis.java"), str(source), audio, str(work / "staging")],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=self.diagnostic,
            text=True, encoding="utf-8", bufsize=1, env=instrumentation)
        try:
            for reply in self.process.stdout:
                if reply.strip() == "ready":
                    break
            else:
                self.fail("JVM did not start")
        except BaseException:
            self.close()
            raise

    def fail(self, message):
        self.diagnostic.seek(0)
        raise RuntimeError(f"{message}\n{self.diagnostic.read()}")

    def measure(self, report=None):
        self.process.stdin.write(f"{report or 'measure'}\n")
        self.process.stdin.flush()
        while raw := self.process.stdout.readline():
            fields = raw.rstrip("\n").split("\t")
            if len(fields) == len(FIELDS):
                return dict(zip(FIELDS, fields, strict=True))
        self.fail("No analysis result")

    def close(self):
        try:
            if self.process.poll() is None:
                try:
                    self.process.stdin.write("quit\n")
                    self.process.stdin.flush()
                    self.process.wait(timeout=30)
                except (BrokenPipeError, subprocess.TimeoutExpired):
                    self.process.kill()
                    self.process.wait()
        finally:
            self.process.stdin.close()
            self.process.stdout.close()
            self.diagnostic.close()


def make_session(args, revision, source, audio, work):
    work.mkdir()
    return AnalysisSession(args.java, getattr(args, revision), args.media, source, audio, work)


def paired_measurements(args, source, audio, work, writer, output):
    sessions = {}
    try:
        for revision in ("main", "candidate"):
            session = make_session(args, revision, source, audio, work / revision)
            sessions[revision] = session
            session.measure()
        for pair in range(1, args.repetitions + 1):
            order = ("main", "candidate") if pair % 2 else ("candidate", "main")
            for position, revision in enumerate(order, 1):
                fields = sessions[revision].measure()
                writer.writerow(dict(pair=pair, position=position, revision=revision, **fields))
                output.flush()
    finally:
        for session in sessions.values():
            session.close()


def instrumented_measurement(args, revision, source, audio, work):
    work.mkdir()
    native_log = work / "native.jsonl"
    environment = dict(os.environ, SLIMDEO_BENCH_NATIVE=str(args.media), SLIMDEO_BENCH_SOURCE=str(source),
                       SLIMDEO_BENCH_NATIVE_LOG=str(native_log))
    session = AnalysisSession(args.java, getattr(args, revision), instrumented_path(work),
                              source, audio, work, instrumentation=environment)
    try:
        fields = session.measure(work / "java.jfr")
    finally:
        session.close()
    commands = [json.loads(line) for line in native_log.read_text(encoding="utf-8").splitlines()]
    # A local, single-input command must provide exactly one input counter.
    # Missing observations (for instance an externally terminated probe) must not be interpreted as zero bytes.
    if any(len(command["input_reads"]) != 1 for command in commands):
        raise RuntimeError(f"Missing or ambiguous AVIO counters in {native_log}")
    summary = {"revision": revision, **fields}
    for tool in ("ffprobe", "ffmpeg"):
        selected = [command for command in commands if command["tool"] == tool]
        summary.update({
            f"{tool}_source_bytes": sum(sum(command["input_reads"]) for command in selected),
            f"{tool}_source_seeks": sum(sum(command["input_seeks"]) for command in selected),
        })
    summary["ffmpeg_decoded_source_frames"] = sum(command["ffmpeg_decoded_frames"] for command in commands)
    summary["ffprobe_reported_source_frames"] = sum(command["ffprobe_reported_frames"] for command in commands)
    return summary


def summarize_corpus(corpus, work):
    fields = ("source", "measure", "pair", "position", "revision", *FIELDS, *NATIVE_FIELDS)
    with (work / "results.tsv").open("w", encoding="utf-8", newline="") as output:
        writer = csv.DictWriter(output, fields, delimiter="\t", lineterminator="\n", restval="na")
        writer.writeheader()
        for item in corpus:
            for name in ("paired", "io"):
                with (work / item["id"] / f"{name}.tsv").open(encoding="utf-8", newline="") as stream:
                    for row in csv.DictReader(stream, delimiter="\t"):
                        if name == "io":
                            # The traced pass supplies I/O and decoded frames only.
                            for key in FIELDS:
                                if key.endswith("_ms") or "_temporary_" in key:
                                    row[key] = "na"
                        writer.writerow(dict(source=item["id"], measure=name, **row))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path, help="TSV with id, path and audio_mode columns")
    parser.add_argument("work", type=Path, help="new directory for the raw benchmark reports")
    for flag in ("java", "main", "candidate", "media"):
        parser.add_argument(f"--{flag}", required=True, type=lambda s: Path(s).resolve())
    parser.add_argument("--repetitions", type=int, default=3)
    parser.add_argument("--source", action="append", help="run only the listed IDs")
    args = parser.parse_args()
    args.manifest = args.manifest.resolve()
    args.work = args.work.resolve()
    with args.manifest.open(encoding="utf-8", newline="") as stream:
        corpus = list(csv.DictReader(stream, delimiter="\t"))
    if args.source:
        corpus = [item for item in corpus if item["id"] in args.source]
    if not corpus or args.repetitions < 1:
        parser.error("Provide at least one source and one repetition")
    args.work.mkdir()
    runtime = {}
    for tool in ("ffprobe", "ffmpeg"):
        binary = args.media / tool
        version = subprocess.check_output([str(binary), "-version"], text=True).splitlines()[0]
        with binary.open("rb") as stream:
            runtime[tool] = {"version": version, "sha256": hashlib.file_digest(stream, "sha256").hexdigest()}
    (args.work / "native.json").write_text(json.dumps(runtime, indent=2) + "\n", encoding="utf-8")
    for item in corpus:
        source = (args.manifest.parent / item["path"]).resolve()
        audio = item.get("audio_mode", "AUTO")
        folder = args.work / item["id"]
        folder.mkdir()
        print(f"Timing {item['id']}", flush=True)
        with (folder / "paired.tsv").open("w", encoding="utf-8", newline="") as output:
            writer = csv.DictWriter(output, ("pair", "position", "revision", *FIELDS),
                                    delimiter="\t", lineterminator="\n")
            writer.writeheader()
            paired_measurements(args, source, audio, folder, writer, output)
        print(f"Measuring reads and frames for {item['id']}", flush=True)
        summaries = [instrumented_measurement(args, revision, source, audio, folder / f"{revision}-io")
                     for revision in ("main", "candidate")]
        with (folder / "io.tsv").open("w", encoding="utf-8", newline="") as output:
            writer = csv.DictWriter(output, tuple(summaries[0]), delimiter="\t", lineterminator="\n")
            writer.writeheader()
            writer.writerows(summaries)
    summarize_corpus(corpus, args.work)


if __name__ == "__main__":
    if len(sys.argv) >= 3 and sys.argv[1] == "--native-tool":
        sys.exit(measure_native(sys.argv[2], sys.argv[3:]))
    main()
