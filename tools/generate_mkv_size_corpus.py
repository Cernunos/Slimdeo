#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Generate separate synthetic source scenes for calibration and validation of MKV estimates."""

import argparse
import csv
import hashlib
import json
import random
import subprocess
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class Scene:
    name: str
    width: int
    height: int
    fps: int
    frames: int
    seed: int

    @property
    def size(self):
        return f"{self.width}x{self.height}"


CALIBRATION = (
    Scene("miroir", 128, 96, 25, 30, 11),
    Scene("miroir", 176, 112, 20, 82, 19),
    Scene("radial", 144, 96, 25, 58, 23),
    Scene("radial", 640, 360, 20, 54, 29),
    Scene("ombre", 160, 96, 25, 54, 31),
    Scene("ombre", 144, 112, 20, 94, 37),
    Scene("cellules", 160, 112, 20, 42, 41),
    Scene("cellules", 128, 96, 10, 52, 47),
    Scene("fondu-grain", 192, 112, 25, 74, 53),
    Scene("fondu-grain", 144, 96, 20, 70, 59),
    Scene("coupe-calibration", 128, 96, 10, 128, 61),
    Scene("coupe-calibration", 144, 112, 20, 98, 67),
)

RESERVE = (
    Scene("orbites", 128, 96, 25, 44, 101),
    Scene("orbites", 176, 112, 20, 62, 103),
    Scene("carpettes", 160, 96, 25, 58, 107),
    Scene("carpettes", 144, 112, 20, 72, 109),
    Scene("grille", 320, 180, 25, 52, 113),
    Scene("grille", 128, 96, 20, 94, 127),
    Scene("ondes", 160, 112, 25, 36, 131),
    Scene("ondes", 144, 96, 20, 110, 137),
    Scene("vie", 160, 96, 20, 66, 139),
    Scene("vie", 192, 112, 25, 55, 149),
    Scene("rotation", 144, 96, 20, 64, 151),
    Scene("rotation", 176, 112, 25, 101, 157),
    Scene("diagonale", 128, 96, 25, 52, 163),
    Scene("diagonale", 640, 360, 20, 58, 167),
    Scene("mosaïque", 160, 96, 25, 64, 173),
    Scene("mosaïque", 1280, 720, 20, 45, 179),
    Scene("coupe-reserve", 128, 96, 10, 139, 181),
    Scene("coupe-reserve", 144, 96, 10, 126, 191),
)

EDGE = (
    ("très-court", Scene("miroir", 128, 96, 25, 4, 201), "silence", "COPY", 95),
    ("déjà-compact", Scene("ombre", 128, 96, 25, 90, 203), "silence", "COPY", 95),
    ("grain-cible-99", Scene("grain-fort", 128, 96, 25, 45, 205), "silence", "COPY", 99),
    ("aac-mp4-avec-amorçage", Scene("miroir", 128, 96, 25, 50, 207), "aac-mp4", "COPY", 95),
    ("aac-mkv-non-qualifié", Scene("grille", 144, 96, 25, 53, 209), "aac-copy", "COPY", 95),
    ("aac-transcodé", Scene("miroir", 128, 96, 25, 50, 211), "aac-copy", "AUTO", 95),
    ("audio-pcm", Scene("miroir", 128, 96, 25, 50, 223), "pcm-copy", "COPY", 95),
    ("vidéo-hdr", Scene("ondes", 128, 96, 25, 52, 227), "silence", "COPY", 95),
)


