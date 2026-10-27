#!/usr/bin/env python3
"""Issue #316's live check: seats, boarding, kits and their return, on a production dedicated server.

A dedicated server with no developer flag and two real, non-operator clients, each on an Xvfb display of its own.
Every assertion is decided from the server's own output (its log, `data get entity`, and files in the world):

- `/vcmatch start` at the console puts each client at their own console of their own ship (within 2 m of it),
  in Adventure, and there issues their seat's kit in place of their own items, which are stored on the server;
- a real `Q` press does not drop a kit item, and a death spills no kit item and the respawn is issued it again;
- a client typing `/crew role captain` (no operator rights) is moved to the Captain's console;
- `/vcmatch abort` gives each back their game mode, their own items with no kit item, and their place, and deletes
  the stored inventory; a real `Q` press then drops their own item as it always did (the control).

Run after `./gradlew build` with no other Gradle process using its outputs; the pinned runClient classpath must
exist (`./gradlew generateDLIConfig` or any earlier `runClient` prepares it). Needs Xvfb and xdotool.
"""
import argparse
import math
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import time


ROOT = Path(__file__).resolve().parents[1]


def quote_java(value):
    return '"' + str(value).replace("\\", "\\\\").replace('"', '\\"') + '"'


def text(path):
    return path.read_text(encoding="utf-8", errors="replace") if path.exists() else ""


