#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""Generate and score the frozen synthetic short-passage qualification corpus."""

import argparse
from dataclasses import asdict, dataclass
from decimal import Decimal
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import time
import xml.etree.ElementTree as ET


FPS = 25
TARGET = 97
P5_THRESHOLD = 90
WINDOW_THRESHOLD = 75
FRAME_THRESHOLD = 70
CONSECUTIVE_THRESHOLD = 0.20
SCORE_SCALE = 1_000_000
STANDARD_MODEL = "vmaf_v0.6.1"
RECENT_MODEL = "vmaf_v1.0.16_3d0h"
COLOR = [
    "-color_range", "tv", "-colorspace", "bt709",
    "-color_trc", "bt709", "-color_primaries", "bt709",
]


@dataclass(frozen=True)
class Case:
    name: str
    size: str
    pixel_format: str
    frames: int
    source: str
    style: int
    artifact: str = "clean"
    start: int = 0
    count: int = 0
    compare_models: bool = False


CALIBRATION = (
    Case("blur-opening", "320x180", "yuv420p", 150, "motion", 13, "blur", 7, 20),
    Case("freeze-middle", "384x216", "yuv420p", 200, "fractal", 151, "freeze", 90, 18),
    Case("bands-ending", "480x270", "yuv420p10le", 160, "gradient", 23, "banding", 120, 40),
    Case("blur-short", "256x144", "yuv422p10le", 16, "motion", 2, "blur", 0, 7),
    Case("grain", "352x216", "yuv420p", 150, "grain", 193),
    Case("cut", "384x224", "yuv420p", 150, "cut", 31),
    Case("source-bands", "512x288", "yuv420p10le", 125, "source-bands", 35),
    Case("fine-texture", "544x306", "yuv422p10le", 100, "grid", 29),
)

VALIDATION = (
    Case("blur-first", "960x540", "yuv420p", 250, "grid", 47, "blur", 0, 15),
    Case("blur-middle", "352x288", "yuv422p10le", 250, "motion", 51, "blur", 100, 25),
    Case("freeze-last", "640x360", "yuv420p", 200, "fractal", 227, "freeze", 185, 15,
         compare_models=True),
    Case("bands-middle", "1920x1080", "yuv420p10le", 150, "gradient", 61, "banding", 50, 25,
         compare_models=True),
    Case("blur-very-short", "384x216", "yuv420p10le", 10, "grid", 71, "blur", 2, 8),
    Case("freeze-brief", "520x292", "yuv420p", 150, "motion", 73, "freeze", 74, 10),
    Case("fine-grain", "640x360", "yuv420p", 150, "grain", 401),
    Case("source-gradient-with-bands", "1920x1080", "yuv420p10le", 100, "source-bands", 89,
         compare_models=True),
    Case("shape-cut", "1280x720", "yuv420p", 150, "cut", 97),
    Case("source-soft-focus", "640x360", "yuv422p10le", 96, "source-blur", 101),
)

PERFORMANCE = (
    Case("uhd-detail", "3840x2160", "yuv422p10le", 25, "grid", 127),
)
LONG_PERFORMANCE = (Case("hd-long", "1280x720", "yuv420p", 750, "motion", 137),)


def source_filter(case):
    """Build the annotated reference entirely from local, deterministic filter sources."""
    frame_spec = f"s={case.size}:r={FPS}"
    sample_scale = 4 if case.pixel_format.endswith("10le") else 1
    if case.source in ("gradient", "source-bands"):
        luma = f"{sample_scale}*(16+190*mod(X/W+0.21*Y/H+N/{case.style},1))"
        if case.source == "source-bands":
            luma = f"floor(({luma})/{16 * sample_scale})*{16 * sample_scale}"
        return (
            f"color=c=gray:{frame_spec},format={case.pixel_format},"
            f"geq=lum='{luma}':cb={128 * sample_scale}:cr={128 * sample_scale}"
        )
    if case.source == "fractal":
        return (
            f"mandelbrot=size={case.size}:rate={FPS}:start_scale=3:end_scale=0.25:"
            f"end_pts={case.style},format={case.pixel_format}"
        )
    base = f"testsrc2={frame_spec},format={case.pixel_format},hue=h={case.style}"
    if case.source == "grain":
        return f"{base},noise=c0s=15:c0f=t+u:c0_seed={case.style}"
    if case.source == "cut":
        return f"{base},hue=h='if(lt(n,72),0,100)'"
    if case.source == "grid":
        return f"{base},drawgrid=w={case.style}:h={case.style - 9}:t=1:c=white@0.65"
    if case.source == "source-blur":
        return f"{base},boxblur=luma_radius=8:luma_power=2:chroma_radius=0"
    if case.source == "motion":
        return base
    raise ValueError(f"Unknown reference source {case.source}")


