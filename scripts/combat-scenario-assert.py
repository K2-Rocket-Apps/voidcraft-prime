#!/usr/bin/env python3
"""Assertions for scripts/combat-scenario-smoke.sh (Issue #171).

Every check reads what a process printed about itself: the dedicated server's own `inspect` output,
its bridge-console diagnostics and command-pipeline drain lines, and what the connected client's
harness logged about what the client holds — its contacts, its alerts, the screen it has open, and
the messages it was shown. Nothing here trusts the script's own account of what it asked for.

Each of Issue #171's sixteen beats gets one verdict. The performance figures are reported, not
asserted: ADR-0003's absolute tick budgets need a registered ref-server (ADR-0037 D10, #234), and a
software-rendered client under Xvfb says nothing about a player's GPU.

Usage: combat-scenario-assert.py STATE SERVER_LOG CLIENT_LOG VIDEO SUMMARY
Exit:  0 only when every beat holds.
"""

import os
import re
import sys

state_path, server_path, client_path, video_path, summary_path = sys.argv[1:6]


def read(path):
    with open(path, encoding="utf-8", errors="replace") as handle:
        return handle.read().splitlines()


state = {}
for raw in read(state_path):
    if "=" in raw:
        key, value = raw.split("=", 1)
        state[key] = value

server = read(server_path)
client = read(client_path)
resolute = state.get("RESOLUTE", "?")
raider = state.get("RAIDER", "?")

failures = []
summary = []


def check(beat, description, condition, detail=""):
    verdict = "ok  " if condition else "FAIL"
    line = "%s %s: %s%s" % (verdict, beat, description, (" -- " + detail) if detail and not condition else "")
    print(line)
    summary.append(line)
    if not condition:
        failures.append(line)


def note(line):
    print("     " + line)
    summary.append("     " + line)


def section(lines, start, end=None):
    """Lines after the first `MARKER-<start>`, up to the next `MARKER-<end>` (or the end)."""
    begin = next((i for i, l in enumerate(lines) if "MARKER-" + start in l), None)
    if begin is None:
        return []
    stop = len(lines)
    if end is not None:
        stop = next((i for i, l in enumerate(lines[begin + 1:], begin + 1) if "MARKER-" + end in l), len(lines))
    return lines[begin:stop]


def any_line(lines, pattern):
    return any(re.search(pattern, l) for l in lines)


def blocks_for(lines, ship):
    """Inspection lines the script labelled as belonging to one ship."""
    out = []
    current = None
    for l in lines:
        m = re.search(r"INSPECT-SHIP-(\d+)", l)
        if m:
            current = m.group(1)
            continue
        if "MARKER-" in l:
            current = None
        if current == ship:
            out.append(l)
    return out


def frames(lines, ship):
    """(z, rotation x, rotation z, world x) for every `inspect ship <ship>` frame in the lines."""
    out = []
    for index, l in enumerate(lines):
        if re.search(r"\) ship#%s@\d+\s*$" % ship, l):
            for follow in lines[index + 1:index + 4]:
                m = re.search(r"frame: ShipFrame\[.*worldAnchor=WorldPoint\[x=([^,]+), y=([^,]+), z=([^\]]+)\], "
                              r"rotation=Rotation\[x=([^,]+), y=([^,]+), z=([^,]+), w=([^\]]+)\]", follow)
                if m:
                    out.append(tuple(float(v) for v in m.groups()))
                    break
    return out


def client_report(tag, field):
    return [l for l in client if re.search(r"CREW REPORT %s %s=" % (re.escape(tag), field), l)]


# --------------------------------------------------------------------------- beat 1: board
b1 = client_report("BEAT01", "aboard")
check("beat 1", "the crew member's own client reports standing aboard a ship (put there by /tp)",
      any(not l.rstrip().endswith("aboard=none") for l in b1), " | ".join(b1[-1:]))
check("beat 1", "the server saw a real client join", any_line(server, r"Gunner joined the game"))

# --------------------------------------------------------------------------- beat 2: station and lease
b2 = section(server, "BEAT02-STATION", "BEAT03-HELM")
check("beat 2", "the Helm console seated the player and holds its control lease",
      any_line(b2, r"voidcraft:helm console at .* seated an operator and holds its control lease"))
check("beat 2", "the seat is PHYSICAL, at Helm, holding a lease",
      any_line(b2, r"SeatLine\[.*role=voidcraft:helm, state=OPEN, access=PHYSICAL, leaseId=Optional\[\d+\]"))
