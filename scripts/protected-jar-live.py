#!/usr/bin/env python3
"""Issue #702 stage 3: the protected jar, run the way players and operators run a jar.

Nothing here uses `./gradlew runServer` or `runClient`, which run this checkout's development classes. Servers
are packaged by scripts/package-dedicated-server.sh with exactly the jar named (Fabric's server launcher, the
pinned Fabric API and Valkyrien Skies, `java -jar`). Clients are Loom's production client run
(`./gradlew runProductionClient`: the real game jar, Knot and intermediary mappings, a mods directory of exactly
the jars given) under Xvfb. Every phase runs the unprotected jar of the same build too, so a difference that only
obfuscation could cause is visible beside the same run without it.

Usage:
    python3 scripts/protected-jar-live.py [--phases server,multiplayer,renderers,persistence,decompile,perf]

Phases (default: all):
  server       packaged dedicated server, developer commands on, both jars: a fixture plate assembled and fitted,
               power, reactor, shield, propulsion and flight inspected, flown forward, hit on its shield
  multiplayer  three pairings (protected server + protected client, unprotected server + protected client,
               unprotected server + unprotected client): the client joins, is made an operator, and the console
               runs `scenario dogfight` as that player to its outcome; then Mixin's exported classes of every
               process are compared (the same Voidcraft mixins applied to the same targets)
  renderers    the protected client with Sodium, and with Sodium and Iris (shaders off), joining the protected
               server and seeing a ship spawned beside it
  persistence  verification/protected-jar/CrewFixtureCheck.java on the V1, V2 and V3 crew fixtures, then
               `./gradlew retraceProtected` on the protected stack trace it wrote, compared with the plain one
  decompile    Vineflower (the version Loom pins) on the protected jar: what a reader of it sees
  perf         the USS Tempest spawned on a packaged server of each jar; `space stats` whole-tick percentiles

Inputs: build/libs/<name>-protected.jar, build/libs/<name>.jar and build/obfuscation/mapping.txt from one
`./gradlew verifyProtectedJar`. Sodium 0.5.13 and Iris 1.7.6 for 1.20.1 are downloaded from Modrinth and checked
against the SHA-512 pinned below. Evidence: build/reports/protected-jar/. Exit status 0 only when every
assertion of every phase run passes. Run nothing else under Gradle meanwhile.
"""

import argparse
import hashlib
import json
import os
import re
import shutil
import signal
import socket
import subprocess
import sys
import threading
import time
import urllib.request
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
REPORTS = os.path.join(ROOT, "build", "reports", "protected-jar")
WORK = os.path.join(ROOT, "build", "protected-live")
JAVA = os.path.join(os.environ.get("JAVA_HOME", "/usr"), "bin", "java")
PLAYER = "Prober"

# Sodium 0.5.x still has the me.jellysquid package VsShipHide reflects into; Iris 1.7.6 requires Sodium. SHA-512
# pinned from Modrinth's version metadata (api.modrinth.com/v2/version/<id>) on 2026-11-15, and equal to the bytes
# downloaded that day.
RENDERER_MODS = {
    "sodium-fabric-0.5.13+mc1.20.1.jar": (
        "https://cdn.modrinth.com/data/AANobbMI/versions/OihdIimA/sodium-fabric-0.5.13%2Bmc1.20.1.jar",
        "81c64f9c2d3402dfa43ee54d8f5a054f5243bfb08984e3addcab9fe885073c79"
        "c43c1c8c41e8f30b625d26a656f82a8e5f370bbbbf222ff1c08f4b324edb7ea4"),
    "iris-1.7.6+mc1.20.1.jar": (
        "https://cdn.modrinth.com/data/YL57xq9U/versions/s5eFLITc/iris-1.7.6%2Bmc1.20.1.jar",
        "f1337b0441c31269bd3bfcb28647d521326a83e73128c1ac8d065615f8a5a4ca"
        "1e8c96a468b356584236ece5b164ec8d8a52b1878064f4e391ecf4f32885e301"),
}


# ------------------------------------------------------------------ reports

class Report:
    def __init__(self, name):
        self.name = name
        self.lines = []
        self.failed = 0

    def check(self, ok, what, detail=""):
        line = "%s %s%s" % ("PASS" if ok else "FAIL", what, (": " + detail) if detail else "")
        print("  " + line, flush=True)
        self.lines.append(line)
        if not ok:
            self.failed += 1
        return ok

    def note(self, text):
        print("  NOTE " + text, flush=True)
        self.lines.append("NOTE " + text)

    def write(self):
        os.makedirs(REPORTS, exist_ok=True)
        with open(os.path.join(REPORTS, self.name + ".txt"), "w", encoding="utf-8") as out:
            out.write("\n".join(self.lines) + "\n%s: %d failed\n" % ("FAIL" if self.failed else "PASS",
                                                                        self.failed))


