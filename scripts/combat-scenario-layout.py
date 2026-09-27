#!/usr/bin/env python3
"""Issue #171: the live scenario's block layout, as the server commands that place it.

Both ships are built from ordinary blocks with /setblock and /fill in their own shipyard regions, so
every component in the live fight is authored by production discovery from a placed block. Nothing
here registers a component, and nothing here decides an outcome: it only says where blocks go.

Usage:
  combat-scenario-layout.py resolute <origin "x,y,z">
      The Resolute's fitting-out, relative to the cascade hull's shipyard origin that
      `/voidcraftdev fixture cascade` reports: the starboard weapons pod, the roof bridge, and the main
      engines. docs/combat-scenario.md names every cell.
  combat-scenario-layout.py raider <plate-centre "x,y,z"> <launcher-height> <launcher-z>
      The raider, relative to its assembled plate's centre cell: the armoured wall, its ballast, its
      plant and spine, and its mounts. <launcher-height> and <launcher-z> are the plate-relative
      cell at which the launcher must stand to fire straight down the Resolute's Deck 6 approach.
  combat-scenario-layout.py cell <origin "x,y,z"> <local "x,y,z">
      One hull-local cell as a shipyard cell, for the script's own lookups.
  combat-scenario-layout.py world <server log> <ship id> <shipyard point "x,y,z"> [centre]
      Where a shipyard point of a ship is in the world, from the last `inspect ship <ship id>` frame
      in the log; with "centre", the point is a cell and its centre is converted.
  combat-scenario-layout.py raider-cells <server log> <raider ship id> <aim world "x y z">
      The raider plate's centre cell and the plate-relative launcher height and Z that put its
      launcher on the aim point's line, from the raider's last `inspect ship` frame: the three
      arguments `raider` takes.

Every command is printed on its own line; the driver echoes them into the server console.
"""

import sys

ARMOUR = "minecraft:reinforced_deepslate"
PLATING = "voidcraft:hull_plating"
CONDUIT = "voidcraft:power_conduit"
REACTOR = "voidcraft:reactor_core"


def parse(text):
    return tuple(int(v) for v in text.strip("()").split(","))


def add(a, b):
    return (a[0] + b[0], a[1] + b[1], a[2] + b[2])


def setblock(cell, block):
    return "setblock %d %d %d %s" % (cell[0], cell[1], cell[2], block)


def fill(low, high, block):
    return "fill %d %d %d %d %d %d %s" % (low + high + (block,))


# ---------------------------------------------------------------------------
# The Resolute: Issue #31's cascade hull, fitted out for a fight.
# ---------------------------------------------------------------------------

# The starboard weapons pod: a plate of power at x = -1 outside the starboard armour, three reactor cores in it,
# and the mounts standing one cell further out at x = -2 facing west (starboard). High on the flank, so
# the return torpedo's four-cell blast at the Deck 6 armour cell (0, 11, 4) does not reach it.
POD_PLATE = [(-1, y, z) for y in range(14, 23) for z in range(-3, 4)]
POD_REACTORS = [(-1, 16, -1), (-1, 16, 0), (-1, 16, 1)]
POD_SPINAL = (-2, 17, 1)
POD_LAUNCHER = (-2, 17, 2)
POD_MAGAZINE = (-2, 16, 2)
POD_ARRAY = (-2, 15, 1)
POD_EMITTER = (-2, 18, 0)

# The roof bridge. Deck 1 is one block tall, so a player cannot stand at the consoles the cascade
# rig puts there; the Helm and Tactical consoles a person uses stand on the roof instead, where the
# player stands within the station protocol's four-metre proximity of both.
ROOF_HELM = (8, 13, 6)
ROOF_TACTICAL = (9, 13, 6)
PLAYER_STAND = (8, 13, 4)
DECK1_HELM = (5, 1, 6)

# Main engines: four, facing north (exhaust -Z, thrust +Z, ADR-0046), beside the two trunks on Decks
# 3 and 4, level with the centre of mass so they push without pitching, and with their mean thrust
# line through its x (6.27 cells from the hull origin with the pod fitted) so they push without
# yawing: one sits a cell inboard of its twin, fed through ENGINE_STUB. The first placement was
# symmetric about the hull's centre line, 0.23 m off the centre of mass, and yawed the hull 15
# degrees in a two-second burn. See the ICE note in scripts/combat-scenario-smoke.sh for why four are
# enough to move a 2.4 kt hull.
MAIN_ENGINES = [(3, 5, 2), (9, 5, 2), (3, 7, 2), (8, 7, 2)]
ENGINE_STUB = (9, 7, 2)


