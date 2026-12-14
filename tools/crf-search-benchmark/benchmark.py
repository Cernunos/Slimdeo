#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Measure Slimdeo's native CRF grid and replay search policies on held-out videos."""

import argparse
from concurrent.futures import ThreadPoolExecutor
import csv
from fractions import Fraction
import json
import math
import os
from pathlib import Path
import statistics
import subprocess


HERE = Path(__file__).resolve().parent
TARGETS = (95, 97, 99)
POLICIES = ("linear", "adaptive", "history_seed", "direct_history")
FULL_RETRY = {"BELOW_QUALITY_TARGET", "CHROMA_BELOW_THRESHOLD"}

# The first six sources train the history estimator. The last seven exercise it.
# In S11 and S12 complex content is present outside the middle excerpt.
FIXTURES = (
    ("S01", "train", 4, "testsrc2=s=240x136:r=24"),
    ("S02", "train", 4, "color=c=gray:s=240x136:r=24,drawgrid=w=16:h=16:t=1:c=white"),
    ("S03", "train", 4, "testsrc2=s=240x136:r=24,noise=alls=10:allf=t+u:all_seed=137"),
    ("S04", "train", 4, "cellauto=s=240x136:r=24:rule=110:random_seed=31"),
    ("S05", "train", 4, "smptebars=s=240x136:r=24,noise=alls=22:allf=t+u:all_seed=79"),
    ("S06", "train", 5, "mandelbrot=s=240x136:r=24:start_scale=2.2:end_scale=0.25:end_pts=100"),
    ("S07", "test", 4, "testsrc2=s=256x144:r=24,hflip,drawbox=x=35:y=18:w=35:h=41:c=orange@0.8:t=fill"),
    ("S08", "test", 4, "color=c=0x28466a:s=240x136:r=24,drawgrid=w=28:h=24:t=2:c=yellow"),
    ("S09", "test", 4, "testsrc2=s=256x144:r=24,vflip,noise=alls=15:allf=t+u:all_seed=319"),
    ("S10", "test", 4, "cellauto=s=256x144:r=24:rule=169:random_seed=201"),
    ("S11", "test", 9, "testsrc2=s=240x136:r=24,noise=alls=40:allf=t+u:all_seed=587:enable='lt(t,1.9)+gt(t,7)'"),
    ("S12", "test", 10, "smptehdbars=s=256x144:r=24,noise=alls=35:allf=t+u:all_seed=97:enable='lt(t,3.8)+gt(t,6.1)'"),
    ("S13", "test", 13, "mandelbrot=s=240x136:r=24:start_x=-0.65:start_y=0.1:start_scale=1.5:end_scale=0.2:end_pts=312"),
)


def native(args, name):
    return args.media / (name + ".exe" if os.name == "nt" else name)


def corpus(args):
    if args.corpus:
        with args.corpus.open(encoding="utf-8", newline="") as manifest:
            rows = csv.DictReader(manifest, delimiter="\t")
            return [{**row, "cohort": "held_out_group", "path": (args.corpus.parent / row["path"]).resolve(),
                     "order": int(row["order"]) if "order" in row else None,
                     "profile": row.get("profile", "")}
                    for row in rows]
    sources = []
    for ident, cohort, duration, lavfi in FIXTURES:
        source = args.work / "sources" / f"{ident}.mp4"
        subprocess.run([native(args, "ffmpeg"), "-nostdin", "-v", "error", "-filter_threads", "1",
                        "-f", "lavfi", "-i", lavfi, "-t", str(duration), "-pix_fmt", "yuv420p",
                        "-c:v", "libx264", "-threads:v", "2", "-crf", "15", "-g", "24", "-bf", "0",
                        "-color_range", "tv", "-colorspace", "bt709", "-color_primaries", "bt709",
                        "-color_trc", "bt709", "-movflags", "+faststart", source], check=True)
        sources.append({"id": ident, "group": ident, "cohort": cohort, "path": source,
                        "order": None, "profile": ""})
    return sources


def video_features(args, path):
    output = subprocess.check_output([native(args, "ffprobe"), "-v", "error", "-of", "json",
                                     "-select_streams", "V:0", "-show_entries",
                                     "stream=codec_name,width,height,avg_frame_rate,nb_frames,duration", path])
    video = json.loads(output)["streams"][0]
    frames = video.get("nb_frames", "N/A")
    if frames == "N/A":
        try:
            frames = float(video["duration"]) * Fraction(video["avg_frame_rate"])
        except (KeyError, ValueError, ZeroDivisionError):
            return video["codec_name"], None
    pixels = video["width"] * video["height"] * float(frames)
    density = math.log2(path.stat().st_size * 8 / pixels) if pixels > 0 else None
    return video["codec_name"], density


