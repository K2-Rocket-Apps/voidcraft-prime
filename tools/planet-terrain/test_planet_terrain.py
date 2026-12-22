"""Tests for planet_terrain.py. Run: python3 -m unittest discover -s tools/planet-terrain

The synthetic tests need no download. The landmark tests run only when a real dataset is in the cache
(VOIDCRAFT_TERRAIN_CACHE); they prove the projection puts real places where the planet's geometry says they are.
"""
import json
import math
import os
import ssl
import tempfile
import unittest
import urllib.error
from pathlib import Path
from unittest import mock

import numpy as np

import planet_terrain as pt

HERE = Path(__file__).resolve().parent


class SyntheticGrid(pt.EquirectGrid):
    """height(lat, lon) = 100 * lat + lon / 4, sampled exactly instead of bilinearly."""

    def __init__(self):
        super().__init__([], 1, 1.0, 0.0)

    def sample(self, lat, lon):
        return 100.0 * lat + lon / 4.0


class DownloadTest(unittest.TestCase):

    def test_windows_without_the_certificate_chain_downloads_with_verifying_curl(self):
        """Python on Windows cannot fetch a missing intermediate; the system's curl can, and still verifies."""
        calls = []

        def no_chain(url, timeout):
            raise urllib.error.URLError(ssl.SSLCertVerificationError("unable to get local issuer certificate"))

        def curl(command, check):
            calls.append(command)
            Path(command[command.index("--output") + 1]).write_bytes(b"heights")

        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / "grid.part"
            with mock.patch.object(pt.urllib.request, "urlopen", no_chain), \
                    mock.patch("shutil.which", return_value="curl"), mock.patch("subprocess.run", curl):
                pt.download("https://example.invalid/grid", target)
            self.assertEqual(b"heights", target.read_bytes())
        self.assertIn("https://example.invalid/grid", calls[0])
        self.assertFalse({"-k", "--insecure"} & set(calls[0]), "the certificate is still verified")
        self.assertIn("--speed-time", calls[0], "a stalled download ends")

    def test_any_other_failure_is_not_retried(self):
        def offline(url, timeout):
            raise urllib.error.URLError(OSError("no network"))

        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(pt.urllib.request, "urlopen", offline), \
                mock.patch("subprocess.run") as run:
            with self.assertRaises(urllib.error.URLError):
                pt.download("https://example.invalid/grid", Path(tmp) / "grid.part")
            run.assert_not_called()