check("beat 2", "the client has the Helm console screen open",
      any("screen=HelmConsoleScreen" in l for l in client_report("BEAT02", "screen")))
check("beat 2", "the Helm token went to the player's lease",
      any_line(b2, r"helm: status=\w+ token=Optional\[\d+\] holder=Optional\[\d+\]"))

# --------------------------------------------------------------------------- beat 3: Helm
b3 = section(server, "BEAT03-HELM", "RAIDER-ARRIVES")
check("beat 3", "the Forward key reached the pipeline", any_line(b3, r"helm console at .* submitted voidcraft:helm"))
check("beat 3", "the flight chain achieved a forward force",
      any_line(b3, r"4 achieved:F=\(0\.0,0\.0,[1-9]"))
moves = frames(b3, resolute)
if len(moves) >= 2:
    dz = moves[-1][2] - moves[0][2]
    tilt = max(abs(moves[-1][3]), abs(moves[-1][5]))
    check("beat 3", "the hull moved forward under Helm", dz > 1.0, "moved %.2f m" % dz)
    check("beat 3", "and stayed upright", tilt < 0.05, "rotation x/z %.4f" % tilt)
    note("the Resolute moved %.2f m along +Z" % dz)
else:
    check("beat 3", "the hull's frame was read before and after the burn", False, "%d frames" % len(moves))

# --------------------------------------------------------------------------- beat 4: sensors
science = [l for l in client if "CREW REPORT BEAT04 science=" in l]
check("beat 4", "the gunner's own client was told of a contact", any("tier=" in l for l in science))
check("beat 4", "and the scan deepened to an analysis (DEEP)", any("tier=DEEP" in l for l in science),
      " | ".join(science[-1:]))
check("beat 4", "the Tactical console seated the player",
      any_line(server, r"voidcraft:tactical console at .* seated an operator and holds its control lease"))

# --------------------------------------------------------------------------- beat 5: lock
b5 = section(server, "BEAT05-LOCK", "BEAT06-BEAM")
check("beat 5", "Next Target went through the pipeline",
      any_line(b5, r"submitted voidcraft:targeting.select_target"))
check("beat 5", "the gunner's lock on the raider reached LOCKED",
      any_line(b5, r"target=%s contact=\d+ (ACQUIRING->LOCKED |state=LOCKED )" % raider))

# --------------------------------------------------------------------------- beats 6-10: first volley
b6 = section(server, "BEAT06-BEAM", "BEAT07-TORPEDO")
check("beat 6", "Fire went through the pipeline", any_line(b6, r"submitted voidcraft:weapon.request_fire"))
spinal = state.get("SPINAL", "?")
check("beat 6", "the spinal ray left the Resolute and struck the raider's shield (#226)",
      any_line(b6, r"lastHit=ShieldHitResult\[ship=ship#%s@.*causeRef=weapon:component#%s" % (raider, spinal)))
b7 = section(server, "BEAT07-TORPEDO", "BEAT11-RETURN-FIRE")
check("beat 7", "Launch went through the pipeline",
      any_line(b7, r"submitted voidcraft:launcher.request_launch"))
check("beat 7", "a round left the magazine", any_line(b7, r"magazine:kind=TORPEDO rounds=3 "))
check("beat 7", "the round reached the raider",
      any_line(b7, r"lastHit=ShieldHitResult\[ship=ship#%s@.*causeRef=projectile:projectile#" % raider))
raider_after = blocks_for(b7, raider)
check("beat 8", "the raider's shield reacted to the beam and to the torpedo",
      any_line(b6, r"lastHit=ShieldHitResult\[ship=ship#%s@.*causeRef=weapon:" % raider)
      and any_line(b7, r"lastHit=ShieldHitResult\[ship=ship#%s@.*causeRef=projectile:" % raider))
# A region counts only if it was charged before the beam, in the block the script printed just
# before pressing Fire, and was then collapsed or empty: an unpowered region reads 0 all along.
def regions(lines):
    out = {}
    for l in lines:
        m = re.search(r"\) (FORWARD|AFT|STARBOARD|PORT|DORSAL|VENTRAL):charge=([0-9.]+)/([0-9.]+):.*collapsed=(\w+)", l)
        if m:
            out.setdefault(m.group(1), []).append((float(m.group(2)), float(m.group(3)), m.group(4) == "true"))
    return out
fire_at = next((i for i, l in enumerate(b6) if "submitted voidcraft:weapon.request_fire" in l), len(b6))
before_fire = regions(blocks_for(b6[:fire_at], raider))
after_fire = regions(blocks_for(b6[fire_at:], raider) + raider_after)
fell = [r for r, rows in before_fire.items() if rows and rows[-1][0] > 0
        and any(collapsed or charge == 0.0 for charge, _, collapsed in after_fire.get(r, []))]