def measure(args, source):
    ident = source["id"]
    path = source["path"]
    results = args.work / "grids" / ident
    results.mkdir()
    with (results / "grid.tsv").open("w+", encoding="utf-8", newline="") as grid, \
            (results / "java.log").open("w", encoding="utf-8") as diagnostic:
        subprocess.run([args.java, "-XX:-UsePerfData", f"-Dslimdeo.media.dir={args.media}", "-cp", str(args.classes),
                        HERE / "MeasureCrfGrid.java", path, results / "staging"],
                       stdout=grid, stderr=diagnostic, check=True)
        grid.seek(0)
        header = next(line for line in grid if line.startswith("# preflight="))
        metadata = dict(part.split("=", 1) for part in header.strip().split()[1:])
        trials = [{
            "crf": int(trial["crf"]), "sample_vmaf": float(trial["sample_vmaf"]),
            "candidate_bytes": int(trial["candidate_bytes"]), "source_bytes": int(trial["source_bytes"]),
            "full_vmaf": float(trial["full_vmaf"]) if trial["full_vmaf"] else None,
            "sample_seconds": float(trial["sample_seconds"]), "encode_seconds": float(trial["encode_seconds"]),
            "verify_seconds": float(trial["verify_seconds"]),
            "decisions": {target: trial[f"decision_{target}"] for target in TARGETS},
        } for trial in csv.DictReader(grid, delimiter="\t")]
    if not trials or any(a["crf"] <= b["crf"] for a, b in zip(trials, trials[1:])):
        raise ValueError(f"Expected a nonempty descending CRF grid for {ident}")
    codec, density = video_features(args, path)
    print(f"Measured {ident}", flush=True)
    return {"id": ident, "group": source["group"], "cohort": source["cohort"], "codec": codec,
            "profile": source["profile"], "order": source["order"],
            "density": density, "recipe": metadata["recipe"], "trials": trials,
            "preflight_seconds": float(metadata["preflight"]), "preparation_seconds": float(metadata["preparation"])}


def linear_search(trials, target):
    tested = []
    for index, trial in enumerate(trials):
        tested.append(index)
        if trial["sample_vmaf"] >= target:
            break
    return tested[-1], tested


def adaptive_search(trials, target, first):
    fail, passing = -1, len(trials)
    tested = []
    index = first
    while passing - fail > 1:
        tested.append(index)
        if trials[index]["sample_vmaf"] >= target:
            passing = index
        else:
            fail = index
        index = (fail + passing) // 2
    return min(passing, len(trials) - 1), tested


def history_hint(video, known):
    if video["density"] is None:
        return None
    compatible = [(entry, crf) for entry, crf in known
                  if entry["density"] is not None
                  and entry["recipe"] == video["recipe"] and entry["codec"] == video["codec"]
                  and entry["profile"] == video["profile"] and entry["group"] != video["group"]
                  and (video["order"] is None or entry["order"] < video["order"])]
    compatible.sort(key=lambda known: abs(known[0]["density"] - video["density"]))
    grouped = {}
    for entry, crf in compatible:
        grouped.setdefault(entry["group"], crf)
    if len(grouped) < 2:
        return None
    estimate = statistics.median_low(list(grouped.values())[:5])
    return min(range(len(video["trials"])), key=lambda index: abs(video["trials"][index]["crf"] - estimate))


def replay(video, target, policy, seed=None):
    trials = video["trials"]
    if policy == "linear":
        start, probes = linear_search(trials, target)
    elif policy == "direct_history" and seed is not None:
        start, probes = seed, []
    else:
        start, probes = adaptive_search(trials, target, seed if policy == "history_seed" and seed is not None else 0)
    full = []
    for trial in trials[start:]:
        full.append(trial)
        decision = trial["decisions"][target]
        if decision not in FULL_RETRY:
            break
    sample_seconds = sum(trials[index]["sample_seconds"] for index in probes)
    sample_seconds += video["preparation_seconds"] if probes else 0
    return {"id": video["id"], "outcome": decision, "hint_available": seed is not None,
            "initial_crf": trials[start]["crf"], "final_crf": trial["crf"], "full_vmaf": trial["full_vmaf"],
            "source_bytes": trial["source_bytes"], "candidate_bytes": trial["candidate_bytes"],
            "excerpt_trials": len(probes), "full_trials": len(full), "sample_seconds": sample_seconds,
            "encode_seconds": sum(attempt["encode_seconds"] for attempt in full),
            "verify_seconds": sum(attempt["verify_seconds"] for attempt in full),
            "preflight_seconds": video["preflight_seconds"]}


