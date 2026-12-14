#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Generate synthetic MP4 fixtures that distinguish an empty AVC clock from midnight."""

import argparse
from base64 import b64encode
from gzip import compress
from hashlib import sha256
from pathlib import Path
import re
import subprocess
from tempfile import TemporaryDirectory
from textwrap import wrap

FRAME_COUNT = 30
START_CODE = b"\0\0\0\1"
START_CODE_PATTERN = rb"\x00\x00\x00?\x01"
MARKER_FIELDS = "00 1 00011"  # ct_type, nuit_field_based_flag, counting_type
DELAY_FIELDS = {"cpb_removal_delay_length_minus1": 16, "dpb_output_delay_length_minus1": 6}
FIXTURES = (
    ("sony-empty-clock", {}, True),
    ("sony-midnight", {0: "midnight"}, True),
    ("sony-late-clock", {FRAME_COUNT - 1: "later"}, True),
    ("avc-empty-clock", {}, False),
)


def ffmpeg(*args):
    return subprocess.run(
        ("ffmpeg", "-nostdin", "-hide_banner", *args), check=True, capture_output=True
    )


def header_field(trace, field):
    match = re.search(rf"\s(\d+)\s+{re.escape(field)}\s+([01]+) = ", trace)
    if not match:
        raise ValueError(f"Missing field in x264 fixture template: {field}")
    # Positions printed by trace_headers include the NAL header.
    return int(match[1]) - 8, int(match[2], 2)


def bits(data):
    return "".join(f"{value:08b}" for value in data)


def to_bytes(binary):
    return int(binary, 2).to_bytes(len(binary) // 8, "big")


def with_emulation_prevention(rbsp):
    escaped = bytearray()
    zero_count = 0
    for value in rbsp:
        if zero_count == 2 and value <= 3:
            escaped.append(3)
            zero_count = 0
        escaped.append(value)
        zero_count = zero_count + 1 if value == 0 else 0
    return bytes(escaped)


def nal_units(source, frames_with_clock):
    trace = ffmpeg("-v", "info", "-i", str(source), "-map", "0:v:0", "-frames:v", "1",
                   "-c:v", "copy", "-bsf:v", "trace_headers", "-f", "null", "-").stderr.decode()
    offset_position, offset_length = header_field(trace, "time_offset_length")
    if offset_length != 0:
        raise ValueError("Expected the x264 time_offset_length to be zero")
    sps_fields = {offset_position: 24}
    delay_widths = []
    for field, new_width in DELAY_FIELDS.items():
        position, length_minus1 = header_field(trace, field)
        sps_fields[position] = new_width - 1
        delay_widths.append((length_minus1 + 1, new_width))

    picture_count = 0
    for nal in re.split(START_CODE_PATTERN, source.read_bytes())[1:]:
        kind = nal[0] & 31
        if kind == 7:
            sps = bits(nal[1:].replace(b"\0\0\3", b"\0\0"))
            for position, value in sps_fields.items():
                sps = sps[:position] + f"{value:05b}" + sps[position + 5:]
            yield nal[:1] + with_emulation_prevention(to_bytes(sps))
        elif kind == 6 and nal[1] == 1:  # The x264 template emits one Picture Timing SEI per NAL.
            timestamp = frames_with_clock.get(picture_count, "empty")
            original = bits(nal[3:-1].replace(b"\0\0\3", b"\0\0"))
            delays = ""
            position = 0
            for old_width, new_width in delay_widths:
                delay = int(original[position:position + old_width], 2)
                delays += f"{delay:0{new_width}b}"
                position += old_width
            payload = delays + "0000" + clock_bits(timestamp)  # pic_struct=0 followed by the clock.
            payload += "1" + "0" * ((7 - len(payload)) % 8) if len(payload) % 8 else ""
            message = bytes((1, len(payload) // 8)) + to_bytes(payload) + b"\x80"
            yield nal[:1] + with_emulation_prevention(message)
            picture_count += 1
        else:
            yield nal
    if picture_count != FRAME_COUNT:
        raise ValueError(f"Expected {FRAME_COUNT} Picture Timing SEIs, found {picture_count}")


def clock_bits(timestamp):
    # Clock time offset length is set to 24 in the SPS. All fixture offsets are zero.
    prefix = "1" + MARKER_FIELDS.replace(" ", "")
    if timestamp == "empty":
        fields = "0 1 0 00000000 0"  # Not full, discontinuous, no drop, frame 0, seconds absent.
    else:
        seconds = 0 if timestamp == "midnight" else 1
        fields = f"1 1 0 00000000 {seconds:06b} 000000 00000"  # Explicit clock, including 00:00:00:00.
    return prefix + fields.replace(" ", "") + "0" * 24


def generate_fixture(template, work, name, clock_frames, camera_track):
    annex_b = work / f"{name}.h264"
    annex_b.write_bytes(b"".join(START_CODE + nal for nal in nal_units(template, clock_frames)))
    destination = work / f"{name}.mp4"
    camera_options = ("-brand", "XAVC", "-timecode", "01:02:03:04") if camera_track else ()
    ffmpeg("-v", "warning", "-fflags", "+genpts+bitexact", "-r", "25", "-i", str(annex_b),
           "-f", "lavfi", "-i", "aevalsrc=0.1*sin(2*PI*440*t)|0.1*sin(2*PI*880*t):s=48000",
           "-t", "1.20", "-map", "0:v",
           "-map", "1:a", "-c:v", "copy", "-bsf:v", "extract_extradata=remove=1",
           "-c:a", "pcm_s16be", "-strict", "experimental", "-flags:a", "+bitexact",
           "-fflags", "+bitexact", *camera_options, str(destination))
    data = destination.read_bytes()
    if camera_track:
        # Keep the container and its synthetic sample intact, only retag the auxiliary track.
        if data.count(b"tmcd") != 3:
            raise ValueError("Expected a timecode reference, handler, and description")
        data = data.replace(b"tmcd", b"rtmd")
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    args.destination.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory() as directory:
        work = Path(directory)
        template = work / "template.h264"
        ffmpeg("-v", "error", "-f", "lavfi", "-i", "smptebars=size=176x144:rate=25",
               "-frames:v", str(FRAME_COUNT), "-pix_fmt", "yuv420p", "-preset", "veryfast",
               "-crf", "12", "-g", "1", "-bf", "0", "-threads:v", "1", "-c:v", "libx264",
               "-x264-params", "nal-hrd=vbr:vbv-maxrate=1000:vbv-bufsize=1000:pic-struct=1:"
                               "colorprim=bt709:transfer=bt709:colormatrix=bt709",
               "-fflags", "+bitexact", "-flags:v", "+bitexact", "-f", "h264", str(template))
        for name, clocks, camera in FIXTURES:
            data = generate_fixture(template, work, name, clocks, camera)
            encoded = "\n".join(wrap(b64encode(compress(data, mtime=0)).decode("ascii"), 76)) + "\n"
            (args.destination / f"{name}.mp4.gz.b64").write_text(encoded, encoding="ascii", newline="\n")
            print(f"{name}\t{len(data)}\t{sha256(data).hexdigest()}")


if __name__ == "__main__":
    main()
