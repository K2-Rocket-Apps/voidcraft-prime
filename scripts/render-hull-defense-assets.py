#!/usr/bin/env python3
"""Renders ADR-0148's block assets: hull field emitters, cloaking devices, the breach field and the Defense Console.

Deterministic and dependency-free (standard library only), like the other render-*.py scripts, so
`python3 scripts/render-hull-defense-assets.py` regenerates every file it owns byte for byte.

What it writes, under modules/voidcraft-client/src/main/resources/assets/voidcraft:

* `hull_field_emitter` and `cloaking_device`, each in three classes: a 16x16 `cube_all` texture drawn here, the
  light and capital variants carrying docs/component-classes.md's bands (a two-pixel blue-grey band across the lower
  third; a three-pixel amber band with dark notches and a darker frame), a blockstate, a block model and an item model.
  The emitter is a hull-grey housing round a glowing blue hexagonal lens; the device a dark violet core in a ribbed
  frame, so the two read apart without colour.
* `breach_field`: a blockstate on its `phase` property. `forming` names a model with no faces (the client draws the
  formation itself, ADR-0148 D11); `stable` a translucent cube whose texture is an animated honeycomb, 16 frames of a
  bright lattice with a slow brightness sweep; `unstable` the same lattice flickering, with cells dropping out.
* `textures/effect/hull_skin.png`: the polarization skin's tile, a soft hexagonal lattice in white (the renderer
  colours it), 64x64 so it repeats once a block; and `textures/effect/hull_glow.png`, a 32x32 soft round glow for
  impact flares and the breach projection's pulse.
* `defense_console`: the Operations console's committed model and its three alert variants (the bridge console shape
  whose screen the live monitor readout is drawn on), re-pointed at textures that are the Operations console's
  recoloured from its gold to the hull field's blue, so it stands on the bridge as one of its consoles. Its item model
  carries the mesh itself, and `hull_defense_index.json` names the five mesh models, since the mesh loader
  (StaticMeshModels) loads only the models an owned index names.
"""

import hashlib
import json
import math
import struct
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "modules" / "voidcraft-client" / "src" / "main" / "resources" / "assets" / "voidcraft"
TEXTURES = ASSETS / "textures" / "block"
EFFECTS = ASSETS / "textures" / "effect"
BLOCKSTATES = ASSETS / "blockstates"
BLOCK_MODELS = ASSETS / "models" / "block"
ITEM_MODELS = ASSETS / "models" / "item"

CLASSES = ("", "_light", "_capital")
# The mesh models this script writes, for hull_defense_index.json.
MESHES = []


# ----------------------------------------------------------------------------------------------- PNG


def write_png(path, width, height, pixels):
    """Writes RGBA rows (a list of height rows, each of width (r, g, b, a) tuples) as a PNG."""
    raw = bytearray()
    for row in pixels:
        raw.append(0)
        for r, g, b, a in row:
            raw += bytes((clamp(r), clamp(g), clamp(b), clamp(a)))

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    data = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(bytes(raw), 9)) \
        + chunk(b"IEND", b"")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)