class ProjectionTest(unittest.TestCase):

    def test_face_bases_match_cube_face_java(self):
        source = (HERE.parents[1] / "modules/voidcraft-model/src/main/java/dev/voidcraft/model/planet/CubeFace.java")
        text = source.read_text()
        for name, (u, normal, v) in pt.FACES.items():
            numbers = ", ".join(str(x) for x in (*u, *normal, *v))
            self.assertIn(f"{name}({numbers})", text, f"{name} differs from CubeFace.java")

    def test_each_face_centre_points_along_its_normal(self):
        for face, (_, normal, _) in pt.FACES.items():
            x, y, z = pt.face_directions(face, 2)
            mean = np.array([x.mean(), y.mean(), z.mean()])
            self.assertTrue(np.allclose(mean / np.linalg.norm(mean), normal, atol=1e-9), face)

    def test_directions_are_unit_and_in_their_own_face(self):
        for face, (_, normal, _) in pt.FACES.items():
            x, y, z = pt.face_directions(face, 64)
            self.assertTrue(np.allclose(x * x + y * y + z * z, 1.0))
            dots = x * normal[0] + y * normal[1] + z * normal[2]
            self.assertTrue((dots >= 1 / math.sqrt(3) - 1e-9).all(), face)

    def test_latitude_longitude_conventions(self):
        lat, lon = pt.lat_lon(np.array([1.0]), np.array([0.0]), np.array([0.0]), 0.0)
        self.assertAlmostEqual(lat[0], 0.0)
        self.assertAlmostEqual(lon[0], 0.0)
        lat, lon = pt.lat_lon(np.array([0.0]), np.array([0.0]), np.array([-1.0]), 0.0)
        self.assertAlmostEqual(lon[0], 90.0, msg="body -Z is 90 degrees east: the spin about +Y carries the surface east")
        lat, lon = pt.lat_lon(np.array([0.0]), np.array([1.0]), np.array([0.0]), 0.0)
        self.assertAlmostEqual(lat[0], 90.0, msg="body +Y is the north pole")
        _, lon = pt.lat_lon(np.array([1.0]), np.array([0.0]), np.array([0.0]), 226.2)
        self.assertAlmostEqual(lon[0], 226.2, msg="the offset puts this longitude at +X")

    def test_build_writes_the_documented_layout(self):
        manifest = {"body": "test", "celestial": "voidcraft:test", "real_radius_m": 1000.0,
                    "longitude_offset_deg": 0.0}
        dataset = {"id": "synthetic", "source": "test", "licence": "test", "height_reference": "sphere"}
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp)
            header = pt.build_faces(manifest, dataset, SyntheticGrid(), 8, out, progress=lambda _: None)
            self.assertEqual(8, header["face_samples"])
            for face in pt.FACES:
                heights = np.fromfile(out / "heights" / f"{face}.bin", dtype=">i2").reshape(8, 8)
                x, y, z = pt.face_directions(face, 8)
                lat, lon = pt.lat_lon(x, y, z, 0.0)
                expected = np.clip(np.rint(100.0 * lat + lon / 4.0), -32768, 32767)
                self.assertTrue(np.array_equal(heights, expected), face)
                self.assertEqual(64, (out / "materials" / f"{face}.bin").stat().st_size)
            written = json.loads((out / "terrain.json").read_text())
            self.assertEqual(header, written)

    def test_equirect_sampling_wraps_longitude_and_clamps_poles(self):
        grid = pt.EquirectGrid([], 1, 1.0, 0.0)
        grid._cache = np.tile(np.arange(360, dtype=np.float32), (180, 1))
        self.assertAlmostEqual(float(grid.sample(np.array([0.0]), np.array([10.5]))[0]), 10.0)
        self.assertAlmostEqual(float(grid.sample(np.array([0.0]), np.array([359.9]))[0]), 359.0 * 0.6 + 0.0 * 0.4,
                               places=3)
        self.assertTrue(np.isfinite(grid.sample(np.array([90.0, -90.0]), np.array([0.0, 0.0]))).all())


def cached(body, dataset):
    root = os.environ.get("VOIDCRAFT_TERRAIN_CACHE")
    if not root:
        return None
    path = Path(root) / body / dataset
    manifest = pt.load_manifest(HERE / "manifests" / f"{body}.json")
    d = pt.dataset_of(manifest, dataset)
    if all((path / f["name"]).exists() for f in d["files"]):
        return manifest, d, pt.EquirectGrid.open(d, path)
    return None


def crater_depth(grid, lat, lon, radius_deg):
    """Rim ring mean minus centre height, in metres."""
    centre = float(grid.sample(np.array([lat]), np.array([lon % 360]))[0])
    angles = np.linspace(0, 2 * math.pi, 24, endpoint=False)
    rlat = lat + radius_deg * np.sin(angles)
    rlon = (lon + radius_deg * np.cos(angles) / math.cos(math.radians(lat))) % 360
    return float(grid.sample(rlat, rlon).mean()) - centre


def built_height(root, n, lat, lon, offset):
    face, s, t = pt.address(lat, lon, offset)
    col = min(n - 1, int((s + 1) / 2 * n))
    row = min(n - 1, int((t + 1) / 2 * n))
    return face, int(np.fromfile(Path(root) / "heights" / f"{face}.bin", dtype=">i2").reshape(n, n)[row, col])