def wait(log, pattern, process, timeout=180, after=0):
    """Waits for a regex in a log, past `after` characters; returns the match."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        found = re.search(pattern, text(log)[after:])
        if found:
            return found
        if process.poll() is not None:
            raise RuntimeError(f"{log.name} exited {process.returncode} before {pattern}:\n{text(log)[-5000:]}")
        time.sleep(0.25)
    raise RuntimeError(f"{log.name} timed out before {pattern}:\n{text(log)[-5000:]}")


def free_display(start):
    for number in range(start, start + 40):
        if not Path(f"/tmp/.X{number}-lock").exists() and not Path(f"/tmp/.X11-unix/X{number}").exists():
            return number
    raise RuntimeError("no free X display")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=ROOT / "build/reports/match-crew-live")
    parser.add_argument("--java", default=shutil.which("java"))
    args = parser.parse_args()
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    report = []
    processes = []
    streams = []

    def check(name, success, detail=""):
        line = (("PASS " if success else "FAIL ") + name + (": " + detail if detail else "")).rstrip()
        print(line, flush=True)
        report.append(line)
        if not success:
            raise RuntimeError(line)

    try:
        version = subprocess.run([args.java, "-version"], capture_output=True, text=True).stderr
        check("Java 17 runtime", 'version "17.' in version, version.splitlines()[0])
        arg_file = ROOT / "build/loom-cache/argFiles/runClient"
        lines = arg_file.read_text().splitlines()
        classpath = lines[lines.index("-classpath") + 1].strip('"')
        entries = classpath.split(os.pathsep)
        check("pinned Loom launch classpath exists", all(Path(entry).exists() for entry in entries))

        displays = []
        for _ in range(2):
            number = free_display(91 + 3 * len(displays))
            xvfb = subprocess.Popen(["Xvfb", f":{number}", "-screen", "0", "960x540x24", "-nolisten", "tcp"],
                                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            processes.append(xvfb)
            displays.append(f":{number}")
            time.sleep(1)

        def launch(name, side, game_args=(), display=None):
            directory = out / name
            directory.mkdir(exist_ok=True)
            (directory / "options.txt").write_text("guiScale:2\nonboardAccessibility:false\nrenderDistance:2\n"
                                                "simulationDistance:5\nmaxFps:30\npauseOnLostFocus:false\n"
                                                "tutorialStep:none\nskipMultiplayerWarning:true\n")
            cp = entries
            if side == "server":
                cp = [entry for entry in entries if not any(part in entry.lower().replace("\\", "/")
                      for part in ("/classes/java/client", "/resources/client", "minecraft-clientonly",
                                   "-client-", "-client/"))]
            tokens = ["-Xmx3G", "-Dfabric.dli.config=" + str(ROOT / ".gradle/loom-cache/launch.cfg"),
                      "-Dfabric.dli.env=" + side,
                      "-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.Knot"
                      + ("Client" if side == "client" else "Server"),
                      "-Dterminal.jline=false", "-Dterminal.ansi=false",
                      "-cp", os.pathsep.join(cp), "net.fabricmc.devlaunchinjector.Main", *game_args]
            if side == "client":
                tokens += ["--gameDir", str(directory)]
            command = directory / "launch.args"
            command.write_text("\n".join(quote_java(token) for token in tokens), encoding="utf-8")
            log = out / (name + ".log")
            stream = log.open("w", encoding="utf-8")
            streams.append(stream)
            environment = dict(os.environ)
            environment.pop("JAVA_TOOL_OPTIONS", None)
            environment.pop("JDK_JAVA_OPTIONS", None)
            if display:
                environment["DISPLAY"] = display
            process = subprocess.Popen([args.java, "@" + str(command)], cwd=directory, env=environment,
                                       stdin=subprocess.PIPE, stdout=stream, stderr=subprocess.STDOUT, text=True)
            processes.append(process)
            return process, log, directory

        server_dir = out / "server"
        if server_dir.exists():
            shutil.rmtree(server_dir)
        server_dir.mkdir()
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        (server_dir / "eula.txt").write_text("eula=true\n")
        (server_dir / "server.properties").write_text(
            "level-name=match-crew-world\nlevel-type=minecraft:flat\ngenerate-structures=false\n"
            "spawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\nview-distance=4\n"
            "simulation-distance=4\nmax-players=4\nonline-mode=false\nsync-chunk-writes=false\n"
            f"spawn-protection=0\nmax-tick-time=-1\nserver-ip=127.0.0.1\nserver-port={port}\n")
        server, server_log, _ = launch("server", "server", ["nogui"])
        wait(server_log, "For help, type", server, 300)

        def console(*commands):
            for line in commands:
                server.stdin.write(line + "\n")
            server.stdin.flush()

        console("voidcraftdev scenario list", "gamerule doImmediateRespawn true", "gamerule keepInventory false",
                "vcmatch status")
        wait(server_log, r"Match: IDLE", server)
        check("production server has no developer suite",
              "Unknown or incomplete command" in text(server_log) or "Incorrect argument" in text(server_log))
        wait(server_log, r"match arena ready", server, 240)

        names = ("CrewA", "CrewB")
        clients = {}
        for name, display in zip(names, displays):
            clients[name] = launch("client-" + name, "client", ["--username", name, "--width", "854", "--height",
                                                                 "480", "--quickPlayMultiplayer",
                                                                 f"127.0.0.1:{port}"], display)
            clients[name] = clients[name] + (display,)
        for name in names:
            wait(server_log, re.escape(name) + r" joined the game", server, 300)
        time.sleep(8)

        def entity(name, path):
            mark = len(text(server_log))
            console(f"data get entity {name} {path}")
            return wait(server_log, re.escape(name) + r" has the following entity data: (.*)", server, 30,
                        mark).group(1)

        def position(name):
            values = re.findall(r"(-?[0-9.E]+)d", entity(name, "Pos"))
            return tuple(float(value) for value in values[:3])

        def inventory(name):
            return entity(name, "Inventory")

        def uuid_of(name):
            ints = [int(value) for value in re.findall(r"-?\d+", entity(name, "UUID"))]
            raw = "".join(f"{value & 0xffffffff:08x}" for value in ints)
            return f"{raw[0:8]}-{raw[8:12]}-{raw[12:16]}-{raw[16:20]}-{raw[20:32]}"

        def say(marker, condition):
            mark = len(text(server_log))
            console(f"execute {condition} run say {marker}")
            # A slow server can take seconds to answer; a condition that is false prints nothing at all.
            deadline = time.monotonic() + 10
            while time.monotonic() < deadline:
                if marker in text(server_log)[mark:]:
                    return True
                time.sleep(0.25)
            return False

        probes = [0]

        def ready(name):
            """Waits until the client takes keys: a chat line it types reaches the server (not on a loading screen)."""
            deadline = time.monotonic() + 120
            while time.monotonic() < deadline:
                probes[0] += 1
                marker = f"ready-probe-{probes[0]}"
                mark = len(text(server_log))
                typed(name, marker)
                end = time.monotonic() + 6
                while time.monotonic() < end:
                    if f"<{name}> {marker}" in text(server_log)[mark:]:
                        return
                    time.sleep(0.25)
                # Close whatever the keys opened, and try again once the client has settled.
                press_raw(name, "Escape")
                time.sleep(3)
            check(name + " takes keyboard input", False, "no chat probe reached the server in 120 s")

        def press(name, *keys):
            ready(name)
            press_raw(name, *keys)

        def press_raw(name, *keys):
            display = clients[name][3]
            environment = dict(os.environ, DISPLAY=display)
            window = subprocess.run(["xdotool", "search", "--onlyvisible", "--name", "Minecraft"],
                                    env=environment, capture_output=True, text=True).stdout.split()
            check(name + "'s client window found", bool(window), display)
            # The same delivery the chat probe just proved the client takes.
            subprocess.run(["xdotool", "windowfocus", "--sync", window[0]], env=environment)
            time.sleep(0.5)
            for key in keys:
                subprocess.run(["xdotool", "key", "--window", window[0], key], env=environment)
                time.sleep(0.4)

        def typed(name, line):
            display = clients[name][3]
            environment = dict(os.environ, DISPLAY=display)
            window = subprocess.run(["xdotool", "search", "--onlyvisible", "--name", "Minecraft"],
                                    env=environment, capture_output=True, text=True).stdout.split()
            subprocess.run(["xdotool", "windowfocus", "--sync", window[0]], env=environment)
            subprocess.run(["xdotool", "key", "--window", window[0], "t"], env=environment)
            time.sleep(1)
            subprocess.run(["xdotool", "type", "--window", window[0], "--delay", "60", line], env=environment)
            time.sleep(0.5)
            subprocess.run(["xdotool", "key", "--window", window[0], "Return"], env=environment)

        ids = {name: uuid_of(name) for name in names}
        console("gamemode survival CrewA", "gamemode survival CrewB", "give CrewA minecraft:diamond 5",
                "give CrewB minecraft:bread 3")
        time.sleep(2)
        before = {name: position(name) for name in names}
        ops = server_dir / "ops.json"
        check("players are not operators", not ops.exists() or ops.read_text().strip() in ("", "[]"))
        check("CrewA carries their own diamonds before the match", "minecraft:diamond" in inventory("CrewA"))
        # The control first: the key press this script uses really drops an ordinary item, so a kit item that does
        # not drop later is the guard's doing and not a key that never arrived.
        console("kill @e[type=minecraft:item]")
        time.sleep(1)
        press("CrewA", "1", "q")
        dropped = say("ITEM_ENTITY_BEFORE", "if entity @e[type=minecraft:item]")
        check("control: a real Q press drops an ordinary item", dropped,
              "" if dropped else "CrewA holds " + inventory("CrewA")[:200] + "; selected "
              + entity("CrewA", "SelectedItemSlot"))
        console("kill @e[type=minecraft:item]")
        time.sleep(1)

        mark = len(text(server_log))
        console("vcmatch start 1 300")
        wait(server_log, r"IDLE -> STAGING", server, 60, mark)
        boarded = {}
        for name in names:
            found = wait(server_log, re.escape(ids[name]) + r" boarded (.+?) at her (\w[\w ]*?) console: feet "
                         r"(-?[\d.]+) (-?[\d.]+) (-?[\d.]+), console (-?[\d.]+) (-?[\d.]+) (-?[\d.]+)", server, 900,
                         mark)
            boarded[name] = found
        check("kit issued aboard: CrewA's stored inventory is on disk",
              wait_file(server_dir / "match-crew-world/voidcraft/match/held-inventories" / (ids["CrewA"] + ".dat"),
                        30))
        ships = {boarded[name].group(1) for name in names}
        check("the two clients crew two different ships", len(ships) == 2, str(ships))
        time.sleep(3)
        for name in names:
            found = boarded[name]
            console_at = tuple(float(found.group(i)) for i in (6, 7, 8))
            at = position(name)
            gap = math.dist(at, console_at)
            check(f"{name} stands within 2 m of {found.group(1)}'s {found.group(2)} console", gap <= 2.0,
                  f"{gap:.2f} m (player {at}, console {console_at})")
            check(f"{name} is in Adventure", entity(name, "playerGameType").strip() == "2")
            held = inventory(name)
            check(f"{name} holds the kit and none of their own items",
                  "voidcraft:conduit_splicer" in held and "VoidcraftMatchItem" in held
                  and "minecraft:diamond" not in held and "minecraft:bread" not in held, held[:300])

        # A real Q press does not drop a kit item.
        console("kill @e[type=minecraft:item]")
        press("CrewA", "1", "q", "q")
        check("a real Q press dropped no kit item", say("NO_ITEM_ENTITY_A", "unless entity @e[type=minecraft:item]"))
        check("the kit item is still in CrewA's hand", "voidcraft:conduit_splicer" in inventory("CrewA"))

        wait(server_log, r"COUNTDOWN -> LIVE", server, 120, mark)
        # A death spills no kit item, and the respawn is issued the kit again.
        console("kill CrewB")
        time.sleep(3)
        check("a death spilled no kit item", say("NO_ITEM_ENTITY_B", "unless entity @e[type=minecraft:item]"))
        check("CrewB's respawn holds the kit again", "voidcraft:conduit_splicer" in inventory("CrewB"))

        # A non-operator client asks for another seat with the command every player has.
        swap_mark = len(text(server_log))
        typed("CrewA", "/crew role captain")
        wait(server_log, re.escape(ids["CrewA"]) + r" moved from \w+ to Captain", server, 30, swap_mark)
        captain = wait(server_log, re.escape(ids["CrewA"]) + r" boarded (.+?) at her Captain console: feet "
                       r"(-?[\d.]+) (-?[\d.]+) (-?[\d.]+), console (-?[\d.]+) (-?[\d.]+) (-?[\d.]+)", server, 30,
                       swap_mark)
        time.sleep(2)
        gap = math.dist(position("CrewA"), tuple(float(captain.group(i)) for i in (5, 6, 7)))
        check("/crew role captain moved CrewA to the Captain's console", gap <= 2.0, f"{gap:.2f} m")

        reset_mark = len(text(server_log))
        console("vcmatch abort")
        wait(server_log, r"RESETTING -> IDLE", server, 300, reset_mark)
        time.sleep(2)
        for name, own in (("CrewA", "minecraft:diamond"), ("CrewB", "minecraft:bread")):
            check(f"{name} is back in Survival", entity(name, "playerGameType").strip() == "0")
            held = inventory(name)
            check(f"{name} has their own items back and no kit item",
                  own in held and "VoidcraftMatchItem" not in held and "voidcraft:" not in held, held[:300])
            gap = math.dist(position(name), before[name])
            check(f"{name} is back where they stood", gap <= 2.0, f"{gap:.2f} m")
            check(f"{name}'s stored inventory is deleted", not (server_dir / "match-crew-world/voidcraft/match"
                                                                 / "held-inventories" / (ids[name] + ".dat")).exists())
        problems = re.findall(r"reset left .*", text(server_log)[reset_mark:])
        check("the reset left nothing", not problems, str(problems))

        # The control: the same key press drops an ordinary item outside the match.
        console("kill @e[type=minecraft:item]")
        time.sleep(1)
        press("CrewA", "1", "q")
        check("control: the same Q press drops an ordinary item", say("ITEM_ENTITY_DROPPED",
                                                                      "if entity @e[type=minecraft:item]"))
        console("stop")
        server.wait(timeout=120)
        check("dedicated server exits cleanly", server.returncode == 0)
    except Exception as failure:
        report.append("FAIL " + str(failure)[:4000])
        print(report[-1], flush=True)
    finally:
        for process in reversed(processes):
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    process.kill()
        for stream in streams:
            stream.close()
        (out / "report.txt").write_text("\n".join(report) + "\n", encoding="utf-8")
    return 1 if any(line.startswith("FAIL ") for line in report) else 0


def wait_file(path, timeout):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if path.exists():
            return True
        time.sleep(0.25)
    return False


if __name__ == "__main__":
    sys.exit(main())
