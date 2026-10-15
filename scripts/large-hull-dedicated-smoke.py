#!/usr/bin/env python3
"""Issue #494: qualify the common VS mapper on a client-free dedicated server and restart.

Requires scripts/large-hull-visibility-smoke.py --prepare first; never invokes Gradle or installs
a witness. Launches the pinned server without client classes, builds a production Strake on each
boot, and requires clean saving and shutdown. Developer-spawned ships intentionally end at shutdown
(ShipSpawnService.shutdown); this is a classloading/mapper smoke, not a persistence claim.
"""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]


def quote(value):
    return '"' + str(value).replace("\\", "\\\\").replace('"', '\\"') + '"'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=ROOT / "build/reports/large-hull-dedicated")
    parser.add_argument("--java", default=shutil.which("java"))
    args = parser.parse_args()
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    if (out / "world").exists():
        raise RuntimeError("choose a fresh --out for the two-boot check")
    launch = json.loads((ROOT / "build/large-hull-launch.json").read_text())
    entries = [entry for entry in launch["classpath"].split(os.pathsep) if not any(
        part in entry.lower().replace("\\", "/") for part in
        ("/classes/java/client", "/resources/client", "minecraft-clientonly", "-client-", "-client/"))]
    tokens = ["-Xmx4G", "-Dfabric.dli.config=" + str(ROOT / ".gradle/loom-cache/launch.cfg"),
              "-Dfabric.dli.env=server", "-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotServer",
              "-Dterminal.jline=false", "-Dterminal.ansi=false", "-Dvoidcraft.devCommands=true",
              "-cp", os.pathsep.join(entries), "net.fabricmc.devlaunchinjector.Main", "nogui"]
    argument_file = out / "launch.args"
    argument_file.write_text("\n".join(map(quote, tokens)), encoding="utf-8")
    (out / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        port = probe.getsockname()[1]
    (out / "server.properties").write_text(
        "level-name=world\nlevel-type=minecraft:flat\ngenerate-structures=false\n"
        "spawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\nview-distance=2\n"
        "simulation-distance=2\nonline-mode=false\nsync-chunk-writes=false\n"
        f"server-ip=127.0.0.1\nserver-port={port}\n", encoding="utf-8")
    report = []
    process = None

    def check(name, condition):
        line = ("PASS " if condition else "FAIL ") + name
        report.append(line)
        print(line, flush=True)
        if not condition:
            raise RuntimeError(line)

    try:
        for boot in (1, 2):
            path = out / f"boot-{boot}.log"
            with path.open("w", encoding="utf-8") as log:
                process = subprocess.Popen([args.java, "@" + str(argument_file)], cwd=out,
                                           stdin=subprocess.PIPE, stdout=log, stderr=subprocess.STDOUT,
                                           text=True, creationflags=0x08000000 if os.name == "nt" else 0)

                def wait(marker, timeout=180):
                    deadline = time.monotonic() + timeout
                    while time.monotonic() < deadline:
                        content = path.read_text(errors="replace")
                        if marker in content:
                            return content
                        if process.poll() is not None:
                            raise RuntimeError(f"server exited {process.returncode}: {content[-3000:]}")
                        time.sleep(0.5)
                    raise RuntimeError("timeout waiting for " + marker)

                def command(value):
                    process.stdin.write(value + "\n")
                    process.stdin.flush()

                wait("For help, type")
                check(f"boot {boot} client-free server starts", True)
                command("voidcraftdev ship spawn strake 0 -60 0")
                content = wait("spawned as ship#", 300)
                ship = re.search(r"USS Strake spawned as ship#(\d+)", content)
                check(f"boot {boot} production Strake built", ship is not None)
                ship_id = ship.group(1)
                command("voidcraftdev ship list")
                content = wait("ship#" + ship_id)
                command("save-all flush")
                wait("Saved the game")
                command("stop")
                process.wait(timeout=90)
                contents = path.read_text(errors="replace")
                shutdown = contents.rpartition("Stopping server")[2]
                check(f"boot {boot} saves and shuts down cleanly", process.returncode == 0
                      and "All dimensions are saved" in shutdown and not any(marker in contents for marker in (
                          "Mixin apply failed", "Exception in server tick loop", "Encountered an unexpected exception",
                          "Failed to start the minecraft server", "NoClassDefFoundError", "Couldn't save chunk"))
                      and not list((out / "crash-reports").glob("*.txt")))
    except Exception as failure:
        report.append("FAIL " + str(failure))
        print(report[-1], flush=True)
    finally:
        if process is not None and process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=30)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
        (out / "report.txt").write_text("\n".join(report) + "\n", encoding="utf-8")
    return int(any(line.startswith("FAIL ") for line in report))


if __name__ == "__main__":
    raise SystemExit(main())