def filtergraph(scene, seed):
    dimensions = f"s={scene.size}:r={scene.fps}"
    match scene.name:
        case "miroir":
            return f"testsrc2={dimensions},hflip,hue=h='{seed % 30}*sin(t)'"
        case "radial":
            return gradient(dimensions, seed, 3, "radial", 0.06)
        case "ombre":
            return f"testsrc2={dimensions},eq=brightness=-0.26:contrast=0.58:saturation={0.45 + seed % 9 * 0.06:.2f}"
        case "cellules":
            return f"cellauto=s=32x24:r={scene.fps}:seed={seed}:rule={90 + seed % 25},scale={scene.size}:flags=neighbor"
        case "fondu-grain":
            return f"smptehdbars={dimensions},noise=alls=5:all_seed={seed}:allf=t,fade=t=in:n={4 + seed % 8}"
        case "orbites":
            return f"mandelbrot={dimensions}:maxiter=64:start_scale=2.2:end_scale=0.65:end_pts={scene.frames * 2}:start_x=-0.71{seed % 9}"
        case "carpettes":
            return f"sierpinski=s=36x28:r={scene.fps}:seed={seed}:type=triangle:jump={10 + seed % 18},scale={scene.size}:flags=neighbor"
        case "grille":
            return f"testsrc={dimensions},drawgrid=w={17 + seed % 9}:h=13:t=2:c=cyan@0.18"
        case "ondes":
            return f"nullsrc={dimensions},geq=lum='110+75*sin(X/({10 + seed % 9})+N/27)+16*cos(Y/11+N/17)':cb='128+24*cos(Y/12+N/16)':cr='128+34*sin(X/16+N/23)'"
        case "vie":
            return (f"life=s=40x30:r={scene.fps}:seed={seed}:ratio=0.14:mold=42:life_color=green:death_color=black:"
                    f"mold_color=olive,scale={scene.size}:flags=neighbor,boxblur=1")
        case "rotation":
            return f"rgbtestsrc={dimensions},rotate='{seed % 7 + 4}*sin(t/2)/10':fillcolor=black,hue=h='26*sin(t/3)'"
        case "diagonale":
            return gradient(dimensions, seed, 4, "spiral", 0.08) + ",drawgrid=w=16:h=16:t=1:c=white@0.2"
        case "mosaïque":
            return f"testsrc={dimensions},negate,crop={scene.width - 16}:{scene.height - 16}:x='8+6*sin(3*t)':y='8+6*cos(2*t)',scale={scene.size}"
        case "grain-fort":
            return f"testsrc2={dimensions},noise=alls=38:all_seed={seed}:allf=t+u"
        case "coupe-calibration" | "coupe-reserve":
            return cut_graph(scene, seed, dimensions)
        case _:
            raise ValueError(f"Unknown scene {scene.name}")


def gradient(dimensions, seed, colors, kind, speed):
    # FFmpeg's filter seed does not seed the option parser's default "random" colors.
    palette = random.Random(seed)
    explicit_colors = "".join(f":c{index}=0x{palette.getrandbits(24):06x}" for index in range(8))
    return f"gradients={dimensions}:seed={seed}:n={colors}:type={kind}:speed={speed}{explicit_colors}"


def cut_graph(scene, seed, dimensions):
    first_frames = scene.frames * (2 if scene.name == "coupe-calibration" else 3) // 5
    second_frames = scene.frames - first_frames
    first = "smptebars" if scene.name == "coupe-calibration" else "rgbtestsrc"
    second = "testsrc" if scene.name == "coupe-calibration" else "testsrc2"
    return (f"{first}={dimensions},trim=end_frame={first_frames},format=yuv420p[first];"
            f"{second}={dimensions},trim=end_frame={second_frames},format=yuv420p,noise=alls=4:all_seed={seed}:allf=t[second];"
            f"[first][second]concat=n=2:v=1:a=0,fps={scene.fps}")


def encode(ffmpeg, scene, seed, family, case, destination):
    transfer = "smpte2084" if case == "vidéo-hdr" else "bt709"
    color = (f"setparams=range=limited:color_primaries=bt709:color_trc={transfer}:colorspace=bt709,setsar=1")
    command = [ffmpeg, "-v", "error", "-nostdin", "-n", "-filter_threads", "1", "-filter_complex_threads", "1",
               "-f", "lavfi", "-i", filtergraph(scene, seed) + ",format=yuv420p," + color]
    has_audio = family != "silence"
    if has_audio:
        duration = scene.frames / scene.fps
        left, right = 290 + seed % 271, 710 + seed % 191
        audio = (f"aevalsrc=0.16*sin(2*PI*{left}*t)*(0.55+0.45*sin(2*PI*0.9*t))"
                 f"|0.11*sin(2*PI*{right}*t)*(0.75+0.25*cos(2*PI*1.1*t)):s=32000:d={duration:.6f}:c=stereo")
        command.extend(("-f", "lavfi", "-i", audio, "-map", "0:v:0", "-map", "1:a:0"))
        if family == "pcm-copy":
            command.extend(("-c:a", "pcm_s16le"))
        else:
            command.extend(("-c:a", "aac", "-profile:a", "aac_low", "-b:a", str(48000 + 16000 * (seed % 4))))
    else:
        command.extend(("-map", "0:v:0", "-an"))
    x264params = f"colorprim=bt709:transfer={transfer}:colormatrix=bt709:range=tv:chromaloc=0"
    command.extend(("-c:v", "libx264", "-pix_fmt", "yuv420p", "-threads:v", "1", "-x264-params", x264params,
                    "-color_range", "tv", "-colorspace", "bt709", "-color_trc", transfer, "-color_primaries", "bt709",
                    "-chroma_sample_location", "left", "-map_metadata", "-1", "-map_chapters", "-1", "-fflags", "+bitexact"))
    if case == "déjà-compact":
        command.extend(("-preset", "veryslow", "-crf", "48", "-g", "250"))
    else:
        command.extend(("-preset", "ultrafast", "-qp", "0", "-g", "1"))
    if destination.suffix == ".mp4":
        command.extend(("-movflags", "+faststart", "-video_track_timescale", "1000"))
    if not has_audio:
        command.extend(("-frames:v", str(scene.frames)))
    else:
        command.extend(("-t", f"{scene.frames / scene.fps:.6f}"))
    subprocess.run([*command, str(destination)], check=True, timeout=60)