def candidate_filter(case):
    if case.artifact == "clean":
        return "[0:v]null[video]"
    first, last = case.start, case.start + case.count - 1
    condition = f"enable='between(n,{first},{last})'"
    if case.artifact == "blur":
        return f"[0:v]boxblur=luma_radius=12:luma_power=2:chroma_radius=0:{condition}[video]"
    if case.artifact == "freeze":
        replacement = max(0, first - 1)
        return (
            "[0:v]split[original][replacement];"
            f"[original][replacement]freezeframes=first={first}:last={last}:replace={replacement}[video]"
        )
    if case.artifact == "banding":
        step = 64 if case.pixel_format.endswith("10le") else 16
        return f"[0:v]lutyuv=y='floor(val/{step})*{step}':{condition}[video]"
    raise ValueError(f"Unknown candidate artifact {case.artifact}")


class Bench:
    def __init__(self, executable, directory):
        self.executable = executable
        self.directory = directory

    def ffmpeg(self, *arguments):
        start = time.perf_counter()
        subprocess.run(
            [self.executable, "-hide_banner", "-nostdin", "-v", "error", "-xerror", "-n",
             "-filter_threads", "1", "-filter_complex_threads", "1", *arguments],
            cwd=self.directory, check=True, timeout=300,
        )
        return time.perf_counter() - start

    def generate(self, case):
        reference, candidate = f"{case.name}-source.mkv", f"{case.name}-candidate.mkv"
        self.ffmpeg(
            "-f", "lavfi", "-i", source_filter(case), "-an", "-frames:v", str(case.frames),
            "-pix_fmt", case.pixel_format, *COLOR, "-threads", "2", "-c:v", "ffv1", reference,
        )
        source_digest = sha256(self.directory / reference)
        self.ffmpeg(
            "-threads", "1", "-i", reference, "-filter_complex", candidate_filter(case), "-map", "[video]",
            "-an", "-frames:v", str(case.frames), "-pix_fmt", case.pixel_format, *COLOR, "-threads", "2",
            "-c:v", "libaom-av1", "-cpu-used", "8", "-row-mt", "1", "-g", str(FPS * 2),
            "-b:v", "0", "-crf", "17", candidate,
        )
        return reference, candidate, source_digest

    def measure(self, case, candidate, reference, model, normalize_to_1080=False, sample="native"):
        log = f"{case.name}-{sample}-{model}.xml"
        normalization = (
            "scale=1920:1080:flags=bicubic,format=yuv420p10le," if normalize_to_1080 else ""
        )
        align = f"{normalization}settb=1/{FPS},setpts=N"
        filter_graph = (
            f"[0:v]{align}[dist];[1:v]{align}[ref];"
            f"[dist][ref]libvmaf=model=version={model}:feature=name=psnr:"
            f"n_subsample=1:shortest=1:repeatlast=0:n_threads=2:log_fmt=xml:log_path={log}"
        )
        elapsed = self.ffmpeg(
            "-threads", "1", "-i", candidate, "-threads", "1", "-i", reference,
            "-lavfi", filter_graph, "-an", "-fps_mode", "passthrough", "-f", "null", "-",
        )
        path = self.directory / log
        start = time.perf_counter()
        report = ET.parse(path).getroot()
        scores = []
        for index, frame in enumerate(report.findall("./frames/frame")):
            if frame.attrib.get("frameNum") != str(index):
                raise ValueError(f"{log}: discontinuous score sequence")
            score = Decimal(frame.attrib["vmaf"])
            if not score.is_finite() or not 0 <= score <= 100:
                raise ValueError(f"{log}: score outside the selected model range")
            scores.append(int(score * SCORE_SCALE))
        if len(scores) != case.frames:
            raise ValueError(f"{log}: {len(scores)} scores, expected {case.frames}")
        measurements = statistics_for(scores)
        analysis_ms = (time.perf_counter() - start) * 1000
        measurements.update({
            "model": model,
            "library_version": report.attrib["version"],
            "frames": len(scores),
            "ffmpeg_seconds": elapsed,
            "xml_and_statistics_ms": analysis_ms,
            "log": log,
        })
        return measurements

    def run_case(self, case, compare_v1):
        reference, candidate, digest = self.generate(case)
        result = self.measure(case, candidate, reference, STANDARD_MODEL)
        result["localized"] = intersects(result, case) if case.count else None
        result.update({
            "reference_bytes": (self.directory / reference).stat().st_size,
            "candidate_bytes": (self.directory / candidate).stat().st_size,
            "source_sha256": digest,
            "candidate_sha256": sha256(self.directory / candidate),
            "case": asdict(case),
            "comparisons": {},
        })
        if compare_v1 and case.compare_models:
            for model in (STANDARD_MODEL, RECENT_MODEL):
                try:
                    result["comparisons"][model] = self.measure(
                        case, candidate, reference, model, normalize_to_1080=True, sample="1080p10"
                    )
                except subprocess.CalledProcessError:
                    if model == STANDARD_MODEL:
                        raise
                    result["comparisons"][model] = {"unavailable": True}
        if digest != sha256(self.directory / reference):
            raise ValueError(f"{case.name}: the reference changed")
        print(
            f"{case.name}: mean={result['mean']:.2f} p5={result['p5']:.2f} "
            f"window={result['window']:.2f} longest={result['longest_below_seconds']:.2f}s "
            f"ffmpeg={result['ffmpeg_seconds']:.2f}s",
            flush=True,
        )
        return result


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def statistics_for(scores):
    count = len(scores)
    window_length = min(count, FPS)
    window_start = 0
    window_sum = sum(scores[:window_length])
    weakest_sum = window_sum
    for end in range(window_length, count):
        window_sum += scores[end] - scores[end - window_length]
        if window_sum < weakest_sum:
            weakest_sum = window_sum
            window_start = end - window_length + 1
    total, run, longest, longest_start = 0, 0, 0, 0
    for index, score in enumerate(scores):
        if score < FRAME_THRESHOLD * SCORE_SCALE:
            total += 1
            run += 1
            if run > longest:
                longest = run
                longest_start = index + 1 - run
        else:
            run = 0
    mean = sum(scores) / (count * SCORE_SCALE)
    p5 = (sorted(scores)[(count - 1) // 20] // (SCORE_SCALE // 100)) / 100
    window = weakest_sum / (window_length * SCORE_SCALE)
    longest_seconds = longest / FPS
    return {
        "mean": mean,
        "p5": p5,
        "window": window,
        "window_start_frame": window_start,
        "window_length_frames": window_length,
        "total_below_seconds": total / FPS,
        "longest_below_seconds": longest_seconds,
        "longest_start_frame": longest_start,
        "longest_length_frames": longest,
        "signals": {
            "mean": mean < TARGET,
            "p5": p5 < P5_THRESHOLD,
            "window": window < WINDOW_THRESHOLD,
            "duration": longest_seconds >= CONSECUTIVE_THRESHOLD,
            "local_rule": window < WINDOW_THRESHOLD or longest_seconds >= CONSECUTIVE_THRESHOLD,
        },
    }


def intersects(result, case):
    intervals = []
    if result["signals"]["window"]:
        intervals.append((result["window_start_frame"], result["window_length_frames"]))
    if result["signals"]["duration"]:
        intervals.append((result["longest_start_frame"], result["longest_length_frames"]))
    return any(start < case.start + case.count and case.start < start + length
               for start, length in intervals)


def classifications(results):
    positive = sum(row["case"]["count"] > 0 for row in results)
    negative = len(results) - positive
    return {
        name: {
            "missed": sum(row["case"]["count"] > 0 and not row["signals"][name] for row in results),
            "false_alarms": sum(row["case"]["count"] == 0 and row["signals"][name] for row in results),
            "defects": positive,
            "controls": negative,
        }
        for name in ("mean", "p5", "window", "duration", "local_rule")
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--partition", choices=("calibration", "validation"), required=True)
    parser.add_argument("--compare-v1", action="store_true")
    parser.add_argument("--long-performance", action="store_true")
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    resolved = shutil.which(args.ffmpeg)
    if resolved is None:
        parser.error(f"Cannot find {args.ffmpeg}")
    executable = str(Path(resolved).resolve())
    output = args.output.resolve()
    output.mkdir()
    version = subprocess.run([executable, "-version"], check=True, capture_output=True, text=True)
    bench = Bench(executable, output)
    corpus = CALIBRATION if args.partition == "calibration" else VALIDATION
    results = [bench.run_case(case, args.compare_v1) for case in corpus]
    performance_cases = PERFORMANCE if corpus == VALIDATION else ()
    if args.long_performance:
        performance_cases += LONG_PERFORMANCE
    performance = [bench.run_case(case, False) for case in performance_cases]
    report = {
        "ffmpeg": version.stdout.splitlines()[0],
        "partition": args.partition,
        "fps": FPS,
        "thresholds": {
            "target": TARGET,
            "p5_below": P5_THRESHOLD,
            "window_below": WINDOW_THRESHOLD,
            "frame_below": FRAME_THRESHOLD,
            "consecutive_seconds": CONSECUTIVE_THRESHOLD,
        },
        "classifications": classifications(results),
        "correctly_localized": sum(row["localized"] is True for row in results),
        "results": results,
        "performance": performance,
    }
    (output / "results.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
