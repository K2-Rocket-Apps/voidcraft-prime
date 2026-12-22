#!/usr/bin/env python3
"""Build a Voidcraft planet terrain set from NASA altimetry (ADR-0176 D3).

Three commands:

  fetch    download every source file a manifest names, verify its SHA-256 and size, and refuse a mismatch
  build    reproject the equirectangular grid onto ADR-0163's six cube faces and write a terrain set
  inspect  print a terrain set's header and a few sample heights

A terrain set is a directory:

  terrain.json          body, datasets, face size, height unit, datum, longitude offset, per-face min/max
  terrain.properties    the same header as flat key=value pairs, which the server reads
  heights/<FACE>.bin    signed 16-bit big-endian metres above the body's reference surface, N x N, row-major:
                        row = chart v (world +Z), column = chart u (world +X), sample centres at (k + 0.5) / N
  materials/<FACE>.bin  one unsigned byte a sample, a material class (see MATERIALS)

The face bases are CubeFace's (voidcraft-model): body +Y is the spin axis and points north, body longitude is
atan2(-z, x) (east positive), and the manifest's longitude offset rotates the data so landmarks sit near face
centres. FaceProjection.java is the Java side of the same mapping; PlanetTerrainFixtureTest checks the two agree.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import os
import shutil
import ssl
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

import numpy as np

FORMAT_VERSION = 1

# CubeFace (voidcraft-model): (u, normal, v) on body axes, in texture order. Must match CubeFace.java exactly.
FACES = {
    "POS_X": ((0, 0, 1), (1, 0, 0), (0, 1, 0)),
    "NEG_X": ((0, 0, 1), (-1, 0, 0), (0, -1, 0)),
    "POS_Y": ((1, 0, 0), (0, 1, 0), (0, 0, 1)),
    "NEG_Y": ((1, 0, 0), (0, -1, 0), (0, 0, -1)),
    "POS_Z": ((1, 0, 0), (0, 0, 1), (0, -1, 0)),
    "NEG_Z": ((1, 0, 0), (0, 0, -1), (0, 1, 0)),
}

# Material classes. The generator's profile maps each class to block layers. Version 1 derives them from height,
# slope and latitude (documented heuristics below); USGS geologic maps replace the heuristic in issue PG3's follow-up.
MATERIALS = {
    0: "default",
    1: "lowland_basalt",     # Luna maria; Mars northern lowlands
    2: "highland",           # Luna highlands; Mars southern cratered highlands
    3: "steep_rock",         # slopes over the steep threshold: cliffs, canyon walls, crater walls
    4: "polar_ice",          # Mars polar caps; Luna permanently shadowed polar floors
    5: "volcanic",           # Mars Tharsis and Elysium rises
    6: "basin_floor",        # Mars Hellas and Argyre floors; Luna South Pole-Aitken floor
}


# ---------------------------------------------------------------------------------------------- source grids


class EquirectGrid:
    """A global (or tiled) simple-cylindrical grid: rows from MAXIMUM_LATITUDE down, columns east from WESTERNMOST."""

    def __init__(self, tiles, ppd, scale, offset):
        # tiles: list of (array, max_lat, west_lon); every tile has the same ppd.
        self.tiles = tiles
        self.ppd = ppd
        self.scale = scale
        self.offset = offset

    @staticmethod
    def open(dataset, root: Path) -> "EquirectGrid":
        ppd = dataset["pixels_per_degree"]
        dtype = {"MSB_INTEGER": ">i2", "LSB_INTEGER": "<i2"}[dataset["sample_type"]]
        tiles = []
        for f in dataset["files"]:
            lines, samples = f["lines"], f["line_samples"]
            arr = np.memmap(root / f["name"], dtype=dtype, mode="r", shape=(lines, samples))
            tiles.append((arr, f["max_lat"], f["west_lon"]))
        return EquirectGrid(tiles, ppd, dataset.get("scaling_factor", 1.0), dataset.get("height_offset_m", 0.0))

    def _global(self):
        """Assemble one global array (lat 90..-90, lon 0..360). Small datasets only; big ones use sample()."""
        rows = int(round(180 * self.ppd))
        cols = int(round(360 * self.ppd))
        out = np.zeros((rows, cols), dtype=np.float32)
        for arr, max_lat, west in self.tiles:
            r0 = int(round((90 - max_lat) * self.ppd))
            c0 = int(round(west * self.ppd))
            out[r0:r0 + arr.shape[0], c0:c0 + arr.shape[1]] = arr
        return out * self.scale + self.offset

    def sample(self, lat, lon):
        """Bilinear sample in metres at arrays of latitude and longitude (degrees, lon east in [0, 360))."""
        g = getattr(self, "_cache", None)
        if g is None:
            g = self._cache = self._global()
        rows, cols = g.shape
        y = (90.0 - lat) * self.ppd - 0.5
        x = lon * self.ppd - 0.5
        y = np.clip(y, 0, rows - 1)
        y0 = np.floor(y).astype(np.int64)
        y1 = np.minimum(y0 + 1, rows - 1)
        fy = (y - y0).astype(np.float32)
        x0 = np.floor(x).astype(np.int64)
        fx = (x - x0).astype(np.float32)
        x0 %= cols
        x1 = (x0 + 1) % cols
        top = g[y0, x0] * (1 - fx) + g[y0, x1] * fx
        bottom = g[y1, x0] * (1 - fx) + g[y1, x1] * fx
        return top * (1 - fy) + bottom * fy


# ---------------------------------------------------------------------------------------------- projection


def face_directions(face: str, n: int):
    """Unit body directions at every sample centre of an N x N face, as three (N, N) arrays (rows = v, cols = u)."""
    (ux, uy, uz), (nx, ny, nz), (vx, vy, vz) = FACES[face]
    s = (np.arange(n, dtype=np.float64) + 0.5) / n * 2.0 - 1.0  # chart coordinate / R in (-1, 1)
    a = s[np.newaxis, :]   # u along columns
    b = s[:, np.newaxis]   # v along rows
    x = nx + a * ux + b * vx
    y = ny + a * uy + b * vy
    z = nz + a * uz + b * vz
    norm = np.sqrt(x * x + y * y + z * z)
    return x / norm, y / norm, z / norm


def lat_lon(x, y, z, lon_offset_deg):
    """Latitude and east longitude (degrees) of body directions, with the manifest's landmark rotation applied."""
    lat = np.degrees(np.arcsin(np.clip(y, -1.0, 1.0)))
    lon = (np.degrees(np.arctan2(-z, x)) + lon_offset_deg) % 360.0
    return lat, lon


