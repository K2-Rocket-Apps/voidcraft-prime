#!/usr/bin/env python3
"""Draws the Transwarp and Riptide drive cores and the warp scanner in all five classes and every phase.

    python3 scripts/render-warp-cores.py                 # rewrite every file this script owns
    python3 scripts/render-warp-cores.py --check         # change nothing; fail when a committed file differs
    python3 scripts/render-warp-cores.py --preview DIR   # draw a sheet for each drive there

Transwarp opens a square way: frames set one in the next down to a magenta throat, and black cubes with lit edges round
its mouth, more of them the bigger the class. Riptide is a drum with eight sides and water going round in it, blue with
amber where it is torn. The scanner is an eye in a turned square: hoops round a lens that
feel space bend. Which phase a block is in shows by its light alone, on one shape.
"""
import itertools
import math
import os
import sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

sys.path.insert(0, os.environ.get("VOIDCRAFT_SCRIPTS", str(Path(__file__).resolve().parent)))
import five_class_models as kit  # noqa: E402

rgb, shift = kit.rgb, kit.shift
SC, ST = kit.SUPERCAPITAL, kit.STRATEGIC
LIGHT, STANDARD, CAPITAL = "light", "", "capital"
kit.PALETTES.update({
    LIGHT: kit.Palette(plate=rgb("#C3C9D0"), steel=rgb("#8A929C"), dark=rgb("#4A515B"), recess=rgb("#1D2127"),
                       trim=rgb("#E4E8EC"), mark=rgb("#7FD08C"), mark_dark=rgb("#2B5A35"), core=rgb("#D8FFE0")),
    STANDARD: kit.Palette(plate=rgb("#A3ABB5"), steel=rgb("#6C747F"), dark=rgb("#3A4049"), recess=rgb("#1A1D22"),
                          trim=rgb("#D2D7DC"), mark=rgb("#7FB4E8"), mark_dark=rgb("#27486B"), core=rgb("#D8ECFF")),
    CAPITAL: kit.Palette(plate=rgb("#8D939E"), steel=rgb("#565D68"), dark=rgb("#30353D"), recess=rgb("#171A1F"),
                         trim=rgb("#C6CBD2"), mark=rgb("#E8B45A"), mark_dark=rgb("#6B4A17"), core=rgb("#FFE9C2"))})
# Both turn with the block, which their blockstates say once they are there.
_turns = kit.turns
kit.turns = lambda family: family in FAMILIES or _turns(family)
kit.TEXELS.update(transwarp_core=2, riptide_core=2, warp_scanner=2)
machines = kit.load_script("render-five-class-machines.py")
Machine, Art, slab, armoured, recess = machines.Machine, machines.Art, machines.slab, machines.armoured, machines.recess
octagon, frame, bolt = machines.octagon, machines.frame, machines.bolt
tint = kit._base.tint

PHASES = ("", "_selected", "_charging", "_engaged", "_damaged")
CLASSES = (LIGHT, STANDARD, CAPITAL, SC, ST)
MAGENTA, BURST, VOID = rgb("#FF47D9"), rgb("#FFD6FA"), rgb("#0B0712")
SPLASH, FOAM, DEEP, TORN = rgb("#3FA9FF"), rgb("#D9F4FF"), rgb("#06131F"), rgb("#FF8F33")
# How brightly each phase burns, and the light it casts on the metal round it.
BURN = {"": 0.0, "_selected": 0.35, "_charging": 0.7, "_engaged": 1.0, "_damaged": 0.25,
        "_reading": 1.0, "_blind": 0.2}
READINGS = ("", "_reading", "_blind")
FIELD, FIELD_PALE, NIGHT = rgb("#5CE0C6"), rgb("#E2FFF7"), rgb("#07161A")


def burnt(colour, dark, pale, power):
    """A lit colour at a power: from the dark, through itself, to its paler middle past two thirds."""
    if power <= 0.66:
        return tint(colour, kit.solid(dark), power / 0.66)
    return tint(pale, kit.solid(colour), min(1.0, (power - 0.66) / 0.34))


