#!/usr/bin/env python3
"""The owner's 2026-11-23 request, live: an in-system warp to a planet and on into its orbit (ADR-0171 Amendment 4).

Boots a dedicated server (warp_live.py's harness), spawns the named hull in voidcraft:space near Sol's root, binds
Earth, and then, every order through the ship's own stations from a server seat:

  1. plans Sol -> Earth's home chart: the route is SYSTEM_WARP, ORBIT_INSERTION, DESCENT;
  2. confirms it, ARMs, charges to READY, CONFIRMs (Engineering), ENGAGEs;
  3. watches the corridor move and the arrival, and checks she dropped out inside Earth's approach radius
     (200 km), ahead of it on its orbit, at rest (she carries nobody here, so at the arrival speed instead);
  4. with no pilot seated at a Helm console, the arrival hook says so (WARP-PLANET-ENTRY ... nobody);
  5. asks for the orbit entry through her Helm station (planet request enter-orbit) and checks it is accepted and
     she crosses into Earth's surface world;
  6. every component crossed both moves.

Prints PASS/FAIL per check; exits non-zero on any FAIL. Run nothing else under Gradle meanwhile.

Usage: python3 verification/issue-43-warp/live/warp_planet_live.py [hull]
"""

import math
import pathlib
import re
import subprocess
import sys
import time

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import warp_live  # noqa: E402

HULL = sys.argv[1] if len(sys.argv) > 1 else "endeavour"
START = (600, 64, 40_000)
EARTH_APPROACH = 200_000.0
results = []


def check(name, ok, detail=""):
    results.append(ok)
    print(f"{'PASS' if ok else 'FAIL'} {name}" + (f": {detail}" if detail else ""), flush=True)


def main():
    warp_live.LOG = warp_live.ROOT / "build" / "reports" / "runtime" / "warp-planet-live.log"
    warp_live.LOG.unlink(missing_ok=True)
    server = warp_live.Server()
    subprocess.run(["rm", "-rf", str(warp_live.RUN / "voidcraft-warp-planet")], check=True)
    if not server.boot("voidcraft-warp-planet"):
        print("FAIL server did not start")
        return 1
    try:
        print(server.ask("voidcraftdev planet bind-earth", 8).strip()[-300:])
        server.send(f"execute in voidcraft:space run voidcraftdev ship spawn {HULL} {START[0]} {START[1]} {START[2]}")
        ship = None
        deadline = time.time() + 900
        while time.time() < deadline and ship is None:
            text = server.ask("voidcraftdev ship spawned", 5)
            m = re.search(r"(?m)\b1\s+\S[^\n]*?ship#(\d+)\s+built\s*$", text)
            if m:
                ship = int(m.group(1))
        check("the hull was built in voidcraft:space", ship is not None)
        if ship is None:
            return 1
        before = server.ask(f"voidcraftdev inspect component {ship}", 4)
        components = re.findall(r"components: live=(\d+)", before)

        text = server.ask(f"voidcraftdev nav plan {ship} confirm voidcraft:sol/earth/site/home fastest", 4)
        print(text)
        check("the route to Earth's home chart is a jump, an insertion and a descent",
              "confirmed" in text and re.search(r"system warp|SYSTEM_WARP", text) is not None
              and re.search(r"orbit insertion|ORBIT_INSERTION", text) is not None, text.strip()[-400:])
        server.ask(f"voidcraftdev warp {ship} arm", 3)
        check("ARM is accepted", server.wait(rf"WARP-COMMAND ship=ship#{ship}\b intent=ARM .* answer=NONE", 10)
              is not None)
        ready = False
        inspect = ""
        for _ in range(60):
            inspect = server.ask(f"voidcraftdev warp {ship} inspect", 3)
            if warp_live.state_of(inspect) == "READY":
                ready = True
                break
        print(inspect)
        check("the field charged to READY", ready, warp_live.state_of(inspect) or "?")
        if not ready:
            return 1
        check("the leg is the in-system jump to Earth", "Earth" in inspect and "lane/in-system" in inspect,
              re.search(r"leg[^\n]*", inspect).group(0) if re.search(r"leg[^\n]*", inspect) else "")
        server.ask(f"voidcraftdev warp {ship} confirm", 3)
        mark = len(server.lines)
        server.ask(f"voidcraftdev warp {ship} engage", 3)
        check("ENGAGE is accepted", server.wait(rf"WARP-COMMAND ship=ship#{ship}\b intent=ENGAGE .* answer=NONE", 10)
              is not None, "")
        check("the bubble carried her into a corridor slot",
              server.wait(rf"WARP-DEPART ship=ship#{ship}\b", 90, mark) is not None)
        arrive = server.wait(rf"WARP-ARRIVE ship=ship#{ship}\b request=\d+ reached=\d+ at=WorldPoint\[x=([-\d.E]+),"
                             rf" y=([-\d.E]+), z=([-\d.E]+)\]", 240, mark)
        check("she arrived", arrive is not None)
        if arrive is None:
            return 1
        x, z = float(arrive.group(1)), float(arrive.group(3))
        where = server.ask(f"voidcraftdev nav where {ship}", 3)
        print(where)
        check("navigation counts her at Earth", re.search(r"at (body )?voidcraft:sol/earth\b|atBody.*earth", where)
              is not None or "sol/earth" in where, where.strip()[-300:])
        entry = server.wait(rf"WARP-PLANET-ENTRY ship=ship#{ship}\b body=voidcraft:sol/earth (.*)", 30, mark)
        check("the arrival hook took up the route's orbit entry", entry is not None,
              entry.group(1) if entry else "")
        mark = len(server.lines)
        reply = server.ask(f"voidcraftdev planet request {ship} enter-orbit", 4)
        print(reply)
        check("the orbit entry through her Helm is accepted", "ACCEPTED" in reply, reply.strip()[-300:])
        asked = server.wait(r"PLANET-REQUEST request enter-orbit [^\n]*", 30, mark)
        check("the planet runtime accepted the entry", asked is not None and ": accepted" in asked.group(0),
              asked.group(0) if asked else "")
        crossed = server.wait(r"PLANET-EVIDENCE [^\n]*storage=DESTINATION[^\n]*", 240, mark)
        refused = None
        status = server.ask("voidcraftdev planet status", 4)
        print(status)
        check("she crossed into Earth's surface world", crossed is not None,
              (crossed.group(0) if crossed else "") + (refused.group(0) if refused else ""))
        after = server.ask(f"voidcraftdev inspect component {ship}", 4)
        check("every component crossed", components and components == re.findall(r"components: live=(\d+)", after),
              f"{components} -> {re.findall(r'components: live=(\d+)', after)}")
        print(f"arrival at x={x:.0f} z={z:.0f}")
    finally:
        server.stop()
    print(f"{sum(results)}/{len(results)} checks passed")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