def resolute(origin):
    out = []
    for cell in POD_PLATE:
        out.append(setblock(add(origin, cell), REACTOR if cell in POD_REACTORS else CONDUIT))
    out.append(setblock(add(origin, POD_SPINAL), "voidcraft:spinal_mount[facing=west]"))
    out.append(setblock(add(origin, POD_LAUNCHER), "voidcraft:launcher_mount[facing=west]"))
    out.append(setblock(add(origin, POD_MAGAZINE), "voidcraft:launcher_magazine"))
    out.append(setblock(add(origin, POD_ARRAY), "voidcraft:survey_array[facing=west]"))
    out.append(setblock(add(origin, POD_EMITTER), "voidcraft:shield_emitter"))
    out.append(setblock(add(origin, ENGINE_STUB), CONDUIT))
    for cell in MAIN_ENGINES:
        out.append(setblock(add(origin, cell), "voidcraft:main_engine[facing=north]"))
    out.append(setblock(add(origin, DECK1_HELM), "minecraft:air"))
    out.append(setblock(add(origin, ROOF_HELM), "voidcraft:helm_console"))
    out.append(setblock(add(origin, ROOF_TACTICAL), "voidcraft:tactical_console"))
    return out


# ---------------------------------------------------------------------------
# The raider: an armoured wall on its plate, with a plant deep behind the armour.
# ---------------------------------------------------------------------------
#
# Coordinates are relative to the raider's plate centre cell, with +X facing the Resolute. A guided
# round steers at its target's centre of mass, so where the mass is decides where the Resolute's
# torpedoes land, and that is designed rather than hoped for:
#   * a stone ballast along the bottom pulls the centre of mass down, well below the launcher;
#   * the wall's bulk sits to the +Z side of the launcher, pulling the centre of mass away from it;
#   * so the first torpedo's four-cell blast strips armour near the centre of mass and leaves the
#     launcher, six cells away, able to answer;
#   * the plant is eight layers back on the centre of mass's line, so later rounds, flying into the
#     crater the first one made, dig through to it.

WALL_FRONT = 0
WALL_BACK = -7
BACK_RUN_X = -8


def raider(centre, launcher_y, launcher_z):
    out = []
    top = launcher_y + 8
    # The wall reaches ten columns either side of the launcher's line, not five: the Helm beat
    # slides the Resolute across ice, and the yaw it picks up there (about 1 degree over 33 m in one
    # run) carries the spinal mount's fixed axis about 3 m sideways by the time it reaches this face.
    # Widening both sides equally keeps the centre of mass, which guided rounds steer at, over the plant.
    z_low = launcher_z - 10
    z_high = launcher_z + 19
    # Ballast.
    out.append(fill(add(centre, (WALL_BACK, 1, z_low)), add(centre, (WALL_FRONT, 4, z_high)), "minecraft:stone"))
    # The wall: armour at the front, plating behind.
    out.append(fill(add(centre, (WALL_FRONT, 5, z_low)), add(centre, (WALL_FRONT, top, z_high)), ARMOUR))
    out.append(fill(add(centre, (WALL_BACK, 5, z_low)), add(centre, (WALL_FRONT - 1, top, z_high)), PLATING))
    # The plant: two reactor cores in the back layer, on the line the centre of mass sits on,
    # because that is where guided rounds steer. Measured, not assumed: the assembled raider's
    # centre of mass is about 9.5 cells up and 4.5 along from the launcher's line, and a plant at
    # height 7 took rounds 2.5 cells above it that spent their blast in the plating over it.
    plant_y = 9
    plant_z = launcher_z + 4
    reactors = [(WALL_BACK + 1, plant_y, plant_z), (WALL_BACK + 1, plant_y, plant_z + 1)]
    for cell in reactors:
        out.append(setblock(add(centre, cell), REACTOR))
    # The spine: from the plant out through the back of the wall, up the back face, across to the
    # launcher's column, and forward through the wall as a three-wide band that feeds the launcher,
    # the survey array, and the shield emitter where they stand proud of the armour.
    spine = [(BACK_RUN_X, plant_y, plant_z), (BACK_RUN_X, plant_y, plant_z + 1)]
    spine += [(BACK_RUN_X, y, plant_z) for y in range(plant_y + 1, launcher_y + 1)]
    spine += [(BACK_RUN_X, launcher_y, z) for z in range(launcher_z - 2, plant_z)]
    spine += [(x, launcher_y, z) for x in range(WALL_BACK, WALL_FRONT + 1)
              for z in (launcher_z - 2, launcher_z - 1, launcher_z)]
    for cell in spine:
        out.append(setblock(add(centre, cell), CONDUIT))
    out.append(setblock(add(centre, (WALL_BACK, plant_y, plant_z)), CONDUIT))
    out.append(setblock(add(centre, (WALL_BACK, plant_y, plant_z + 1)), CONDUIT))
    # A feeder row in the armour layer, and a column up the front to the top of the wall, so the
    # shield emitters can stand where the Resolute's rounds actually arrive: the region a hit
    # classifies into is decided by where on the whole hull's field box it lands.
    feeder = [(WALL_FRONT, launcher_y, z) for z in range(launcher_z + 1, launcher_z + 11)]
    feeder += [(WALL_FRONT, y, launcher_z - 2) for y in range(launcher_y + 1, top + 1)]
    for cell in feeder:
        out.append(setblock(add(centre, cell), CONDUIT))
    emitters = [(WALL_FRONT + 1, launcher_y, launcher_z + 4), (WALL_FRONT + 1, launcher_y, launcher_z + 9),
                (WALL_FRONT, top + 1, launcher_z - 2)]
    for cell in emitters:
        out.append(setblock(add(centre, cell), "voidcraft:shield_emitter"))
    # The mounts, proud of the armour face.
    out.append(setblock(add(centre, (WALL_FRONT + 1, launcher_y, launcher_z)), "voidcraft:launcher_mount[facing=east]"))
    out.append(setblock(add(centre, (WALL_FRONT + 1, launcher_y - 1, launcher_z)), "voidcraft:launcher_magazine"))
    out.append(setblock(add(centre, (WALL_FRONT + 1, launcher_y, launcher_z - 1)), "voidcraft:survey_array[facing=east]"))
    out.append(setblock(add(centre, (WALL_FRONT + 1, launcher_y, launcher_z - 2)), "voidcraft:shield_emitter"))
    # The raider's one console, behind the wall on the ballast.
    out.append(setblock(add(centre, (BACK_RUN_X - 1, 5, plant_z)), "voidcraft:tactical_console"))
    return out