def address(lat_deg, lon_deg, lon_offset_deg):
    """Inverse of face_directions + lat_lon: (face, s, t) with chart coordinates s = u/R and t = v/R in [-1, 1].

    Mirrors PlanetTransforms.addressOf: the face is the largest |component| (X, then Y, then Z on ties)."""
    lat = math.radians(lat_deg)
    body_lon = math.radians((lon_deg - lon_offset_deg) % 360.0)
    d = (math.cos(lat) * math.cos(body_lon), math.sin(lat), -math.cos(lat) * math.sin(body_lon))
    ax, ay, az = (abs(c) for c in d)
    if ax >= ay and ax >= az:
        face = "POS_X" if d[0] >= 0 else "NEG_X"
    elif ay >= az:
        face = "POS_Y" if d[1] >= 0 else "NEG_Y"
    else:
        face = "POS_Z" if d[2] >= 0 else "NEG_Z"
    u, normal, v = FACES[face]
    m = sum(a * b for a, b in zip(d, normal))
    return face, sum(a * b for a, b in zip(d, u)) / m, sum(a * b for a, b in zip(d, v)) / m


# ---------------------------------------------------------------------------------------------- materials


def classify(body: str, heights, lat, metres_per_sample):
    """Version-1 material classes from height, slope and latitude. Documented, deterministic, replaceable."""
    h = heights.astype(np.float32)
    gy, gx = np.gradient(h, metres_per_sample)
    slope = np.degrees(np.arctan(np.hypot(gx, gy)))
    out = np.zeros(h.shape, dtype=np.uint8)
    if body == "mars":
        out[:] = 2                                 # southern-style cratered highland by default
        out[h < -2500] = 1                         # northern lowlands sit about 3-5 km below the datum
        out[(h < -5500) & (lat < -20)] = 6         # Hellas and Argyre floors
        out[h > 3500] = 5                          # Tharsis and Elysium rises
        out[np.abs(lat) > 80] = 4                  # residual polar caps
    elif body == "luna":
        out[:] = 2                                 # highlands
        out[(h < -1400) & (np.abs(lat) < 60)] = 1  # maria fill the low near-side basins
        out[(h < -4000) & (lat < -30)] = 6         # South Pole-Aitken floor
        out[(np.abs(lat) > 87) & (h < -1500)] = 4  # cold-trap crater floors near the poles
    out[slope > 25.0] = 3
    return out


