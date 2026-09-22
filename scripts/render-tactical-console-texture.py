#!/usr/bin/env python3
"""Renders the Tactical console block's three textures (Issue #163).

Deterministic and dependency-free: standard library only, so the committed PNGs can be regenerated
on any machine with `python3 scripts/render-tactical-console-texture.py`. Precedent and PNG-writing
code are shared with `scripts/render-weapon-flash-texture.py` (Issue #187) and
`scripts/render-shield-field-texture.py` (Issue #150).

The three bridge consoles are one block family drawn in three accent hues: Helm cyan, Engineering
amber, and now Tactical violet. That is not an aesthetic claim made here — it is already true of
the two committed sets, whose pixels differ from each other *only* in nine accent colours and
agree everywhere else. This script therefore recolours the committed Helm textures rather than
redrawing a pattern of its own, and proves the recolour table is the real relationship between the
two existing consoles before it trusts it for a third: `--check` applies the Engineering entry to
the Helm pattern and requires the result to equal the committed Engineering textures pixel for
pixel. A table that is wrong about the consoles that exist does not get to invent one.

What `--check` covers, exactly: that the literal Helm-to-Engineering colour table is the whole
difference between the two committed sets. It does not check the committed Tactical PNGs against
this script — regenerate them and compare if that is what you need, as the two precedent scripts
also leave to the reader.

Usage:
  python3 scripts/render-tactical-console-texture.py           # write the Tactical textures
  python3 scripts/render-tactical-console-texture.py --check   # only verify against Engineering
"""

import struct
import sys
import zlib
from pathlib import Path

BLOCKS = (Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src" / "main"
          / "resources" / "assets" / "voidcraft" / "textures" / "block")

FACES = ("front", "side", "top")

# The nine accent roles, named by what they are for, keyed by the Helm colour that plays each one.
# GRADE_1..5 are the screen's scanline ramp: the glow colour stepped down in fourteenths of full
# brightness, to within a unit of rounding in both committed sets (see `scaled`).
ROLES = (
    ("DIM", (35, 100, 127)),
    ("ACCENT", (70, 200, 255)),
    ("GLOW", (60, 170, 255)),
    ("PALE", (128, 199, 255)),
    ("GRADE_1", (53, 151, 226)),
    ("GRADE_2", (50, 141, 212)),
    ("GRADE_3", (46, 132, 198)),
    ("GRADE_4", (43, 122, 184)),
    ("GRADE_5", (40, 113, 170)),
)

# Engineering is not used to draw anything; it is the check that ROLES really is the family's one
# degree of freedom. Its values are read off the committed engineering_console_*.png.
ENGINEERING = {
    "DIM": (127, 85, 30),
    "ACCENT": (255, 170, 60),
    "GLOW": (255, 140, 40),
    "PALE": (255, 180, 115),
    "GRADE_1": (226, 124, 35),
    "GRADE_2": (212, 116, 33),
    "GRADE_3": (198, 108, 31),
    "GRADE_4": (184, 100, 28),
    "GRADE_5": (170, 93, 26),
}

TACTICAL_ACCENT = (176, 124, 255)
TACTICAL_GLOW = (150, 92, 255)
TACTICAL_PALE = (208, 180, 255)

# The same fourteenths the two committed sets step their scanline ramp by.
GRADE_STEPS = (226, 212, 198, 184, 170)


def scaled(colour, numerator):
    """The colour at numerator/255 of its brightness, rounded to nearest.

    This is Tactical's ramp only. It is *close* to how the two committed sets were rounded but not
    identical to it — reapplying it to their own glow colours reproduces three of Helm's five
    grades and two of Engineering's, the rest landing a single unit away — so it is not used to
    rebuild either of them and `--check` does not claim it does. Those two palettes are read off
    the committed pixels and hard-coded above; only the new console's ramp goes through here.
    """
    return tuple(round(channel * numerator / 255) for channel in colour)