def read_png(path):
    """Reads an 8-bit RGBA or RGB, non-interlaced PNG into (width, height, rows of RGBA tuples)."""
    data = path.read_bytes()
    assert data[:8] == b"\x89PNG\r\n\x1a\n", path
    pos = 8
    idat = bytearray()
    width = height = colour = None
    while pos < len(data):
        length = struct.unpack(">I", data[pos:pos + 4])[0]
        kind = data[pos + 4:pos + 8]
        body = data[pos + 8:pos + 8 + length]
        if kind == b"IHDR":
            width, height, depth, colour, _, _, interlace = struct.unpack(">IIBBBBB", body)
            assert depth == 8 and colour in (2, 6) and interlace == 0, path
        elif kind == b"IDAT":
            idat += body
        pos += 12 + length
    channels = 4 if colour == 6 else 3
    raw = zlib.decompress(bytes(idat))
    stride = width * channels
    rows = []
    previous = bytearray(stride)
    at = 0
    for _ in range(height):
        kind = raw[at]
        line = bytearray(raw[at + 1:at + 1 + stride])
        at += 1 + stride
        for i in range(stride):
            left = line[i - channels] if i >= channels else 0
            up = previous[i]
            corner = previous[i - channels] if i >= channels else 0
            if kind == 1:
                line[i] = (line[i] + left) & 0xFF
            elif kind == 2:
                line[i] = (line[i] + up) & 0xFF
            elif kind == 3:
                line[i] = (line[i] + (left + up) // 2) & 0xFF
            elif kind == 4:
                p = left + up - corner
                pa, pb, pc = abs(p - left), abs(p - up), abs(p - corner)
                predictor = left if pa <= pb and pa <= pc else up if pb <= pc else corner
                line[i] = (line[i] + predictor) & 0xFF
        rows.append([tuple(line[x * channels:x * channels + channels]) + ((255,) if channels == 3 else ())
                     for x in range(width)])
        previous = line
    return width, height, rows


def clamp(value):
    return max(0, min(255, int(round(value))))


def mix(a, b, t):
    return tuple(a[i] + (b[i] - a[i]) * t for i in range(len(a)))


# ------------------------------------------------------------------------------------- class bands


def with_class(pixels, grade):
    """docs/component-classes.md's class band on a copy of a 16x16 texture."""
    out = [list(row) for row in pixels]
    if grade == "_light":
        for y in (10, 11):
            for x in range(1, 15):
                out[y][x] = (128, 146, 168, 255)
    elif grade == "_capital":
        for x in range(16):
            out[0][x] = (24, 26, 30, 255)
            out[15][x] = (24, 26, 30, 255)
        for y in range(16):
            out[y][0] = (24, 26, 30, 255)
            out[y][15] = (24, 26, 30, 255)
        for y in (10, 11, 12):
            for x in range(1, 15):
                notch = x % 4 == 0
                out[y][x] = (60, 44, 20, 255) if notch else (232, 160, 48, 255)
    return out


# ------------------------------------------------------------------------------------ the machines


def emitter_texture():
    housing = (86, 92, 102)
    rows = []
    for y in range(16):
        row = []
        for x in range(16):
            edge = x in (0, 15) or y in (0, 15)
            seam = x in (3, 12) or y in (3, 12)
            colour = (52, 56, 64) if edge else (74, 80, 90) if seam else housing
            # A hexagonal lens: inside |dx| + |dy| / 2 within the hexagon's radius.
            dx, dy = abs(x - 7.5), abs(y - 7.5)
            hexagon = dx <= 4.6 and dx + dy * 0.58 <= 5.6
            ring = hexagon and not (dx <= 3.4 and dx + dy * 0.58 <= 4.3)
            if ring:
                colour = (150, 210, 255)
            elif hexagon:
                glow = 1.0 - min(1.0, math.hypot(dx, dy) / 4.5)
                colour = mix((40, 120, 220), (210, 240, 255), glow)
            row.append(tuple(colour) + (255,))
        rows.append(row)
    return rows


def device_texture():
    rows = []
    for y in range(16):
        row = []
        for x in range(16):
            edge = x in (0, 15) or y in (0, 15)
            rib = (x % 3 == 0) and 1 <= y <= 14
            colour = (34, 30, 44) if edge else (58, 54, 72) if rib else (46, 42, 58)
            dx, dy = abs(x - 7.5), abs(y - 7.5)
            if dx <= 3.5 and dy <= 3.5:
                d = max(dx, dy)
                colour = mix((150, 110, 255), (40, 24, 90), d / 3.5)
                if d <= 1.0:
                    colour = (225, 205, 255)
            row.append(tuple(colour) + (255,))
        rows.append(row)
    return rows


def machine(name, pixels):
    for grade in CLASSES:
        block = name + grade
        write_png(TEXTURES / (block + ".png"), 16, 16, with_class(pixels, grade))
        write_json(BLOCKSTATES / (block + ".json"), {"variants": {"": {"model": "voidcraft:block/" + block}}})
        write_json(BLOCK_MODELS / (block + ".json"),
                   {"parent": "block/cube_all", "textures": {"all": "voidcraft:block/" + block}})
        write_json(ITEM_MODELS / (block + ".json"), {"parent": "voidcraft:block/" + block})


# ---------------------------------------------------------------------------------- the breach field


def hex_distance(x, y, size):
    """Distance from a point to the nearest edge of a pointy-top hexagonal lattice of the given cell size."""
    # Axial coordinates of the point.
    q = (math.sqrt(3) / 3 * x - y / 3) / size
    r = (2 / 3 * y) / size
    # Round to the nearest hexagon.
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
    # Centre of that hexagon in pixels.
    px = size * math.sqrt(3) * (rx + rz / 2)
    py = size * 1.5 * rz
    ox, oy = x - px, y - py
    # Distance to the hexagon's edge, normalised: 0 at the centre, 1 at the edge.
    ax, ay = abs(ox), abs(oy)
    edge = max(ax / (size * math.sqrt(3) / 2), (ax * 0.5 + ay * math.sqrt(3) / 2) / (size * math.sqrt(3) / 2))
    return edge, (rx, rz)


def breach_frames(unstable):
    frames = 16
    rows = []
    for frame in range(frames):
        t = frame / frames
        for y in range(16):
            row = []
            for x in range(16):
                edge, cell = hex_distance(x + 0.5, y + 0.5, 3.2)
                sweep = 0.5 + 0.5 * math.sin(2 * math.pi * (t + (x + y) / 32.0))
                lattice = max(0.0, (edge - 0.72) / 0.28)
                if unstable:
                    # Cells drop out and come back, a different handful every frame.
                    seed = (cell[0] * 73856093) ^ (cell[1] * 19349663) ^ (frame * 83492791)
                    dropped = (seed & 0xFF) < 70
                    flicker = 0.55 + 0.45 * (((seed >> 8) & 0xFF) / 255.0)
                else:
                    dropped = False
                    flicker = 1.0
                if dropped:
                    row.append((40, 110, 200, 28))
                    continue
                core = mix((60, 150, 255), (120, 200, 255), sweep)
                colour = mix(core, (225, 245, 255), lattice)
                alpha = (70 + 50 * sweep) * flicker + 150 * lattice
                if unstable:
                    colour = mix(colour, (255, 190, 120), 0.18 * (1 - flicker))
                row.append(tuple(colour) + (min(235, alpha),))
            rows.append(row)
    return frames, rows


def breach_field():
    for name, unstable in (("breach_field_stable", False), ("breach_field_unstable", True)):
        frames, rows = breach_frames(unstable)
        write_png(TEXTURES / (name + ".png"), 16, 16 * frames, rows)
        write_json(TEXTURES / (name + ".png.mcmeta"),
                   {"animation": {"frametime": 1 if unstable else 2, "interpolate": not unstable}})
    write_json(BLOCKSTATES / "breach_field.json", {"variants": {
        "phase=forming": {"model": "voidcraft:block/breach_field_forming"},
        "phase=stable": {"model": "voidcraft:block/breach_field"},
        "phase=unstable": {"model": "voidcraft:block/breach_field_unstable"},
    }})
    # No faces: a forming field is drawn by the client's own formation pass, not by the block.
    write_json(BLOCK_MODELS / "breach_field_forming.json",
               {"textures": {"particle": "voidcraft:block/breach_field_stable"}, "elements": []})
    write_json(BLOCK_MODELS / "breach_field.json",
               {"parent": "block/cube_all", "textures": {"all": "voidcraft:block/breach_field_stable"}})
    write_json(BLOCK_MODELS / "breach_field_unstable.json",
               {"parent": "block/cube_all", "textures": {"all": "voidcraft:block/breach_field_unstable"}})
    # The block has no item, but every registered id carries an item model (ClientAssetCompletenessTest), so an
    # operator's /give of the id, which vanilla refuses, still names a real model.
    write_json(ITEM_MODELS / "breach_field.json", {"parent": "voidcraft:block/breach_field"})


# ---------------------------------------------------------------------------------- the console


def recolour(pixels):
    """The source console's accent hues turned to the hull field's blue; greys and darks kept."""
    import colorsys
    out = []
    for row in pixels:
        line = []
        for r, g, b, a in row:
            h, sat, v = colorsys.rgb_to_hsv(r / 255.0, g / 255.0, b / 255.0)
            if sat > 0.25 and v > 0.15:
                nr, ng, nb = colorsys.hsv_to_rgb(0.58, min(1.0, sat * 1.05), v)
                line.append((nr * 255, ng * 255, nb * 255, a))
            else:
                line.append((r, g, b, a))
        out.append(line)
    return out


def defense_console():
    for suffix in ("", "_alert_1", "_alert_2", "_alert_3"):
        source = "operations_console" + suffix
        target = "defense_console" + suffix
        width, height, pixels = read_png(TEXTURES / (source + ".png"))
        write_png(TEXTURES / (target + ".png"), width, height, recolour(pixels))
        model = json.loads((BLOCK_MODELS / (source + ".json")).read_text())
        model["textures"] = {key: value.replace(source, target) for key, value in model["textures"].items()}
        write_json(BLOCK_MODELS / (target + ".json"), model)
        MESHES.append(BLOCK_MODELS / (target + ".json"))
        if not suffix:
            # A mesh is not a vanilla block model, so no item model may name it as a parent: the item carries the
            # mesh itself, as the other consoles' items do.
            write_json(ITEM_MODELS / (target + ".json"), model)
            MESHES.append(ITEM_MODELS / (target + ".json"))
    state = json.loads((BLOCKSTATES / "operations_console.json").read_text())
    for variant in state["variants"].values():
        variant["model"] = variant["model"].replace("operations_console", "defense_console")
    write_json(BLOCKSTATES / "defense_console.json", state)


def mesh_index():
    """hull_defense_index.json: the mesh loader (StaticMeshModels) reads only the models an owned index names."""
    generated = {str(path.relative_to(ASSETS)): hashlib.sha256(path.read_bytes()).hexdigest()
                 for path in sorted(MESHES)}
    write_json(ASSETS / "hull_defense_index.json", {"generated": generated})


def write_json(path, value, compact=False):
    path.parent.mkdir(parents=True, exist_ok=True)
    text = json.dumps(value, separators=(",", ":")) if compact else json.dumps(value, indent=2)
    path.write_text(text + "\n", encoding="utf-8", newline="\n")


def effects():
    size = 64
    rows = []
    for y in range(size):
        row = []
        for x in range(size):
            edge, _ = hex_distance(x + 0.5, y + 0.5, 64 / (3 * math.sqrt(3)) * 1.0)
            lattice = max(0.0, (edge - 0.80) / 0.20)
            fill = 0.22 + 0.10 * (1 - edge)
            value = min(1.0, fill + 0.9 * lattice)
            row.append((255, 255, 255, value * 255))
        rows.append(row)
    write_png(EFFECTS / "hull_skin.png", size, size, rows)
    glow = []
    for y in range(32):
        row = []
        for x in range(32):
            d = math.hypot(x + 0.5 - 16, y + 0.5 - 16) / 16
            value = max(0.0, 1 - d) ** 2
            row.append((255, 255, 255, value * 255))
        glow.append(row)
    write_png(EFFECTS / "hull_glow.png", 32, 32, glow)


def main():
    effects()
    machine("hull_field_emitter", emitter_texture())
    machine("cloaking_device", device_texture())
    breach_field()
    defense_console()
    mesh_index()


if __name__ == "__main__":
    main()