class AddressTest(unittest.TestCase):

    def test_address_inverts_the_projection_on_every_face(self):
        rng = np.random.default_rng(7)
        for face in pt.FACES:
            x, y, z = pt.face_directions(face, 16)
            lat, lon = pt.lat_lon(x, y, z, 33.0)
            for k in rng.choice(256, 12, replace=False):
                r, c = divmod(int(k), 16)
                got, s, t = pt.address(float(lat[r, c]), float(lon[r, c]), 33.0)
                self.assertEqual(face, got)
                self.assertAlmostEqual(s, (c + 0.5) / 16 * 2 - 1, places=9)
                self.assertAlmostEqual(t, (r + 0.5) / 16 * 2 - 1, places=9)


class LandmarkTest(unittest.TestCase):

    def test_luna_landmarks(self):
        data = cached("luna", "lola-ldem16")
        if data is None:
            self.skipTest("LDEM_16 is not in VOIDCRAFT_TERRAIN_CACHE")
        _, _, grid = data
        self.assertGreater(crater_depth(grid, 9.62, -20.08, 1.5), 2500, "Copernicus: rim about 1.5 degrees out, floor over 2.5 km below it")
        self.assertGreater(crater_depth(grid, -43.31, -11.36, 1.4), 2500, "Tycho: rim about 1.4 degrees out, floor over 2.5 km below it")
        maria = float(grid.sample(np.array([33.0]), np.array([344.0]))[0])
        farside = float(grid.sample(np.array([5.0]), np.array([200.0]))[0])
        self.assertLess(maria, farside - 3000, "Mare Imbrium lies far below the far-side highlands")

    def test_mars_landmarks(self):
        data = cached("mars", "mola-meg032")
        if data is None:
            self.skipTest("MEGDR 32 is not in VOIDCRAFT_TERRAIN_CACHE")
        manifest, dataset, grid = data
        olympus = float(grid.sample(np.array([18.65]), np.array([226.2]))[0])
        hellas = float(grid.sample(np.array([-42.4]), np.array([70.5]))[0])
        deepest = float(grid.sample(np.array([-32.86]), np.array([62.2]))[0])
        self.assertGreater(olympus, 20000, "Olympus Mons summit is over 20 km above the areoid")
        self.assertLess(hellas, -5500, "the middle of the Hellas floor is over 5.5 km below the areoid")
        self.assertLess(deepest, -8000, "the lowest point on Mars, in Hellas, is over 8 km below the areoid")
        with tempfile.TemporaryDirectory() as tmp:
            header = pt.build_faces(manifest, dataset, grid, 256, Path(tmp), progress=lambda _: None)
            face = np.fromfile(Path(tmp) / "heights" / "POS_X.bin", dtype=">i2").reshape(256, 256)
            # Olympus Mons is on POS_X's centre meridian at 18.65 N: chart v = tan(18.65 deg) R, about row 171 of 256.
            row = int(128 + math.tan(math.radians(18.65)) * 128)
            window = face[row - 6:row + 7, 122:135]
            self.assertGreater(int(window.max()), 18000, "Olympus Mons is on POS_X's centre meridian, a third of the way north")
            self.assertGreater(header["faces"]["POS_X"]["max_m"], 20000)
            for name, lat, lon, check in [
                    ("Olympus Mons", 18.65, 226.2, lambda h: h > 18000),
                    ("Hellas floor", -42.4, 70.5, lambda h: h < -5000),
                    ("Argyre floor", -49.7, 316.0, lambda h: h < -2500),
                    ("Valles Marineris, Coprates Chasma", -13.5, 299.0, lambda h: h < -3000),
                    ("Elysium Mons", 25.0, 147.2, lambda h: h > 9000),
                    ("North polar cap", 87.0, 0.0, lambda h: h > -3500),
                    ("Gale crater floor, west of Mount Sharp", -5.1, 137.0, lambda h: h < -3500)]:
                face, h = built_height(tmp, 256, lat, lon, manifest["longitude_offset_deg"])
                self.assertTrue(check(h), f"{name} on {face}: {h} m")


if __name__ == "__main__":
    unittest.main()
