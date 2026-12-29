#!/usr/bin/env python3
"""Draws the scenario picker's ship pictures (ADR-0138): textures/gui/ship/<id>.png, one for each hull, drawn from the
hull's own blocks and the blocks' own textures, seen from ahead, above and to port, on nothing.

The hulls come from HullBlockDump, in the tests of voidcraft-bootstrap: one text file each, "x y z block facing" a line.
Run it again, and this after it, when a hull changes shape.

Usage: python3 scripts/render-ship-pictures.py HULLS_DIR MINECRAFT_CLIENT_JAR [OUT_DIR]
"""
import glob
import json
import os
import sys
import zipfile
from io import BytesIO

import numpy as np
from PIL import Image

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
ASSETS = os.path.join(ROOT, "modules", "voidcraft-client", "src", "main", "resources", "assets")
OUT = os.path.join(ASSETS, "voidcraft", "textures", "gui", "ship")
WIDE, HIGH = 160, 90
OVER = 6
# Each side of a block: outward, and the two ways across it that its texture runs, right and up as it is looked at.
SIDES = {
    "up": ((0, 1, 0), (1, 0, 0), (0, 0, -1)), "down": ((0, -1, 0), (1, 0, 0), (0, 0, 1)),
    "north": ((0, 0, -1), (-1, 0, 0), (0, 1, 0)), "south": ((0, 0, 1), (1, 0, 0), (0, 1, 0)),
    "west": ((-1, 0, 0), (0, 0, 1), (0, 1, 0)), "east": ((1, 0, 0), (0, 0, -1), (0, 1, 0))}
WAYS = {name: np.array(side[0], float) for name, side in SIDES.items()}
LIT = ("light_strip", "lantern", "froglight", "glowstone", "warp_coil", "nacelle", "lamp", "shroomlight", "main_engine")
CLEAR = ("glass", "canopy")


class Looks:
    """What each side of each block looks like, a 16 by 16 picture."""

    def __init__(self, jar):
        self.jar = zipfile.ZipFile(jar)
        self.kept = {}

    def read(self, space, path):
        if space == "minecraft":
            try:
                return self.jar.read("assets/minecraft/" + path)
            except KeyError:
                return None
        at = os.path.join(ASSETS, space, *path.split("/"))
        return open(at, "rb").read() if os.path.exists(at) else None

    def json(self, space, path):
        found = self.read(space, path)
        return json.loads(found) if found else {}

    @staticmethod
    def split(name):
        return name.split(":", 1) if ":" in name else ["minecraft", name]

    def textures(self, model):
        """Every texture a model and those it is made from name, the nearest name first."""
        names, faces = {}, {}
        for _ in range(12):
            if not model:
                break
            space, path = self.split(model)
            read = self.json(space, "models/" + path + ".json")
            for key, value in read.get("textures", {}).items():
                names.setdefault(key, value)
            if not faces:
                for part in read.get("elements", []):
                    for side, face in part.get("faces", {}).items():
                        faces.setdefault(side, face.get("texture", ""))
            model = read.get("parent")
        return names, faces

    def model(self, block):
        space, path = self.split(block)
        state = self.json(space, "blockstates/" + path + ".json")
        found = list(state.get("variants", {}).items())
        # As it stands when nothing is on, and facing north, so that north is its front.
        found.sort(key=lambda v: ("facing=north" not in v[0], "=true" in v[0]))
        first = found[0][1] if found else next((p["apply"] for p in state.get("multipart", [])), None)
        first = first[0] if isinstance(first, list) else first
        return first["model"] if first else space + ":block/" + path

    def side(self, block, side):
        key = (block, side)
        if key not in self.kept:
            names, faces = self.textures(self.model(block))
            tries = [faces.get(side, "")] + ["#" + n for n in (side, "front" if side == "north" else "side",
                     "top" if side == "up" else "bottom" if side == "down" else "side", "end" if side in ("up", "down")
                     else "side", "all", "texture", "particle")] + ["#" + n for n in names]
            picture = None
            for name in tries:
                for _ in range(6):
                    if name.startswith("#"):
                        name = names.get(name[1:], "")
                if name:
                    space, path = self.split(name)
                    found = self.read(space, "textures/" + path + ".png")
                    if found:
                        picture = Image.open(BytesIO(found)).convert("RGBA")
                        break
            if picture is None:
                print("no texture for", block, side)
                picture = Image.new("RGBA", (16, 16), (120, 128, 138, 255))
            across = picture.width
            picture = picture.crop((0, 0, across, min(across, picture.height))).resize((16, 16), Image.BOX)
            self.kept[key] = np.asarray(picture, float) / 255
        return self.kept[key]


