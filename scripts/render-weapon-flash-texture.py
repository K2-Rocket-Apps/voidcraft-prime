#!/usr/bin/env python3
"""Renders the weapon-flash billboard texture WeaponBeamRenderer samples (Issue #187).

Deterministic and dependency-free: standard library only, so the committed PNG can be regenerated
byte-for-byte on any machine with `python3 scripts/render-weapon-flash-texture.py`. Precedent and
PNG-writing code are shared with `scripts/render-shield-field-texture.py` (Issue #150); this atlas
is simpler because a muzzle or impact flash needs exactly one effect, not two, so it is a single
square tile rather than a stacked pair:

  a soft radial disc: white, opaque at the centre, transparent at the edge, sampled by both flash
  billboards so neither reads as a hard-edged square up close (Issue #187's own evidence,
  `verification/issue-149-beam-vfx/01-turret-hit-near.png` among it, showed the untextured
  POSITION_COLOR quad's corners at 9m).

Every pixel is white; the renderer tints by vertex colour, so one texture serves every weapon kind
and every fade. The .mcmeta beside the PNG asks Minecraft for linear filtering and clamped
addressing; it is hand-written, not generated here.
"""

import struct
import zlib
from pathlib import Path

WIDTH = 64
HEIGHT = 64

OUTPUT = (Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src" / "main"
          / "resources" / "assets" / "voidcraft" / "textures" / "effect" / "weapon_flash.png")


def disc_alpha(x, y):
    half = WIDTH / 2.0
    dx = x + 0.5 - half
    dy = y + 0.5 - half
    distance = (dx * dx + dy * dy) ** 0.5 / half
    if distance >= 1.0:
        return 0
    falloff = (1.0 - distance) ** 2
    return int(round(255 * falloff))


def rows():
    for y in range(HEIGHT):
        row = bytearray([0])  # PNG filter type 0 (None) for this scanline.
        for x in range(WIDTH):
            row += bytes((255, 255, 255, disc_alpha(x, y)))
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