def summarize(results):
    published = [result for result in results if result["outcome"] == "ELIGIBLE"]
    input_bytes = sum(result["source_bytes"] for result in published)
    output_bytes = sum(result["candidate_bytes"] for result in published)
    all_input_bytes = sum(result["source_bytes"] for result in results)
    seconds = {stage: sum(row[stage] for row in results)
               for stage in ("sample_seconds", "encode_seconds", "verify_seconds", "preflight_seconds")}
    return {"count": len(results), "published": len(published), "source_bytes_published": input_bytes,
            "source_bytes_total": all_input_bytes, "candidate_bytes_published": output_bytes,
            "gain_bytes": input_bytes - output_bytes,
            "gain_percent": round(100 * (input_bytes - output_bytes) / input_bytes, 2) if input_bytes else None,
            "batch_gain_percent": round(100 * (input_bytes - output_bytes) / all_input_bytes, 2),
            "hints_available": sum(row["hint_available"] for row in results),
            "excerpt_trials": sum(row["excerpt_trials"] for row in results),
            "full_trials": sum(row["full_trials"] for row in results),
            "replayed_seconds": round(sum(seconds.values()), 2),
            **{stage: round(total, 2) for stage, total in seconds.items()}, "videos": results}


def compare(videos, target):
    # Independent synthetic training sources or retrospective leave-one-group-out cohorts.
    history = [video for video in videos if video["cohort"] != "test"]
    test = [video for video in videos if video["cohort"] != "train"]
    known = [(video, result["final_crf"]) for video in history
             if (result := replay(video, target, "linear"))["outcome"] == "ELIGIBLE"]
    held_out = [(video, history_hint(video, known)) for video in test]
    return {policy: summarize([replay(video, target, policy, seed) for video, seed in held_out])
            for policy in POLICIES}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("work", type=lambda path: Path(path).resolve(), help="new output directory")
    for flag in ("java", "classes", "media"):
        parser.add_argument(f"--{flag}", required=True, type=lambda path: Path(path).resolve())
    parser.add_argument("--jobs", type=int, default=1, help="number of simultaneous native measurements")
    parser.add_argument("--corpus", type=Path, help="optional local TSV with anonymous id, group and path columns")
    args = parser.parse_args()
    if args.jobs < 1:
        parser.error("--jobs must be positive")
    args.work.mkdir()
    (args.work / "grids").mkdir()
    (args.work / "sources").mkdir()
    sources = corpus(args)
    ids = {source["id"] for source in sources}
    if not sources or len(ids) != len(sources) or any(
            not ident.isalnum() for ident in ids) or any(not source["group"] for source in sources):
        parser.error("provide sources with unique alphanumeric IDs and nonempty independent group labels")
    if len({source["path"] for source in sources}) != len(sources):
        parser.error("provide each source only once")
    with ThreadPoolExecutor(max_workers=args.jobs) as executor:
        videos = list(executor.map(lambda source: measure(args, source), sources))
    versions = {tool: subprocess.check_output(command, stderr=subprocess.STDOUT, text=True).splitlines()[0]
                for tool, command in {"ffmpeg": [native(args, "ffmpeg"), "-version"],
                                      "java": [args.java, "--version"]}.items()}
    reversals = {video["id"]: sum(a["sample_vmaf"] > b["sample_vmaf"]
                                 for a, b in zip(video["trials"], video["trials"][1:]))
                 for video in videos if video["cohort"] != "train"}
    split = "separate_synthetic_cohorts"
    if args.corpus:
        split = "strictly_earlier" if videos[0]["order"] is not None else "leave_one_group_out"
    summary = {"versions": versions, "jobs": args.jobs, "excerpt_score_reversals": reversals,
               "history_split": split,
               "targets": {target: compare(videos, target) for target in TARGETS}}
    (args.work / "summary.json").write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
