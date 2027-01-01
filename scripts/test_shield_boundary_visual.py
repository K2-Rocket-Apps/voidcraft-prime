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
OBSERVER = SCRIPT.parent.parent / "verification" / "issue-267-shield-boundary-tnt" / "ShieldBoundaryObserver.java.txt"
WIDTH, HEIGHT = 640, 480
SKY, GRASS, PLATING, RIPPLE = (174, 205, 255), (76, 101, 46), (98, 105, 117), (196, 224, 255)
BUBBLE = (120, 170, 255)
#: The live run's client captures at 1280x720 (CI run 52964055406), and the Plasma shell its TNT lights changed pixels
#: up to 518 px from the centre there, by any amount at all (by the check's own measure, 467 px).
LIVE_WIDTH, LIVE_HEIGHT, LIVE_BUBBLE_REACH = 1280, 720, 518


def scene(ship=True, ground=True, ripple=False, bubble=0, width=WIDTH, height=HEIGHT, ground_within=None,
          horizon=None):
    """The hull under the impact point, the ground beyond her, and the sky, as the observer's camera sees them.

    ``bubble`` lights the shield shell out to that many pixels from the centre, as Plasma's impact does.
    ``ground_within`` draws only the ground that near the centre, as a client still building outwards does.
    ``horizon`` is the first row of ground.
    """
    horizon = height * 5 / 12 if horizon is None else horizon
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
            elif ground and y >= horizon and (ground_within is None or radius <= ground_within):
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
        prefix = "SHIELD-BOUNDARY-OBSERVER FINISHED-CAPTURE 01-dorsal-before-tnt "
        # Exactly as ShieldBoundaryObserver writes it.
        # Run 53026913708's view with its one chunk out of view, (2,2) behind the camera, not asked about.
        valid = ("still for 2000 ms, ship=true shipSections=true ground=13/13 picture=0.2500 drawn=true "
                 "changed=0.0010 chunksPresent=14/14 outOfView=1 sections=47")
        refused = {
            "early": valid.replace("2000 ms", "1999 ms"),
            "timed out": valid.replace(" chunksPresent", " (TIMED OUT) chunksPresent"),
            "no ship on the line": valid.replace("ship=true", "ship=false"),
            "ship's sections not built": valid.replace("shipSections=true", "shipSections=false"),
            "a chunk in view not built": valid.replace("ground=13/13", "ground=12/13"),
            "no chunk asked about": valid.replace("ground=13/13", "ground=0/0"),
            "a chunk neither asked about nor out of view": valid.replace("outOfView=1", "outOfView=0"),
            "more out of view than there are": valid.replace("outOfView=1", "outOfView=2"),
            "no count out of view": valid.replace(" outOfView=1", ""),
            # Run 53026913708 waited 60 s on this: every chunk near asked about, the one behind the camera never built.
            "run 53026913708": "still for 0 ms, ship=true shipSections=true ground=13/14 picture=0.4482 drawn=true "
                               "changed=0.0000 (TIMED OUT) chunksPresent=14/14 sections=47",
            "run 53026913708 not timed out": "still for 2000 ms, ship=true shipSections=true ground=13/14 "
                                             "picture=0.4482 drawn=true changed=0.0000 chunksPresent=14/14 sections=47",
            "too much sky": valid.replace("picture=0.2500", "picture=0.2499"),
            "queue not empty": valid.replace("drawn=true", "drawn=false"),
            "not still": valid.replace("changed=0.0010", "changed=0.0011"),
            # Run 53005145209 wrote this over a picture of nothing but sky.
            "the old line": "still for 2034 ms, ship=true drawn=true changed=0.0000",
            "cut short": "still for 2000 ms, ship=true",
        }
        with tempfile.TemporaryDirectory() as folder:
            log = pathlib.Path(folder, "client-observer.txt")
            cases = {"valid": prefix + valid, "missing": "other log line",
                     "duplicate": (prefix + valid + "\n") * 2, **{k: prefix + v for k, v in refused.items()}}
            for name, line in cases.items():
                with self.subTest(case=name):
                    log.write_text(line + "\n")
                    result = self.judge(scene(), scene(ripple=True), "--observer-log", str(log))
                    if name == "valid":
                        self.assertEqual("passed", result)
                    else:
                        self.assertIn("unfinished DORSAL baseline", result)

    def test_the_observer_writes_the_line_the_script_reads_with_the_same_limit(self):
        # The observer is only compiled during the live run, so its line and its limit are checked here from its source.
        java = OBSERVER.read_text(encoding="utf-8")
        state = re.search(r'String state = String\.format\(Locale\.ROOT,\s*"([^"]+)"', java)[1]
        counts = re.search(r'String counts = String\.format\(Locale\.ROOT, "([^"]+)"', java)[1]
        logged = re.search(r'LOGGER\.info\("\{\} FINISHED-CAPTURE \{\} ([^"]+)"', java)[1]
        self.assertEqual("still for {} ms, {}{} {}", logged)
        line = "still for 2000 ms, " + state % ("true", "true", 13, 13, 0.45, "true", 0.0) + "" + " " + counts % (
            14, 14, 1, 47)
        spec = importlib.util.spec_from_file_location("shield_boundary_visual_assert", SCRIPT)
        script = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(script)
        self.assertIsNotNone(script.FINISHED_LINE.fullmatch(line), line)
        self.assertEqual(float(re.search(r"DRAWN_SHARE = ([0-9.]+);", java)[1]), script.DRAWN_SHARE)

    def test_no_ripple_fails(self):
        self.assertIn("too little non-central DORSAL field change",
                      self.judge(scene(), scene(), "--still-beyond", "200"))

    def test_a_ship_and_ground_drawn_since_are_no_ripple(self):
        # Runs 51904365605 and 51012063687 passed on this: the first picture had no ship and hardly any ground, so
        # what the client drew later counted as the field's change.
        said = self.judge(scene(ship=False, ground=False), scene(ripple=True), "--still-beyond", "200")
        self.assertIn("the first picture was not finished", said)

    def test_a_first_picture_of_nothing_but_sky_is_refused_and_named(self):
        # Run 53005145209: the observer called a view of nothing but sky finished. A picture of sky alone also stands
        # still, so the stillness beyond the impact cannot tell it from a finished view.
        said = self.judge(scene(ship=False, ground=False), scene(ripple=True), "--still-beyond", "200")
        self.assertIn("the first picture was not finished: it shows only sky", said)

    def test_a_quarter_of_the_picture_unlike_its_sky_is_enough_and_less_is_not(self):
        # Both read every eighth pixel each way, as the observer does, and ask for the same quarter: 15 of the 60
        # sampled rows of ground is 0.25, 14 is less. A finished view of the fixture is about 0.45 (runs 52964055406 and
        # 53005145209's second picture); the unfinished first pictures were 0.000 and 0.028.
        quarter, less = scene(ship=False, horizon=360), scene(ship=False, horizon=368)
        impact = scene(ship=False, ripple=True, horizon=360)
        self.assertEqual("passed", self.judge(quarter, impact, "--still-beyond", "200"))
        self.assertIn("it shows only sky", self.judge(less, impact, "--still-beyond", "200"))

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
        # The ground the client builds first, round the camera, and nothing yet in the corners: more than a quarter of
        # the picture, so it is the stillness beyond the limit that refuses it, not the sky rule.
        unfinished = scene(ship=False, ground_within=430, **live)
        said = self.judge(unfinished, impact, "--still-beyond", limit)
        self.assertIn("the first picture was not finished: the view away from the impact changed too", said)

    def test_without_the_limit_the_rest_of_the_picture_does_not_matter(self):
        # shield-capital-tnt-smoke.sh photographs blasts that fill the view.
        self.assertEqual("passed", self.judge(scene(ground=False), scene(ripple=True)))


if __name__ == "__main__":
    unittest.main()