def last_frame(log_path, ship):
    """The last frame `inspect ship <ship>` printed: (model anchor, world anchor, rotation xyzw)."""
    import re
    lines = open(log_path, encoding="utf-8", errors="replace").read().splitlines()
    frame = None
    for index, line in enumerate(lines):
        if re.search(r"\) ship#%s@\d+\s*$" % ship, line):
            for follow in lines[index + 1:index + 4]:
                match = re.search(
                    r"frame: ShipFrame\[dimension=[^,]+, modelAnchor=ModelPoint\[x=([^,]+), y=([^,]+), z=([^\]]+)\], "
                    r"worldAnchor=WorldPoint\[x=([^,]+), y=([^,]+), z=([^\]]+)\], "
                    r"rotation=Rotation\[x=([^,]+), y=([^,]+), z=([^,]+), w=([^\]]+)\]", follow)
                if match:
                    values = [float(v) for v in match.groups()]
                    frame = (values[0:3], values[3:6], values[6:10])
                    break
    if frame is None:
        raise SystemExit("no frame for ship#%s in %s" % (ship, log_path))
    return frame


def rotate(q, v):
    x, y, z, w = q
    vx, vy, vz = v
    # v' = v + 2w(q x v) + 2 q x (q x v)
    cx, cy, cz = y * vz - z * vy, z * vx - x * vz, x * vy - y * vx
    ccx, ccy, ccz = y * cz - z * cy, z * cx - x * cz, x * cy - y * cx
    return (vx + 2 * (w * cx + ccx), vy + 2 * (w * cy + ccy), vz + 2 * (w * cz + ccz))


def world_of(log_path, ship, point):
    """A ship-local (shipyard) point in world space through that ship's latest reported frame."""
    model, world, rotation = last_frame(log_path, ship)
    offset = rotate(rotation, (point[0] - model[0], point[1] - model[1], point[2] - model[2]))
    return (world[0] + offset[0], world[1] + offset[1], world[2] + offset[2])


def main(argv):
    if len(argv) >= 3 and argv[1] == "resolute":
        print("\n".join(resolute(parse(argv[2]))))
    elif len(argv) >= 5 and argv[1] == "raider":
        print("\n".join(raider(parse(argv[2]), int(argv[3]), int(argv[4]))))
    elif len(argv) >= 5 and argv[1] == "world":
        # world <log> <ship> <shipyard point "x,y,z"> [+centre]: a cell's centre when the point is a
        # cell and "centre" is given, else the point itself.
        point = [float(v) for v in argv[4].strip("()").split(",")]
        if len(argv) >= 6 and argv[5] == "centre":
            point = [v + 0.5 for v in point]
        print("%.3f %.3f %.3f" % world_of(argv[2], argv[3], point))
    elif len(argv) >= 5 and argv[1] == "raider-cells":
        # raider-cells <log> <raider ship> <aim world "x y z">: the raider's plate centre cell, and
        # the plate-relative height and Z at which its launcher lies on the aim point's line.
        import math
        model, world, _ = last_frame(argv[2], argv[3])
        aim = [float(v) for v in argv[4].split()]
        centre = [math.floor(v) for v in model]
        launcher_y = math.floor(model[1] + (aim[1] - world[1])) - centre[1]
        launcher_z = math.floor(model[2] + (aim[2] - world[2])) - centre[2]
        print(centre[0], centre[1], centre[2], launcher_y, launcher_z)
    elif len(argv) >= 4 and argv[1] == "cell":
        cell = add(parse(argv[2]), parse(argv[3]))
        print("%d %d %d" % cell)
    else:
        sys.stderr.write(__doc__)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
