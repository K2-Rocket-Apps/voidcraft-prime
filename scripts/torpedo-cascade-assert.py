#!/usr/bin/env python3
"""Assertions for scripts/torpedo-cascade-smoke.sh (Issues #107 and #31).

Every check reads what the server itself printed: `/voidcraftdev inspect` output, the station
pipeline's own drain outcome, and the vanilla command parser's refusal. Nothing here trusts a line
the fire command printed about its own success; the one line it does read is the drain outcome the
command bus decided a tick later.

Usage: torpedo-cascade-assert.py STATE BOOT1_LOG BOOT2_LOG BOOT3_LOG BOOT4_LOG SUMMARY
Exit:  0 only when every check holds.
"""

import re
import sys

state_path, boot_one_path, boot_two_path, boot_three_path, boot_four_path, summary_path = sys.argv[1:7]


def read(path):
    with open(path, encoding="utf-8", errors="replace") as handle:
        return handle.read().splitlines()


def server_lines(lines):
    return [line for line in lines if "Server thread" in line or "voidcraft-dev-commands" in line]


state = {}
for raw in read(state_path):
    if "=" in raw:
        key, value = raw.split("=", 1)
        state[key] = value

boot_one = server_lines(read(boot_one_path))
boot_two = server_lines(read(boot_two_path))
boot_three = server_lines(read(boot_three_path))
boot_four = server_lines(read(boot_four_path))

failures = []
summary = []


def check(description, condition, detail=""):
    mark = "ok  " if condition else "FAIL"
    summary.append(f"{mark} {description}" + (f" ({detail})" if detail else ""))
    if not condition:
        failures.append(description + (f": {detail}" if detail else ""))


def section(lines, start, end=None):
    """Lines after the first MARKER-start and before the next MARKER-end (or the end)."""
    begin = next((i for i, line in enumerate(lines) if f"MARKER-{start}" in line), None)
    if begin is None:
        return []
    stop = len(lines)
    if end is not None:
        stop = next((i for i, line in enumerate(lines) if i > begin and f"MARKER-{end}" in line),
                    len(lines))
    return lines[begin + 1:stop]


def first(lines, pattern):
    for line in lines:
        found = re.search(pattern, line)
        if found:
            return found
    return None


def last(lines, pattern):
    hit = None
    for line in lines:
        found = re.search(pattern, line)
        if found:
            hit = found
    return hit


def any_line(lines, pattern):
    return first(lines, pattern) is not None


def component_at(lines, kind, cell):
    return first(lines, r"component#(\d+) " + re.escape(kind) + r" .*at=" + re.escape(cell))


def component_count(lines):
    """The live component count, or -1 when the listing is absent or truncated.

    An absence check reads "no line at that cell" as "destroyed", which a capped listing would also
    produce; every such check below therefore also requires a complete listing through this.
    """
    found = first(lines, r"components: live=(\d+) shown=\d+ truncated=(\w+)")
    if not found or found.group(2) != "false":
        return -1
    return int(found.group(1))


def power(lines):
    found = first(lines, r"power: networks=(\d+) isolated=(\d+) topologyVersion=(\d+)")
    if not found:
        return None
    networks = re.findall(r"power-net#\d+:nodes=(\d+):conduits=(\d+):breakers=\d+:gen=(\d+)",
                          "\n".join(lines))
    return {
        "networks": int(found.group(1)),
        "isolated": int(found.group(2)),
        "version": int(found.group(3)),
        "unpowered_runs": [n for n in networks if int(n[2]) == 0 and int(n[1]) > 0],
    }


def first_solved_atmosphere(lines):
    """The first inspect report in `lines` that follows a gas solve.

    A reloaded ship's topology is restored a tick or more before its first gas solve, and
    `inspect atmosphere` answers in between with every room at 0 Pa and no solve line: that is
    "not solved yet", not "the save dropped the gas". The boot-four driver polls until a solve
    appears, and a server catching up after startup can answer two polls in one burst, so the
    first report in the section may be the unsolved one. Issue #161's run caught exactly that.
    """
    starts = [i for i, line in enumerate(lines) if re.search(r"topology v\d+ of mirror v\d+", line)]
    for index, start in enumerate(starts):
        end = starts[index + 1] if index + 1 < len(starts) else len(lines)
        report = atmosphere(lines[start:end])
        if report is not None and report["vented"] >= 0.0:
            return report
    return atmosphere(lines)


