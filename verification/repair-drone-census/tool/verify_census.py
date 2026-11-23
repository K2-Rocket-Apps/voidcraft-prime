"""Re-checks every bay cell the repair drone spec (section 7) relies on, from out/<ship>.tsv dumps.
Writes census-results.json. Run from the directory holding out/ (run.sh does this)."""
import json, sys, collections
from analyze import load
R = lambda a, b: range(a, b + 1)

def cells(xs, ys, zs): return [(x, y, z) for x in xs for y in ys for z in zs]

def classify(d, c):
    ox, oy, oz = d["o"]; i = (c[0] - ox, c[1] - oy, c[2] - oz)
    if c in d["types"]: return d["types"][c]
    if not all(0 <= i[k] < d["solid"].shape[k] for k in range(3)): return "EXTERIOR_AIR"
    return "EXTERIOR_AIR" if d["ext"][i] else "INTERIOR_AIR"

def tally(d, cs): return dict(collections.Counter(classify(d, c) for c in cs))

def check(name, cond, detail, out):
    out.append({"check": name, "pass": bool(cond), "detail": detail})

def protected(d, cs):
    bad = []
    for c in cs:
        t = d["types"].get(c)
        if t is None: continue
        ox, oy, oz = d["o"]
        if d["prot"][(c[0] - ox, c[1] - oy, c[2] - oz)] and "conduit" not in t: bad.append([*c, t])
    return bad

res = {"spec": "docs/superpowers/specs/2026-11-23-repair-drone-system-design.md section 7", "ships": {}}
allpass = True
for ship in ("endeavour", "endeavour2", "endeavour3"):
    d = load(ship); ch = []; bay = {}
    comp = cells(R(4, 6), R(2, 4), R(-14, -12)); door = cells(R(4, 6), [5], R(-14, -12)); cor = cells(R(4, 6), R(6, 15), R(-14, -12))
    bay["compartment"] = tally(d, comp); bay["door"] = tally(d, door); bay["corridor"] = tally(d, cor)
    bay["deck_conduit"] = tally(d, cells(R(4, 6), [1], [-12])); bay["riser"] = tally(d, cells([7], R(2, 4), [-12]))
    bay["aft_wall_conduits"] = tally(d, cells([6], R(2, 4), [-15]))
    bay["new_bulkhead_x3"] = tally(d, cells([3], R(2, 4), R(-14, -12))); bay["new_bulkhead_z-11"] = tally(d, cells(R(4, 6), R(2, 4), [-11]))
    check("corridor 90/90 exterior air", bay["corridor"].get("EXTERIOR_AIR", 0) == 90, bay["corridor"], ch)
    check("door layer is plain hull", not protected(d, door) and "INTERIOR_AIR" not in bay["door"], bay["door"], ch)
    check("compartment has no protected block", not protected(d, comp), protected(d, comp), ch)
    check("deck conduit run present", all("power_conduit" in t for t in bay["deck_conduit"]), bay["deck_conduit"], ch)
    check("riser conduit present", all("power_conduit" in t for t in bay["riser"]), bay["riser"], ch)
    res["ships"][ship] = {"bays": {"E-DB1": bay}, "checks": ch}

d = load("strake"); ch = []; bays = {}
for bid, xs, pas, tie in (("S-DB1", R(10, 12), cells(R(7, 9), R(3, 4), [-27]), cells([10], [4], [-24])),
                          ("S-DB2", R(-12, -10), cells(R(-9, -7), R(3, 4), [-27]), cells(R(-12, -10), [4], [-29]))):
    comp = cells(xs, R(3, 5), R(-28, -26)); door = cells(xs, [6], R(-28, -26)); cor = cells(xs, R(7, 16), R(-28, -26))
    b = {"compartment": tally(d, comp), "door": tally(d, door), "corridor": tally(d, cor), "crew_passage": tally(d, pas), "power_tie_in": tally(d, tie)}
    check(f"{bid} corridor 90/90 exterior air", b["corridor"].get("EXTERIOR_AIR", 0) == 90, b["corridor"], ch)
    check(f"{bid} compartment no protected block", not protected(d, comp), protected(d, comp), ch)
    check(f"{bid} crew passage no protected block", not protected(d, pas), protected(d, pas), ch)
    check(f"{bid} power tie-in is conduit", all("power_conduit" in t for t in b["power_tie_in"]), b["power_tie_in"], ch)
    bays[bid] = b
res["ships"]["strake"] = {"bays": bays, "checks": ch}

d = load("bastion"); ch = []; bays = {}
hall = cells(R(-9, 11), R(30, 33), R(-91, -74)); h = tally(d, hall)
check("facility hall 1,512 interior air, no block", h == {"INTERIOR_AIR": 1512}, h, ch)
cen = tally(d, cells([0], [34], R(-92, -73)))
check("centreline deckhead conduit (0,34,-92..-73)", all("power_conduit" in t for t in cen), cen, ch)
for bid, xs, zs in (("B-DB1", R(5, 8), R(-89, -86)), ("B-DB2", R(5, 8), R(-84, -81)), ("B-DB3", R(5, 8), R(-79, -76)),
                    ("B-DB4", R(-6, -3), R(-89, -86)), ("B-DB5", R(-6, -3), R(-84, -81)), ("B-DB6", R(-6, -3), R(-79, -76))):
    layers = {y: tally(d, cells(xs, [y], zs)) for y in R(34, 39)}
    cor = tally(d, cells(xs, R(40, 51), zs))
    ring = [c for c in cells(R(xs.start - 1, xs.stop), R(34, 39), R(zs.start - 1, zs.stop)) if not (c[0] in xs and c[2] in zs)]
    shaft = cells(xs, R(34, 39), zs)
    check(f"{bid} sky corridor y40..51 exterior air", cor == {"EXTERIOR_AIR": 192}, cor, ch)
    check(f"{bid} shaft has no protected block", not protected(d, shaft), protected(d, shaft), ch)
    check(f"{bid} door ring plain armour only", not protected(d, ring), protected(d, ring), ch)
    bays[bid] = {"layers": {str(k): v for k, v in layers.items()}, "corridor": cor, "ring": tally(d, ring)}
res["ships"]["bastion"] = {"bays": bays, "hall": h, "centreline_conduit": cen, "checks": ch}

for s in res["ships"].values():
    for c in s["checks"]:
        allpass &= c["pass"]
        print(("PASS " if c["pass"] else "FAIL ") + c["check"])
res["all_pass"] = allpass
with open(sys.argv[1] if len(sys.argv) > 1 else "census-results.json", "w") as f:
    json.dump(res, f, indent=1, sort_keys=True); f.write("\n")
print("ALL PASS" if allpass else "SOME CHECKS FAILED")
