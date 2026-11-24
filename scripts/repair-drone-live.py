#!/usr/bin/env python3
"""Exercise a commissioned repair fleet on a real Fabric server. Run from a disposable development run directory."""

import argparse
import json
from pathlib import Path
import re
import time

from planet_live import ROOT, RUN, Server, free_port


FLEETS = {"endeavour": (1, "STANDARD"), "endeavour2": (1, "CAPITAL"), "endeavour3": (1, "STANDARD"),
          "strake": (2, "STANDARD"), "bastion": (6, "CAPITAL")}
REPORT = ROOT / "build/reports/runtime/repair-drone"
WORLD = "voidcraft-repair-drone-verification"
LOCKERS = {"endeavour": [(3, 3, -14)], "endeavour2": [(3, 3, -14)], "endeavour3": [(3, 3, -14)],
           "strake": [(8, 3, -26)], "bastion": [(1, 30, -91), (-1, 30, -91)]}


def require_reply(server, command, pattern, timeout):
    reply = server.ask(command, pattern, timeout)
    if not reply:
        raise RuntimeError(f"{command!r}: expected {pattern!r}; see {server.log}")
    return reply


def observe(server, ship):
    mark = server.mark()
    totals = require_reply(server, f"voidcraftdev drones {ship}",
                           rf"fleet ship#{ship} drones=(\d+) active=(\d+) docked=(\d+) locker=(\d+)", 10)
    drone_lines = [line.split("drone ", 1)[1] for line in server.lines[mark:] if " grade=" in line and "drone " in line]
    return tuple(map(int, totals.groups())), drone_lines


def inventory(server, ship_type, fleet, drones):
    origin = server.wait(r"committed \d+ blocks at hull origin cell\((-?\d+), (-?\d+), (-?\d+)\)", 1)
    if not origin:
        raise RuntimeError("Cannot locate the commissioned hull's physical supply barrels")
    barrel_items = []
    for offset in LOCKERS[ship_type]:
        pos = " ".join(str(int(base) + delta) for base, delta in zip(origin.groups(), offset))
        items = require_reply(server, f"data get block {pos} Items", r"block data: (\[.*\])", 12)[1]
        counts = re.findall(r"\bCount:\s*(\d+)[bB]\b", items)
        if not counts and items != "[]":
            raise RuntimeError(f"Unrecognized inventory at {pos}: {items}")
        barrel_items.append(sum(map(int, counts)))
    return {"barrels": barrel_items, "locker": fleet[3],
            "aboard": sum(int(re.search(r"\bheld=(\d+)", line)[1]) for line in drones)}


def total(stores):
    return sum(stores["barrels"]) + stores["locker"] + stores["aboard"]


