#!/usr/bin/env python3
"""Assert that the DORSAL field annulus changed between two Minecraft framebuffer captures.

The observer locks its free camera on the top-face impact point, so screen centre is the shield
anchor. This deliberately excludes the centre's TNT flash: it asks for changed pixels in the
surrounding 12..110 pixel annulus, where the expanding shield ripple is rendered. It complements
the temporary probe the smoke installs where the shield renderers draw a hit (Legacy's impact disc,
Plasma's shell lit by it); together the checks distinguish a decoded packet or a generic TNT particle
from a shield draw.

``--still-beyond RADIUS`` first asks that the picture farther than RADIUS pixels from the centre, where neither the
ripple, the blast nor the lit Plasma shell reaches, is the same in both captures. A baseline taken before the client had drawn the ship and
the ground differs there over about 30 % of the view (CI runs 51012063687, 51904365605); a finished one over 0.02 %.
Without this a ship drawn late counts as the field's change, or hides that there was one.
"""

from __future__ import annotations

import argparse
import re
import struct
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


#: The share of the still part of the view that may differ between two captures of a finished view.
STILL_SHARE = 0.01


def differs(before: bytes, after: bytes, index: int) -> bool:
    return sum(abs(after[index + channel] - before[index + channel]) for channel in range(3)) >= 36


def share_differing_beyond(baseline: tuple, impact: tuple, still_beyond: float) -> float:
    """The share of the pixels farther than ``still_beyond`` from the centre that differ (every second one read)."""
    width, height, channels, before = baseline
    changed = total = 0
    for y in range(0, height, 2):
        for x in range(0, width, 2):
            if (x - width / 2.0) ** 2 + (y - height / 2.0) ** 2 > still_beyond ** 2:
                total += 1
                changed += differs(before, impact[3], (y * width + x) * channels)
    if not total:
        raise SystemExit(f"FAIL: nothing of the {width}x{height} picture is beyond {still_beyond:g} pixels")
    return changed / total


def main() -> int:
    parser = argparse.ArgumentParser(description="Did the DORSAL field annulus change between two captures?")
    parser.add_argument("--still-beyond", type=float, metavar="RADIUS")
    parser.add_argument("--observer-log", type=Path, help="Require a completed baseline from the live observer")
    parser.add_argument("baseline", type=Path)
    parser.add_argument("impact", type=Path)
    asked = parser.parse_args()
    if asked.observer_log is not None:
        marker = "SHIELD-BOUNDARY-OBSERVER FINISHED-CAPTURE 01-dorsal-before-tnt "
        lines = asked.observer_log.read_text(encoding="utf-8", errors="replace").splitlines()
        captures = [line.partition(marker)[2] for line in lines if marker in line]
        # Keep these limits in sync with ShieldBoundaryObserver. A timeout also saves a screenshot.
        finished = re.fullmatch(
            r"still for ([0-9]+) ms, ship=true drawn=true changed=([0-9]+[.][0-9]{4})",
            captures[0]) if len(captures) == 1 else None
        if not finished or int(finished[1]) < 2000 or float(finished[2]) > 0.001:
            raise SystemExit("FAIL: missing, duplicate or unfinished DORSAL baseline from the observer")
    baseline = read_png(asked.baseline)
    impact = read_png(asked.impact)
    if baseline[:3] != impact[:3]:
        raise SystemExit("FAIL: screenshots use different dimensions or colour channels")
    width, height, channels, before = baseline
    _, _, _, after = impact
    if asked.still_beyond is not None:
        share = share_differing_beyond(baseline, impact, asked.still_beyond)
        print(f"shield-boundary visual beyond {asked.still_beyond:g} px changed={share:.4%}")
        if share > STILL_SHARE:
            raise SystemExit("FAIL: the first picture was not finished: the view away from the impact changed too")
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
            if differs(before, after, index):
                changed += 1
                if sum(after[index:index + 3]) > sum(before[index:index + 3]) + 24:
                    brightened += 1
    print(f"shield-boundary visual annulus changed={changed} brightened={brightened}")
    if changed < 48 or brightened < 16:
        raise SystemExit("FAIL: too little non-central DORSAL field change")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