def atmosphere(lines):
    head = first(lines, r"topology v(\d+) of mirror v\d+")
    body = first(lines, r"(\d+) compartments, \d+ cells of volume, (\d+) breached, (\d+) durable breach cells")
    if not head or not body:
        return None
    start = next(i for i, line in enumerate(lines) if "cells of volume" in line)
    block = []
    for line in lines[start + 1:]:
        if "compartment#" not in line and "connection#" not in line and "atmosphere solved" not in line:
            if block:
                break
            continue
        block.append(line)
    rooms = []
    for line in block:
        room = re.search(r"compartment#(\d+) volume=\d+ boundary=\d+ (BREACHED )?(\d+) Pa.*life support x", line)
        if room:
            rooms.append({"id": room.group(1), "breached": bool(room.group(2)),
                          "pa": int(room.group(3)), "starved": line.rstrip().endswith("STARVED")})
    solved = re.search(r"atmosphere solved, .*vented ([0-9.]+) mol", "\n".join(block))
    return {
        "version": int(head.group(1)),
        "breached": int(body.group(2)),
        "breach_cells": int(body.group(3)),
        "rooms": rooms,
        "door": re.search(r"DOOR (open|closed)", "\n".join(block)),
        "vacuum": any("BREACH open" in line and "+vacuum" in line for line in block),
        "vented": float(solved.group(1)) if solved else -1.0,
    }


def propulsion(lines):
    found = first(lines, r"propulsion: .*feasible=(\d+) excluded=(\d+)")
    return (int(found.group(1)), int(found.group(2))) if found else None


crit = state.get("criticalConduit", "?")
downstream = state.get("downstreamConduit", "?")
starboard_thruster = state.get("starboardThruster", "?")
aim = state.get("aim", "?")
target = state.get("TARGET", "?")
attacker = state.get("ATTACKER", "?")

# ---- Boot 1: set-up and refusals ----------------------------------------------------------------
check("the developer flag reached the game JVM",
      any(re.search(r"developer commands are ENABLED", line) for line in read(boot_one_path)))
check("a fire at a ship that does not exist is refused by name",
      any_line(boot_one, r"ship#987654 is not usable: SHIP_UNKNOWN"))
check("fixture cascade built Issue #31's hull on a real Valkyrien Skies plate",
      any_line(boot_one, r"built the Issue #31 cascade hull on ship#" + re.escape(target) + r" \(\d+ blocks\)"))
check("the attacker launcher was authored facing +X",
      any_line(boot_one, r"voidcraft:launcher/mount .*forward=\(1\.0,0\.0,0\.0\)"))
refusals = section(boot_one, "REFUSALS", "BEFORE")
check("an attacker with no fire-control station is refused",
      any_line(refusals, r"refused, NO_FIRE_CONTROL_STATION: ship#" + re.escape(attacker)))
check("a mount that does not exist is refused", any_line(refusals, r"refused, MOUNT_NOT_FOUND"))
check("a magazine is refused as not a weapon", any_line(refusals, r"refused, NOT_A_WEAPON: component#"))
check("a guided launch with no target is refused by the launcher on the drain, not by the verb",
      any_line(refusals, r"station command: voidcraft:launcher.request_launch .* was REJECTED, TARGET_UNAVAILABLE"))
check("the server's configured damage claims were reloaded",
      any_line(refusals, r"Damage claims reloaded from .*damage-claims.txt"))
check("the blast door was opened through the Damage Control station pipeline",
      any_line(refusals, r"ACCEPTED voidcraft:atmosphere.request_door .*\(OPEN\)"))
check("and armed AUTOMATIC through the same pipeline, both applied by the shipped handler",
      len([l for l in refusals if re.search(r"request_door .* was APPLIED", l)]) >= 2)

# ---- Boot 1: before the shot --------------------------------------------------------------------
before = section(boot_one, "BEFORE", "FIRE")
components_before = component_count(before)
power_before = power(before)
atmosphere_before = atmosphere(before)
propulsion_before = propulsion(before)
check("the hull's components were discovered from its blocks", components_before >= 60,
      f"live={components_before}")
check("the critical conduit exists before the shot", component_at(before, "voidcraft:power/conduit", crit) is not None)
check("the whole hull is one powered network before the shot",
      power_before is not None and power_before["networks"] == 1 and not power_before["unpowered_runs"],
      str(power_before))
