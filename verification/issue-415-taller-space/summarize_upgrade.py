#!/usr/bin/env python3
"""A readable summary of every upgrade-*.json scenario (upgrade_experiment.py). Usage: summarize_upgrade.py > results/upgrade-summary.txt"""
import json
import os
import sys
import atexit

class _NoTrailingBlanks:
    """stdout without trailing blanks: the repository's whitespace check refuses them in a committed summary."""

    def __init__(self, out):
        self.out = out
        self.pending = ""

    def write(self, text):
        self.pending += text
        while "\n" in self.pending:
            line, self.pending = self.pending.split("\n", 1)
            self.out.write(line.rstrip() + "\n")
        return len(text)

    def flush(self):
        self.out.flush()

    def close(self):
        if self.pending:
            self.out.write(self.pending.rstrip() + "\n")
            self.pending = ""
        self.out.flush()


sys.stdout = _NoTrailingBlanks(sys.stdout)
atexit.register(sys.stdout.close)

R = os.path.join(os.path.dirname(os.path.abspath(__file__)), "results")


def load(name):
    return json.load(open(os.path.join(R, "upgrade-%s.json" % name)))


def real(diffs):
    """Differences other than the dimension's own numbers and the heightmaps' packed length."""
    return [d for d in diffs if not d[0].startswith("/info") and not d[0].endswith("rawLongs")]


pristine = load("pristine")
o = pristine["observation"]
print("PRE-CHANGE WORLD (the shipped 384 m dimension, y -64 to 319)")
print("  content: %s" % pristine["contentBoot"])
print("  setblock at y 320: %s | at y -65: %s" % (pristine["setblockAboveOldTop"][1], pristine["setblockBelowOldBottom"][1]))
print("  an armor stand placed at y -200 (below the void line min_y - 64 = -128) survives: %s"
      % pristine["standBelowVoidLineSurvivesAtOldType"])
print("  an armor stand at y 400 (above the old top) is present: %s" % o["standSky"])
print("  block light at the old top: y319=%s y320=%s y325=%s y334=%s (the border section holds light data)" % (
    o["light"]["8,319,8"], o["light"]["8,320,8"], o["light"]["8,325,8"], o["light"]["8,334,8"]))
print("  ship 1 shipyard anchor y: %s" % o["ships"]["1"]["anchor"][1])
print("  space.dat %s | space-objects.dat %s" % (pristine["files"]["space.dat"][:16], pristine["files"]["space-objects.dat"][:16]))
print()
for name in ("up-1024", "sym-1024", "jar-sym-1024", "up-2096", "chain", "shift-448"):
    r = load(name)
    print("== %s  steps %s" % (name, r["steps"]))
    for b in r["boots"]:
        print("  boot %s: type from %s, y %d to %d; heightmap chunks ignored (recomputed) by the server: %d; errors: %d; "
              "wrong-location %d; failed block entities %d" % (
                  b["step"], b.get("typeFrom", "datapack"), b["minY"], b["minY"] + b["height"] - 1,
                  b["warnings"]["heightmapIgnored"], len([e for e in b["warnings"]["errors"] if "data fixer" not in e]),
                  b["warnings"]["wrongLocation"], b["warnings"]["failedBlockEntity"]))
        differences = real(b["diffAgainstPrevious"])
        print("    differences from the previous state, other than the type's own numbers: %d" % len(differences))
        for d in differences:
            print("      %s: %s -> %s" % tuple(d))
        if "mutations" in b:
            m = b["mutations"]
            print("    setblock at the new top: %s | one above: %s | at the new bottom: %s | one below: %s" % (
                m["setblockAtNewTop"][1], m["setblockOneAboveNewTop"][1], m["setblockAtNewBottom"][1],
                m["setblockOneBelowNewBottom"][1]))
            print("    stale light after breaking the old-top glowstone, y 317-335: %s" % (
                "none (all 0)" if all(v == 0 for v in m["lightAfterBreak"].values()) else m["lightAfterBreak"]))
            print("    light up through the new sections after replacing it, y 319-334: %s" % [
                m["lightAfterReplace"][str(y)] for y in range(319, 335)])
            if "lightFromNewSpace" in m:
                print("    light from a glowstone at y 330 down across the old top: %s" % m["lightFromNewSpace"])
            print("    an armor stand at y -200 survives: %s" % m["standAtMinus200Survives"])
            for ship, v in b["secondShip"].items():
                print("    a ship assembled after the change: shipyard anchor y %.1f, its blocks are in section(s) %s" % (
                    v["anchor"][1], v.get("shipyardScan")))
            print("    the pre-change ship: shipyard anchor y %.1f, blocks in %s" % (
                b["observation"]["ships"]["1"]["anchor"][1], b["observation"]["ships"]["1"].get("shipyardScan")))
        if "files" in b:
            same = {k: b["files"][k] == pristine["files"][k] for k in ("space.dat", "space-objects.dat")}
            print("    space.dat / space-objects.dat byte for byte as before: %s" % same)
            print("    chunk (0,0) is stored with %d sections, heightmaps %s" % (
                b["files"]["chunk(0,0)"]["sectionCount"], b["files"]["chunk(0,0)"]["heightmapLongs"]))
    print("  a reboot on the last type changes nothing: %s" % (len(real(r["reboot"]["diffAgainstPrevious"])) == 0))
    print()
for name in ("rollback-up", "rollback-sym"):
    r = load(name)
    print("== %s (the world after %s, the dimension put back to 384 m)" % (name, r["from"]))
    print("  heightmap chunks recomputed: %d; errors other than Valkyrien Skies' data-fixer lines: %d; failed block entities %d" % (
        r["warnings"]["heightmapIgnored"], len([e for e in r["warnings"]["errors"] if "data fixer" not in e]),
        r["warnings"]["failedBlockEntity"]))
    for d in real(r["diffAgainstForward"]):
        if d[0].startswith("/scan") or d[0].startswith("/ships") or d[0].startswith("/blocks") or d[0].startswith("/stand"):
            print("    %s: %s -> %s" % (d[0], str(d[1])[:70], str(d[2])[:70]))
    for ship, v in r["observation"]["ships"].items():
        print("  ship %s: anchor y %.1f, blocks in section(s) %s" % (ship, v["anchor"][1], v.get("shipyardScan")))
    print("  the ship assembled after the change was at anchor y %s" % {k: round(v["anchor"][1], 1) for k, v in (r.get("shipsAfterAssembly") or {}).items()})
    print()
for name in ("shipped", "-384-1024"):
    path = os.path.join(R, "fixture-%s.json" % name)
    if os.path.exists(path):
        f = json.load(open(path))
        print("== fixture on %s: %d differences from the untrimmed pre-change world, heightmap chunks recomputed %d" % (
            f["label"], len(f["differences"]), f["warnings"]["heightmapIgnored"]))