def sha256(path):
    with open(path, "rb") as handle:
        return hashlib.sha256(handle.read()).hexdigest()


def free_port():
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


# ------------------------------------------------------------------ processes

class Process:
    """A process whose output is read into memory and a log file as it runs."""

    def __init__(self, label, command, cwd, log_path, stdin=False, env=None):
        self.label = label
        self.lines = []
        self.log_path = log_path
        os.makedirs(os.path.dirname(log_path), exist_ok=True)
        self.log = open(log_path, "w", encoding="utf-8", errors="replace")
        self.proc = subprocess.Popen(command, cwd=cwd, stdin=subprocess.PIPE if stdin else subprocess.DEVNULL,
                                     stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace",
                                     start_new_session=True, env=env)
        self.reader = threading.Thread(target=self._read, daemon=True)
        self.reader.start()

    def _read(self):
        for line in self.proc.stdout:
            self.lines.append(line.rstrip("\n"))
            self.log.write(line)
            self.log.flush()

    def text(self):
        return "\n".join(self.lines)

    def count(self, pattern):
        regex = re.compile(pattern)
        return sum(1 for line in list(self.lines) if regex.search(line))

    def wait_for(self, pattern, timeout, after=0):
        regex = re.compile(pattern)
        deadline = time.time() + timeout
        while time.time() < deadline:
            for line in list(self.lines)[after:]:
                match = regex.search(line)
                if match:
                    return match
            if self.proc.poll() is not None:
                time.sleep(1)
                for line in list(self.lines)[after:]:
                    match = regex.search(line)
                    if match:
                        return match
                return None
            time.sleep(1)
        return None

    def send(self, command):
        print("    > " + command, flush=True)
        try:
            self.proc.stdin.write(command + "\n")
            self.proc.stdin.flush()
        except (BrokenPipeError, OSError):
            # The server exited (a crash, the watchdog, OOM). The phase's own checks on its log report why.
            pass

    def stop(self, command=None, timeout=120):
        if command and self.proc.poll() is None:
            try:
                self.send(command)
            except (BrokenPipeError, OSError):
                pass
        try:
            self.proc.wait(timeout=timeout)
        except subprocess.TimeoutExpired:
            os.killpg(self.proc.pid, signal.SIGTERM)
            try:
                self.proc.wait(timeout=30)
            except subprocess.TimeoutExpired:
                os.killpg(self.proc.pid, signal.SIGKILL)
                self.proc.wait()
        self.reader.join(timeout=10)
        self.log.close()
        return self.proc.returncode

    def kill(self):
        if self.proc.poll() is None:
            os.killpg(self.proc.pid, signal.SIGTERM)
            try:
                self.proc.wait(timeout=60)
            except subprocess.TimeoutExpired:
                os.killpg(self.proc.pid, signal.SIGKILL)
                self.proc.wait()
        self.reader.join(timeout=10)
        self.log.close()


def package_server(jar, directory, port, dev_commands=True, watchdog=True):
    """A packaged production server of exactly this jar, on a fresh flat world."""
    env = dict(os.environ, VOIDCRAFT_JAR=jar)
    subprocess.run(["bash", "scripts/package-dedicated-server.sh", directory], cwd=ROOT, env=env, check=True,
                   stdout=subprocess.DEVNULL)
    installed = os.path.join(directory, "mods", os.path.basename(jar))
    assert sha256(installed) == sha256(jar), "the packaged mods/ jar is not the one given"
    with open(os.path.join(directory, "eula.txt"), "w") as out:
        out.write("eula=true\n")
    with open(os.path.join(directory, "server.properties"), "w") as out:
        out.write("\n".join([
            "level-name=world", "level-type=minecraft\\:flat", "generate-structures=false",
            "spawn-npcs=false", "spawn-animals=false", "spawn-monsters=false", "view-distance=6",
            "simulation-distance=6", "max-players=4", "online-mode=false", "sync-chunk-writes=false",
            "enable-status=true", "server-ip=127.0.0.1", "server-port=%d" % port, "spawn-protection=0",
            # A capital hull streams in over ticks that exceed Minecraft's 60 s watchdog on this host; the
            # reference capital-measurement scripts disable it the same way. Other phases keep it on.
            "max-tick-time=%d" % (60000 if watchdog else -1), ""]))
    os.makedirs(os.path.join(directory, "config"), exist_ok=True)
    with open(os.path.join(directory, "config", "voidcraft-server.json"), "w") as out:
        json.dump({"schema": 1, "profile": "production", "devCommands": dev_commands,
                   "protection": {"unclaimed": "open"}}, out)