check("no compartment is breached before the shot",
      atmosphere_before is not None and atmosphere_before["breached"] == 0 and atmosphere_before["breach_cells"] == 0)
rooms_before = atmosphere_before["rooms"] if atmosphere_before else []
check("both Deck 6 rooms were pressurised by their own life support",
      len(rooms_before) == 2 and min(r["pa"] for r in rooms_before) >= 60000,
      str(rooms_before))
check("the armed blast door stood open before the shot",
      atmosphere_before is not None and atmosphere_before["door"] is not None
      and atmosphere_before["door"].group(1) == "open")
check("the door's own committed state was open and AUTOMATIC",
      any_line(before, r"voidcraft:atmosphere/door .*door:open:automatic"))
check("Helm's allocator had four feasible actuators and none excluded",
      propulsion_before == (4, 0), str(propulsion_before))
check("no shield hit had been recorded", any_line(before, r"shield: revision=\d+ lastHit=none"))
check("the magazine was full before the shot", any_line(before, r"magazine:kind=TORPEDO rounds=4 "))

# ---- Boot 1: the launch -------------------------------------------------------------------------
fire = section(boot_one, "FIRE", "LAUNCHED")
check("fire was submitted through the Tactical station",
      any_line(fire, r"ACCEPTED voidcraft:launcher.request_launch .* at station#\d+ \(voidcraft:tactical\) at ship#"
               + re.escape(target)))
check("the station command bus applied the launch",
      any_line(fire, r"station command: voidcraft:launcher.request_launch .* was APPLIED"))
launched = section(boot_one, "LAUNCHED", "AFTER")
check("a real round left the magazine",
      any_line(launched, r"magazine:kind=TORPEDO rounds=3 reload=[1-9]"))

# ---- Boot 1: after the hit ----------------------------------------------------------------------
after = section(boot_one, "AFTER", "STOP")
components_after = component_count(after)
power_after = power(after)
atmosphere_after = atmosphere(after)
propulsion_after = propulsion(after)
check("the critical conduit's block was destroyed",
      component_count(after) > 0 and component_at(after, "voidcraft:power/conduit", crit) is None)
check("the conduit forward of it is physically intact", component_at(after, "voidcraft:power/conduit", downstream) is not None)
check("the hull lost components", 0 <= components_after < components_before,
      f"{components_before} -> {components_after}")
check("the power graph advanced and split off a forward run with no generation",
      power_after is not None and power_before is not None
      and power_after["version"] > power_before["version"] and power_after["networks"] >= 2
      and len(power_after["unpowered_runs"]) >= 1,
      f"{power_before} -> {power_after}")
check("compartment topology advanced and opened a durable breach to vacuum",
      atmosphere_after is not None and atmosphere_before is not None
      and atmosphere_after["version"] > atmosphere_before["version"]
      and atmosphere_after["breached"] == 1 and atmosphere_after["breach_cells"] > 0
      and atmosphere_after["vacuum"],
      str({k: v for k, v in (atmosphere_after or {}).items() if k != "door"}))
rooms_after = atmosphere_after["rooms"] if atmosphere_after else []
vented = [r for r in rooms_after if r["breached"]]
holding = [r for r in rooms_after if not r["breached"]]
# Which room is which is tied to the rig rather than to "whichever one is breached": Deck 6 starboard's
# life support hangs off the critical conduit, so after the hit it is the one reported STARVED.
check("Deck 6 starboard is breached and venting",
      len(vented) == 1 and vented[0]["pa"] < 20000 and vented[0]["starved"], str(rooms_after))
check("Deck 6 port holds its air",
      len(holding) == 1 and holding[0]["pa"] >= 60000 and not holding[0]["starved"], str(rooms_after))
check("the armed blast door closed itself",
      atmosphere_after is not None and atmosphere_after["door"] is not None
      and atmosphere_after["door"].group(1) == "closed")
check("Helm's feasible actuators fell from four to three with one excluded",
      propulsion_after == (3, 1), str(propulsion_after))
thruster_id = component_at(after, "voidcraft:thruster/maneuvering", starboard_thruster)
check("the excluded actuator is the starboard thruster, for lack of power",
      thruster_id is not None and any_line(after, r"component#" + thruster_id.group(1) + r":excluded=POWER_STARVED"))