def turned(side, facing):
    """Which side of the block as it is drawn facing north lies on this side of it as it stands."""
    if facing in ("-", "UP", "DOWN"):
        return side
    ring = ["north", "east", "south", "west"]
    if side not in ring:
        return side
    return ring[(ring.index(side) - ring.index(facing.lower())) % 4]


def unit(v):
    v = np.array(v, float)
    return v / np.linalg.norm(v)


def draw(lines, looks):
    cells = np.array([[int(v) for v in line[:3]] for line in lines])
    solid = {tuple(c): i for i, c in enumerate(cells.tolist()) if not any(k in lines[i][3] for k in CLEAR)
             and "slope" not in lines[i][3]}
    long = np.ptp(cells, axis=0) + 1
    ahead, over = unit((0.80, 0, 0.60)), 0.36
    if long[2] < long[0] * 0.8:
        ahead = unit((0.45, 0, 0.9))
    eye = unit(ahead + np.array((0, over, 0)))
    right = unit(np.cross((0, 1, 0), eye))
    up = np.cross(eye, right)
    ends = np.concatenate([cells + np.array((a, b, c)) for a in (0, 1) for b in (0, 1) for c in (0, 1)])
    u, v = ends @ right, ends @ up
    w, h = WIDE * OVER, HIGH * OVER
    scale = min(w * 0.93 / np.ptp(u), h * 0.88 / np.ptp(v))
    mid = np.array(((u.max() + u.min()) / 2, (v.max() + v.min()) / 2))
    steps = max(2, int(np.ceil(scale * 1.5)))
    grid = (np.arange(steps) + 0.5) / steps
    a, b = [g.ravel() for g in np.meshgrid(grid, grid)]
    texel = (np.minimum(15, (15.999 * (1 - b)).astype(int)), np.minimum(15, (15.999 * a).astype(int)))
    depth = np.full(w * h, -np.inf)
    colour = np.zeros((w * h, 3))
    glow = np.zeros((w * h, 3))
    drawn = np.zeros(w * h)
    sun, fill = unit((0.35, 0.85, 0.45)), unit((0.9, 0.1, -0.5))

    def put(points, rgb, shade, lit, much):
        x = np.floor((points @ right - mid[0]) * scale + w / 2).astype(int)
        y = np.floor(h / 2 - (points @ up - mid[1]) * scale).astype(int)
        far = points @ eye
        ok = (x >= 0) & (x < w) & (y >= 0) & (y < h)
        at = y[ok] * w + x[ok]
        near = far[ok] > depth[at] + 1e-9
        at, far, rgb = at[near], far[ok][near], rgb[ok][near]
        order = np.argsort(far, kind="stable")
        at, far, rgb = at[order], far[order], rgb[order]
        if much >= 1:
            depth[at] = far
        colour[at] = colour[at] * (1 - much) + rgb * shade * much
        glow[at] = rgb * lit if much >= 1 else glow[at]
        drawn[at] = np.maximum(drawn[at], much)

    def light(normal, hidden):
        return (0.30 + 0.95 * max(0, normal @ sun) + 0.35 * max(0, normal @ fill)) * (1 - 0.13 * hidden)

    order = np.argsort(cells @ eye, kind="stable")
    clear = []
    for i in order:
        cell, block, facing = cells[i], lines[i][3], lines[i][4]
        if any(k in block for k in CLEAR):
            clear.append(i)
            continue
        lit = 1.0 if any(k in block for k in LIT) else 0.0
        if "slope" in block:
            wedge(cell, block, facing, looks, put, light, a, b, texel, eye)
            continue
        for side, (out, across, high) in SIDES.items():
            normal = WAYS[side]
            if normal @ eye <= 0 or tuple(cell + np.array(out)) in solid:
                continue
            across, high = np.array(across, float), np.array(high, float)
            points = cell + 0.5 + normal * 0.5 + np.outer(a - 0.5, across) + np.outer(b - 0.5, high)
            # Darker in corners: how many blocks stand over the edges of this side.
            front = cell + np.array(out)
            hidden = sum(tuple((front + s * d).astype(int)) in solid for s in (across, high) for d in (1, -1))
            put(points, looks.side(block, turned(side, facing))[texel][:, :3], light(normal, hidden), lit, 1)
    for i in clear:
        cell, block, facing = cells[i], lines[i][3], lines[i][4]
        rgb = np.tile(np.array((0.42, 0.66, 0.86)), (a.size, 1))
        if "slope" in block:
            wedge(cell, block, facing, looks, lambda p, _, s, l, m: put(p, rgb[:len(p)], s, 0, 0.55), light, a, b, texel,
                  eye)
            continue
        same = set(tuple(cells[j]) for j in clear)
        for side, (out, across, high) in SIDES.items():
            normal = WAYS[side]
            near = tuple(cell + np.array(out))
            if normal @ eye > 0 and near not in solid and near not in same:
                points = cell + 0.5 + normal * 0.5 + np.outer(a - 0.5, across) + np.outer(b - 0.5, high)
                put(points, rgb, light(normal, 0) + 0.15, 0, 0.55)
    return finish(colour, glow, drawn, w, h)


