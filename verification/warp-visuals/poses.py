#!/usr/bin/env python3
"""The moments of the warp that capture.sh photographs, as lines for BoreshotWitness's control file.

Every stage from the pilot's seat (a real glass windshield: the Halcyon's cockpit), from the same seat out of the side,
from the Endeavour's bridge at her main viewscreen, from that bridge at its side windows, and from outside on her hull;
in normal, emergency, reduced motion, reduced flash, colour-safe and Fast, and a few with Fabulous. The moments and
the names are the prototype's, so a picture here can be laid beside the frame it was drawn from.

poses.py <first number> <endeavour id> <x> <y> <z> <halcyon id> <x> <y> <z> [name pattern] [pack]
"""
import re
import sys

# name, what the witness holds
STAGES = [
    ("charge-30", "charge 6 charge=.30"),
    ("charge-70", "charge 10 charge=.70"),
    ("spin-lock-0.35", "spin .35"),
    ("spin-gather-1.75", "spin 1.75"),
    ("spin-silence-2.62", "spin 2.62"),
    ("jump-0.03", "jump .03"),
    ("jump-0.12", "jump .12"),
    ("jump-0.30", "jump .30"),
    ("jump-0.75", "jump .75"),
    ("jump-2.2", "jump 2.2"),
    ("transit-10-forge", "transit 5 progress=.10"),
    ("transit-35-glacier", "transit 12 progress=.35"),
    ("transit-60-deep", "transit 20 progress=.60"),
    ("transit-93-dawn", "transit 31 progress=.93"),
    ("turbulence-0.40", "turbulence .40 progress=.55"),
    ("turbulence-0.75", "turbulence .75 progress=.55"),
    ("exit-0.15", "exit .15"),
    ("exit-0.36", "exit .36"),
    ("exit-0.52", "exit .52"),
    ("exit-1.2", "exit 1.2"),
]
# In the other looks, one moment of each stage and both of the ways out.
FEW = ["charge-70", "spin-gather-1.75", "jump-0.12", "transit-35-glacier", "turbulence-0.40", "exit-0.36", "exit-0.52"]
LOOKS = [
    ("normal", "access", "graphics fancy", "", None),
    ("emergency", "access", "graphics fancy", " emergency=1", FEW),
    ("reduced-motion", "access motion", "graphics fancy", "", FEW),
    ("reduced-flash", "access flash", "graphics fancy", "", FEW + ["jump-0.03"]),
    ("colour-safe", "access colour", "graphics fancy", "", FEW),
    ("fast", "access", "graphics fast", "", FEW),
]
# A viewscreen has no world to show in either of these (docs/viewscreen.md): it shows the sky with the bore.
PACK = ("pack", "access", "graphics fancy", "", FEW)
FABULOUS = ("fabulous", "access", "graphics fabulous", "", ["jump-0.12", "transit-35-glacier", "exit-0.36"])


def places(endeavour, halcyon):
    return [
        ("cockpit", f"{halcyon} 0.5 3.55 7.2 0 0"),
        ("side", f"{halcyon} 0.5 3.55 8.2 75 0"),
        ("viewscreen", f"{endeavour} 0.5 4.0 10.8 0 0"),
        ("bridge", f"{endeavour} 3.4 3.7 11.2 68 4"),
        ("hull", f"{endeavour} 5.5 13.5 -14 -8 4"),
    ]


def lines(endeavour, halcyon, pack=False):
    yield "anchor " + " ".join(endeavour)
    yield "anchor " + " ".join(halcyon)
    views = places(endeavour[0], halcyon[0])
    yield "access"
    yield "graphics fancy"
    # Before any warp, and again after all of them: nothing the warp did to her rooms may be left.
    yield "pose none"
    yield "lightmap before"
    for where, camera in views:
        yield "camera " + camera
        yield f"shot before.{where}"
    for look, access, graphics, more, some in LOOKS + ([PACK] if pack else []) + [FABULOUS]:
        yield "pack " + ("on" if look == "pack" else "off")
        yield access
        yield graphics
        for where, camera in views:
            yield "camera " + camera
            for stage, held in STAGES:
                if some is None or stage in some:
                    yield f"pose {held}{more}"
                    yield f"shot {look}.{where}.{stage}"
    yield "pack off"
    yield "access"
    yield "graphics fancy"
    # What the prototype shows without a room in front, from on top of her hull; and her from behind.
    e = endeavour[0]
    for name, held, camera in [
            ("sky.side", "transit 12 progress=.35", f"{e} 0.5 40 0 -90 0"),
            ("sky.quarter", "transit 141 duration=300", f"{e} 0.5 40 0 25 0"),
            ("sky.up", "transit 12 progress=.35", f"{e} 0.5 40 0 0 78"),
            ("sky.astern", "transit 26 progress=.60", f"{e} 0.5 40 0 180 0"),
            ("sky.ahead", "transit 12 progress=.35", f"{e} 0.5 40 0 0 0"),
            ("sky.charge-side", "charge 9 charge=.60", f"{e} 0.5 40 0 -75 0"),
            ("sky.emergency-side", "transit 12.7 emergency=1", f"{e} 0.5 40 0 -70 0"),
            ("sky.behind-her", "transit 12 progress=.35", f"{e} 26 24 -52 -24 -14"),
            ("sky.behind-her-exit", "exit .36", f"{e} 26 24 -52 -24 -14"),
    ]:
        yield "camera " + camera
        yield "pose " + held
        yield "shot " + name
    yield "pose none"
    yield "lightmap after"
    for where, camera in views:
        yield "camera " + camera
        yield f"shot after.{where}"
    yield "camera player"
    yield "live"


def wanted(all_lines, pattern):
    """Only the shots whose name matches, with the lines each one needs before it."""
    keep = re.compile(pattern)
    now, last, out = {}, {"pack": "pack off"}, []
    for line in all_lines:
        verb = line.split()[0]
        if verb == "shot":
            if keep.search(line.split()[1]):
                for need in ("pack", "access", "graphics", "camera", "pose"):
                    if need in now and last.get(need) != now[need]:
                        out.append(now[need])
                        last[need] = now[need]
                out.append(line)
        elif verb in ("anchor", "live") or line == "camera player":
            out.append(line)
        elif verb == "lightmap":
            if now.get("pack") != last["pack"] and "pack" in now:
                out.append(now["pack"])
                last["pack"] = now["pack"]
            out += [now["pose"], line]
            last["pose"] = now["pose"]
        else:
            now[verb] = line
    return out


if __name__ == "__main__":
    first = int(sys.argv[1])
    with_pack = sys.argv[11:12] == ["pack"]
    said = wanted(lines(sys.argv[2:6], sys.argv[6:10], with_pack), sys.argv[10] if len(sys.argv) > 10 else "")
    print("\n".join(f"{first + i} {line}" for i, line in enumerate(said)))
