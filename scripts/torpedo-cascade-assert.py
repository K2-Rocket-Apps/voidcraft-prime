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
    found = first(lines, r"components: live=(\d+)")
    return int(found.group(1)) if found else -1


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
                          "pa": int(room.group(3))})
    return {
        "version": int(head.group(1)),
        "breached": int(body.group(2)),
        "breach_cells": int(body.group(3)),
        "rooms": rooms,
        "door": re.search(r"DOOR (open|closed)", "\n".join(block)),
        "vacuum": any("BREACH open" in line and "+vacuum" in line for line in block),
    }


def propulsion(lines):
    found = first(lines, r"propulsion: .*feasible=(\d+) excluded=(\d+)")
    return (int(found.group(1)), int(found.group(2))) if found else None


crit = state.get("criticalConduit", "?")
downstream = state.get("downstreamConduit", "?")
port_thruster = state.get("portThruster", "?")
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
check("the critical conduit's block was destroyed", component_at(after, "voidcraft:power/conduit", crit) is None)
check("the conduit aft of it is physically intact", component_at(after, "voidcraft:power/conduit", downstream) is not None)
check("the hull lost components", 0 <= components_after < components_before,
      f"{components_before} -> {components_after}")
check("the power graph advanced and split off an aft run with no generation",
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
check("Deck 6 port is breached and venting", len(vented) == 1 and vented[0]["pa"] < 20000, str(rooms_after))
check("Deck 6 starboard holds its air", len(holding) == 1 and holding[0]["pa"] >= 60000, str(rooms_after))
check("the armed blast door closed itself",
      atmosphere_after is not None and atmosphere_after["door"] is not None
      and atmosphere_after["door"].group(1) == "closed")
check("Helm's feasible actuators fell from four to three with one excluded",
      propulsion_after == (3, 1), str(propulsion_after))
thruster_id = component_at(after, "voidcraft:thruster/maneuvering", port_thruster)
check("the excluded actuator is the port thruster, for lack of power",
      thruster_id is not None and any_line(after, r"component#" + thruster_id.group(1) + r":excluded=POWER_STARVED"))
hit = first(after, r"lastHit=ShieldHitResult\[.*region=(\w+), localImpact=ModelPoint\[x=(-?[0-9.E]+), y=(-?[0-9.E]+),.*causeRef=(projectile:\S+?),")
aim_cell = [int(v) for v in aim.strip("()").split(",")] if aim.startswith("(") else None
check("the shield classified the hit on the PORT region, caused by the projectile",
      hit is not None and hit.group(1) == "PORT", hit.group(0)[:160] if hit else "no hit")
check("and the hit landed on Deck 6's aimed-at armour cell",
      hit is not None and aim_cell is not None
      and int(float(hit.group(2)) // 1) == aim_cell[0] and int(float(hit.group(3)) // 1) == aim_cell[1],
      f"aim={aim}")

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
check("both ships came back", any_line(boot_three, r"active ships: .*ship#" + re.escape(target)))
check("the same components survived two restarts, no more and no fewer",
      components_restored == components_after, f"{components_after} -> {components_restored}")
check("the critical conduit is still gone",
      component_at(restored, "voidcraft:power/conduit", crit) is None and components_restored > 0)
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
check("the aft run is still cut off from generation",
      power_restored is not None and power_restored["networks"] == (power_after or {}).get("networks")
      and len(power_restored["unpowered_runs"]) >= 1, str(power_restored))
check("the port thruster is still starved and Helm still has three feasible actuators",
      propulsion_restored == (3, 1), str(propulsion_restored))

# ---- Boot 3 and 4: a restart in the middle of a cascade ---------------------------------------
second = section(boot_three, "SECOND", "INTERRUPTED")
check("a second round was launched through the same pipeline after two restarts",
      any_line(second, r"station command: voidcraft:launcher.request_launch .* was APPLIED"))
second_hit = last(second, r"lastHit=ShieldHitResult\[.*localImpact=ModelPoint\[x=(-?[0-9.E]+),.*sourceTick=TickStamp\[tick=(\d+)\]")
check("the server saw the second hit before it was stopped", second_hit is not None)
interrupted = atmosphere(section(boot_three, "INTERRUPTED"))
resumed_lines = section(boot_four, "RESUMED")
resumed = atmosphere(resumed_lines)
restored_door = component_at(restored, "voidcraft:atmosphere/door", state.get("bulkhead", "?"))
check("the second round destroyed the blast door the first one had shut",
      restored_door is not None and component_at(resumed_lines, "voidcraft:atmosphere/door", state.get("bulkhead", "?")) is None)
interrupted_rooms = interrupted["rooms"] if interrupted else []
resumed_rooms = resumed["rooms"] if resumed else []
interrupted_pa = max((r["pa"] for r in interrupted_rooms), default=-1)
resumed_pa = max((r["pa"] for r in resumed_rooms), default=-1)
check("the server was stopped while Deck 6 starboard was still venting through the lost door",
      interrupted_pa > 1000, f"highest Deck 6 pressure at the stop: {interrupted_pa} Pa")
check("the next boot finished the venting it inherited rather than losing or refilling it",
      0 <= resumed_pa < interrupted_pa and all(r["breached"] for r in resumed_rooms),
      f"{interrupted_pa} Pa at the stop -> {resumed_rooms}")
check("the second hit's breach was kept, and the first one's was not counted twice",
      resumed is not None and atmosphere_restored is not None
      and resumed["breach_cells"] > atmosphere_restored["breach_cells"]
      and resumed["breach_cells"] < 2 * atmosphere_restored["breach_cells"] + 64,
      f"{(atmosphere_restored or {}).get('breach_cells')} -> {(resumed or {}).get('breach_cells')}")
check("and the hull lost the second hit's components exactly once",
      0 < component_count(resumed_lines) < components_restored,
      f"{components_restored} -> {component_count(resumed_lines)}")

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