def wedge(cell, block, facing, looks, put, light, a, b, texel, eye):
    """A block cut from corner to corner: nothing left on the side it faces, full height on the other."""
    back = -WAYS.get(facing.lower(), WAYS["north"])
    flip = -1.0 if "inverted" in block else 1.0
    across = np.cross((0, 1, 0), back)
    rgb = looks.side("voidcraft:hull_plating", "north")[texel][:, :3]
    normal = unit(np.array((0, flip, 0)) - back)
    if normal @ eye > 0:
        points = cell + 0.5 + np.outer(a - 0.5, across) + np.outer(b - 0.5, back + np.array((0, flip, 0)))
        put(points, rgb, light(normal, 0), 0, 1)
    for way in (across, -across):
        if way @ eye > 0:
            inside = b <= a
            points = cell + 0.5 + way * 0.5 + np.outer(a - 0.5, back) + np.outer((b - 0.5) * flip, (0, 1, 0))
            put(points[inside], rgb[inside], light(way, 0), 0, 1)
    for way in (back, np.array((0, -flip, 0))):
        if way @ eye > 0:
            other = np.array((0, 1.0, 0)) if way is back else back
            points = cell + 0.5 + way * 0.5 + np.outer(a - 0.5, across) + np.outer(b - 0.5, other)
            put(points, rgb, light(way, 0), 0, 1)


def finish(colour, glow, drawn, w, h):
    def small(v):
        return v.reshape(HIGH, OVER, WIDE, OVER, -1).mean(axis=(1, 3))
    alpha = small(drawn.reshape(h, w))[..., 0]
    rgb = small((colour * drawn[:, None]).reshape(h, w, 3))
    lights = small(glow.reshape(h, w, 3))
    rgb = np.divide(rgb, np.maximum(alpha, 1e-4)[..., None])
    # Up out of the dark of the panel, and the lights a little over themselves.
    rgb = np.clip(rgb, 0, None) ** 0.82 * 1.12
    # White plating keeps its shading: what is bright is drawn in under white, not cut off at it.
    rgb = np.where(rgb > 0.55, 0.55 + 0.40 * np.tanh((rgb - 0.55) / 0.75), rgb) + lights * 0.7
    halo = np.zeros_like(lights)
    for dx in range(-3, 4):
        for dy in range(-3, 4):
            halo += np.roll(lights, (dy, dx), (0, 1)) * np.exp(-(dx * dx + dy * dy) / 3.5)
    rgb += halo * 0.10
    edge = np.clip(halo.max(axis=2) * 0.16, 0, 0.6) * (1 - alpha)
    rgb = np.where((alpha < 0.02)[..., None], np.divide(halo, np.maximum(halo.max(axis=2), 1e-4)[..., None]), rgb)
    out = np.dstack([np.clip(rgb, 0, 1), np.clip(alpha + edge, 0, 1)])
    return Image.fromarray((out * 255 + 0.5).astype(np.uint8), "RGBA")


def main():
    looks = Looks(sys.argv[2])
    out = sys.argv[3] if len(sys.argv) > 3 else OUT
    os.makedirs(out, exist_ok=True)
    for path in sorted(glob.glob(os.path.join(sys.argv[1], "*.txt"))):
        lines = [line.split() for line in open(path, encoding="utf-8")]
        lines = [line for line in lines if not line[3].endswith(":air")]
        name = os.path.splitext(os.path.basename(path))[0] + ".png"
        draw(lines, looks).save(os.path.join(out, name), optimize=True)
        print(name, len(lines), "blocks", os.path.getsize(os.path.join(out, name)), "bytes")


if __name__ == "__main__":
    main()
