#!/usr/bin/env python3
"""Issue #43 phase 0: does one same-dimension native move carry a large hull 5,000 km intact?

Boots a dedicated server with the developer flag, spawns each hull named on the command line in
``voidcraft:space`` near Sol, reads her census, sends her 5,000 km to Alpha Centauri's sector with
``/voidcraftdev ship jump <id> x y z`` (the fenced, qualified native route a transfer uses, here
within one dimension), reads her census again and times the move from the adapter's own
``dev relocation ... elapsedNanos`` line. Prints one PASS/FAIL line a hull.

Usage: python3 verification/issue-43-warp/phase0/same_dimension_move.py [endeavour strake ...]
Run nothing else under Gradle meanwhile.
"""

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
LOG = ROOT / "build" / "reports" / "runtime" / "warp-phase0.log"
HULLS = sys.argv[1:] or ["endeavour", "strake"]
# Sol's system root is at the dimension origin; Alpha Centauri is anchored in sector (5, 0, -5).
START = (0, 64, 40_000)
FAR = (5_000_000, 64, -5_000_000)


def free_port():
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


def main():
    RUN.mkdir(exist_ok=True)
    LOG.parent.mkdir(parents=True, exist_ok=True)
    (RUN / "eula.txt").write_text("eula=true\n")
    world = "voidcraft-warp-phase0"
    subprocess.run(["rm", "-rf", str(RUN / world)], check=True)
    (RUN / "server.properties").write_text(
        f"level-name={world}\nlevel-type=minecraft\\:flat\ngenerate-structures=false\nspawn-npcs=false\n"
        "spawn-animals=false\nspawn-monsters=false\nview-distance=4\nsimulation-distance=4\nmax-players=1\n"
        f"online-mode=false\nsync-chunk-writes=false\nenable-status=false\nserver-ip=127.0.0.1\n"
        f"server-port={free_port()}\n")
    proc = subprocess.Popen(
        ["./gradlew", "runServer", "--no-daemon", "--offline", "--console=plain", "-Dvoidcraft.devCommands=true",
         "-Dvoidcraft.environment=off"],  # The test site is 40 km from Sol (ADR-0180).
        cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
    lines = []
    fresh = queue.Queue()
    log = LOG.open("w")

    def pump():
        for line in proc.stdout:
            log.write(line)
            log.flush()
            lines.append(line)
            fresh.put(line)

    threading.Thread(target=pump, daemon=True).start()

    def wait(pattern, timeout):
        rx = re.compile(pattern)
        deadline = time.time() + timeout
        for line in list(lines):
            if rx.search(line):
                return rx.search(line)
        while time.time() < deadline:
            try:
                line = fresh.get(timeout=1)
            except queue.Empty:
                continue
            m = rx.search(line)
            if m:
                return m
        return None

    def send(cmd):
        proc.stdin.write(cmd + "\n")
        proc.stdin.flush()

    def since(mark):
        return "".join(lines[mark:])

    results = []
    try:
        if not wait(r"For help, type", 900):
            print("FAIL server did not start")
            return 1
        for number, hull in enumerate(HULLS, start=1):
            x, y, z = START[0] + number * 600, START[1], START[2]
            send(f"execute in voidcraft:space run voidcraftdev ship spawn {hull} {x} {y} {z}")
            # A spawn is a scenario-style build; wait until the spawn service reports her standing.
            time.sleep(5)
            built = None
            deadline = time.time() + 900
            while time.time() < deadline:
                mark = len(lines)
                send("voidcraftdev ship spawned")
                time.sleep(4)
                text = since(mark)
                m = re.search(rf"(?m)\b{number}\s+\S[^\n]*?ship#(\d+)\s+built\s*$", text)
                if m:
                    built = int(m.group(1))
                    break
            if built is None:
                print(f"FAIL {hull}: no built ship reported\n{since(max(0, len(lines) - 40))}")
                results.append(False)
                continue
            mark = len(lines)
            send(f"voidcraftdev inspect component {built}")
            send(f"voidcraftdev inspect flight {built}")
            time.sleep(4)
            before = since(mark)
            far = (FAR[0] + number * 2000, FAR[1], FAR[2])
            mark = len(lines)
            send(f"voidcraftdev ship jump {built} {far[0]} {far[1]} {far[2]}")
            moved = wait(rf"dev relocation ship=\S*?#?{built} from=\S+ to=\S+ anchor=.* elapsedNanos=(\d+)", 120)
            resumed = wait(rf"dev relocation ship=\S*?#?{built} resumed", 240)
            time.sleep(8)
            mark2 = len(lines)
            send(f"voidcraftdev ship list")
            send(f"voidcraftdev inspect component {built}")
            send(f"voidcraftdev inspect flight {built}")
            time.sleep(5)
            after = since(mark2)
            window = since(mark)
            counts_before = re.findall(r"components: live=(\d+)", before)
            counts_after = re.findall(r"components: live=(\d+)", after)
            pose_after = re.search(r"pose: at \(([-\d.]+), ([-\d.]+), ([-\d.]+)\)", after)
            arrived = bool(pose_after) and abs(float(pose_after.group(1)) - far[0]) < 64 \
                and abs(float(pose_after.group(3)) - far[2]) < 64
            stalls = re.findall(r"Can't keep up! Is the server overloaded\? Running (\d+)ms", window)
            active = re.search(rf"ship#{built}\b", after) is not None
            ok = bool(moved and resumed and arrived and active and counts_before and counts_before == counts_after)
            ms = int(moved.group(1)) / 1e6 if moved else float("nan")
            print(f"{'PASS' if ok else 'FAIL'} {hull}: ship#{built} moved 7,071 km within voidcraft:space in one"
                  f" fenced native call of {ms:.1f} ms; resumed={bool(resumed)}; arrived={arrived}"
                  f" ({pose_after.group(0) if pose_after else None}); listed={active};"
                  f" components before={counts_before} after={counts_after}; stalls={stalls}", flush=True)
            if not ok:
                print(window[-4000:], flush=True)
            send(f"voidcraftdev ship despawn {number}")
            time.sleep(15)
            results.append(ok)
        send("stop")
        proc.wait(timeout=300)
    finally:
        if proc.poll() is None:
            proc.kill()
        log.close()
    return 0 if results and all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