def broken(x, y):
    """Whether a damaged core is dead at this pixel: in patches, the same every time."""
    return (x * 7 + y * 13 + (x // 2) * (y // 3) * 5) % 11 < 6


def middle(spot):
    return (spot.end[0] - 8) * spot.texels, (spot.end[1] - 8) * spot.texels


def square_way(build, reach):
    """The far end of the Transwarp throat: squares in squares, running in to a white heart."""
    def paint(spot):
        art, burn = Art(spot.width, spot.height, VOID), BURN[build.look]
        cx, cy = middle(spot)
        for y, x in itertools.product(range(art.height), range(art.width)):
            d = max(abs(x + 0.5 - cx), abs(y + 0.5 - cy)) / spot.texels
            if d >= reach:
                continue
            line = int(2 * d) % 2 == 1
            power = burn * ((1.3 if d < 1 else 0.98 if line else 0.36) - 0.04 * d)
            if build.look == "_charging":
                power = burn * (1.3 if int(d) in (0, 1, reach - 1) else 0.3 if line else 0.15)
            if build.look == "_damaged" and broken(x, y):
                power = 0
            if build.look == "":
                power = 0.13 if line else 0.04
            art.lamp(x, y, x + 1, y + 1, burnt(MAGENTA, VOID, BURST, max(0.0, power)))
        return art
    return paint


def vortex(build, reach, arms=3):
    """The far end of the Riptide drum: water wound round a dark eye, amber where it tears."""
    def paint(spot):
        art, burn = Art(spot.width, spot.height, DEEP), BURN[build.look]
        cx, cy = middle(spot)
        for y, x in itertools.product(range(art.height), range(art.width)):
            dx, dy = (x + 0.5 - cx) / spot.texels, (y + 0.5 - cy) / spot.texels
            r = math.hypot(dx, dy)
            if r >= reach + 0.6:
                continue
            # Wound tighter toward the eye, as water going down is.
            wound = arms * math.atan2(dy, dx) + 5.2 * math.log(r + 0.7)
            wave = 0.5 + 0.5 * math.cos(wound)
            power = {"": 0.05 + 0.14 * wave, "_selected": 0.12 + 0.4 * wave}.get(
                build.look, burn * (0.22 + 0.95 * wave))
            if r < 1.1:
                power = 1.0 if build.look == "_engaged" and r < 0.6 else 0.02
            if build.look == "_damaged" and broken(x, y):
                power = 0.02
            colour = burnt(SPLASH, DEEP, FOAM, power)
            if BURN[build.look] and wave > 0.55 and math.sin(wound) > 0.35 and r > reach * 0.45:
                colour = tint(TORN, colour, 0.85 * min(1.0, burn + 0.1))
            art.lamp(x, y, x + 1, y + 1, colour)
        return art
    return paint


def lit_step(build, colour, dark, pale, metal, at, among):
    """The front of one frame: metal with a lit line in it. Frame `at` of `among` lights in its turn as she charges."""
    def power():
        burn = BURN[build.look]
        if build.look == "_charging":
            return 1.0 if at >= among / 2 else 0.45
        return burn if burn else 0.14

    def paint(spot):
        art = slab(metal, 16, at)(spot)
        long_x = art.width >= art.height
        n, thick = (art.width, art.height) if long_x else (art.height, art.width)
        row = (thick - 1) // 2
        for i in range(n):
            x, y = (i, row) if long_x else (row, i)
            dead = build.look == "_damaged" and broken(x + at, y + i)
            art.lamp(x, y, x + 1, y + 1, burnt(colour, dark, pale, 0.03 if dead else power()))
        return art
    return paint


def wash(build, colour, dark, share):
    """An inner side of the way: dark metal with the light of the throat running up it."""
    def paint(spot):
        art, burn = slab(dark, 6, 3)(spot), BURN[build.look]
        for y, x in itertools.product(range(art.height), range(art.width)):
            art.rows[y][x] = tint(colour, art.rows[y][x], share * burn)
        return art
    return paint


def cube_skin(build):
    """A black cube whose edges are lit."""
    def paint(spot):
        art, burn = Art(spot.width, spot.height, VOID).grained(1.2, 5), BURN[build.look]
        w, h = art.width, art.height
        art.rect(1, 1, w - 1, 2, rgb("#241A33"))
        for y, x in itertools.product(range(h), range(w)):
            if x in (0, w - 1) or y in (0, h - 1):
                dead = build.look == "_damaged" and broken(x + w, y)
                corner = x in (0, w - 1) and y in (0, h - 1)
                art.lamp(x, y, x + 1, y + 1, burnt(MAGENTA, VOID, BURST, 0.06 if dead else
                                                   max(0.16, burn * (1.0 if corner else 0.62))))
        return art
    return paint


def skins(grade):
    c = kit.PALETTES[grade]
    walls = kit.panel(c.steel, shift(c.steel, 16)[:3], 4)

    def wall(spot):
        art = Art(spot.width, spot.height, c.steel).copied(walls(spot))
        if grade in (LIGHT, STANDARD, CAPITAL) and spot.direction in ("east", "west"):
            art.rect(4, 22, art.width - 4, 26 if grade != CAPITAL else 28, c.mark)
        return art
    return {"all": wall, "side": wall, "up": wall, "down": wall}, slab(c.steel, 18, 1, bolted=True)


def back(build, colour, pale, dark, square):
    """The back plate: where her power comes in, showing the drive's colour."""
    c = kit.PALETTES[build.grade]

    def paint(spot):
        art = Art(spot.width, spot.height, c.steel).copied(kit.panel(c.steel, shift(c.steel, 12)[:3], 4)(spot))
        for y, x in itertools.product(range(art.height), range(art.width)):
            dx, dy = (abs(v + 0.5 - art.width / 2) / spot.texels for v in (x, y))
            r = max(dx, dy) if square else math.hypot(dx, dy)
            if r < 4.6:
                art.rows[y][x] = shift(c.dark, 14 if r > 3.4 else -8)
            if r < 2.1:
                art.lamp(x, y, x + 1, y + 1, burnt(colour, dark, pale, max(0.12, BURN[build.look])))
        return art
    return paint


def cube(build, x, y, half, start, end):
    build.box((x - half, y - half, start), (x + half, y + half, end), cube_skin(build), "cube")


def corners(build, off, half, start, end, sides=False):
    for sx, sy in itertools.product((-1, 1), repeat=2):
        cube(build, 8 + sx * off, 8 + sy * off, half, start, end)
    if sides:
        for sx, sy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            cube(build, 8 + sx * off, 8 + sy * off, half - 0.5, start + 1, end)


def glow(colour, share):
    return lambda look: tuple(int(v * BURN[look] * share) for v in colour) if BURN[look] else None


def front_armour(build, grade):
    c = kit.PALETTES[grade]
    if grade == SC:
        build.box((1, 14, -2), (15, 15, 0), slab(c.plate, 24, 2), "brow")
        build.box((1, 1, -2), (15, 2, 0), kit.capped(c.plate, c.steel, c.mark), "belt")
    armoured(build, grade, roof=machines.vents)


def transwarp_core(grade):
    build, c = Machine("transwarp_core", grade, PHASES, budget=150), kit.PALETTES[grade]
    skin, face = skins(grade)
    # Half the mouth, then one frame a pixel further in at each step down.
    mouth, steps = {LIGHT: (5, 1), STANDARD: (6, 2), CAPITAL: (6, 3), SC: (6, 3), ST: (7, 3)}[grade]
    deep = 2 * steps + 1
    bay = 8 - mouth, 8 - mouth, 8 + mouth, 8 + mouth
    inner = wash(build, MAGENTA, VOID, 0.55)
    recess(build, bay, deep, face, inner, square_way(build, mouth - steps), skin, back(build, MAGENTA, BURST, VOID, True))
    for k in range(steps):
        paint = {"front": lit_step(build, MAGENTA, VOID, BURST, shift(c.dark, 10 - 6 * k)[:3], k, steps),
                 "inner": inner, "outer": inner}
        frame(build, mouth - k, 1, 1 + 2 * k, deep, paint, skip=("south",), name=f"step {k}")
    r = mouth - steps
    build.shine((8 - r, 8 - r, deep), (8 + r, 8 + r, deep + 1), glow(MAGENTA, 1.0))
    lip = {"front": lit_step(build, MAGENTA, VOID, BURST, shift(c.plate, -10)[:3], steps, steps),
           "inner": inner, "outer": slab(c.plate, 18, 2)}
    if grade == CAPITAL:
        corners(build, 6, 1, -1, 1)
    if grade == SC:
        frame(build, 6, 1.0, -2, 0, lip, name="lip")
        corners(build, 5, 1.5, -4, -1)
    if grade == ST:
        frame(build, 7, 1.0, -2, 0, lip, name="lip")
        corners(build, 5, 1.5, -4, -1, sides=True)
    if grade in (SC, ST):
        front_armour(build, grade)
    return build


def riptide_core(grade):
    build, c = Machine("riptide_core", grade, PHASES, budget=150), kit.PALETTES[grade]
    skin, face = skins(grade)
    reach, rings = {LIGHT: (4, 1), STANDARD: (5, 1), CAPITAL: (6, 2), SC: (6, 2), ST: (7, 2)}[grade]
    arms = {LIGHT: 2, STANDARD: 3, CAPITAL: 3, SC: 4, ST: 5}[grade]
    water = vortex(build, reach, arms)

    def front(spot):
        art = Art(spot.width, spot.height, c.steel).copied(face(spot))
        drum = water(spot)
        for y, x in itertools.product(range(art.height), range(art.width)):
            dx, dy = (abs(v + 0.5 - art.width / 2) / spot.texels for v in (x, y))
            if max(dx, dy, (dx + dy) * 0.7071) < reach - 0.6:
                art.lamp(x, y, x + 1, y + 1, drum.rows[y][x])
        return art
    build.box((0, 0, 0), (16, 16, 16), {**skin, "north": front, "south": back(build, SPLASH, FOAM, DEEP, False)}, "body")
    build.shine((8 - reach + 1, 8 - reach + 1, 0), (8 + reach - 1, 8 + reach - 1, 1), glow(SPLASH, 1.0))
    inner = wash(build, SPLASH, DEEP, 0.6)
    out = {LIGHT: 1, STANDARD: 2, CAPITAL: 2, SC: 2, ST: 2}[grade]
    drum = {"front": lit_step(build, SPLASH, DEEP, FOAM, shift(c.dark, 12)[:3], 0, 2), "inner": inner,
            "outer": machines.heat_ribs(shift(c.plate, -20)[:3], 0.0) if grade in (SC, ST) else slab(c.plate, 18, 2)}
    octagon(build, reach, 1, -out, 0, drum, skip=("back",), name="drum")
    if rings > 1:
        far = {CAPITAL: 3, SC: 4, ST: 4}[grade]
        lip = {"front": lit_step(build, TORN, DEEP, rgb("#FFE0B8"), shift(c.plate, -6)[:3], 1, 2), "inner": inner,
               "outer": slab(c.plate, 18, 2), "back": slab(c.steel, 8)}
        octagon(build, min(7, reach + (0 if grade == CAPITAL else 1)), 1.5, -far, -out, lip, name="lip")
    if grade in (SC, ST):
        front_armour(build, grade)
    return build


def lens(build, reach):
    """What the scanner looks with: hoops of a warped grid drawn in to a bright eye; blind, only snow."""
    def paint(spot):
        art, burn = Art(spot.width, spot.height, NIGHT), BURN[build.look]
        cx, cy = middle(spot)
        for y, x in itertools.product(range(art.height), range(art.width)):
            dx, dy = (x + 0.5 - cx) / spot.texels, (y + 0.5 - cy) / spot.texels
            r = math.hypot(dx, dy)
            if r >= reach:
                continue
            if build.look == "_blind":
                art.lamp(x, y, x + 1, y + 1, burnt(kit.DANGER, NIGHT, FIELD_PALE, 0.55 if (x * 5 + y * 11 + x * y) % 7 < 2
                                                   else 0.08))
                continue
            # A square grid pulled toward the middle, as a warp field pulls it.
            pull = 1.0 + 1.6 / (0.5 + r)
            line = min(abs(((v * pull / 2.2) + 0.5) % 1.0 - 0.5) for v in (dx, dy)) < 0.13
            power = 0.75 if line else 0.12
            if r < 1.4:
                power = 1.1 - 0.3 * r
            art.lamp(x, y, x + 1, y + 1, burnt(FIELD, NIGHT, FIELD_PALE, power * max(0.22, burn)))
        return art
    return paint


def warp_scanner(grade):
    """An eye in a turned square: a lens in a round hood, and hoops standing out before it, one more for each class."""
    build, c = Machine("warp_scanner", grade, READINGS, budget=170), kit.PALETTES[grade]
    skin, face = skins(grade)
    reach, hoops = {LIGHT: (3.5, 0), STANDARD: (4.5, 0), CAPITAL: (5, 1), SC: (5.5, 1), ST: (6, 2)}[grade]
    deep = {LIGHT: 2, STANDARD: 3, CAPITAL: 4, SC: 4, ST: 5}[grade]
    half = math.ceil(reach)
    inner = wash(build, FIELD, NIGHT, 0.5)
    recess(build, (8 - half, 8 - half, 8 + half, 8 + half), deep, face, inner, lens(build, half), skin,
           back(build, FIELD, FIELD_PALE, NIGHT, False))
    build.shine((8 - half + 1, 8 - half + 1, deep), (8 + half - 1, 8 + half - 1, deep + 1), glow(FIELD, 0.8))
    metal = shift(c.plate, -8)[:3]
    ring = {"front": lit_step(build, FIELD, NIGHT, FIELD_PALE, metal, 1, 2), "inner": inner, "outer": slab(c.plate, 18, 2),
            "back": slab(c.steel, 8)}
    octagon(build, half, 1, -1, deep, ring, skip=("back",), name="hood")
    # The feelers: a post in each corner, which hold the hoops and end in a lit tip.
    if grade != LIGHT:
        far = {STANDARD: 2, CAPITAL: 3, SC: 4, ST: 4}[grade]
        off = 6.5 if half < 6 else 6.25
        for sx, sy in itertools.product((-1, 1), repeat=2):
            x, y = 8 + sx * off, 8 + sy * off
            build.box((x - 0.5, y - 0.5, -far), (x + 0.5, y + 0.5, 0),
                      {"north": lit_all(build), "all": slab(c.trim, 14, 1)}, "feeler")
        for k in range(hoops):
            at = -far + 0.5 + 1.5 * k
            octagon(build, {CAPITAL: 4, SC: 5, ST: 6}[grade] - 2 * k, 0.5, at, at + 0.5, ring, name=f"hoop {k}")
    if grade in (SC, ST):
        front_armour(build, grade)
    return build


def lit_all(build):
    def paint(spot):
        art = Art(spot.width, spot.height, NIGHT)
        colour = kit.DANGER if build.look == "_blind" else FIELD
        return art.lamp(0, 0, art.width, art.height, burnt(colour, NIGHT, FIELD_PALE, max(0.2, BURN[build.look] * 0.9)))
    return paint


FAMILIES = {"transwarp_core": transwarp_core, "riptide_core": riptide_core, "warp_scanner": warp_scanner}


def phases_of(family):
    return READINGS if family == "warp_scanner" else PHASES


def unlit(family):
    """What the block calls the phase its plain model shows."""
    return "idle" if family == "warp_scanner" else "dormant"


def column(family, grade, size=230):
    """One class of a drive in every phase, and what is wrong with its model."""
    build = FAMILIES[family](grade)
    wrong = build.problems()
    cells = [(kit.render(build.in_look(phase).quads_for_preview(), kit.VIEWS[0], size),
              f"{grade or 'standard'} {build.quads()} quads") for phase in build.looks]
    cells.append((kit.render(build.in_look(build.looks[-2]).quads_for_preview(), kit.VIEWS[1], size), ""))
    return family, grade, wrong, cells


def sheets(families, grades=CLASSES):
    with ProcessPoolExecutor(5) as pool:
        made = list(pool.map(column, *zip(*itertools.product(families, grades))))
    drawn = {}
    for family in families:
        mine = [cells for name, grade, wrong, cells in made if name == family]
        phases = phases_of(family)
        labels = [phase.strip("_") or unlit(family) for phase in phases] + ["from low on the other side"]
        drawn[family] = kit.grid_sheet(list(zip(labels, zip(*mine))), title=family, size=230)
    for family, grade, wrong, _ in made:
        if wrong:
            print(family, grade or "standard", *wrong, sep="\n  ")
    return drawn


def states(family, grade):
    """The block's states, a phase and the way it faces, and the item, which is the block with its light lit."""
    name = family + (f"_{grade}" if grade else "")
    variants = {}
    for (facing, turn), phase in itertools.product((("north", 0), ("east", 90), ("south", 180), ("west", 270)),
                                                  phases_of(family)):
        variant = {"model": f"voidcraft:block/{name}{phase}"}
        if turn:
            variant["y"] = turn
        variants[f"facing={facing},phase={phase.strip('_') or unlit(family)}"] = variant
    lit = "_reading" if family == "warp_scanner" else "_charging"
    return {kit.ASSETS / "blockstates" / f"{name}.json": kit.encoded({"variants": variants}),
            kit.ASSETS / "models" / "item" / f"{name}.json": kit.encoded({"parent": f"voidcraft:block/{name}{lit}"})}


def main(arguments):
    if len(arguments) == 2 and arguments[0] == "--preview":
        only = os.environ.get("ONLY")
        return kit.run({}, arguments, sheets([only] if only else list(FAMILIES)))
    files = {}
    for family, make in FAMILIES.items():
        for grade in CLASSES:
            for model in make(grade).models():
                files.update(model.files())
            files.update(states(family, grade))
    return kit.run(files, arguments)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
