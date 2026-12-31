"""What the shield TNT check makes of its two pictures (shield-boundary-visual-assert.py)."""
import contextlib
import importlib.util
import io
import math
import pathlib
import struct
import sys
import tempfile
import unittest
import zlib
from unittest import mock

SCRIPT = pathlib.Path(__file__).resolve().parent / "shield-boundary-visual-assert.py"
WIDTH, HEIGHT = 640, 480
SKY, GRASS, PLATING, RIPPLE = (174, 205, 255), (76, 101, 46), (98, 105, 117), (196, 224, 255)


def scene(ship=True, ground=True, ripple=False):
    """The hull under the impact point, the ground beyond her, and the sky, as the observer's camera sees them."""
    rows = []
    for y in range(HEIGHT):
        row = bytearray()
        for x in range(WIDTH):
            radius = math.hypot(x - WIDTH / 2, y - HEIGHT / 2)
            if ripple and 40 <= radius <= 60:
                colour = RIPPLE
            elif ship and 220 <= x < 420 and 240 <= y < 440:
                colour = PLATING
            elif ground and y >= 200:
                colour = GRASS
            else:
                colour = SKY
            row += bytes(colour)
        rows.append(bytes(1) + bytes(row))
    header = struct.pack(">IIBBBBB", WIDTH, HEIGHT, 8, 2, 0, 0, 0)
    parts = ((b"IHDR", header), (b"IDAT", zlib.compress(b"".join(rows))), (b"IEND", b""))
    return b"\x89PNG\r\n\x1a\n" + b"".join(
        struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body)) for kind, body in parts)


class ShieldBoundaryPicturesTest(unittest.TestCase):
    def judge(self, before, after, *options):
        spec = importlib.util.spec_from_file_location("shield_boundary_visual_assert", SCRIPT)
        script = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(script)
        with tempfile.TemporaryDirectory() as folder:
            paths = [pathlib.Path(folder, name) for name in ("before.png", "after.png")]
            for path, picture in zip(paths, (before, after)):
                path.write_bytes(picture)
            said = io.StringIO()
            with mock.patch.object(sys, "argv", [str(SCRIPT), *options, *map(str, paths)]), \
                    contextlib.redirect_stdout(said):
                try:
                    return script.main() or "passed"
                except SystemExit as end:
                    return str(end.code)

    def test_a_ripple_on_a_finished_picture_passes(self):
        self.assertEqual("passed", self.judge(scene(), scene(ripple=True), "--still-beyond", "200"))

    def test_only_a_finished_observer_capture_with_a_ship_can_be_the_baseline(self):
        prefix = "SHIELD-BOUNDARY-OBSERVER FINISHED-CAPTURE 01-dorsal-before-tnt still for 2000 ms, ship="
        valid = "true drawn=true changed=0.0010"
        with tempfile.TemporaryDirectory() as folder:
            log = pathlib.Path(folder, "client-observer.txt")
            for status in ("early", "duplicate", valid + " (TIMED OUT)", "false drawn=true changed=0.0000",
                           "true drawn=false changed=0.0000", "true drawn=true changed=0.0011",
                           "true", "false", "missing", valid):
                with self.subTest(status=status):
                    line = "other log line" if status == "missing" else prefix + status
                    if status == "early":
                        line = prefix.replace("2000 ms", "1999 ms") + valid
                    elif status == "duplicate":
                        line = (prefix + valid + "\n") * 2
                    log.write_text(line + "\n")
                    result = self.judge(scene(), scene(ripple=True), "--observer-log", str(log))
                    if status == valid:
                        self.assertEqual("passed", result)
                    else:
                        self.assertIn("unfinished DORSAL baseline", result)

    def test_no_ripple_fails(self):
        self.assertIn("too little non-central DORSAL field change",
                      self.judge(scene(), scene(), "--still-beyond", "200"))

    def test_a_ship_and_ground_drawn_since_are_no_ripple(self):
        # Runs 51904365605 and 51012063687 passed on this: the first picture had no ship and hardly any ground, so
        # what the client drew later counted as the field's change.
        said = self.judge(scene(ship=False, ground=False), scene(ripple=True), "--still-beyond", "200")
        self.assertIn("the first picture was not finished", said)

    def test_an_unfinished_first_picture_is_named_and_not_a_missing_field(self):
        # Run 51927788266 failed on this, with a live ripple in its second picture.
        said = self.judge(scene(ship=False, ground=False), scene(), "--still-beyond", "200")
        self.assertIn("the first picture was not finished", said)
        self.assertNotIn("field change", said)

    def test_without_the_limit_the_rest_of_the_picture_does_not_matter(self):
        # shield-capital-tnt-smoke.sh photographs blasts that fill the view.
        self.assertEqual("passed", self.judge(scene(ground=False), scene(ripple=True)))


if __name__ == "__main__":
    unittest.main()