def tactical_palette():
    palette = {
        "DIM": tuple(channel // 2 for channel in TACTICAL_ACCENT),
        "ACCENT": TACTICAL_ACCENT,
        "GLOW": TACTICAL_GLOW,
        "PALE": TACTICAL_PALE,
    }
    for index, step in enumerate(GRADE_STEPS, start=1):
        palette[f"GRADE_{index}"] = scaled(TACTICAL_GLOW, step)
    return palette


def read_png(path):
    """Decodes an 8-bit truecolour PNG into (width, height, rows of RGB tuples)."""
    data = path.read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError(f"{path} is not a PNG")
    position = 8
    idat = b""
    width = height = None
    while position < len(data):
        length = struct.unpack(">I", data[position:position + 4])[0]
        kind = data[position + 4:position + 8]
        chunk = data[position + 8:position + 8 + length]
        if kind == b"IHDR":
            width, height, depth, colour_type, _, _, interlace = struct.unpack(">IIBBBBB", chunk)
            if (depth, colour_type, interlace) != (8, 2, 0):
                raise ValueError(f"{path}: expected 8-bit truecolour, non-interlaced")
        elif kind == b"IDAT":
            idat += chunk
        position += 12 + length
    raw = zlib.decompress(idat)
    stride = width * 3
    rows = []
    previous = bytearray(stride)
    offset = 0
    for _ in range(height):
        filter_type = raw[offset]
        offset += 1
        line = bytearray(raw[offset:offset + stride])
        offset += stride
        unfilter(filter_type, line, previous, stride)
        rows.append([tuple(line[x * 3:x * 3 + 3]) for x in range(width)])
        previous = line
    return width, height, rows


def unfilter(filter_type, line, previous, stride):
    """Reverses one PNG scanline filter in place; 3 bytes per pixel."""
    if filter_type == 0:
        return
    for x in range(stride):
        left = line[x - 3] if x >= 3 else 0
        up = previous[x]
        upper_left = previous[x - 3] if x >= 3 else 0
        if filter_type == 1:
            line[x] = (line[x] + left) & 0xFF
        elif filter_type == 2:
            line[x] = (line[x] + up) & 0xFF
        elif filter_type == 3:
            line[x] = (line[x] + ((left + up) >> 1)) & 0xFF
        elif filter_type == 4:
            line[x] = (line[x] + paeth(left, up, upper_left)) & 0xFF
        else:
            raise ValueError(f"unknown PNG filter {filter_type}")


def paeth(left, up, upper_left):
    estimate = left + up - upper_left
    distances = (abs(estimate - left), abs(estimate - up), abs(estimate - upper_left))
    if distances[0] <= distances[1] and distances[0] <= distances[2]:
        return left
    return up if distances[1] <= distances[2] else upper_left


def write_png(path, width, height, rows):
    """Writes an 8-bit truecolour PNG, every scanline unfiltered, so output is byte-stable."""
    raw = bytearray()
    for row in rows:
        raw.append(0)
        for pixel in row:
            raw.extend(pixel)
    chunks = [
        chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)),
        chunk(b"IDAT", zlib.compress(bytes(raw), 9)),
        chunk(b"IEND", b""),
    ]
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + b"".join(chunks))


def chunk(kind, payload):
    return struct.pack(">I", len(payload)) + kind + payload + struct.pack(
        ">I", zlib.crc32(kind + payload) & 0xFFFFFFFF)


def recoloured(rows, palette):
    table = {helm: palette[role] for role, helm in ROLES}
    return [[table.get(pixel, pixel) for pixel in row] for row in rows]


def check_against_engineering():
    """Proves the recolour table by rebuilding the committed Engineering textures from Helm."""
    for face in FACES:
        width, height, helm = read_png(BLOCKS / f"helm_console_{face}.png")
        _, _, engineering = read_png(BLOCKS / f"engineering_console_{face}.png")
        rebuilt = recoloured(helm, ENGINEERING)
        for y in range(height):
            for x in range(width):
                if rebuilt[y][x] != engineering[y][x]:
                    raise SystemExit(
                        f"recolour table is wrong: {face} ({x}, {y}) rebuilt {rebuilt[y][x]} "
                        f"but the committed Engineering texture has {engineering[y][x]}")
        print(f"  {face}: Engineering rebuilt from Helm exactly ({width}x{height})")


def main():
    check_only = "--check" in sys.argv[1:]
    print("verifying the accent recolour table against the two committed consoles")
    check_against_engineering()
    if check_only:
        return
    palette = tactical_palette()
    for face in FACES:
        width, height, helm = read_png(BLOCKS / f"helm_console_{face}.png")
        target = BLOCKS / f"tactical_console_{face}.png"
        write_png(target, width, height, recoloured(helm, palette))
        print(f"wrote {target} ({width}x{height})")


if __name__ == "__main__":
    main()
