#!/usr/bin/env python3
"""Issue #43's first live warp: a dedicated server, the real Endeavour, Sol to Alpha Centauri.

Boots a dedicated server with the developer flag and config/voidcraft-warp.properties set to a fast transit, spawns the
named hull in voidcraft:space near Sol, and then, every order going through the ship's own stations from a server
seat (/voidcraftdev warp ...):

  1. refusals: ENGAGE with nothing armed, ARM with no route;
  2. confirms a route to voidcraft:centauri, ARMs, and watches the field charge to READY;
  3. ENGAGE before CONFIRM is refused NOT_CONFIRMED; CONFIRM (Engineering); ENGAGE;
  4. watches ENGAGING -> TRANSIT (the corridor move) -> ARRIVING -> COOLDOWN from the server's own WARP- lines;
  5. checks her pose: near Alpha Centauri's root, short by the standoff, and moving down the lane;
  6. checks every component is still there, and the journal is clear.

Prints PASS/FAIL per check; exits non-zero on any FAIL. Run nothing else under Gradle meanwhile.

Usage: python3 verification/issue-43-warp/live/warp_live.py [hull]
"""

import math
import pathlib
import queue
import re
import socket
import subprocess
import sys
import threading
import time

ROOT = pathlib.Path(__file__).resolve().parents[3]
RUN = ROOT / "run"
LOG = ROOT / "build" / "reports" / "runtime" / "warp-live.log"
HULL = sys.argv[1] if len(sys.argv) > 1 else "endeavour"
START = (600, 64, 40_000)
# Alpha Centauri's root: sector (5, 0, -5), its centre.
CENTAURI = (5_000_000.0, -5_000_000.0)
STANDOFF = 120_000.0