check("beat 9", "a raider region that was charged collapsed or was drained to nothing",
      bool(fell), "charged before: %s" % {r: rows[-1] for r, rows in before_fire.items()})
if fell:
    note("the raider's %s region went from charged to collapsed" % ", ".join(fell))
hull = section(server, "HULL-CHECK", "BEAT11-RETURN-FIRE")
# The struck cell must be one the raider layout filled (its armour and plating wall), so "now air"
# means something was destroyed rather than that the impact point floored into open space.
struck = [int(v) for v in state.get("RAIDER_STRUCK_CELL", "").split()] if state.get("RAIDER_STRUCK_CELL") else []
centre = [int(v) for v in state.get("RAIDER_CENTRE", "(0,0,0)").strip("()").split(",")]
launch = [int(v) for v in state.get("RAIDER_LAUNCH", "0 0").split()]
in_wall = bool(struck) and (centre[0] - 7 <= struck[0] <= centre[0]
                            and centre[1] + 5 <= struck[1] <= centre[1] + launch[0] + 8
                            and centre[2] + launch[1] - 10 <= struck[2] <= centre[2] + launch[1] + 19)
check("beat 10", "the torpedo struck a cell of the raider's built wall", in_wall,
      "struck cell %s" % state.get("RAIDER_STRUCK_CELL", "?"))
check("beat 10", "and that cell is now air, read from the world", any_line(hull, r"Test passed"),
      "struck cell %s" % state.get("RAIDER_STRUCK_CELL", "?"))

# --------------------------------------------------------------------------- beats 11-13
b11 = section(server, "BEAT11-RETURN-FIRE", "BEAT12-13-CONSEQUENCE")
raider_launcher = state.get("RAIDER_LAUNCHER", "?")
check("beat 11", "the raider's crew launched through its own Tactical station",
      any_line(b11, r"request_launch for component#%s on ship#%s was APPLIED" % (raider_launcher, raider)))
b12 = section(server, "BEAT12-13-CONSEQUENCE", "BEAT14-REPAIR")
check("beat 11", "the Resolute's STARBOARD shield reacted to the return round",
      any_line(b11 + b12, r"lastHit=ShieldHitResult\[ship=ship#%s@.*region=STARBOARD.*causeRef=projectile:" % resolute))
alerts = " ".join(l for l in client if re.search(r"CREW REPORT BEAT1[123] alerts=", l))
for kind in ("TORPEDO_INCOMING", "HULL_BREACH"):
    check("beat 12", "the crew member's client was shown %s" % kind, kind in alerts)
check("beat 12", "and a shield alert", "SHIELDS_HIT" in alerts or "SHIELDS_COLLAPSED" in alerts)
# Issue #171's beat 13 asks for a power, propulsion, atmosphere OR component consequence. Power and
# propulsion are asserted, each absent before the round and present after it. Whether the round
# also opened a pressurised room depends on the cell it lands in, so that is reported, not required.
b11_resolute = blocks_for(b11, resolute)
b12_resolute = blocks_for(b12, resolute)
dead_net = r"power-net#\d+:nodes=\d+:conduits=\d+:breakers=0:gen=0:"
check("beat 13", "a Resolute power network was split off with no generation, where none was before",
      not any_line(b11_resolute, dead_net) and any_line(b12_resolute, dead_net))
starved = sorted(set(re.findall(r"(component#\d+):excluded=POWER_STARVED", "\n".join(b12))))
check("beat 13", "and a thruster it fed is POWER_STARVED, where none was before",
      bool(starved) and not any_line(b11, r"excluded=POWER_STARVED"), ", ".join(starved))
breached = [l.split(") ", 1)[-1].strip() for l in b12 if "BREACHED" in l]
note("atmosphere: %s" % (breached[0] if breached else "the round opened no pressurised room this run"))

# --------------------------------------------------------------------------- beat 14: repair
b14 = section(server, "BEAT14-REPAIR", "BEAT15-KEEP-FIGHTING")
messages = [l for l in client if "CREW MESSAGE" in l]
check("beat 14", "the player held the conduit splicer",
      any("conduit_splicer" in l for l in client if re.search(r"CREW \d+ select 0", l)))
check("beat 14", "the server started the repair the player's tool asked for",
      any("repair started" in l.lower() for l in messages), " | ".join(messages[-3:]))