hit = first(after, r"lastHit=ShieldHitResult\[.*region=(\w+), localImpact=ModelPoint\[x=(-?[0-9.E]+), y=(-?[0-9.E]+), z=(-?[0-9.E]+)\].*causeRef=(projectile:\S+?),")
aim_cell = [int(v) for v in aim.strip("()").split(",")] if aim.startswith("(") else None
check("the shield classified the hit on the STARBOARD region, caused by the projectile",
      hit is not None and hit.group(1) == "STARBOARD", hit.group(0)[:160] if hit else "no hit")
# What the shield records is where the round met the FIELD, not the armour cell behind it (ADR-0064: the impact is
# the boundary entry, anchored a little outside the struck face). The round flies along +X at the aimed row, so the
# recorded point is on the aimed cell's own row and column (y and z) and a few metres short of it in x, just outside
# the field box's near face, which `inspect shield` prints on its `field:` line.
field = first(after, r"field: centre=\((-?[0-9.E]+), (-?[0-9.E]+), (-?[0-9.E]+)\) halfExtents=\((-?[0-9.E]+),")
near_face_x = float(field.group(1)) - float(field.group(4)) if field else None
check("and the hit landed on the aimed row, on the field's near face",
      hit is not None and aim_cell is not None and near_face_x is not None
      and int(float(hit.group(3)) // 1) == aim_cell[1] and int(float(hit.group(4)) // 1) == aim_cell[2]
      and near_face_x - 4.0 <= float(hit.group(2)) <= near_face_x,
      f"aim={aim} hit=({hit.group(2)}, {hit.group(3)}, {hit.group(4)}) near face x={near_face_x}" if hit else "no hit")

# ---- Boot 2: the flag is off --------------------------------------------------------------------
check("without the flag, /voidcraftdev does not exist",
      any_line(boot_two, r"Unknown or incomplete command") and any_line(boot_two, r"voidcraftdev fire .*<--\[HERE\]"))
check("and the flag's warning was never printed",
      not any(re.search(r"developer commands are ENABLED", line) for line in read(boot_two_path)))

# ---- Boot 3: nothing lost, nothing applied twice -----------------------------------------------
restored = section(boot_three, "RESTORED", "SECOND")
components_restored = component_count(restored)
power_restored = power(restored)
atmosphere_restored = atmosphere(restored)
propulsion_restored = propulsion(restored)
check("both ships came back",
      any_line(boot_three, r"active ships: .*\bship#" + re.escape(target) + r"@")
      and any_line(boot_three, r"active ships: .*\bship#" + re.escape(attacker) + r"@"))
check("the same components survived two restarts, no more and no fewer",
      components_restored == components_after, f"{components_after} -> {components_restored}")
check("the critical conduit is still gone",
      components_restored > 0 and component_at(restored, "voidcraft:power/conduit", crit) is None)
check("the breach was neither lost nor re-applied",
      atmosphere_restored is not None and atmosphere_after is not None
      and atmosphere_restored["breached"] == 1
      and atmosphere_restored["breach_cells"] == atmosphere_after["breach_cells"],
      f"{(atmosphere_after or {}).get('breach_cells')} -> {(atmosphere_restored or {}).get('breach_cells')}")
rooms_restored = atmosphere_restored["rooms"] if atmosphere_restored else []
vented_restored = [r for r in rooms_restored if r["breached"]]
holding_restored = [r for r in rooms_restored if not r["breached"]]
check("the vented room came back vented, not refilled",
      len(vented_restored) == 1 and vented and vented_restored[0]["pa"] <= vented[0]["pa"] + 1000,
      f"{vented} -> {vented_restored}")
check("and the sealed room came back holding its air",
      len(holding_restored) == 1 and holding_restored[0]["pa"] >= 60000, str(holding_restored))
check("the blast door is still shut",
      atmosphere_restored is not None and atmosphere_restored["door"] is not None
      and atmosphere_restored["door"].group(1) == "closed")
check("the forward run is still cut off from generation",
      power_restored is not None and power_restored["networks"] == (power_after or {}).get("networks")
      and len(power_restored["unpowered_runs"]) >= 1, str(power_restored))
check("the starboard thruster is still starved and Helm still has three feasible actuators",
      propulsion_restored == (3, 1), str(propulsion_restored))

# ---- Boot 3 and 4: a restart in the middle of a cascade ---------------------------------------
second = section(boot_three, "SECOND", "INTERRUPTED")
check("a second round was launched through the same pipeline after two restarts",
      any_line(second, r"station command: voidcraft:launcher.request_launch .* was APPLIED"))
# No check for a second SHIELD hit: a reload does not bring the fixture's shield back (the bank reads
# `emitters=0`, `lastHit=none`), so the second round meets the bare hull. What the second round did is read from the
# hull below: the blast door destroyed, more breach cells, fewer components.
interrupted_lines = section(boot_three, "INTERRUPTED")
interrupted = atmosphere(interrupted_lines)
interrupted_power = power(interrupted_lines)
components_interrupted = component_count(interrupted_lines)
first_lines = section(boot_four, "FIRST", "RESUMED")
first_resumed = first_solved_atmosphere(first_lines)
resumed_lines = section(boot_four, "RESUMED")
resumed = atmosphere(resumed_lines)
resumed_power = power(resumed_lines)
components_resumed = component_count(resumed_lines)
bulkhead = state.get("bulkhead", "?")

check("the second round destroyed the blast door, before the server was stopped",
      component_at(restored, "voidcraft:atmosphere/door", bulkhead) is not None
      and components_interrupted > 0
      and component_at(interrupted_lines, "voidcraft:atmosphere/door", bulkhead) is None)
check("and its damage had committed before the stop: more breach cells and fewer components",
      interrupted is not None and atmosphere_restored is not None
      and interrupted["breach_cells"] > atmosphere_restored["breach_cells"]
      and 0 < components_interrupted < components_restored,
      f"breach {(atmosphere_restored or {}).get('breach_cells')} -> {(interrupted or {}).get('breach_cells')},"
      f" components {components_restored} -> {components_interrupted}")
venting_at_stop = [r for r in (interrupted or {}).get("rooms", []) if r["breached"] and r["pa"] > 1000]
check("the server was stopped while Deck 6 port was still venting through the lost door",
      bool(venting_at_stop) and interrupted["vented"] > 0.0,
      f"rooms at the stop: {(interrupted or {}).get('rooms')}, vented {(interrupted or {}).get('vented')} mol")
first_rooms = (first_resumed or {}).get("rooms", [])
stop_pa = max((r["pa"] for r in venting_at_stop), default=0)
first_pa = max((r["pa"] for r in first_rooms), default=0)
check("the next boot's first solve was still venting that gas: kept by the save, not dropped or refilled",
      first_resumed is not None and bool(first_rooms) and all(r["breached"] for r in first_rooms)
      and (first_resumed["vented"] > 0.0 or first_pa > 0) and first_pa <= stop_pa,
      f"{stop_pa} Pa at the stop -> first reload solve {first_rooms},"
      f" vented {(first_resumed or {}).get('vented')} mol")
check("and finished venting it",
      resumed is not None and bool(resumed.get("rooms"))
      and all(r["breached"] and r["pa"] < 1000 for r in resumed.get("rooms", [])),
      str((resumed or {}).get("rooms")))
check("the breach the stopped boot committed is present exactly once after the restart",
      resumed is not None and interrupted is not None
      and resumed["breach_cells"] == interrupted["breach_cells"],
      f"{(interrupted or {}).get('breach_cells')} at the stop -> {(resumed or {}).get('breach_cells')}")
check("and so are the components it destroyed, no more and no fewer",
      components_resumed > 0 and components_resumed == components_interrupted,
      f"{components_interrupted} at the stop -> {components_resumed}")
check("and the power graph the stopped boot published",
      resumed_power is not None and interrupted_power is not None
      and resumed_power["networks"] == interrupted_power["networks"]
      and len(resumed_power["unpowered_runs"]) == len(interrupted_power["unpowered_runs"]),
      f"{interrupted_power} -> {resumed_power}")

with open(summary_path, "a", encoding="utf-8") as out:
    out.write("# torpedo cascade live smoke (Issues #107 and #31)\n")
    for key in ("TARGET", "ATTACKER", "LAUNCHER", "DOOR", "aim", "criticalConduit", "aimWorld"):
        out.write(f"{key}: {state.get(key, '?')}\n")
    out.write("\n".join(summary) + "\n")
print("\n".join(summary))
if failures:
    print(f"\n{len(failures)} check(s) failed", file=sys.stderr)
    sys.exit(1)
print(f"\nall {len(summary)} checks passed")