class Server:
    def __init__(self):
        self.lines = []
        self.fresh = queue.Queue()

    def boot(self, world, extra=()):
        RUN.mkdir(exist_ok=True)
        (RUN / "config").mkdir(exist_ok=True)
        LOG.parent.mkdir(parents=True, exist_ok=True)
        (RUN / "eula.txt").write_text("eula=true\n")
        (RUN / "config" / "voidcraft-warp.properties").write_text(
            "enabled=true\nseconds_per_light_year=2\narrival_standoff_metres=120000\narrival_speed=120\n")
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        (RUN / "server.properties").write_text(
            f"level-name={world}\nlevel-type=minecraft\\:flat\ngenerate-structures=false\nspawn-npcs=false\n"
            "spawn-animals=false\nspawn-monsters=false\nview-distance=4\nsimulation-distance=4\nmax-players=2\n"
            f"online-mode=false\nsync-chunk-writes=false\nenable-status=false\nserver-ip=127.0.0.1\n"
            f"server-port={port}\n")
        self.log = LOG.open("a")
        self.proc = subprocess.Popen(
            ["./gradlew", "runServer", "--no-daemon", "--offline", "--console=plain",
             "-Dvoidcraft.devCommands=true",
             "-Dvoidcraft.environment=off",  # Sol is 40 km off and burns hull and crew (ADR-0180)
             *extra],
            cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
        threading.Thread(target=self._pump, daemon=True).start()
        return self.wait(r"For help, type", 900)

    def _pump(self):
        for line in self.proc.stdout:
            self.log.write(line)
            self.log.flush()
            self.lines.append(line)
            self.fresh.put(line)

    def wait(self, pattern, timeout, since=0):
        rx = re.compile(pattern)
        for line in self.lines[since:]:
            m = rx.search(line)
            if m:
                return m
        deadline = time.time() + timeout
        while time.time() < deadline:
            try:
                line = self.fresh.get(timeout=1)
            except queue.Empty:
                continue
            m = rx.search(line)
            if m:
                return m
        return None

    def send(self, cmd):
        self.proc.stdin.write(cmd + "\n")
        self.proc.stdin.flush()

    def ask(self, cmd, settle=3.0):
        mark = len(self.lines)
        self.send(cmd)
        time.sleep(settle)
        return "".join(self.lines[mark:])

    def stop(self):
        try:
            self.send("stop")
            self.proc.wait(timeout=300)
        finally:
            if self.proc.poll() is None:
                self.proc.kill()
            self.log.close()


results = []


def check(name, ok, detail=""):
    results.append(ok)
    print(f"{'PASS' if ok else 'FAIL'} {name}" + (f": {detail}" if detail else ""), flush=True)


def state_of(text):
    m = re.search(r"warp ship#\d+: (\w+) since", text)
    return m.group(1) if m else None


def main():
    LOG.unlink(missing_ok=True)
    server = Server()
    subprocess.run(["rm", "-rf", str(RUN / "voidcraft-warp-live")], check=True)
    if not server.boot("voidcraft-warp-live"):
        print("FAIL server did not start")
        return 1
    try:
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

        server.ask(f"voidcraftdev warp {ship} engage", 3)
        check("ENGAGE with nothing armed is refused NO_ROUTE",
              server.wait(rf"WARP-COMMAND ship=ship#{ship}\b intent=ENGAGE .* answer=NO_ROUTE", 10) is not None)
        server.ask(f"voidcraftdev warp {ship} arm", 3)
        check("ARM with no route is refused NO_ROUTE",
              server.wait(rf"WARP-COMMAND ship=ship#{ship}\b intent=ARM .* answer=NO_ROUTE", 10) is not None)

        text = server.ask(f"voidcraftdev nav plan {ship} confirm voidcraft:centauri fastest", 4)
        check("a route to Alpha Centauri was confirmed", "confirmed" in text and "warp=REQUIRED" in text, text.strip()[-300:])
        server.ask(f"voidcraftdev warp {ship} arm", 3)
        check("ARM is accepted", server.wait(rf"WARP-COMMAND ship=ship#{ship}\b intent=ARM .* answer=NONE", 10)
              is not None)
        inspect = server.ask(f"voidcraftdev warp {ship} inspect", 3)
        print(inspect)
        check("the drive validated and is charging", state_of(inspect) in ("CHARGING", "READY"), state_of(inspect))

        ready = False
        charge_started = time.time()
        for _ in range(60):
            inspect = server.ask(f"voidcraftdev warp {ship} inspect", 3)
            if state_of(inspect) == "READY":
                ready = True
                break
        print(inspect)
        check("the field charged to READY from the coils' own power", ready,
              f"after {time.time() - charge_started:.0f} s; " + (state_of(inspect) or "?"))
        if not ready:
            return 1
        served = re.search(r"served (\d+) W", inspect)
        check("the coils were served real watts", served is not None and int(served.group(1)) > 0,
              served.group(0) if served else "")

        server.ask(f"voidcraftdev warp {ship} engage", 3)
        check("ENGAGE before Engineering confirms is refused NOT_CONFIRMED",
              server.wait(rf"WARP-COMMAND ship=ship#{ship}\b intent=ENGAGE .* answer=NOT_CONFIRMED", 10) is not None)
        server.ask(f"voidcraftdev warp {ship} confirm", 3)
        check("Engineering's CONFIRM is accepted",
              server.wait(rf"WARP-COMMAND ship=ship#{ship}\b intent=CONFIRM actor=ENGINEERING .* answer=NONE", 10)
              is not None)
        mark = len(server.lines)
        server.ask(f"voidcraftdev warp {ship} engage", 3)
        check("ENGAGE is accepted", server.wait(rf"WARP-COMMAND ship=ship#{ship}\b intent=ENGAGE .* answer=NONE", 10)
              is not None)
        check("spin-up held her and took the bubble's roster",
              server.wait(rf"WARP-ENGAGE ship=ship#{ship}\b", 10, mark) is not None)
        depart = server.wait(rf"WARP-DEPART ship=ship#{ship}\b request=\d+ slot=(\d+)", 60, mark)
        check("the bubble carried her into a corridor slot", depart is not None)
        inspect = server.ask(f"voidcraftdev warp {ship} inspect", 2)
        print(inspect)
        check("she is in transit", state_of(inspect) == "TRANSIT", state_of(inspect))
        arrive = server.wait(rf"WARP-ARRIVE ship=ship#{ship}\b request=\d+ reached=\d+ at=WorldPoint\[x=([-\d.E]+),"
                             rf" y=([-\d.E]+), z=([-\d.E]+)\]", 240, mark)
        check("she arrived", arrive is not None)
        if arrive:
            x, z = float(arrive.group(1)), float(arrive.group(3))
            to_star = math.hypot(x - CENTAURI[0], z - CENTAURI[1])
            check("she dropped out about the standoff short of Alpha Centauri", abs(to_star - STANDOFF) < 10_000,
                  f"{to_star / 1000:.1f} km from the star")
        time.sleep(3)
        flight = server.ask(f"voidcraftdev inspect flight {ship}", 3)
        speed = re.search(r"8 kinematicsOf: ([\d.]+) m/s", flight)
        check("she dropped out moving down the lane", speed is not None and float(speed.group(1)) > 20,
              speed.group(0) if speed else "")
        after = server.ask(f"voidcraftdev inspect component {ship}", 4)
        check("every component crossed", components and components == re.findall(r"components: live=(\d+)", after),
              f"{components} -> {re.findall(r'components: live=(\d+)', after)}")
        inspect = server.ask(f"voidcraftdev warp {ship} inspect", 2)
        print(inspect)
        check("the drive is cooling down and the journal is clear",
              state_of(inspect) in ("COOLDOWN", "IDLE") and "journal: NONE" in inspect, state_of(inspect))
        spent = re.search(r"spent (\d+) watt-ticks", inspect)
        check("the field was spent once", spent is not None and int(spent.group(1)) > 0,
              spent.group(0) if spent else "")
    finally:
        server.stop()
    print(f"{sum(results)}/{len(results)} checks passed")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
