#!/usr/bin/env python3
"""Decides verification/hull-defense/capture.sh's checks (ADR-0148) from the client's log and the frames.

Usage: judge.py <out-dir> <finished 0|1> <renderer label>

Log checks read HDTOUR lines (what the harness did, which screen opened, each frame's draw mode for this player) and
the server's own replies to /voidcraftdev inspect defense. Frame checks compare fixed-camera frames of the same view:
the cloaked frame is the background; the hull's pixels are the ones the uncloaked frame changes; the camouflaged frame
must change fewer of them than the uncloaked one and more than the cloaked one, and must move between two frames.
"""

import json
import os
import re
import sys

from PIL import Image, ImageChops


def load(path):
    return Image.open(path).convert("RGB")


def changed(a, b, threshold=24):
    """Fraction of pixels whose largest channel differs by more than the threshold."""
    diff = ImageChops.difference(a, b).convert("L").point(lambda v: 255 if v > threshold else 0)
    histogram = diff.histogram()
    return histogram[255] / float(a.size[0] * a.size[1])


def mask_changed(a, b, mask, threshold=24):
    """Of the pixels set in mask, the fraction that differ between a and b."""
    diff = ImageChops.difference(a, b).convert("L").point(lambda v: 255 if v > threshold else 0)
    both = ImageChops.multiply(diff, mask)
    total = mask.histogram()[255]
    return (both.histogram()[255] / float(total)) if total else 0.0