# The server says when a repair starts and nothing when it finishes, so completion is read from
# committed state: every conduit the return fire destroyed is a live component at its cell again.
destroyed = state.get("DESTROYED_CONDUITS", "").split()
repaired_path = os.path.join(os.path.dirname(state_path), "conduits-repaired.txt")
repaired = set(read(repaired_path)) if os.path.exists(repaired_path) else set()
check("beat 14", "and every conduit the return fire destroyed is a live component again",
      bool(destroyed) and all(cell in repaired for cell in destroyed),
      "destroyed=%s missing=%s" % (destroyed, [c for c in destroyed if c not in repaired]))
# The last propulsion report in the window must list every thruster beat 13 found starved as
# something other than POWER_STARVED: fed again, not merely gone from the list.
heads = [i for i, l in enumerate(b14) if "propulsion: outcome" in l]
last = b14[heads[-1]:] if heads else []
last = last[:next((i for i, l in enumerate(last[1:], 1) if "] [" in l and "component#" not in l), len(last))]
still = [c for c in starved if any_line(last, re.escape(c) + r":excluded=POWER_STARVED")]
check("beat 14", "after the repair the starved thrusters are fed again",
      bool(heads) and bool(starved) and not still, "still starved: %s" % still)
note("destroyed conduits repaired: %s" % state.get("DESTROYED_CONDUITS", "?"))

# --------------------------------------------------------------------------- beats 15-16
b15 = section(server, "BEAT15-KEEP-FIGHTING", "BEAT16-OUTCOME")
check("beat 15", "the gunner fired again", any_line(b15, r"submitted voidcraft:weapon.request_fire"))
check("beat 15", "and launched again", any_line(b15, r"submitted voidcraft:launcher.request_launch"))
def hit_ticks(lines):
    return [int(t) for t in re.findall(r"lastHit=ShieldHitResult\[ship=ship#%s@.*?sourceTick=TickStamp\[tick=(\d+)\]"
                                       % raider, "\n".join(lines))]
check("beat 15", "and the raider was struck again",
      bool(hit_ticks(b15)) and max(hit_ticks(b15)) > max(hit_ticks(b7) or [0]))
b16 = section(server, "BEAT16-OUTCOME", "END")
# Disabled, as the in-process run defines it and as committed state shows it: fire destroyed at
# least one of the raider's generators, and the raider's own allocation now serves none of its
# systems anything (every network's load is 0 W, where it carried the launcher, array and emitters).
# A scram is not destruction, so a generator must be gone, not merely silent.
generators = re.findall(r"components of voidcraft:power/generator: live=(\d+)", "\n".join(b16))
built = int(state.get("RAIDER_GENERATORS", "0") or 0)
raider_loads = re.findall(r"power-net#\d+ load=(\d+)W", "\n".join(blocks_for(b16, raider)))
check("beat 16", "fire destroyed at least one of the raider's generators",
      bool(generators) and built > 0 and int(generators[0]) < built, "built=%d now=%s" % (built, generators[:1]))
check("beat 16", "and nothing on the raider is served any power",
      bool(raider_loads) and all(int(v) == 0 for v in raider_loads), "loads=%s" % raider_loads)
final = [l for l in b16 if re.search(r"request_launch for component#%s" % raider_launcher, l)]
note("the raider crew's last launch order: %s" % (final[-1].split(") ", 1)[-1] if final else "not answered"))

# --------------------------------------------------------------------------- evidence and measurement
def duration(path):
    import subprocess
    try:
        out = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", path],
                             capture_output=True, text=True, check=False).stdout.strip()
        return float(out)
    except (OSError, ValueError):
        return 0.0
length = duration(video_path) if os.path.exists(video_path) else 0.0
check("video", "the whole engagement was recorded", length > 300, "%.0f s" % length)
note("video: %.0f s, %d bytes" % (length, os.path.getsize(video_path) if os.path.exists(video_path) else 0))
check("measurement", "the client's byte counters were installed",
      any("CREW COUNTERS installed" in l for l in client))
for l in server:
    if "COMBATTICK whole-run" in l or "COMBATTICK window=" in l:
        note(l.split("COMBATTICK", 1)[1].strip())
for l in client:
    if "CREW SUMMARY" in l or "CREW MARK" in l:
        note(l.split("CREW", 1)[1].strip())

with open(summary_path, "w", encoding="utf-8") as out:
    out.write("\n".join(summary) + "\n")
print("%d checks failed" % len(failures) if failures else "all beats hold")
sys.exit(1 if failures else 0)