def run(args):
    REPORT.mkdir(parents=True, exist_ok=True)
    stamp = time.strftime("%Y%m%d-%H%M%S")
    server = Server(WORLD, REPORT / f"{args.ship}-{stamp}.log", args.port or free_port())
    server.write_properties(fresh=not args.keep_world)
    server.start()
    try:
        if not server.wait(r'Done \(.*\)!', 600):
            raise RuntimeError(f"server startup failed; see {server.log}")
        require_reply(server, "forceload add -16 -16 80 112", "Marked|already|No chunks were marked for force loading", 30)
        spawned = require_reply(server, f"voidcraftdev ship spawn {args.ship} 0 -60 0",
                                r"spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\)", 1200)
        ship = int(spawned.group(1))
        origin = [int(i) for i in spawned.groups()[1:]]
        expected, grade = FLEETS[args.ship]
        fleet, drones = observe(server, ship)
        if fleet[:3] != (expected, 0, expected) or len(drones) != expected or any(
                f"grade={grade} " not in line for line in drones):
            raise RuntimeError(f"wrong installed fleet on {args.ship}: {fleet}, {drones}")
        print(f"PASS installed {expected} {grade} on {args.ship} at {origin}", flush=True)
        if args.observer:
            if not server.wait(re.escape(args.observer) + r" joined the game", args.join_timeout):
                raise RuntimeError("observer did not join")
            if args.ui:
                from repair_drone_ui import capture
                capture(server, origin, ship, args.observer, args.client_dir, args.client_log,
                        REPORT / f"{args.ship}-ui-{stamp}", args.display, audio_wave=args.audio_wave)
            x, y, z = origin
            server.send(f"gamemode spectator {args.observer}")
            server.send(f"tp {args.observer} {x + 11} {y + 10} {z - 17} facing {x + 5.5} {y + 5} {z - 12.5}")
            server.send("time set noon")
        if args.inspect_only:
            return
        initial = inventory(server, args.ship, fleet, drones)
        if sum(initial["barrels"]) == 0:
            raise RuntimeError(f"The commissioned fleet has empty supply barrels: {initial}")
        claims = RUN / WORLD / "voidcraft/damage-claims.txt"
        claims.write_text(f"ship.{ship}=actor:1\n")
        require_reply(server, "voidcraft protection reload", r"Damage claims applied from ", 30)
        impact = require_reply(server, f"voidcraftdev defense {ship} strike dorsal {args.energy} 0",
                               r"strike DORSAL cell cell\((-?\d+), (-?\d+), (-?\d+)\): .*?: queued ", 40)
        target = " ".join(impact.groups())
        target_task = r"REPAIR_HULL at cell\(" + ", ".join(impact.groups()) + r"\)"
        for _ in range(12):
            if server.ask(f"voidcraftdev inspect condition {ship}", target_task, 1):
                break
        else:
            raise RuntimeError(f"The strike did not open the expected hull repair order at {target}")
        seen = set()
        deployed = False
        transitions = []
        deadline = time.monotonic() + args.seconds
        while time.monotonic() < deadline:
            fleet, drones = observe(server, ship)
            states = {re.search(r"state=(\w+)", line)[1] for line in drones}
            if states - seen:
                print(f"{args.ship}: observed {sorted(states - seen)}", flush=True)
            if not transitions or sorted(states) != transitions[-1]["states"]:
                transitions.append({"states": sorted(states), "drones": drones})
            seen.update(states)
            deployed |= fleet[1] > 0
            if deployed and fleet[2] == expected and all(
                    state in ("DOCKED_IDLE", "DOCKED_CHARGING", "SERVICING") for state in states):
                # A slow observer can miss the short VERIFYING pose. Check the actual work and physical cell.
                open_tasks = require_reply(server, f"voidcraftdev inspect condition {ship}",
                                           r"damage control tasks: (\d+)", 10)
                if int(open_tasks[1]):
                    time.sleep(0.25)
                    continue
                require_reply(server, f"execute unless block {target} minecraft:air",
                              r"Test passed", 10)
                final = inventory(server, args.ship, fleet, drones)
                used = total(initial) - total(final)
                if used <= 0:
                    raise RuntimeError(f"Completed work without observed material consumption: {initial} -> {final}")
                evidence = {"ship": ship, "preset": args.ship, "damage": "developer exterior blast", "target": target,
                            "initialStores": initial, "finalStores": final, "consumed": used, "transitions": transitions}
                (REPORT / f"{args.ship}-{stamp}.json").write_text(json.dumps(evidence, indent=2) + "\n")
                print(f"PASS observed deployment, server-confirmed repair and redocking; states={sorted(seen)}", flush=True)
                return
            time.sleep(0.25)
        raise RuntimeError(f"{args.ship}: cycle incomplete; states={sorted(seen)} last={drones}")
    finally:
        server.stop()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ship", choices=FLEETS, default="endeavour")
    parser.add_argument("--keep-world", action="store_true", help="Reuse the dedicated verification world")
    parser.add_argument("--inspect-only", action="store_true")
    parser.add_argument("--port", type=int)
    parser.add_argument("--observer", help="Wait for this recording client and position it at the Endeavour bay")
    parser.add_argument("--join-timeout", type=int, default=900)
    parser.add_argument("--ui", action="store_true", help="Exercise the recording client's real Endeavour consoles")
    parser.add_argument("--client-dir", type=Path, default=REPORT / "observer")
    parser.add_argument("--client-log", type=Path)
    parser.add_argument("--display", help="Capture the observer's X display in the console witness")
    parser.add_argument("--audio-wave", type=Path, help="Recording client's growing 48 kHz stereo OpenAL WAVE file")
    parser.add_argument("--energy", type=int, default=2400)
    parser.add_argument("--seconds", type=int, default=240)
    options = parser.parse_args()
    if options.ui and (not options.observer or not options.client_log or options.ship != "endeavour"):
        parser.error("--ui needs an Endeavour, --observer and --client-log")
    if options.audio_wave and not (options.ui and options.display):
        parser.error("--audio-wave needs --ui and --display")
    run(options)
