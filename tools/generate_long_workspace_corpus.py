#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Generate fixed, disjoint long SDR scenes for the two work-space forecast families."""

import argparse
import concurrent.futures
import csv
import hashlib
import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path

from generate_aac_copy_corpus import HEADER, audio_filter, validate_source
from generate_mkv_size_corpus import Scene, filtergraph, require_profile


@dataclass(frozen=True)
class LongScene:
    label: str
    pattern: str
    height: int
    seconds: int
    fps: int
    seed: int
    full_detail: bool = False

    @property
    def scene(self):
        return Scene(self.pattern, 16 * self.height // 9, self.height, self.fps, self.seconds * self.fps, self.seed)


CALIBRATION = (
    LongScene("c01-atelier", "miroir", 720, 30, 25, 83011, True),
    LongScene("c02-verriere", "carpettes", 720, 40, 10, 83023),
    LongScene("c03-promenade", "rotation", 720, 60, 10, 83039),
    LongScene("c04-coupe", "coupe-calibration", 720, 180, 10, 83047),
    LongScene("c05-mur", "grille", 1080, 30, 25, 83059, True),
    LongScene("c06-ombre", "ombre", 1080, 45, 10, 83063, True),
    LongScene("c07-reflets", "mosaïque", 1080, 60, 10, 83077),
    LongScene("c08-grain", "fondu-grain", 1080, 90, 10, 83087),
)

RESERVE = (
    LongScene("r01-jetee", "miroir", 720, 30, 25, 85103, True),
    LongScene("r02-terrasse", "mosaïque", 720, 32, 10, 85109),
    LongScene("r03-tissage", "carpettes", 720, 34, 10, 85121),
    LongScene("r04-rideaux", "fondu-grain", 720, 36, 10, 85133),
    LongScene("r05-balcon", "grille", 720, 45, 20, 85147, True),
    LongScene("r06-facade", "ombre", 720, 55, 10, 85159, True),
    LongScene("r07-route", "rotation", 720, 80, 10, 85171),
    LongScene("r08-traverse", "coupe-reserve", 720, 120, 10, 85183),
    LongScene("r09-arcades", "miroir", 1080, 30, 25, 85207, True),
    LongScene("r10-hauteur", "carpettes", 1080, 32, 10, 85213),
    LongScene("r11-allee", "rotation", 1080, 34, 10, 85223),
    LongScene("r12-eau", "ondes", 1080, 38, 10, 85231),
    LongScene("r13-ville", "grille", 1080, 45, 20, 85243, True),
    LongScene("r14-verger", "ombre", 1080, 55, 10, 85247, True),
    LongScene("r15-vitrail", "mosaïque", 1080, 80, 10, 85259),
    LongScene("r16-plan-long", "coupe-reserve", 1080, 180, 10, 85271),
)

def ffmpeg_run(ffmpeg, *arguments):
    subprocess.run([ffmpeg, "-nostdin", "-v", "error", "-n", "-filter_threads", "1", "-filter_complex_threads", "1",
                    *arguments], check=True, timeout=600)


def digest(path):
    with path.open("rb") as media:
        return hashlib.file_digest(media, "sha256").hexdigest()


def encode(scene_spec, split, target, ffmpeg, ffprobe):
    scene = scene_spec.scene
    if shutil.disk_usage(target).free < 2 * 1024 ** 3:
        raise OSError("At least 2 GiB free are required to generate another pair")
    if scene_spec.full_detail:
        graph = filtergraph(scene, scene.seed)
    else:
        reduced = Scene(scene.name, 640, 360, scene.fps, scene.frames, scene.seed)
        graph = filtergraph(reduced, scene.seed) + f",scale={scene.size}:flags=bicubic"
    silent = target / f"silence-{scene_spec.label}.mp4"
    copied = target / f"aac-mkv-32000-{scene_spec.label}.mkv"
    color = ("colorprim=bt709:transfer=bt709:colormatrix=bt709:range=tv:chromaloc=0")
    ffmpeg_run(ffmpeg, "-f", "lavfi", "-i", graph + ",format=yuv420p,setsar=1", "-map", "0:v:0", "-an",
               "-frames:v", str(scene.frames), "-c:v", "libx264", "-threads:v", "1", "-preset", "ultrafast",
               "-crf", "12", "-g", str(scene.fps), "-x264-params", color,
               "-color_range", "tv", "-colorspace", "bt709", "-color_trc", "bt709", "-color_primaries", "bt709",
               "-chroma_sample_location", "left", "-map_metadata", "-1", "-map_chapters", "-1", "-fflags", "+bitexact",
               "-video_track_timescale", "1000", str(silent))
    ffmpeg_run(ffmpeg, "-i", str(silent), "-f", "lavfi", "-i", audio_filter(scene, scene.seed + 20_000, 32_000),
               "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy", "-c:a", "aac", "-profile:a", "aac_low",
               "-flags:a", "+bitexact", "-b:a", "64000", "-map_metadata", "-1", "-map_chapters", "-1",
               "-fflags", "+bitexact", str(copied))
    require_profile(ffprobe, silent, "silence", scene_spec.label, scene)
    validate_source(ffprobe, copied, scene, 32_000)
    rows = []
    for family, source in (("silence", silent), ("aac-mkv-32000", copied)):
        rows.append((split, family, scene_spec.label, source.name, digest(source), 95, "COPY",
                     scene.width, scene.height, scene.fps, scene.frames, scene.seed))
    return rows, silent.stat().st_size + copied.stat().st_size


def generate(root, workers, ffmpeg, ffprobe):
    root.mkdir()
    partitions = {"calibration": CALIBRATION, "reserve": RESERVE}
    design = root / "design.tsv"
    with design.open("x", encoding="utf-8", newline="") as manifest:
        rows = csv.writer(manifest, delimiter="\t", lineterminator="\n")
        rows.writerow(("split", "scene", "pattern", "width", "height", "seconds", "fps", "seed", "full_detail"))
        for split, cases in partitions.items():
            for case in cases:
                rows.writerow((split, case.label, case.pattern, case.scene.width, case.height,
                               case.seconds, case.fps, case.seed, case.full_detail))
    print(f"Design SHA-256 {digest(design)} · {design}", flush=True)
    with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as pool:
        work = {}
        for split, cases in partitions.items():
            target = root / split
            target.mkdir()
            work[split] = [pool.submit(encode, case, split, target, ffmpeg, ffprobe) for case in cases]
        known = set()
        total = 0
        for split, cases in work.items():
            target = root / split / "sources.tsv"
            with target.open("x", encoding="utf-8", newline="") as manifest:
                rows = csv.writer(manifest, delimiter="\t", lineterminator="\n")
                rows.writerow(HEADER)
                for case in cases:
                    pair, size = case.result()
                    for row in pair:
                        if row[4] in known:
                            raise ValueError(f"Content reused within or across splits: {row[3]}")
                        known.add(row[4])
                        rows.writerow(row)
                    manifest.flush()
                    total += size
                    print(f"{split} {pair[0][2]} · {size:,} bytes in both containers", flush=True)
            print(f"{target} · SHA-256 {digest(target)}", flush=True)
    print(f"{len(known)} unique source files, {total:,} bytes", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path, help="New directory for the fixed corpus")
    parser.add_argument("--ffmpeg", default="ffmpeg", help="Qualified FFmpeg with libx264 and AAC encoders")
    parser.add_argument("--ffprobe", default="ffprobe")
    parser.add_argument("--workers", type=int, default=3)
    options = parser.parse_args()
    if not 1 <= options.workers <= 6:
        parser.error("The generator requires between one and six workers")
    generate(options.root.resolve(), options.workers, options.ffmpeg, options.ffprobe)


if __name__ == "__main__":
    main()