def main():
    out, finished, renderer = sys.argv[1], sys.argv[2] == "1", sys.argv[3] if len(sys.argv) > 3 else "vanilla"
    tour = open(os.path.join(out, "tour.txt")).read() if os.path.exists(os.path.join(out, "tour.txt")) else ""
    results = []
    report = {"renderer": renderer, "checks": [], "metrics": {}}

    def check(name, ok, detail=""):
        results.append(bool(ok))
        report["checks"].append({"name": name, "ok": bool(ok), "detail": detail})
        print(("ok   " if ok else "FAIL ") + name + (": " + detail if detail else ""))

    def frame(name):
        path = os.path.join(out, name + ".png")
        return load(path) if os.path.exists(path) else None

    check("the harness finished", finished and "HDTOUR DONE" in tour, "" if finished else "no DONE line")
    check("the Strake was spawned and found", "HDTOUR found Strake" in tour)
    for shot, screen in (("02-defense-console", "DefenseConsoleScreen"), ("01-tactical", "TacticalConsoleScreen")):
        opened = re.search(r"HDTOUR " + re.escape(shot) + r" opened (\S+)", tour)
        check(shot + " opened " + screen, bool(opened) and opened.group(1) == screen,
              opened.group(0) if opened else "not opened")

    replies = re.findall(r"HDTOUR reply: (.*)", tour)
    polarized = [r for r in replies if r.startswith("defense ") and "polarize=on" in r]
    check("the server reports her polarized after POLARIZE", bool(polarized), polarized[0] if polarized else "")
    active = [r for r in replies if re.search(r"section \S+\s+ACTIVE\s+charge=(\d+)/(\d+)", r)]
    check("her sections charged ACTIVE", bool(active), active[0].strip() if active else "")
    sealed = [r for r in replies if re.search(r"field \d+ (STABLE|FORMING|UNSTABLE) cells=\d+", r)]
    check("a breach field held her hole", bool(sealed), sealed[0].strip() if sealed else "")
    collapsed = [r for r in replies if re.search(r"field \d+ COLLAPSED", r)]
    check("the field collapsed under the larger hit", bool(collapsed), collapsed[0].strip() if collapsed else "")
    camo = [r for r in replies if "stealth mode=CAMOUFLAGE phase=ACTIVE" in r]
    check("camouflage went ACTIVE", bool(camo), camo[0].strip() if camo else "")
    cloak = [r for r in replies if "stealth mode=CLOAK phase=ACTIVE" in r and "weapons=LOCKED" in r]
    check("the cloak went ACTIVE with her weapons locked", bool(cloak), cloak[0].strip() if cloak else "")
    aboard = [r for r in replies if re.search(r"player \S+ ABOARD (ROOM|SEATED)", r)]
    check("the server counted the player aboard on her bridge", bool(aboard), aboard[0].strip() if aboard else "")
    outside = [r for r in replies if re.search(r"player \S+ outside.* hidden=true", r)]
    check("and hidden from the same player outside her", bool(outside), outside[0].strip() if outside else "")

    modes = dict(re.findall(r"HDTOUR shot (\S+) mode=(\w+)", tour))
    check("the client drew her normally before stealth", modes.get("00-strake-normal") == "NORMAL",
          str(modes.get("00-strake-normal")))
    check("the client ghosted her under camouflage", modes.get("13-camouflage-a") == "GHOST",
          str(modes.get("13-camouflage-a")))
    check("the client hid her under the cloak from outside", modes.get("17-cloaked-outside") == "HIDDEN",
          str(modes.get("17-cloaked-outside")))
    check("and drew her for the player aboard", modes.get("18-cloaked-aboard") == "NORMAL",
          str(modes.get("18-cloaked-aboard")))
    check("and hid her again once they stepped out", modes.get("19-cloaked-outside-again") == "HIDDEN",
          str(modes.get("19-cloaked-outside-again")))
    check("she was drawn again after the decloak", modes.get("23-visible-again") == "NORMAL",
          str(modes.get("23-visible-again")))

    normal = frame("00-strake-normal")
    cloaked = frame("17-cloaked-outside")
    again = frame("19-cloaked-outside-again")
    camo_a = frame("13-camouflage-a")
    camo_b = frame("13-camouflage-b")
    visible = frame("23-visible-again")
    polar = frame("05-polarized-idle")
    if normal and cloaked:
        hull = ImageChops.difference(normal, cloaked).convert("L").point(lambda v: 255 if v > 24 else 0)
        hull_fraction = hull.histogram()[255] / float(normal.size[0] * normal.size[1])
        report["metrics"]["hull_fraction_of_frame"] = round(hull_fraction, 4)
        check("the uncloaked hull covers a real part of the frame", hull_fraction > 0.02, f"{hull_fraction:.3f}")
        if again:
            # Only where she could be drawn: the union of her projected bounding box in both frames. The sky's bodies
            # orbit (SkyProjector), so a moon elsewhere in the frame moves between two shots minutes apart.
            boxes = [tuple(int(v) for v in m) for m in
                     re.findall(r"HDTOUR rect (?:17-cloaked-outside|19-cloaked-outside-again) (\d+) (\d+) (\d+) (\d+)",
                                tour)]
            if boxes:
                box = (min(b[0] for b in boxes), min(b[1] for b in boxes), max(b[2] for b in boxes),
                       max(b[3] for b in boxes))
            else:
                box = (0, 0) + cloaked.size
            report["metrics"]["cloaked_rect"] = list(box)
            residual = changed(cloaked.crop(box), again.crop(box))
            report["metrics"]["cloaked_vs_cloaked_again"] = round(residual, 4)
            whole = changed(cloaked, again)
            report["metrics"]["cloaked_vs_cloaked_again_whole_frame"] = round(whole, 4)
            check("two cloaked frames from the same camera agree where she would be drawn (nothing of her drawn)",
                  bool(boxes) and residual < 0.01,
                  f"{residual:.4f} of the pixels in her box {box} differ ({whole:.4f} of the whole frame, where the "
                  "sky's bodies move)")
        if camo_a:
            camo_vs_bg = mask_changed(camo_a, cloaked, hull)
            normal_vs_bg = mask_changed(normal, cloaked, hull)
            report["metrics"]["camouflage_hull_change"] = round(camo_vs_bg, 4)
            report["metrics"]["normal_hull_change"] = round(normal_vs_bg, 4)
            check("camouflage shows something of her: more than the cloak", camo_vs_bg > 0.05,
                  f"{camo_vs_bg:.3f} of her pixels differ from the background")
            camo_vs_normal = mask_changed(camo_a, normal, hull)
            report["metrics"]["camouflage_vs_normal"] = round(camo_vs_normal, 4)
            check("and is not her hull as it is", camo_vs_normal > 0.3,
                  f"{camo_vs_normal:.3f} of her pixels differ from her uncloaked")
        if visible and polar:
            # She is still polarized after the decloak: compare her with her polarized frame, not her first one.
            back = mask_changed(visible, polar, hull)
            gone = mask_changed(visible, cloaked, hull)
            report["metrics"]["visible_again_vs_polarized"] = round(back, 4)
            report["metrics"]["visible_again_vs_cloaked"] = round(gone, 4)
            check("after the decloak she looks as she did before it", back < 0.25 and gone > 0.4,
                  f"{back:.3f} of her pixels differ from her polarized frame, {gone:.3f} from the cloaked one")
    face_polar = frame("03-defense-console-face")
    face_camo = frame("12-defense-console-face-camo")
    if face_polar and face_camo:
        # The console's face is a live monitor: its readout changes when the stealth mode does.
        live = changed(face_polar, face_camo, threshold=16)
        report["metrics"]["console_face_change"] = round(live, 4)
        check("the Defense Console's own screen follows her state", live > 0.003,
              f"{live:.4f} of pixels changed between POLARIZE and CAMO")
    if camo_a and camo_b:
        moving = changed(camo_a, camo_b, threshold=6)
        report["metrics"]["camouflage_motion"] = round(moving, 4)
        check("the camouflage skin moves between two frames", moving > 0.002, f"{moving:.4f} of pixels changed")
    if normal and polar:
        glow = changed(normal, polar, threshold=10)
        report["metrics"]["polarization_change"] = round(glow, 4)
        check("polarization changes how her hull looks", glow > 0.01, f"{glow:.3f} of pixels changed")
    breach = [frame("07-breach-%02d" % i) for i in range(1, 13)]
    breach = [b for b in breach if b is not None]
    if len(breach) >= 4:
        motion = max(changed(breach[i], breach[i + 1], threshold=10) for i in range(len(breach) - 1))
        report["metrics"]["breach_sequence_motion"] = round(motion, 4)
        check("the breach sequence animates frame to frame", motion > 0.001, f"largest step {motion:.4f}")

    shots = re.findall(r"^HDTOUR shot (\S+)", tour, re.M)
    present = [s for s in shots if os.path.exists(os.path.join(out, s + ".png"))]
    check("every frame was taken and copied", len(shots) > 0 and len(present) == len(shots),
          f"{len(present)}/{len(shots)}")
    video = os.path.join(out, "hull-defense.mp4")
    check("the run was filmed", os.path.exists(video) and os.path.getsize(video) > 100_000,
          str(os.path.getsize(video)) + " bytes" if os.path.exists(video) else "no video")
    hide_path = re.search(r"ADR-0148 render diagnostics on: (.*)", tour)
    report["metrics"]["hide_path"] = hide_path.group(1) if hide_path else ""
    print(f"{sum(results)}/{len(results)} checks passed ({renderer})")
    with open(os.path.join(out, "judge.json"), "w") as handle:
        json.dump(report, handle, indent=2)
    sys.exit(0 if all(results) else 1)


if __name__ == "__main__":
    main()