def require_profile(ffprobe, source, family, case, scene):
    report = subprocess.run([ffprobe, "-v", "error", "-show_streams", "-show_format", "-of", "json", str(source)],
                            capture_output=True, check=True, timeout=20)
    media = json.loads(report.stdout)
    videos = [stream for stream in media["streams"] if stream["codec_type"] == "video"]
    audio = [stream for stream in media["streams"] if stream["codec_type"] == "audio"]
    transfer = "smpte2084" if case == "vidéo-hdr" else "bt709"
    expected_video = {"codec_name": "h264", "pix_fmt": "yuv420p", "color_range": "tv", "color_space": "bt709",
                      "color_primaries": "bt709", "color_transfer": transfer, "width": scene.width, "height": scene.height,
                      "r_frame_rate": f"{scene.fps}/1"}
    expected_format = "mp4" if source.suffix == ".mp4" else "matroska"
    if (len(videos) != 1 or any(videos[0].get(key) != value for key, value in expected_video.items())
            or expected_format not in media["format"]["format_name"].split(",")
            or len(media["streams"]) != len(videos) + len(audio)):
        raise ValueError(f"Unexpected video profile for {source}: {media}")
    expected_audio = {"codec_name": "pcm_s16le" if family == "pcm-copy" else "aac", "channels": 2, "sample_rate": "32000"}
    if expected_audio["codec_name"] == "aac":
        expected_audio["profile"] = "LC"
    if family == "silence":
        if audio:
            raise ValueError(f"Unexpected audio stream for {source}: {audio}")
    elif len(audio) != 1 or any(audio[0].get(key) != value for key, value in expected_audio.items()):
        raise ValueError(f"Unexpected audio profile for {source}: {audio}")


def dataset(split):
    if split == "edge":
        for case, scene, family, mode, target in EDGE:
            yield case, scene, family, scene.seed, mode, target
        return
    scenes = CALIBRATION if split == "calibration" else RESERVE
    for family, offset in (("silence", 0), ("aac-copy", 500)):
        for number, scene in enumerate(scenes, 1):
            yield f"{number:02d}-{scene.name}", scene, family, scene.seed + offset, "COPY", 95


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path, help="Corpus directory. Each requested split must be new.")
    parser.add_argument("split", choices=("calibration", "reserve", "edge"))
    parser.add_argument("--ffmpeg", default="ffmpeg", help="Qualified FFmpeg generator executable")
    parser.add_argument("--ffprobe", default="ffprobe", help="Qualified ffprobe executable")
    args = parser.parse_args()
    target = args.root / args.split
    target.mkdir(parents=True, exist_ok=False)
    with (target / "sources.tsv").open("x", encoding="utf-8", newline="") as manifest:
        writer = csv.writer(manifest, delimiter="\t", lineterminator="\n")
        writer.writerow(("split", "family", "scene", "source", "sha256", "target_vmaf", "audio_mode",
                         "width", "height", "fps", "frames", "seed"))
        for case, scene, family, seed, mode, quality in dataset(args.split):
            extension = ".mp4" if family in {"silence", "aac-mp4"} else ".mkv"
            source = target / (f"{family}-{case}" + extension)
            encode(args.ffmpeg, scene, seed, family, case, source)
            require_profile(args.ffprobe, source, family, case, scene)
            with source.open("rb") as video:
                checksum = hashlib.file_digest(video, "sha256").hexdigest()
            writer.writerow((args.split, family, case, source.name, checksum, quality, mode,
                             scene.width, scene.height, scene.fps, scene.frames, seed))
    print(target / "sources.tsv")


if __name__ == "__main__":
    main()
