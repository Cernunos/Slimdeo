#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Break down the sampled allocated peak and the verification peak of each measured source."""

import argparse
import csv
import json
import sys
from collections import Counter
from pathlib import Path


FIELDS = ("family", "scene", "outcome", "peak_kind", "phase", "allocated", "video_xml", "audio_xml",
          "vmaf_xml", "reports", "candidate", "references", "other", "reports_dominant")


def components(peak):
    allocated = peak["allocated"]
    values = Counter()
    for path, sizes in peak.get("files", {}).items():
        name = Path(path).name
        if name.startswith("vmaf-") and name.endswith(".xml"):
            kind = "vmaf_xml"
        elif name.endswith(".xml") and ("-audio" in name or "-aac-frames-" in name):
            kind = "audio_xml"
        elif name.endswith(".xml") and "-frames" in name:
            kind = "video_xml"
        elif "/sample-references-" in path:
            kind = "references"
        elif name == "encoded.mkv" or name.startswith("candidate-") and name.endswith(".mkv"):
            kind = "candidate"
        else:
            continue
        values[kind] += sizes[1]
    reports = values["video_xml"] + values["audio_xml"] + values["vmaf_xml"]
    other = allocated - reports - values["candidate"] - values["references"]
    if other < 0:
        raise ValueError("Classified file blocks exceed the total allocated snapshot")
    phase = peak.get("phase", "")
    return {"phase": phase, "allocated": allocated, "video_xml": values["video_xml"],
            "audio_xml": values["audio_xml"], "vmaf_xml": values["vmaf_xml"], "reports": reports,
            "candidate": values["candidate"], "references": values["references"], "other": other,
            "reports_dominant": phase == "VERIFYING" and reports > allocated - reports}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("results", type=Path, help="Complete single-destination run of measure_workspace_peak.py")
    args = parser.parse_args()
    counts = Counter()
    dominant = Counter()
    with (args.results / "measurements.tsv").open(encoding="utf-8", newline="") as manifest:
        writer = csv.DictWriter(sys.stdout, fieldnames=FIELDS, delimiter="\t", lineterminator="\n")
        writer.writeheader()
        for index, row in enumerate(csv.DictReader(manifest, delimiter="\t"), 1):
            trace = args.results / f"{index:03d}" / "peaks-and-boundaries.json"
            peaks = json.loads(trace.read_text(encoding="utf-8"))
            label = {key: row[key] for key in ("family", "scene", "outcome")}
            total = components(peaks["allocated_peak"])
            if total["allocated"] != int(row["allocated_peak"]):
                raise ValueError(f"Allocated peak disagrees with the manifest for {trace}")
            writer.writerow(label | {"peak_kind": "whole_conversion"} | total)
            verification = peaks["phase_peaks"].get("VERIFYING", {}).get("allocated")
            if verification is not None:
                writer.writerow(label | {"peak_kind": "verification_only"} | components(verification))
            if row["outcome"] == "PUBLISHED":
                family = row["family"]
                counts[family] += 1
                dominant[family] += total["reports_dominant"]
    for family, count in counts.items():
        print(f"{family}: reports dominate {dominant[family]}/{count} published whole-conversion peaks", file=sys.stderr)


if __name__ == "__main__":
    main()
