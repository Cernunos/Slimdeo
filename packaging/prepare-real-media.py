#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Prepare a small qualification input from a pinned, filmed source."""

import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import time
from urllib.request import Request, urlopen


SOURCE = "https://upload.wikimedia.org/wikipedia/commons/7/74/Elephant.webm"
SOURCE_BYTES = 16_551_398
SOURCE_SHA256 = "a3fe16885785956d1316059d6a7f0e9d2f13161e526a59dcc73d3b1cf19994df"
USER_AGENT = "Slimdeo-beta-qualification/1.0"


def download_source(destination):
    digest = hashlib.sha256()
    received = 0
    deadline = time.monotonic() + 90
    contact = os.environ.get("SLIMDEO_QUALIFICATION_CONTACT")
    user_agent = f"{USER_AGENT} ({contact})" if contact else USER_AGENT
    request = Request(SOURCE, headers={"User-Agent": user_agent})
    with urlopen(request, timeout=20) as response, destination.open("xb") as file:
        while chunk := response.read(64 * 1024):
            received += len(chunk)
            if received > SOURCE_BYTES or time.monotonic() > deadline:
                raise ValueError("The filmed sample exceeds its expected download bounds.")
            digest.update(chunk)
            file.write(chunk)
    if received != SOURCE_BYTES or digest.hexdigest() != SOURCE_SHA256:
        raise ValueError("The filmed sample does not match the pinned original.")


def prepare_clip(destination, ffmpeg):
    if destination.suffix.lower() != ".mkv":
        raise ValueError("Use a Matroska (.mkv) destination.")
    if os.path.lexists(destination):
        raise FileExistsError(f"The qualification input already exists at {destination}")
    with tempfile.TemporaryDirectory(prefix="slimdeo-media-", dir=destination.parent) as temp:
        source = Path(temp, "Elephant.webm")
        clip = Path(temp, "camera-input.mkv")
        download_source(source)
        subprocess.run(
            [
                ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-n", "-xerror",
                "-protocol_whitelist", "file", "-format_whitelist", "matroska,webm",
                "-noautorotate", "-i", str(source), "-map", "0:v:0",
                "-map_metadata", "-1", "-map_chapters", "-1",
                "-vf", "fps=25,scale=640:360:flags=lanczos,setsar=1,format=yuv420p",
                "-frames:v", "100", "-c:v", "ffv1", "-color_range", "tv",
                "-colorspace", "bt709", "-color_trc", "smpte170m", "-color_primaries", "bt709",
                str(clip),
            ],
            check=True,
            timeout=60,
        )
        os.link(clip, destination)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("destination", type=Path, help="Path of a new .mkv in an existing folder")
    parser.add_argument("--ffmpeg", default="ffmpeg", help="FFmpeg executable used to prepare the fixture")
    args = parser.parse_args()
    try:
        prepare_clip(args.destination.absolute(), args.ffmpeg)
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        parser.exit(1, f"Could not prepare the filmed qualification input. {error}\n")
