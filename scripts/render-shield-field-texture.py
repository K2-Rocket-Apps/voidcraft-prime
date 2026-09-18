#!/usr/bin/env python3
"""Renders the shield-field effect atlas that ShieldFieldRenderer samples (Issue #150).

Deterministic and dependency-free: standard library only, so the committed PNG can be regenerated
byte-for-byte on any machine with `python3 scripts/render-shield-field-texture.py`. The atlas is
two square tiles stacked vertically; ShieldFieldAtlas in voidcraft-adapter-fabric-client and
ShieldFieldTextureTest both pin this layout, so change them together:

  rows   0..125  a pointy-top hexagonal cell lattice: white, opaque on the cell walls and faint
                 inside each cell, sampled across the ripple band so the field reads as a
                 structured surface rather than a gradient;
  rows 126..127  a fully transparent gutter, so the linear filter the .mcmeta asks for never
                 blends a lattice wall into the top edge of the disc tile;
  rows 128..255  a soft radial disc: white, opaque at the centre, transparent at the edge,
                 sampled by the impact core and the residual glow.

Every pixel is white; the renderer tints by vertex colour, so one atlas serves every severity and
both accessibility palettes. The .mcmeta beside the PNG asks Minecraft for linear filtering and
clamped addressing; it is hand-written, not generated here.
"""

import math
import struct
import zlib
from pathlib import Path

TILE = 128
WIDTH = TILE
HEIGHT = TILE * 2

# Hexagon circumradius in pixels. With the band mapped over the face's cap disc (2 * cap metres
# across TILE pixels) a 6 m cap gives cells about 1.1 m across, and a 1 m cap about 19 cm.
HEX_RADIUS = 12.0
WALL_HALF_WIDTH = 1.1
WALL_ALPHA = 255
CELL_ALPHA = 64
GUTTER_ROWS = 2

OUTPUT = (Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src" / "main"
          / "resources" / "assets" / "voidcraft" / "textures" / "effect" / "shield_field.png")


def hex_wall_distance(x, y):
    """Distance from a pixel centre to the nearest cell wall of a pointy-top hex lattice."""
    q = (math.sqrt(3.0) / 3.0 * x - y / 3.0) / HEX_RADIUS
    r = (2.0 / 3.0 * y) / HEX_RADIUS
    # Cube rounding to the nearest hex centre.
    cx, cz = q, r
    cy = -cx - cz
    rx, ry, rz = round(cx), round(cy), round(cz)
    dx, dy, dz = abs(rx - cx), abs(ry - cy), abs(rz - cz)
    if dx > dy and dx > dz:
        rx = -ry - rz
    elif dy > dz:
        ry = -rx - rz
    else:
        rz = -rx - ry
    centre_x = HEX_RADIUS * math.sqrt(3.0) * (rx + rz / 2.0)
    centre_y = HEX_RADIUS * 1.5 * rz
    px, py = x - centre_x, y - centre_y
    apothem = HEX_RADIUS * math.sqrt(3.0) / 2.0
    # A pointy-top hexagon has vertical left/right walls: edge normals at 0, 60, and 120 degrees.
    inside = apothem
    for angle in (0.0, math.pi / 3.0, 2.0 * math.pi / 3.0):
        inside = min(inside, apothem - abs(px * math.cos(angle) + py * math.sin(angle)))
    return inside


def lattice_alpha(x, y):
    wall = hex_wall_distance(x + 0.5, y + 0.5)
    if wall <= WALL_HALF_WIDTH:
        return WALL_ALPHA
    # One pixel of anti-aliasing so a wall does not shimmer as the band slides over it.
    if wall <= WALL_HALF_WIDTH + 1.0:
        blend = wall - WALL_HALF_WIDTH
        return int(round(WALL_ALPHA + (CELL_ALPHA - WALL_ALPHA) * blend))
    return CELL_ALPHA


def disc_alpha(x, y):
    half = TILE / 2.0
    distance = math.hypot(x + 0.5 - half, y + 0.5 - half) / half
    if distance >= 1.0:
        return 0
    falloff = (1.0 - distance) ** 2
    return int(round(255 * falloff))


def rows():
    for y in range(HEIGHT):
        row = bytearray([0])  # PNG filter type 0 (None) for this scanline.
        for x in range(WIDTH):
            if y < TILE - GUTTER_ROWS:
                alpha = lattice_alpha(x, y)
            elif y < TILE:
                alpha = 0
            else:
                alpha = disc_alpha(x, y - TILE)
            row += bytes((255, 255, 255, alpha))
        yield bytes(row)


def chunk(kind, payload):
    body = kind + payload
    return struct.pack(">I", len(payload)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)


def main():
    raw = b"".join(rows())
    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", WIDTH, HEIGHT, 8, 6, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(raw, 9))
    png += chunk(b"IEND", b"")
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT.write_bytes(png)
    print(f"wrote {OUTPUT} ({WIDTH}x{HEIGHT}, {len(png)} bytes)")


if __name__ == "__main__":
    main()
