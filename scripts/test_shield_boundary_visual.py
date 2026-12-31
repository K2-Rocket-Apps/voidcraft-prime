"""What the shield TNT check makes of its two pictures (shield-boundary-visual-assert.py)."""
import contextlib
import importlib.util
import io
import math
import pathlib
import re
import struct
import sys
import tempfile
import unittest
import zlib
from unittest import mock

SCRIPT = pathlib.Path(__file__).resolve().parent / "shield-boundary-visual-assert.py"
SMOKE = SCRIPT.parent / "shield-boundary-tnt-smoke.sh"
WIDTH, HEIGHT = 640, 480
SKY, GRASS, PLATING, RIPPLE = (174, 205, 255), (76, 101, 46), (98, 105, 117), (196, 224, 255)
BUBBLE = (120, 170, 255)
#: The live run's client captures at 1280x720 (CI run 52964055406), and the Plasma shell its TNT lights changed pixels
#: up to 518 px from the centre there, by any amount at all (by the check's own measure, 467 px).
LIVE_WIDTH, LIVE_HEIGHT, LIVE_BUBBLE_REACH = 1280, 720, 518


def scene(ship=True, ground=True, ripple=False, bubble=0, width=WIDTH, height=HEIGHT):
    """The hull under the impact point, the ground beyond her, and the sky, as the observer's camera sees them.

    ``bubble`` lights the shield shell out to that many pixels from the centre, as Plasma's impact does.
    """
    rows = []
    for y in range(height):
        row = bytearray()
        for x in range(width):
            radius = math.hypot(x - width / 2, y - height / 2)
            if ripple and 40 <= radius <= 60:
                colour = RIPPLE
            elif radius <= bubble:
                colour = BUBBLE
            elif ship and width * 11 / 32 <= x < width * 21 / 32 and height / 2 <= y < height * 11 / 12:
                colour = PLATING
            elif ground and y >= height * 5 / 12:
                colour = GRASS
            else:
                colour = SKY
            row += bytes(colour)
        rows.append(bytes(1) + bytes(row))
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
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

    def test_the_live_limit_lets_the_whole_lit_bubble_through_and_still_refuses_an_unfinished_picture(self):
        # Run 52964055406's first picture was finished, yet failed at 200 px: Plasma lights the whole shell, not a disc.
        # Run 52773353688's first picture was truly unfinished, and must still fail with that same bubble lit.
        limit = re.search(r"--still-beyond ([0-9]+)", SMOKE.read_text(encoding="utf-8"))[1]
        live = {"width": LIVE_WIDTH, "height": LIVE_HEIGHT}
        impact = scene(ripple=True, bubble=LIVE_BUBBLE_REACH, **live)
        self.assertEqual("passed", self.judge(scene(**live), impact, "--still-beyond", limit))
        said = self.judge(scene(ship=False, ground=False, **live), impact, "--still-beyond", limit)
        self.assertIn("the first picture was not finished", said)

    def test_without_the_limit_the_rest_of_the_picture_does_not_matter(self):
        # shield-capital-tnt-smoke.sh photographs blasts that fill the view.
        self.assertEqual("passed", self.judge(scene(ground=False), scene(ripple=True)))


if __name__ == "__main__":
    unittest.main()
