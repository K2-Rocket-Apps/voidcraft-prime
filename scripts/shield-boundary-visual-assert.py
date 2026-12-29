#!/usr/bin/env python3
"""Assert that the DORSAL field annulus changed between two Minecraft framebuffer captures.

The observer locks its free camera on the top-face impact point, so screen centre is the shield
anchor. This deliberately excludes the centre's TNT flash: it asks for changed pixels in the
surrounding 12..110 pixel annulus, where the expanding shield ripple is rendered. It complements
the temporary probe the smoke installs where the shield renderers draw a hit (Legacy's impact disc,
Plasma's shell lit by it); together the checks distinguish a decoded packet or a generic TNT particle
from a shield draw.
"""

from __future__ import annotations

import struct
import sys
import zlib
from pathlib import Path


def read_png(path: Path) -> tuple[int, int, int, bytes]:
    """Read the 8-bit RGB/RGBA non-interlaced PNGs Minecraft's Screenshot API emits."""
    data = path.read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError(f"{path} is not a PNG")
    offset = 8
    width = height = colour_type = None
    chunks: list[bytes] = []
    while offset < len(data):
        length = struct.unpack_from(">I", data, offset)[0]
        kind = data[offset + 4:offset + 8]
        body = data[offset + 8:offset + 8 + length]
        offset += 12 + length
        if kind == b"IHDR":
            width, height, depth, colour_type, compression, filter_method, interlace = struct.unpack(
                ">IIBBBBB", body)
            if depth != 8 or colour_type not in (2, 6) or compression or filter_method or interlace:
                raise ValueError(f"unsupported Minecraft screenshot encoding in {path}")
        elif kind == b"IDAT":
            chunks.append(body)
        elif kind == b"IEND":
            break
    if width is None or height is None or colour_type is None:
        raise ValueError(f"missing PNG header in {path}")
    channels = 4 if colour_type == 6 else 3
    encoded = zlib.decompress(b"".join(chunks))
    stride = width * channels
    rows = bytearray(height * stride)
    previous = bytearray(stride)
    source = 0
    target = 0
    for _ in range(height):
        kind = encoded[source]
        source += 1
        current = bytearray(encoded[source:source + stride])
        source += stride
        for index, value in enumerate(current):
            left = current[index - channels] if index >= channels else 0
            above = previous[index]
            upper_left = previous[index - channels] if index >= channels else 0
            if kind == 1:
                current[index] = (value + left) & 0xFF
            elif kind == 2:
                current[index] = (value + above) & 0xFF
            elif kind == 3:
                current[index] = (value + ((left + above) >> 1)) & 0xFF
            elif kind == 4:
                pa = abs(above - upper_left)
                pb = abs(left - upper_left)
                pc = abs(left + above - 2 * upper_left)
                predictor = left if pa <= pb and pa <= pc else above if pb <= pc else upper_left
                current[index] = (value + predictor) & 0xFF
            elif kind != 0:
                raise ValueError(f"unknown PNG filter {kind} in {path}")
        rows[target:target + stride] = current
        previous = current
        target += stride
    return width, height, channels, bytes(rows)


def main() -> int:
    if len(sys.argv) != 3:
        raise SystemExit("usage: shield-boundary-visual-assert.py BASELINE.png IMPACT.png")
    baseline = read_png(Path(sys.argv[1]))
    impact = read_png(Path(sys.argv[2]))
    if baseline[:3] != impact[:3]:
        raise SystemExit("FAIL: screenshots use different dimensions or colour channels")
    width, height, channels, before = baseline
    _, _, _, after = impact
    centre_x = width / 2.0
    centre_y = height / 2.0
    changed = 0
    brightened = 0
    for y in range(max(0, int(centre_y - 120)), min(height, int(centre_y + 121))):
        for x in range(max(0, int(centre_x - 120)), min(width, int(centre_x + 121))):
            radius = ((x - centre_x) ** 2 + (y - centre_y) ** 2) ** 0.5
            if radius < 12 or radius > 110:
                continue
            index = (y * width + x) * channels
            delta = sum(abs(after[index + channel] - before[index + channel]) for channel in range(3))
            if delta >= 36:
                changed += 1
                if sum(after[index:index + 3]) > sum(before[index:index + 3]) + 24:
                    brightened += 1
    print(f"shield-boundary visual annulus changed={changed} brightened={brightened}")
    if changed < 48 or brightened < 16:
        raise SystemExit("FAIL: too little non-central DORSAL field change")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