def start_server(label, jar, port, export_mixins=False, heap="4G", watchdog=True):
    directory = os.path.join(WORK, "server-" + label)
    if os.path.isdir(directory):
        # Keep the downloaded game and libraries between phases: the launcher fetches them once.
        for keep in ("libraries", ".fabric", "server.jar", "versions"):
            if os.path.exists(os.path.join(directory, keep)):
                shutil.move(os.path.join(directory, keep), os.path.join(WORK, "cache-" + label + "-" + keep))
    package_server(jar, directory, port, watchdog=watchdog)
    for keep in ("libraries", ".fabric", "server.jar", "versions"):
        cached = os.path.join(WORK, "cache-" + label + "-" + keep)
        if os.path.exists(cached):
            shutil.move(cached, os.path.join(directory, keep))
    flags = ["-Xms" + heap, "-Xmx" + heap, "-Djava.awt.headless=true", "-Dvoidcraft.devCommands=true"]
    if export_mixins:
        flags.append("-Dmixin.debug.export=true")
    log = os.path.join(REPORTS, "logs", label + "-server.log")
    return Process(label + " server", [JAVA] + flags + ["-jar", "fabric-server-launch.jar", "nogui"], directory,
                   log, stdin=True), directory


DISPLAYS = {}


def display(number):
    if number not in DISPLAYS:
        DISPLAYS[number] = subprocess.Popen(["Xvfb", ":%d" % number, "-screen", "0", "1280x720x24", "-nolisten",
                                             "tcp"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        time.sleep(2)
    return ":%d" % number


def start_client(label, jar, port, display_number, extra_mods=None, export_mixins=False):
    run_dir = os.path.join(WORK, "client-" + label)
    if os.path.isdir(run_dir):
        for stale in ("mods", ".mixin.out", "crash-reports", "logs"):
            shutil.rmtree(os.path.join(run_dir, stale), ignore_errors=True)
    os.makedirs(os.path.join(run_dir, "config"), exist_ok=True)
    if extra_mods and any("iris" in name for name in os.listdir(extra_mods)):
        with open(os.path.join(run_dir, "config", "iris.properties"), "w") as out:
            out.write("enableShaders=false\nshaderPack=\n")
    with open(os.path.join(run_dir, "options.txt"), "w") as out:
        # Software rendering under Xvfb: keep the first frames cheap, and stop the tutorial covering the view.
        out.write("renderDistance:4\nsimulationDistance:5\ntutorialStep:none\nonboardAccessibility:false\n"
                  "pauseOnLostFocus:false\nsoundCategory_master:0.0\n")
    jvm = ["-Xmx3G"] + (["-Dmixin.debug.export=true"] if export_mixins else [])
    command = ["./gradlew", "runProductionClient", "--no-daemon", "--console=plain", "-q",
               "-Pvoidcraft.productionJar=" + jar, "-Pvoidcraft.productionRunDir=" + run_dir,
               "-Pvoidcraft.productionArgs=--username %s --quickPlayMultiplayer 127.0.0.1:%d" % (PLAYER, port),
               "-Pvoidcraft.productionJvmArgs=" + " ".join(jvm)]
    if extra_mods:
        command.append("-Pvoidcraft.productionExtraMods=" + extra_mods)
    env = dict(os.environ, DISPLAY=display(display_number))
    log = os.path.join(REPORTS, "logs", label + "-client.log")
    return Process(label + " client", command, ROOT, log, env=env), run_dir


def screenshot(display_number, path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    raw = subprocess.run(["ffmpeg", "-loglevel", "error", "-f", "x11grab", "-video_size", "1280x720", "-i",
                          ":%d" % display_number, "-frames:v", "1", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"],
                         capture_output=True).stdout
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "x11grab", "-video_size", "1280x720", "-i",
                    ":%d" % display_number, "-frames:v", "1", path], capture_output=True)
    if not raw:
        return 0
    colours = set()
    for offset in range(0, len(raw) - 3, 3 * 997):
        colours.add(raw[offset:offset + 3])
    return len(colours)


# ------------------------------------------------------------------ shared assertions

FAILURE_LINES = r"(Exception in (server tick loop|thread \"Render thread\")|A fatal error|Minecraft ran into a problem|" \
                r"Failed to start the minecraft server|Mixin apply failed|InvalidInjectionException|" \
                r"MixinTransformerError|NoSuchMethodError|NoSuchFieldError|AbstractMethodError|IncompatibleClassChange|" \
                r"IllegalAccessError|VerifyError|unexpected error:|unexpected failure in a devcommand executor)"
CLIENT_NET_FAILURES = r"(Error receiving packet|Failed to handle packet|DecoderException|EncoderException|" \
                      r"Kicked by|lost connection|Disconnected from|Connection lost|Internal Exception)"


def voidcraft_class_failures(process):
    return [line for line in process.lines if re.search(r"dev[./]voidcraft", line)
            and re.search(r"(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError|NoSuchFieldError|"
                          r"AbstractMethodError|IllegalAccessError)", line)]


def failure_lines(process):
    return [line for line in process.lines if re.search(FAILURE_LINES, line)]


# ------------------------------------------------------------------ mixin export

def mixin_names():
    names = []
    with open(os.path.join(ROOT, "obfuscation", "compatibility-inventory.pro"), encoding="utf-8") as inventory:
        for line in inventory:
            match = re.match(r"^-keep class (\S+) \{ \*; \}  # voidcraft\.", line)
            if match:
                names.append(match.group(1))
    return names


def exported_pairs(directory, mixins):
    """(target class, Voidcraft mixin) for every class Mixin transformed and exported in this run."""
    root = os.path.join(directory, ".mixin.out", "class")
    pairs = set()
    if not os.path.isdir(root):
        return pairs
    needles = {name: (name.encode(), name.replace(".", "/").encode()) for name in mixins}
    for base, _, files in os.walk(root):
        for each in files:
            if not each.endswith(".class"):
                continue
            path = os.path.join(base, each)
            with open(path, "rb") as handle:
                data = handle.read()
            target = os.path.relpath(path, root)[:-len(".class")].replace(os.sep, ".")
            for name, (dotted, slashed) in needles.items():
                if dotted in data or slashed in data:
                    pairs.add((target, name))
    return pairs


# ------------------------------------------------------------------ phases

def phase_server(args, report):
    """Ship systems on a packaged dedicated server, for both jars."""
    results = {}
    for label, jar in (("plain", args.plain), ("protected", args.protected)):
        port = free_port()
        server, directory = start_server("systems-" + label, jar, port)
        started = server.wait_for(r"For help, type", 900)
        report.check(started is not None, "%s: the packaged server started" % label)
        if not started:
            server.stop("stop")
            continue
        server.send("voidcraftdev ship spawnfixture 8 -60 8")
        report.check(server.wait_for(r"Voidcraft developer test ship assembled", 120) is not None,
                     "%s: a Valkyrien Skies fixture plate was assembled" % label)
        time.sleep(25)
        mark = len(server.lines)
        server.send("voidcraftdev ship list")
        listed = server.wait_for(r"active ships: ship#([0-9]+)", 60, after=mark)
        report.check(listed is not None, "%s: Voidcraft discovered the ship through the adapter lifecycle" % label)
        if not listed:
            server.stop("stop")
            continue
        ship = listed.group(1)
        server.send("voidcraftdev fixture install %s" % ship)
        report.check(server.wait_for(r"installed fixture on ", 60) is not None,
                     "%s: the fixture rig was installed on the real hull" % label)
        time.sleep(6)
        for system in ("power", "reactor", "shield", "propulsion", "flight"):
            server.send("voidcraftdev inspect %s %s" % (system, ship))
            time.sleep(3)
        # The shield is hit where the plate stands, before it flies away from that point.
        hit_mark = len(server.lines)
        server.send("voidcraftdev shield hit %s 8 -58 8 500" % ship)
        time.sleep(3)
        server.send("voidcraftdev inspect shield %s" % ship)
        time.sleep(3)
        shield_after = "\n".join(server.lines[hit_mark:])
        server.send("voidcraftdev helm %s forward" % ship)
        time.sleep(10)
        mark = len(server.lines)
        server.send("voidcraftdev inspect flight %s" % ship)
        time.sleep(4)
        server.send("voidcraftdev helm %s stop" % ship)
        time.sleep(2)
        flight = "\n".join(server.lines[mark:])
        speeds = [float(b) for _, b in re.findall(r"7 body: static=\w+ sleeping=\w+ speed (-?[0-9.]+) -> (-?[0-9.]+)",
                                                   flight)]
        code = server.stop("stop", timeout=180)
        text = server.text()
        report.check(code == 0, "%s: the server stopped cleanly (exit %s)" % (label, code))
        first_status = re.search(r"1 helm: status=(\w+)", text)
        report.note("%s: the Helm's first reported status, before any maneuver: %s" % (
            label, first_status.group(1) if first_status else "none"))
        faces = set(re.findall(r"\b(FORWARD|AFT|PORT|STARBOARD|DORSAL|VENTRAL):charge=", text))
        for description, pattern in (
                ("the fixture's power network formed and generates",
                 r"power-net#\d+:nodes=\d+:conduits=\d+:breakers=\d+:gen=[1-9]"),
                ("the reactor runs", r"power-node#\d+ mode=RUNNING"),
                ("propulsion allocated", r"propulsion: outcome=ACHIEVED"),
                ("the flight chain reported its demand", r"2 demand: requested:F="),
                ("the flight chain reported an allocation", r"3 allocation: outcome=(ACHIEVED|SATURATED)"),
                ("the physics thread applied a published frame", r"6 physics consumed: .* applied=true"),
                ("the forward maneuver took the stick", r"ok, holding forward on ship#")):
            report.check(re.search(pattern, text) is not None, "%s: %s" % (label, description))
        report.check(faces == {"FORWARD", "AFT", "PORT", "STARBOARD", "DORSAL", "VENTRAL"},
                     "%s: all six shield faces reported" % label, ", ".join(sorted(faces)))
        # Record toString names the record's class, which the protected jar renames (ShieldHitResult prints as a
        # short name there), so these read the fields, which both jars print alike.
        resolved = re.search(r"shield hit at [^:]+: \S*\[ship=ship#\d+@\d+, region=(\w+)", shield_after)
        report.check(resolved is not None, "%s: the shield system resolved the hit onto a face" % label,
                     "region " + resolved.group(1) if resolved else "no reply")
        report.check(re.search(r"lastHit=(?!none)\S*\[ship=ship#\d+@\d+, region=\w+", shield_after) is not None,
                     "%s: the shield recorded the hit as its last" % label)
        drained = [float(c) for c in re.findall(r"\b(?:FORWARD|AFT|PORT|STARBOARD|DORSAL|VENTRAL):charge=([0-9.]+)/",
                                                shield_after)]
        report.check(bool(drained) and min(drained) < 1000.0, "%s: a face's charge fell under the hit" % label,
                     "lowest face %.1f" % min(drained) if drained else "no faces read")
        report.check(bool(speeds) and max(speeds) > 1.0, "%s: the hull moved under thrust" % label,
                     "speeds after the step %s m/s" % ", ".join("%.3f" % s for s in speeds[:4]))
        report.check(not voidcraft_class_failures(server), "%s: no Voidcraft class failed to link" % label,
                     "; ".join(voidcraft_class_failures(server)[:3]))
        report.check(not failure_lines(server), "%s: no crash, mixin failure, linkage error or command error" % label,
                     "; ".join(failure_lines(server)[:3]))
        results[label] = text
    if len(results) == 2:
        def shape(text):
            out = set()
            for line in text.splitlines():
                if "[Server thread/INFO]" not in line or "voidcraft" not in line.lower() and not re.search(
                        r"^\[[0-9:]+\] \[Server thread/INFO\]: ([0-9] |ok,|installed|active)", line):
                    continue
                line = re.sub(r"^\[[0-9:]+\] ", "", line)
                line = re.sub(r"0\.1\.0\+build\.[0-9]+\.[0-9a-f]+", "<build>", line)
                out.add(re.sub(r"[+-]?[0-9]+(\.[0-9]+)?(E-?[0-9]+)?", "#", line))
            return out
        only_plain = sorted(shape(results["plain"]) - shape(results["protected"]))
        only_protected = sorted(shape(results["protected"]) - shape(results["plain"]))
        report.note("command reply shapes only the unprotected run printed: %d, only the protected run: %d"
                    % (len(only_plain), len(only_protected)))
        with open(os.path.join(REPORTS, "server-shape-diff.txt"), "w", encoding="utf-8") as out:
            out.write("# only unprotected\n" + "\n".join(only_plain) + "\n# only protected\n"
                      + "\n".join(only_protected) + "\n")


def phase_multiplayer(args, report):
    """Three pairings of server and client, each joining and fighting the dogfight scenario."""
    mixins = mixin_names()
    pairs = {}
    pairings = (("pp", args.protected, args.protected), ("up", args.plain, args.protected),
                ("uu", args.plain, args.plain))
    for name, server_jar, client_jar in pairings:
        server_kind = "protected" if server_jar == args.protected else "unprotected"
        client_kind = "protected" if client_jar == args.protected else "unprotected"
        title = "%s server + %s client" % (server_kind, client_kind)
        port = free_port()
        server, server_dir = start_server("mp-" + name, server_jar, port, export_mixins=True)
        if not report.check(server.wait_for(r"For help, type", 900) is not None, title + ": server started"):
            server.stop("stop")
            continue
        client, client_dir = start_client("mp-" + name, client_jar, port, 92, export_mixins=True)
        joined = server.wait_for(r"%s joined the game" % PLAYER, 1200)
        report.check(joined is not None, title + ": the client joined over TCP")
        report.check(client.wait_for(r"Voidcraft Prime baseline initialised on the client entry point", 60)
                     is not None, title + ": the client entry point ran")
        report.check(client.wait_for(r"Backend library: LWJGL", 60) is not None,
                     title + ": the client created its window and OpenGL context")
        if joined:
            time.sleep(20)
            server.send("op %s" % PLAYER)
            server.send("time set noon")
            time.sleep(3)
            mark = len(server.lines)
            server.send("execute as %s at @s run voidcraftdev scenario dogfight cast" % PLAYER)
            outcome = server.wait_for(r"\] (COMPLETED|FAILED)", 900, after=mark)
            colours = screenshot(92, os.path.join(REPORTS, "frames", "multiplayer-%s.png" % name))
            report.check(outcome is not None and outcome.group(1) == "COMPLETED",
                         title + ": scenario dogfight ran to its outcome", outcome.group(0) if outcome else "none")
            report.check(colours > 40, title + ": the client drew the scene (%d sampled colours)" % colours)
            server.send("voidcraftdev scenario status")
            time.sleep(3)
            server.send("voidcraftdev scenario stop")
            time.sleep(10)
        client_failures = [line for line in client.lines if re.search(CLIENT_NET_FAILURES, line)]
        report.check(not client_failures, title + ": the client logged no packet or connection failure",
                     "; ".join(client_failures[:3]))
        report.check(not failure_lines(client), title + ": the client logged no crash, mixin or linkage error",
                     "; ".join(failure_lines(client)[:3]))
        report.check(not voidcraft_class_failures(client), title + ": no Voidcraft class failed in the client")
        client.kill()
        code = server.stop("stop", timeout=180)
        report.check(code == 0, title + ": the server stopped cleanly")
        report.check(not failure_lines(server), title + ": the server logged no crash, mixin or linkage error",
                     "; ".join(failure_lines(server)[:3]))
        pairs[name] = (exported_pairs(server_dir, mixins), exported_pairs(client_dir, mixins))
    if "pp" in pairs and "uu" in pairs:
        for index, side in ((0, "server"), (1, "client")):
            protected, plain = pairs["pp"][index], pairs["uu"][index]
            applied = sorted({mixin for _, mixin in protected})
            report.check(protected == plain and bool(protected),
                         "%s: the protected jar's mixins were applied to exactly the targets the unprotected "
                         "jar's were (%d target/mixin pairs, %d distinct mixins)" % (side, len(protected), len(applied)),
                         "only unprotected %s; only protected %s" % (sorted(plain - protected)[:3],
                                                                    sorted(protected - plain)[:3]))
        everything = {mixin for side in pairs["pp"] for _, mixin in side}
        never = sorted(set(mixins) - everything)
        report.note("%d of %d mixins were applied during these runs; not exercised (their targets never loaded): %s"
                    % (len(everything), len(mixins), ", ".join(name.rsplit(".", 1)[1] for name in never) or "none"))
        with open(os.path.join(REPORTS, "mixin-pairs.txt"), "w", encoding="utf-8") as out:
            for index, side in ((0, "server"), (1, "client")):
                for target, mixin in sorted(pairs["pp"][index]):
                    out.write("%s %s <- %s\n" % (side, target, mixin))


def fetch_renderer_mods(report):
    directory = os.path.join(WORK, "renderer-mods")
    os.makedirs(directory, exist_ok=True)
    for name, (url, pinned) in RENDERER_MODS.items():
        path = os.path.join(directory, name)
        if not os.path.exists(path):
            urllib.request.urlretrieve(url, path)
        with open(path, "rb") as handle:
            digest = hashlib.sha512(handle.read()).hexdigest()
        report.check(digest == pinned, "%s matches its pinned SHA-512" % name, digest[:16])
        if digest != pinned:
            os.remove(path)
            raise RuntimeError("%s does not match its pinned SHA-512; refusing to install it" % name)
    return directory


def phase_renderers(args, report):
    directory = fetch_renderer_mods(report)
    sodium_only = os.path.join(WORK, "renderer-sodium")
    shutil.rmtree(sodium_only, ignore_errors=True)
    os.makedirs(sodium_only)
    shutil.copy(os.path.join(directory, "sodium-fabric-0.5.13+mc1.20.1.jar"), sodium_only)
    for label, mods in (("sodium", sodium_only), ("sodium-iris", directory)):
        for kind, jar in (("unprotected", args.plain), ("protected", args.protected)):
            title = "%s client with %s" % (kind, label)
            port = free_port()
            server, _ = start_server("render-%s-%s" % (label, kind), args.protected, port)
            if not report.check(server.wait_for(r"For help, type", 900) is not None, title + ": server started"):
                server.stop("stop")
                continue
            client, _ = start_client("render-%s-%s" % (label, kind), jar, port, 93, extra_mods=mods)
            joined = server.wait_for(r"%s joined the game" % PLAYER, 1200)
            report.check(joined is not None, title + ": joined the protected server")
            loaded = client.wait_for(r"Loading [0-9]+ mods", 30)
            mod_list = client.text()
            report.check("sodium" in mod_list.lower(), title + ": Sodium loaded")
            if "iris" in label:
                report.check(re.search(r"\biris\b", mod_list.lower()) is not None, title + ": Iris loaded")
            if joined:
                time.sleep(15)
                server.send("op %s" % PLAYER)
                server.send("execute as %s at @s run voidcraftdev ship spawn drone ~6 ~ ~6" % PLAYER)
                time.sleep(40)
                colours = screenshot(93, os.path.join(REPORTS, "frames", "render-%s-%s.png" % (label, kind)))
                report.check(colours > 40, title + ": drew the world and the ship (%d sampled colours)" % colours)
            report.check(loaded is not None and not failure_lines(client),
                         title + ": no crash, mixin or linkage error", "; ".join(failure_lines(client)[:3]))
            report.check(not voidcraft_class_failures(client), title + ": no Voidcraft class failed")
            client.kill()
            server.stop("stop", timeout=180)


def phase_persistence(args, report):
    fixtures = [os.path.join(ROOT, "modules/voidcraft-persistence/src/test/resources/dev/voidcraft/persistence/crew",
                             name) for name in ("crew-v1-assists.hex", "crew-v2-assists.hex")]
    fixtures.append(os.path.join(ROOT, "verification/protected-jar/fixtures/crew-v3-assists.hex"))
    out = os.path.join(REPORTS, "persistence")
    result = subprocess.run([JAVA, os.path.join(ROOT, "verification/protected-jar/CrewFixtureCheck.java"), "check",
                             args.plain, args.protected, args.mapping, out] + fixtures, capture_output=True, text=True)
    for line in result.stdout.splitlines():
        if line.startswith(("PASS ", "FAIL ")):
            report.check(line.startswith("PASS "), line[5:])
    report.check(result.returncode == 0, "CrewFixtureCheck exited 0",
                 "" if result.returncode == 0 else result.stderr.strip()[-300:])
    retraced = os.path.join(out, "trace.retraced.txt")
    subprocess.run(["./gradlew", "retraceProtected", "--no-daemon", "--console=plain", "-q",
                    "-Pvoidcraft.retraceInput=" + os.path.join(out, "trace.protected.txt"),
                    "-Pvoidcraft.retraceMapping=" + args.mapping, "-Pvoidcraft.retraceOutput=" + retraced],
                   cwd=ROOT, check=True, stdout=subprocess.DEVNULL)

    def frames(path):
        with open(path, encoding="utf-8") as handle:
            lines = handle.read().splitlines()
        return [lines[0]] + [line.strip() for line in lines if line.strip().startswith("at dev.voidcraft")]
    plain, back = frames(os.path.join(out, "trace.plain.txt")), frames(retraced)
    report.check(plain == back and len(plain) > 1, "ReTrace turned the protected trace back into the unprotected "
                 "jar's exception, classes, methods, files and lines (%d frames)" % (len(plain) - 1),
                 "plain %s / retraced %s" % (plain[:2], back[:2]))


def phase_decompile(args, report):
    out = os.path.join(WORK, "decompiled")
    shutil.rmtree(out, ignore_errors=True)
    subprocess.run(["./gradlew", "decompileProtected", "--no-daemon", "--console=plain", "-q",
                    "-Pvoidcraft.decompileJar=" + args.protected, "-Pvoidcraft.decompileOutput=" + out],
                   cwd=ROOT, check=True, stdout=subprocess.DEVNULL)
    sources = []
    for base, _, files in os.walk(out):
        for each in files:
            if each.endswith(".java"):
                sources.append(os.path.join(base, each))
    voidcraft = [path for path in sources if "/dev/voidcraft/" in path.replace(os.sep, "/")]
    with zipfile.ZipFile(args.protected) as jar:
        top_level = sum(1 for entry in jar.namelist() if entry.startswith("dev/voidcraft/")
                        and entry.endswith(".class") and "$" not in entry.rsplit("/", 1)[1])
    # Vineflower writes a nested class into its outer class's file: one source per top-level class.
    report.check(len(voidcraft) == top_level, "Vineflower decompiled every top-level Voidcraft class of the "
                 "protected jar (%d sources for %d classes)" % (len(voidcraft), top_level))
    short = [path for path in voidcraft if len(os.path.basename(path)) <= len("aaa.java")]
    report.check(len(short) / max(1, len(voidcraft)) > 0.85, "most decompiled classes have meaningless names "
                 "(%d of %d)" % (len(short), len(voidcraft)))
    # Names a reader of the unprotected jar learns at once, all of them renamed by the protected one.
    with zipfile.ZipFile(args.plain) as jar:
        originals = sorted({entry.rsplit("/", 1)[1][:-6] for entry in jar.namelist()
                            if entry.startswith("dev/voidcraft/") and entry.endswith(".class") and "$" not in entry})
    with open(args.mapping, encoding="utf-8") as mapping:
        renamed = {line.split(" -> ")[0].rsplit(".", 1)[1] for line in mapping
                   if line.startswith("dev.voidcraft.") and line.split(" -> ")[0] != line.split(" -> ")[1][:-2]}
    sample = [name for name in originals if name in renamed and len(name) > 12][:400]
    corpus = []
    for path in voidcraft:
        with open(path, encoding="utf-8", errors="replace") as handle:
            corpus.append(handle.read())
    text = "\n".join(corpus)
    visible = [name for name in sample if re.search(r"\b%s\b" % re.escape(name), text)]
    report.check(len(visible) / max(1, len(sample)) < 0.15, "renamed class names are gone from the decompiled "
                 "source (%d of %d sampled still appear, as text)" % (len(visible), len(sample)),
                 ", ".join(visible[:8]))
    report.note("still readable by design: the %d kept classes, every string literal, and all control flow"
                % sum(1 for line in open(os.path.join(ROOT, "obfuscation/compatibility-inventory.pro"))
                      if line.startswith("-keep")))
    example = next((path for path in voidcraft if "/dev/voidcraft/f/e/b.java" in path), None)
    if example:
        with open(example, encoding="utf-8") as handle:
            head = handle.read()[:1500]
        with open(os.path.join(REPORTS, "decompiled-sample.txt"), "w", encoding="utf-8") as out_file:
            out_file.write("# Vineflower's rendering of the protected CrewCodec (dev.voidcraft.f.e.b), first "
                           "1500 characters\n" + head)


def phase_perf(args, report):
    numbers = {}
    for label, jar in (("plain", args.plain), ("protected", args.protected)):
        port = free_port()
        server, _ = start_server("perf-" + label, jar, port, heap="8G", watchdog=False)
        if not report.check(server.wait_for(r"For help, type", 900) is not None, "%s: server started" % label):
            server.stop("stop")
            continue
        server.send("voidcraftdev ship spawn tempest 0 -40 160")
        built = server.wait_for(r"(?i)(spawned .*tempest|tempest .*(ready|built|spawned)|ship spawn.*done)", 1800)
        report.check(built is not None, "%s: the Tempest was built" % label, built.group(0)[:120] if built else "")
        time.sleep(120)
        samples = []
        for _ in range(3):
            mark = len(server.lines)
            server.send("voidcraftdev space stats")
            line = server.wait_for(r"server whole tick: samples=([0-9]+) p50Ms=([0-9.]+) p95Ms=([0-9.]+) "
                                   r"maxMs=([0-9.]+) over50Ms=([0-9]+)", 60, after=mark)
            if line:
                samples.append(tuple(float(x) for x in line.groups()))
            time.sleep(60)
        server.send("voidcraftdev ship spawned")
        time.sleep(3)
        server.stop("stop", timeout=300)
        report.check(len(samples) == 3, "%s: three whole-tick windows were read" % label)
        numbers[label] = samples
        for samples_n, p50, p95, peak, over in samples:
            report.note("%s: samples=%d p50=%.2f ms p95=%.2f ms max=%.2f ms over50=%d" % (label, samples_n, p50, p95,
                                                                                       peak, over))
    if len(numbers) == 2 and numbers["plain"] and numbers["protected"]:
        plain_p50 = sorted(s[1] for s in numbers["plain"])[1]
        prot_p50 = sorted(s[1] for s in numbers["protected"])[1]
        report.note("median p50 whole tick with the Tempest standing: unprotected %.2f ms, protected %.2f ms "
                    "(this container, 4 vCPU, not the R710)" % (plain_p50, prot_p50))
        report.check(prot_p50 <= plain_p50 * 1.25 + 0.5, "the protected jar's whole tick is within 25%% of the "
                     "unprotected jar's on the same hull and host")


PHASES = {"server": phase_server, "multiplayer": phase_multiplayer, "renderers": phase_renderers,
          "persistence": phase_persistence, "decompile": phase_decompile, "perf": phase_perf}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    libs = os.path.join(ROOT, "build", "libs")
    parser.add_argument("--plain", default=os.path.join(libs, "voidcraft-prime-0.1.0.jar"))
    parser.add_argument("--protected", default=os.path.join(libs, "voidcraft-prime-0.1.0-protected.jar"))
    parser.add_argument("--mapping", default=os.path.join(ROOT, "build", "obfuscation", "mapping.txt"))
    parser.add_argument("--phases", default=",".join(PHASES))
    args = parser.parse_args()
    for path in (args.plain, args.protected, args.mapping):
        if not os.path.exists(path):
            sys.exit("missing %s: run ./gradlew verifyProtectedJar first" % path)
    os.makedirs(REPORTS, exist_ok=True)
    with open(os.path.join(REPORTS, "jars.txt"), "w") as out:
        out.write("unprotected %s %s\nprotected   %s %s\n" % (sha256(args.plain), args.plain, sha256(args.protected),
                                                              args.protected))
    failed = 0
    try:
        for name in args.phases.split(","):
            print("==> " + name, flush=True)
            report = Report(name)
            try:
                PHASES[name](args, report)
            except Exception as broken:  # a phase that cannot finish is a failure, never a pass
                report.check(False, "the %s phase ran to its end" % name, repr(broken))
            report.write()
            failed += report.failed
    finally:
        for process in DISPLAYS.values():
            process.terminate()
    print("PASS: every phase passed" if not failed else "FAIL: %d assertions failed" % failed)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