# ---------------------------------------------------------------------------------------------- commands


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as fh:
        for block in iter(lambda: fh.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def load_manifest(path: Path):
    manifest = json.loads(path.read_text())
    if manifest.get("format") != FORMAT_VERSION:
        raise SystemExit(f"{path}: manifest format must be {FORMAT_VERSION}")
    return manifest


def dataset_of(manifest, name):
    for d in manifest["datasets"]:
        if d["id"] == name:
            return d
    raise SystemExit(f"dataset {name!r} is not in the manifest; choose one of "
                     + ", ".join(d["id"] for d in manifest["datasets"]))


def download(url: str, target: Path) -> None:
    """Download a URL. Python on Windows cannot fetch a certificate chain's missing intermediate and refuses the PDS
    host; the system's curl completes the chain and still verifies it. The caller checks the SHA-256 either way."""
    try:
        with urllib.request.urlopen(url, timeout=120) as response, open(target, "wb") as out:  # noqa: S310
            shutil.copyfileobj(response, out, 1 << 20)
    except urllib.error.URLError as failure:
        curl = shutil.which("curl")
        if not isinstance(failure.reason, ssl.SSLCertVerificationError) or curl is None:
            raise
        print("        Python could not verify the host's certificate chain; using the system's curl")
        subprocess.run([curl, "--fail", "--location", "--silent", "--show-error",
                        "--connect-timeout", "120", "--speed-limit", "1", "--speed-time", "120", "--output", str(target), url],
                       check=True)


def cmd_fetch(args):
    manifest = load_manifest(Path(args.manifest))
    dataset = dataset_of(manifest, args.dataset)
    root = Path(args.cache) / manifest["body"] / dataset["id"]
    root.mkdir(parents=True, exist_ok=True)
    for f in dataset["files"]:
        target = root / f["name"]
        if target.exists() and target.stat().st_size == f["bytes"] and (not f.get("sha256") or sha256(target) == f["sha256"]):
            print(f"ok      {target}")
            continue
        partial = target.with_suffix(target.suffix + ".part")
        print(f"fetch   {f['url']}")
        download(f["url"], partial)
        size = partial.stat().st_size
        if size != f["bytes"]:
            partial.unlink()
            raise SystemExit(f"{f['name']}: expected {f['bytes']} bytes, got {size}")
        digest = sha256(partial)
        if f.get("sha256") and digest != f["sha256"]:
            partial.unlink()
            raise SystemExit(f"{f['name']}: SHA-256 {digest} does not match the manifest's {f['sha256']}")
        partial.rename(target)
        print(f"saved   {target}  sha256={digest}")
    print(f"licence: {dataset['licence']}")


def build_faces(manifest, dataset, grid, n, out: Path, progress=print):
    """Reproject onto six faces and write a terrain set. Returns the header written to terrain.json."""
    (out / "heights").mkdir(parents=True, exist_ok=True)
    (out / "materials").mkdir(parents=True, exist_ok=True)
    radius_m = manifest["real_radius_m"]
    metres_per_sample = (math.pi / 2) * radius_m / n  # at a face centre
    faces = {}
    for face in FACES:
        x, y, z = face_directions(face, n)
        lat, lon = lat_lon(x, y, z, manifest["longitude_offset_deg"])
        metres = grid.sample(lat, lon)
        heights = np.clip(np.rint(metres), -32768, 32767).astype(">i2")
        heights.tofile(out / "heights" / f"{face}.bin")
        classify(manifest["body"], metres, lat, metres_per_sample).tofile(out / "materials" / f"{face}.bin")
        faces[face] = {"min_m": int(heights.min()), "max_m": int(heights.max())}
        progress(f"face {face}: {faces[face]['min_m']} m to {faces[face]['max_m']} m")
    header = {
        "format": FORMAT_VERSION,
        "body": manifest["body"],
        "celestial": manifest["celestial"],
        "dataset": dataset["id"],
        "source": dataset["source"],
        "licence": dataset["licence"],
        "face_samples": n,
        "height_unit": "metre",
        "height_reference": dataset["height_reference"],
        "real_radius_m": radius_m,
        "longitude_offset_deg": manifest["longitude_offset_deg"],
        "materials": {str(k): v for k, v in MATERIALS.items()},
        "faces": faces,
    }
    (out / "terrain.json").write_text(json.dumps(header, indent=2) + "\n")
    # The server reads this flat copy (java.util.Properties); terrain.json is the human-readable record.
    props = [f"format={FORMAT_VERSION}", f"body={manifest['body']}", f"celestial={manifest['celestial']}",
             f"dataset={dataset['id']}", f"face_samples={n}", "height_unit=metre",
             f"real_radius_m={radius_m}", f"longitude_offset_deg={manifest['longitude_offset_deg']}"]
    props += [f"face.{f}.min_m={v['min_m']}\nface.{f}.max_m={v['max_m']}" for f, v in faces.items()]
    (out / "terrain.properties").write_text("\n".join(props) + "\n")
    return header


def cmd_build(args):
    manifest = load_manifest(Path(args.manifest))
    dataset = dataset_of(manifest, args.dataset)
    root = Path(args.cache) / manifest["body"] / dataset["id"]
    for f in dataset["files"]:
        if not (root / f["name"]).exists():
            raise SystemExit(f"{root / f['name']} is missing: run fetch first")
    grid = EquirectGrid.open(dataset, root)
    header = build_faces(manifest, dataset, grid, args.face_samples, Path(args.out))
    print(f"wrote {args.out}: {header['body']} {header['dataset']} {args.face_samples}x{args.face_samples} per face")


def cmd_inspect(args):
    root = Path(args.terrain)
    header = json.loads((root / "terrain.json").read_text())
    print(json.dumps({k: header[k] for k in ("body", "dataset", "face_samples", "longitude_offset_deg", "faces")},
                     indent=2))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    sub = parser.add_subparsers(dest="command", required=True)
    fetch = sub.add_parser("fetch")
    fetch.add_argument("manifest")
    fetch.add_argument("--dataset", required=True)
    fetch.add_argument("--cache", default=os.environ.get("VOIDCRAFT_TERRAIN_CACHE", "build/planet-terrain-cache"))
    fetch.set_defaults(run=cmd_fetch)
    build = sub.add_parser("build")
    build.add_argument("manifest")
    build.add_argument("--dataset", required=True)
    build.add_argument("--cache", default=os.environ.get("VOIDCRAFT_TERRAIN_CACHE", "build/planet-terrain-cache"))
    build.add_argument("--face-samples", type=int, default=4096)
    build.add_argument("--out", required=True)
    build.set_defaults(run=cmd_build)
    inspect = sub.add_parser("inspect")
    inspect.add_argument("terrain")
    inspect.set_defaults(run=cmd_inspect)
    args = parser.parse_args(argv)
    args.run(args)


if __name__ == "__main__":
    sys.exit(main())
