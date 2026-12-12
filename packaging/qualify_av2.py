# SPDX-License-Identifier: AGPL-3.0-only
"""Compare AV2 and AV1 on a synthetic fixture and probe AV2 in Matroska."""

import argparse
import hashlib
import json
import shutil
import subprocess
import tempfile
import time
from pathlib import Path


TARGETS = (95, 97, 99)
QUALITY_LEVELS = {"AV1": (8, 16, 24, 28, 34), "AV2": (80, 100, 156)}
WIDTH, HEIGHT = 192, 108
FRAME_COUNT = 8
FRAME_RATE = "25/1"
STREAM_FIELDS = ("width", "height", "pix_fmt", "r_frame_rate", "nb_read_frames")


def executable(value):
    path = shutil.which(value)
    if path is None:
        raise argparse.ArgumentTypeError(f"executable not found: {value}")
    return str(Path(path).resolve())


def run(work, *arguments, check=True):
    result = subprocess.run(
        arguments, cwd=work, stdin=subprocess.DEVNULL, capture_output=True,
        encoding="utf-8", errors="replace", timeout=180, check=False,
    )
    if check and result.returncode:
        detail = result.stderr.strip()[-1800:] or result.stdout.strip()[-1800:]
        raise RuntimeError(f"{Path(arguments[0]).name} exited with {result.returncode}\n{detail}")
    return result


def probe(work, tool, name):
    result = run(work, tool, "-v", "error", "-select_streams", "v",
                 "-count_frames", "-show_entries", f"stream=codec_name,{','.join(STREAM_FIELDS)}",
                 "-of", "json", name, check=False)
    if result.returncode or result.stderr.strip():
        return None, result.stderr.strip()
    streams = json.loads(result.stdout)["streams"]
    if len(streams) != 1:
        return None, f"Expected one video stream, found {len(streams)}"
    return streams[0], None


def same_video_shape(stream, reference):
    return stream is not None and all(stream.get(field) == reference[field] for field in STREAM_FIELDS)


def measure(work, tools, reference, codec, setting):
    label = f"{codec.lower()}-{setting}"
    ivf = f"{label}.ivf"
    decoded = ivf
    started = time.monotonic()
    if codec == "AV1":
        run(work, tools.ffmpeg, "-v", "error", "-n", "-i", "reference.y4m",
            "-c:v", "libsvtav1", "-preset", "8", "-crf", str(setting),
            "-svtav1-params", "lp=2", "-f", "ivf", ivf)
    else:
        run(work, tools.avmenc, "--ivf", "--good", "--cpu-used=9", "--threads=2", "--disable-warning-prompt",
            "--end-usage=q", f"--qp={setting}", "-o", ivf, "reference.y4m")
    encode_seconds = round(time.monotonic() - started, 3)
    if codec == "AV2":
        decoded = f"{label}.y4m"
        run(work, tools.avmdec, "--threads=2", "-o", decoded, ivf)
    stream, error = probe(work, tools.ffprobe, decoded)
    if not same_video_shape(stream, reference):
        raise RuntimeError(f"{label}: decoded video differs from reference shape: {error or stream}")

    log = f"{label}.json"
    run(work, tools.ffmpeg, "-v", "error", "-i", decoded, "-i", "reference.y4m",
        "-filter_complex",
        "[0:v][1:v]libvmaf=model=version=vmaf_v0.6.1:n_threads=2:shortest=1:repeatlast=0"
        f":log_fmt=json:log_path={log}",
        "-an", "-f", "null", "-")
    scores = json.loads((work / log).read_text(encoding="utf-8"))
    if len(scores["frames"]) != FRAME_COUNT:
        raise RuntimeError(f"{label}: expected {FRAME_COUNT} VMAF frame scores")
    return {
        "codec": codec, "quality_setting": "CRF" if codec == "AV1" else "QP",
        "setting": setting, "ivf_bytes": (work / ivf).stat().st_size,
        "encode_seconds": encode_seconds, "vmaf": scores["pooled_metrics"]["vmaf"]["mean"],
        "frames": len(scores["frames"]),
    }


def test_matroska(work, tools, reference):
    ivf, mkv = f"av2-{QUALITY_LEVELS['AV2'][0]}.ivf", "av2-probe.mkv"
    mux = run(work, tools.ffmpeg, "-v", "warning", "-n", "-i", ivf, "-map", "0:v:0",
              "-c:v", "copy", "-f", "matroska", mkv, check=False)
    stream, error = probe(work, tools.ffprobe, mkv)
    return {
        "mux_exit_code": mux.returncode, "mux_diagnostics": mux.stderr.strip(),
        "probe_diagnostics": error, "probed_stream": stream,
        "readable_av2_video_track": mux.returncode == 0 and same_video_shape(stream, reference)
        and stream.get("codec_name") == "av2",
    }


def qualify(work, tools):
    versions = {
        name: run(work, getattr(tools, name), "-version").stdout.splitlines()[0]
        for name in ("ffmpeg", "ffprobe")
    }
    for name in ("avmenc", "avmdec"):
        help_output = run(work, getattr(tools, name), "--help")
        versions[name] = next(
            (line.strip() for line in (help_output.stdout + help_output.stderr).splitlines()
             if "AOMedia Project AV2" in line),
            None,
        )
        if versions[name] is None:
            raise RuntimeError(f"{name} did not identify itself as an AV2 tool")

    run(work, tools.ffmpeg, "-v", "error", "-n", "-f", "lavfi", "-i", f"testsrc2=size={WIDTH}x{HEIGHT}:rate=25",
        "-frames:v", str(FRAME_COUNT), "-pix_fmt", "yuv420p", "reference.y4m")
    source = work / "reference.y4m"
    digest = hashlib.sha256(source.read_bytes()).hexdigest()
    reference, error = probe(work, tools.ffprobe, source.name)
    expected = dict(zip(STREAM_FIELDS, (WIDTH, HEIGHT, "yuv420p", FRAME_RATE, str(FRAME_COUNT))))
    if not same_video_shape(reference, expected):
        raise RuntimeError(f"Unexpected reference stream: {error or reference}")

    try:
        attempts = [
            measure(work, tools, reference, codec, setting)
            for codec, settings in QUALITY_LEVELS.items() for setting in settings
        ]
        matroska = test_matroska(work, tools, reference)
    finally:
        if hashlib.sha256(source.read_bytes()).hexdigest() != digest:
            raise RuntimeError("The reference fixture changed")

    best = {}
    for target in TARGETS:
        best[target] = {
            codec: min((attempt for attempt in attempts if attempt["codec"] == codec
                        and attempt["vmaf"] >= target), key=lambda attempt: attempt["ivf_bytes"], default=None)
            for codec in QUALITY_LEVELS
        }
    return {
        "tools": versions, "reference": reference, "reference_sha256": digest,
        "vmaf_model": "vmaf_v0.6.1", "attempts": attempts,
        "smallest_tested_at_target": best, "matroska_probe": matroska,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("ffmpeg", "ffprobe", "avmenc", "avmdec"):
        parser.add_argument(f"--{name}", type=executable, default=name)
    tools = parser.parse_args()
    try:
        with tempfile.TemporaryDirectory(prefix="slimdeo-av2-qualification-") as directory:
            report = qualify(Path(directory), tools)
    except (OSError, RuntimeError, subprocess.TimeoutExpired) as error:
        parser.exit(1, f"AV2 qualification failed: {error}\n")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
