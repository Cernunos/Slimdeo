# SPDX-License-Identifier: AGPL-3.0-only

"""Render Slimdeo's desktop icon in PNG and multi-resolution ICO."""

import struct
import zlib


def rounded_rectangle(x, y, left, top, right, bottom, radius):
    nearest_x = min(max(x, left + radius), right - radius)
    nearest_y = min(max(y, top + radius), bottom - radius)
    return (x - nearest_x) ** 2 + (y - nearest_y) ** 2 <= radius ** 2


def pixel(x, y):
    if not rounded_rectangle(x, y, 4, 4, 252, 252, 54):
        return (0, 0, 0, 0)

    blend = (x + y) / 512
    navy = (23, 50, 86)
    midnight = (14, 25, 45)
    background = tuple(round(start + blend * (end - start))
                       for start, end in zip(navy, midnight)) + (255,)

    if rounded_rectangle(x, y, 24, 49, 232, 207, 32):
        background = (57, 91, 128, 255)
    if rounded_rectangle(x, y, 30, 55, 226, 201, 26):
        background = (28, 54, 85, 255)

    # Play icon and two shorter bars represent the video and its reduced size.
    if 66 <= x <= 138 and abs(y - 128) <= (138 - x) * 0.63:
        return (127, 246, 209, 255)
    if rounded_rectangle(x, y, 151, 110, 202, 124, 7):
        return (198, 232, 255, 255)
    if rounded_rectangle(x, y, 151, 135, 182, 149, 7):
        return (109, 199, 236, 255)
    return background


def png_chunk(kind, contents):
    checksum = zlib.crc32(kind + contents)
    return struct.pack(">I", len(contents)) + kind + contents + struct.pack(">I", checksum)


def render_png(size):
    scale = 256 / size
    rows = bytearray()
    for row in range(size):
        rows.append(0)
        for column in range(size):
            samples = [pixel((column + dx) * scale, (row + dy) * scale)
                       for dy in (0.25, 0.75) for dx in (0.25, 0.75)]
            alpha = sum(sample[3] for sample in samples)
            for channel in range(3):
                colour = sum(sample[channel] * sample[3] for sample in samples)
                rows.append(round(colour / alpha) if alpha else 0)
            rows.append(round(alpha / len(samples)))

    header = struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + png_chunk(b"IHDR", header)
            + png_chunk(b"IDAT", zlib.compress(bytes(rows), level=9)) + png_chunk(b"IEND", b""))


def write_icons(directory):
    sizes = (16, 24, 32, 48, 64, 128, 256)
    images = [render_png(size) for size in sizes]
    (directory / "slimdeo.png").write_bytes(images[-1])

    header = struct.pack("<HHH", 0, 1, len(images))
    entries = bytearray()
    offset = len(header) + 16 * len(images)
    for size, image in zip(sizes, images):
        entries.extend(struct.pack("<BBBBHHII", size % 256, size % 256, 0, 0, 1, 32, len(image), offset))
        offset += len(image)
    (directory / "slimdeo.ico").write_bytes(header + entries + b"".join(images))
