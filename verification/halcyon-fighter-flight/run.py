#!/usr/bin/env python3
"""Drive real clients through XTest; no force, pose, or velocity injection.

The temporary Java harness only boards the seat, observes, opens a menu, takes
screenshots, and injects precisely labelled Entity.turn mouse-boundary deltas.
OS relative motion is exercised independently through XTest.
"""
import ctypes as c
import ctypes.util
import json
import os
from pathlib import Path
import re
import shutil
import signal
import socket
import subprocess
import sys
import threading
import time

ROOT = Path(__file__).resolve().parents[2]
OUT = Path(os.environ.get("FIGHTER_FLIGHT_OUT", ROOT / "build/reports/halcyon-fighter-flight")).resolve()
CLIENTS = ROOT / "run/halcyon-fighter-flight"
CLIENT_SOURCE = ROOT / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
HARNESS = CLIENT_SOURCE / "seat/FighterPilot.java"
BOOTSTRAP = CLIENT_SOURCE / "VoidcraftClientBootstrap.java"
PROCESSES = []
HANDLES = []
EVIDENCE = {"coverage_revision": 4,
            "input": "XTest physical keyboard; Entity.turn boundary mouse plus XTest OS mouse", "beats": []}


def text(path):
    return path.read_text(errors="replace") if path.exists() else ""


def wait(predicate, seconds=60, message="condition"):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        value = predicate()
        if value:
            return value
        time.sleep(.25)
    raise RuntimeError("timed out waiting for " + message)


def launch(args, log, env=None, stdin=False):
    handle = log.open("w")
    HANDLES.append(handle)
    proc = subprocess.Popen(args, cwd=ROOT, env=env, start_new_session=True,
                            stdin=subprocess.PIPE if stdin else subprocess.DEVNULL,
                            stdout=handle, stderr=subprocess.STDOUT, text=True)
    PROCESSES.append(proc)
    return proc


class XInput:
    """Real X server events, which GLFW sees through its normal event loop."""
    def __init__(self, display, window):
        self.x = c.CDLL(ctypes.util.find_library("X11"))
        self.t = c.CDLL(ctypes.util.find_library("Xtst"))
        self.x.XOpenDisplay.argtypes = [c.c_char_p]
        self.x.XOpenDisplay.restype = c.c_void_p
        self.d = self.x.XOpenDisplay(display.encode())
        if not self.d:
            raise RuntimeError("cannot open X display " + display)
        self.x.XStringToKeysym.argtypes = [c.c_char_p]
        self.x.XStringToKeysym.restype = c.c_ulong
        self.x.XKeysymToKeycode.argtypes = [c.c_void_p, c.c_ulong]
        self.x.XKeysymToKeycode.restype = c.c_uint
        self.x.XSetInputFocus.argtypes = [c.c_void_p, c.c_ulong, c.c_int, c.c_ulong]
        self.x.XDefaultRootWindow.argtypes = [c.c_void_p]
        self.x.XDefaultRootWindow.restype = c.c_ulong
        self.x.XFlush.argtypes = [c.c_void_p]
        self.x.XSync.argtypes = [c.c_void_p, c.c_int]
        self.x.XQueryPointer.argtypes = [c.c_void_p, c.c_ulong, c.POINTER(c.c_ulong), c.POINTER(c.c_ulong),
                                        c.POINTER(c.c_int), c.POINTER(c.c_int), c.POINTER(c.c_int),
                                        c.POINTER(c.c_int), c.POINTER(c.c_uint)]
        self.t.XTestFakeKeyEvent.argtypes = [c.c_void_p, c.c_uint, c.c_int, c.c_ulong]
        self.t.XTestFakeButtonEvent.argtypes = [c.c_void_p, c.c_uint, c.c_int, c.c_ulong]
        self.t.XTestFakeRelativeMotionEvent.argtypes = [c.c_void_p, c.c_int, c.c_int, c.c_ulong]
        self.window = window
        self.held = set()
        self.focus(True)

    def focus(self, active):
        target = self.window if active else self.x.XDefaultRootWindow(self.d)
        self.x.XSetInputFocus(self.d, target, 1, 0)
        self.x.XFlush(self.d)
        time.sleep(.3)

    def key(self, key, down):
        symbol = self.x.XStringToKeysym(key.encode())
        code = self.x.XKeysymToKeycode(self.d, symbol)
        if not code:
            raise ValueError("unknown X keysym " + key)
        if not self.t.XTestFakeKeyEvent(self.d, code, int(down), 0):
            raise RuntimeError("XTest rejected " + key)
        (self.held.add if down else self.held.discard)(key)
        self.x.XSync(self.d, 0)

    def tap(self, key, duration=.18):
        self.key(key, True)
        time.sleep(duration)
        self.key(key, False)
        time.sleep(.25)

    def release(self):
        for key in tuple(self.held):
            self.key(key, False)

    def click(self, button):
        for down in (True, False):
            if not self.t.XTestFakeButtonEvent(self.d, button, int(down), 0):
                raise RuntimeError("XTest rejected mouse button " + str(button))
            self.x.XSync(self.d, 0)
            time.sleep(.2)

    def move(self, dx, dy):
        accepted = self.t.XTestFakeRelativeMotionEvent(self.d, dx, dy, 0)
        self.x.XFlush(self.d)
        if not accepted:
            raise RuntimeError("XTest rejected relative mouse motion")

    def pointer(self):
        root, child = c.c_ulong(), c.c_ulong()
        rx, ry, wx, wy, mask = c.c_int(), c.c_int(), c.c_int(), c.c_int(), c.c_uint()
        if not self.x.XQueryPointer(self.d, self.window, c.byref(root), c.byref(child), c.byref(rx), c.byref(ry),
                                    c.byref(wx), c.byref(wy), c.byref(mask)):
            raise RuntimeError("cannot query X pointer")
        return {"root": [rx.value, ry.value], "window": [wx.value, wy.value], "buttons": mask.value}


class Client:
    def __init__(self, name, display, port):
        self.name = name
        self.log = OUT / (name.lower() + ".log")
        self.dir = CLIENTS / name
        self.dir.mkdir(parents=True, exist_ok=True)
        shutil.rmtree(self.dir / "screenshots", ignore_errors=True)
        self.control = self.dir / "fighter-control.txt"
        self.control.write_text("")
        (self.dir / "options.txt").write_text(
            "onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\nrenderDistance:6\n"
            "simulationDistance:6\nnarrator:0\ntutorialStep:none\njoinedFirstServer:true\nmaxFps:15\n"
            "rawMouseInput:false\n")
        config = self.dir / "config/voidcraft-flight.properties"
        config.parent.mkdir(exist_ok=True)
        config.unlink(missing_ok=True)
        launch(["Xvfb", display, "-screen", "0", "1280x720x24", "-nolisten", "tcp"],
               OUT / (name.lower() + "-xvfb.log"))
        time.sleep(1)
        env = dict(os.environ, DISPLAY=display, LIBGL_ALWAYS_SOFTWARE="1", LP_NUM_THREADS="1")
        launch(["./gradlew", "runClient", "--no-daemon", "--console=plain",
                "-Dvoidcraft.runHeap=1024m", "-Dorg.gradle.jvmargs=-Xmx512m -Dfile.encoding=UTF-8",
                "--args=--gameDir " + str(self.dir) + " --width 1280 --height 720 --username "
                + name + " --quickPlayMultiplayer 127.0.0.1:" + str(port)], self.log, env)
        self.seq = 0
        self.input = None

    def start(self, action):
        self.seq += 1
        with self.control.open("a") as handle:
            handle.write(str(self.seq) + " " + action + "\n")
        return self.seq

    def done(self, seq, seconds=90):
        pattern = re.compile(r"FIGHTERPILOT " + str(seq) + r" done ([^\n]+)")
        match = wait(lambda: pattern.search(text(self.log)), seconds, self.name + " action " + str(seq))
        result = match.group(1)
        if result.startswith("error") or "unknown action" in result:
            raise RuntimeError(result)
        return result

    def act(self, action):
        return self.done(self.start(action))

    def connect_input(self):
        match = re.search(r"window=(\d+)", self.act("window"))
        self.input = XInput(os.environ.get("FIGHTER_PILOT_DISPLAY", ":92") if self.name == "Pilot"
                            else os.environ.get("FIGHTER_WITNESS_DISPLAY", ":91"), int(match.group(1)))


class ComparisonFinished(Exception):
    """Jump to the shared cleanup/judgement after the separate comparison exercise."""


def main():
    os.chdir(ROOT)
    OUT.mkdir(parents=True, exist_ok=True)
    EVIDENCE.update(source_commit=subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip(),
                    source_status=subprocess.check_output(["git", "status", "--porcelain"], text=True),
                    started_utc=time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
                    rendering="1280x720, software GL, 15 FPS cap, one llvmpipe worker per client")
    if HARNESS.exists() or "FighterPilot.register()" in BOOTSTRAP.read_text():
        raise RuntimeError("temporary FighterPilot already installed; refusing to overwrite it")
    original = BOOTSTRAP.read_bytes()
    probe = ROOT / "modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/seat/mixin/UsePacketProbe.java"
    probe_config = ROOT / "modules/voidcraft-bootstrap/src/main/resources/voidcraft.seat.mixins.json"
    probe_original = probe_config.read_bytes()
    probe_enabled = os.environ.get("FIGHTER_FLIGHT_USE_PROBE") == "1"
    if probe.exists():
        raise RuntimeError("temporary packet probe already installed")
    server = None
    pilot = witness = None
    server_log = OUT / "server.log"
    try:
        if probe_enabled:
            shutil.copyfile(ROOT / "verification/halcyon-fighter-flight/UsePacketProbe.java.txt", probe)
            config = json.loads(probe_original)
            config["mixins"].append("UsePacketProbe")
            probe_config.write_text(json.dumps(config, indent=2) + "\n")
        shutil.copyfile(ROOT / "verification/halcyon-fighter-flight/FighterPilot.java.txt", HARNESS)
        source = original.decode()
        old = "public void onInitializeClient() {"
        if source.count(old) != 1:
            raise RuntimeError("cannot locate client initializer")
        BOOTSTRAP.write_text(source.replace(old, old +
            "\n        dev.voidcraft.adapter.fabric.client.seat.FighterPilot.register();"))
        print("Preparing client classes and Minecraft assets; shared Gradle slot must be reserved", flush=True)
        compiler = launch(["./gradlew", "clientClasses", "downloadAssets", "--no-daemon", "--console=plain"],
                          OUT / "compile.log")
        if compiler.wait(timeout=1200) != 0:
            raise RuntimeError("temporary harness compilation failed; inspect compile.log")
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        run = ROOT / "run"
        run.mkdir(exist_ok=True)
        shutil.rmtree(run / "voidcraft-halcyon-fighter-flight", ignore_errors=True)
        (run / "eula.txt").write_text("eula=true\n")
        (run / "server.properties").write_text(
            "level-name=voidcraft-halcyon-fighter-flight\nlevel-type=minecraft\\:flat\n"
            "generate-structures=false\nspawn-protection=0\nallow-flight=true\nview-distance=6\n"
            "simulation-distance=6\nmax-players=3\nonline-mode=false\nenforce-secure-profile=false\n"
            "sync-chunk-writes=false\nenable-status=false\nserver-ip=127.0.0.1\nserver-port=" + str(port) + "\n")
        comparison = os.environ.get("FIGHTER_FLIGHT_COMPARISON") in ("1", "2")
        server = launch(["./gradlew", "runServer", "--no-daemon", "--console=plain",
                         "-Dvoidcraft.devCommands=true", "-Dvoidcraft.bridgeDiagnostics=true",
                         "-Dvoidcraft.runHeap=" + ("2048m" if comparison else "1024m"),
                         "-Dorg.gradle.jvmargs=-Xmx512m -Dfile.encoding=UTF-8"], server_log, stdin=True)

        def console(command):
            if server.poll() is not None:
                raise RuntimeError("server exited " + str(server.returncode))
            server.stdin.write(command + "\n")
            server.stdin.flush()

        wait(lambda: "For help, type" in text(server_log), 420, "server ready")
        pilot = Client("Pilot", os.environ.get("FIGHTER_PILOT_DISPLAY", ":92"), port)
        wait(lambda: "Pilot joined the game" in text(server_log), 420, "pilot join")
        pilot.connect_input()
        console("op Pilot")
        console("gamemode creative Pilot")
        console("execute as Pilot at Pilot run voidcraftdev space go")
        time.sleep(12)
        comparison_set = int(os.environ.get("FIGHTER_FLIGHT_COMPARISON", "0"))
        scenario = ("halcyon-flight-2" if comparison_set == 2 else "halcyon-flight") if comparison else "solo"
        initial_style = 7 if comparison_set == 2 else 2
        initial_find = "find " + str(initial_style) if comparison else "find"
        EVIDENCE["comparison_set"] = comparison_set
        EVIDENCE["comparison"] = comparison
        console("execute as Pilot at Pilot run voidcraftdev scenario " + scenario)
        assembly = ("Halcyon 7 Spring Stick" if comparison_set == 2
                    else "Halcyon 2 Direct Mouselook") if comparison else "Halcyon"
        wait(lambda: assembly + " assembled as " + assembly + "=ship#" in text(server_log), 240,
             "Halcyon assembled")
        wait(lambda: "Crews at stations. Phase: RUNNING" in text(server_log), 180, "scenario ready")
        EVIDENCE["fixture"] = "production " + scenario + " scenario and Halcyon fit unchanged before flight"
        time.sleep(8)
        found = pilot.act(initial_find)
        if "found ship=" not in found:
            raise RuntimeError("pilot cannot find Halcyon: " + found)
        ship = re.findall(re.escape(assembly + " assembled as " + assembly) + r"=ship#(\d+)", text(server_log))[-1]
        chair = re.search(r"chair=([-\d,]+)", found).group(1)
        EVIDENCE.update(ship=ship, found=found)
        witness = Client("Witness", os.environ.get("FIGHTER_WITNESS_DISPLAY", ":91"), port)
        wait(lambda: "Witness joined the game" in text(server_log), 420, "witness join")
        witness.connect_input()
        console("gamemode spectator Witness")
        console("execute as Pilot at Pilot run tp Witness ~25 ~10 ~25")
        time.sleep(8)
        witness_found = witness.act(initial_find)
        if "found ship=" not in witness_found:
            raise RuntimeError("witness cannot find Halcyon: " + witness_found)
        EVIDENCE["witness_found"] = witness_found
        witness.act("observe witness")
        pilot.act("camera THIRD_PERSON_BACK")
        if "riding=true" not in pilot.act("boardsit"):
            raise RuntimeError("pilot did not sit")
        time.sleep(3)
        # The space arrival point is over 120 m from the cockpit, outside player tracking range.
        # Resolve an actual world point after boarding; seated player positions can be ship-local.
        target = re.fullmatch(r"nose ([-\d.]+) ([-\d.]+) ([-\d.]+)", pilot.act("nose"))
        if target is None:
            raise RuntimeError("cannot resolve Halcyon observer position")
        x, y, z = map(float, target.groups())
        offset = len(text(witness.log))
        console(f"execute in voidcraft:space run tp Witness {x+25} {y+10} {z+25} facing {x} {y} {z}")
        wait(lambda: "remote=Pilot:true" in text(witness.log)[offset:], 60,
             "nearby witness receives the mounted pilot")
        EVIDENCE["witness_mounted"] = witness.act("status")
        time.sleep(1)
        witness.act("shot fighter-witness-mounted")

        def beat(name, seconds=1, ship_id=None):
            print("FIGHTER " + name, flush=True)
            console("say FIGHTER-" + name)
            pilot.act("observe " + name)
            offset = len(text(server_log))
            for probe in ("flight", "station"):
                console("voidcraftdev inspect " + probe + " " + (ship_id or ship))
            time.sleep(seconds)
            wait(lambda: "9 pose:" in text(server_log)[offset:]
                 and "stations: bound=" in text(server_log)[offset:], 20, name + " server inspections")
            chunk = text(server_log)[offset:]
            EVIDENCE["beats"].append({"name": name, "server": chunk,
                                      "pilot": pilot.act("status")})
            pilot.act("observe idle")  # Do not attribute the following action to this measurement window.
            (OUT / "evidence.json").write_text(json.dumps(EVIDENCE, indent=2) + "\n")

        def hold(key, seconds):
            pilot.input.key(key, True)
            time.sleep(seconds)
            pilot.input.key(key, False)

        def brake():
            pilot.input.key("Control_L", True)
            time.sleep(4)
            pilot.input.key("Control_L", False)
            time.sleep(.5)

        if comparison:
            from comparison import exercise
            exercise(pilot, witness, console, beat, hold, brake, server_log, EVIDENCE)
            console("stop")
            server.wait(timeout=90)
            EVIDENCE["server_exit"] = server.returncode
            EVIDENCE["finished"] = True
            raise ComparisonFinished()

        if os.environ.get("FIGHTER_FLIGHT_DIAG_EXIT") == "1":
            EVIDENCE["diagnostic_only"] = True
            beat("DIAG-SEATED")
            hold("backslash", 1.4)
            beat("DIAG-EXIT")
            hold("w", 1.5)
            pilot.input.tap("e")
            EVIDENCE["inventory"] = pilot.act("status")
            pilot.act("close")
            EVIDENCE["resit"] = pilot.act("boardsit")
            beat("DIAG-RESIT")
            console("stop")
            server.wait(timeout=90)
            EVIDENCE["server_exit"] = server.returncode
            EVIDENCE["finished"] = True
            return

        beat("SEATED")
        # Real Conn controls while Direct Mouselook is active; no dev fire or substitute station seat.
        systems_start = len(text(server_log))
        pilot.input.tap("y")
        time.sleep(2)
        lock_start = len(text(server_log))
        console("voidcraftdev inspect lock " + ship)
        time.sleep(1)
        if not re.search(r"state=(LOCKED|ACQUIRING)", text(server_log)[lock_start:]):
            pilot.input.tap("u")
        for _ in range(30):
            console("voidcraftdev inspect lock " + ship)
            time.sleep(1)
            if "state=LOCKED" in text(server_log)[systems_start:]:
                break
        pilot.input.click(1)
        time.sleep(6)
        pilot.input.click(3)
        time.sleep(6)
        pilot.input.tap("F6")
        time.sleep(1)
        beat("SOLO-ENGINE-PIPS")
        pilot.input.tap("F9")
        time.sleep(1)
        beat("SOLO-BALANCED-PIPS")
        pilot.input.tap("KP_8")
        time.sleep(2)
        beat("SOLO-SYSTEMS")
        EVIDENCE["solo_systems"] = text(server_log)[systems_start:]
        pilot.input.tap("v")
        time.sleep(1)
        beat("CHASE")
        pilot.act("shot fighter-chase")
        hold("Shift_L", 2.5)
        beat("SHIFT-RESERVED")
        EVIDENCE["menu_key_boundary"] = pilot.act("menu-key-boundary")
        pilot.act("frames 4")
        beat("MENU-KEY-CLOSED")
        beat("OS-MOUSE-BEFORE")
        mouse_probe = {"before": pilot.input.pointer(), "accepted": 0}
        EVIDENCE["os_mouse"] = mouse_probe

        def os_mouse():
            for _ in range(80):
                pilot.input.move(8, -3)
                mouse_probe["accepted"] += 1
                time.sleep(.05)

        mouse_thread = threading.Thread(target=os_mouse)
        mouse_thread.start()
        time.sleep(.5)
        beat("OS-MOUSE-HELD")
        mouse_thread.join(timeout=8)
        if mouse_thread.is_alive() or mouse_probe["accepted"] != 80:
            raise RuntimeError("OS mouse driver did not complete its eighty events")
        mouse_probe["after"] = pilot.input.pointer()
        # Drain the OS event batch, then sample neutral in subsequent main frames. A wall-clock sleep
        # can finish before the slow software renderer has polled the final XTest events.
        pilot.act("frames 4")
        time.sleep(.5)
        beat("OS-MOUSE-AFTER")
        brake()
        pilot.act("bind key.voidcraft.fighter.forward key.keyboard.h")
        time.sleep(.5)
        pilot.input.key("w", True)
        time.sleep(1)
        beat("REBIND-OLD-W")
        pilot.input.key("w", False)
        time.sleep(.5)
        beat("REBIND-H-BEFORE")
        pilot.input.key("h", True)
        time.sleep(1)
        beat("REBIND-H-HELD")
        pilot.input.key("h", False)
        pilot.act("bind key.voidcraft.fighter.forward key.keyboard.w")
        time.sleep(.7)
        beat("REBIND-RESTORED")
        pilot.act("bindscan key.voidcraft.fighter.forward key.keyboard.w")
        time.sleep(.5)
        pilot.input.key("w", True)
        time.sleep(1)
        beat("REBIND-SCANCODE-W")
        pilot.input.key("w", False)
        pilot.act("bind key.voidcraft.fighter.forward key.keyboard.w")
        time.sleep(.7)
        beat("SCANCODE-RESTORED")
        for name, key in (("forward", "w"), ("back", "s"), ("port", "a"), ("starboard", "d"),
                          ("up", "space"), ("down", "c"), ("roll-port", "q"), ("roll-starboard", "e")):
            brake()
            beat(name + "-BEFORE")
            pilot.input.key(key, True)
            time.sleep(1)
            beat(name + "-HELD")
            if name == "roll-port":
                pilot.act("shot fighter-rolled-chase")
            time.sleep(.8)
            pilot.input.key(key, False)
            time.sleep(.8)
            beat(name + "-RELEASED")
        brake()
        beat("DIAGONAL-BEFORE")
        for key in ("w", "d", "space"):
            pilot.input.key(key, True)
        time.sleep(1)
        beat("DIAGONAL-HELD")
        for key in ("w", "d", "space"):
            pilot.input.key(key, False)
        pilot.act("frames 4")
        beat("DIAGONAL-RELEASED")
        brake()
        pilot.input.tap("x", .01)  # A quick toggle entirely between slow render frames must survive.
        pilot.act("frames 4")
        beat("DAMPERS-OFF")
        hold("d", 2)
        pilot.act("frames 4")
        beat("DRIFT-BEFORE")
        drift_turn = pilot.start("turn 20 0 40")
        pilot.done(drift_turn)
        pilot.act("frames 4")
        beat("DRIFT-AFTER-TURN")
        pilot.input.tap("x", .01)
        pilot.act("frames 4")
        time.sleep(2)
        beat("DAMPERS-STOP")
        brake()
        for name, yaw, pitch in (("yaw-starboard", 35, 0), ("yaw-port", -35, 0),
                                 ("pitch-down", 0, 35), ("pitch-up", 0, -35)):
            beat(name + "-BEFORE")
            seq = pilot.start("turn %s %s 80" % (yaw, pitch))
            time.sleep(1)
            beat(name + "-HELD")
            pilot.done(seq)
            time.sleep(.7)
            beat(name + "-RELEASED")
            brake()
        beat("FREELOOK-BEFORE")
        pilot.input.key("Alt_L", True)
        time.sleep(.4)
        pilot.act("turn 80 30 15")
        beat("FREELOOK-HELD")
        pilot.act("shot fighter-freelook")
        pilot.input.key("Alt_L", False)
        time.sleep(.8)
        beat("FREELOOK-RELEASED")
        pilot.act("shot fighter-recentered")
        pilot.input.tap("v")
        time.sleep(.7)
        beat("FIRST-PERSON")
        pilot.input.tap("F5")
        time.sleep(.7)
        beat("FIRST-PERSON-AFTER-F5")
        pilot.input.key("Alt_L", True)
        time.sleep(.4)
        pilot.act("turn 45 20 10")
        beat("FIRST-FREELOOK")
        pilot.input.key("Alt_L", False)
        time.sleep(.7)
        beat("FIRST-RECENTERED")
        pilot.act("shot fighter-first-person")
        pilot.input.tap("1")
        time.sleep(1)
        beat("CHAIR-CAMERA")
        pilot.act("shot fighter-chair-camera")
        pilot.input.tap("F4")
        time.sleep(1)
        beat("EXTERIOR-FPV")
        pilot.act("shot fighter-exterior-fpv")
        for angle in ("BOW", "PORT", "STARBOARD", "ABOVE", "CHASE"):
            pilot.input.key("w", True)
            pilot.input.tap("F12")
            time.sleep(.8)
            beat("FEED-" + angle)
            pilot.act("shot fighter-feed-" + angle.lower())
            pilot.input.key("w", False)
            brake()
        pilot.input.key("Alt_L", True)
        time.sleep(.4)
        pilot.act("turn 45 20 10")
        beat("FPV-FREELOOK")
        pilot.input.key("Alt_L", False)
        time.sleep(.7)
        beat("FPV-RECENTERED")
        beat("FPV-LOOP-BEFORE")
        pilot.act("observe FPV-PITCH-LOOP")
        # A genuine full loop through the same bounded input path; no body orientation is injected.
        loop = pilot.start("turn 0 45 180")
        EVIDENCE["full_loop"] = pilot.done(loop)
        pilot.act("shot fighter-fpv-loop")
        pilot.act("observe idle")
        time.sleep(1)
        beat("FPV-LOOP-RELEASED")
        brake()
        pilot.input.tap("F4")
        time.sleep(.7)
        beat("FPV-RETURNED")
        pilot.input.tap("v")
        time.sleep(.7)
        pilot.input.key("w", True)
        time.sleep(.6)
        seq = pilot.start("menu 100")
        wait(lambda: "FIGHTERPILOT %d menu-open" % seq in text(pilot.log), 10, "menu open")
        time.sleep(1)
        beat("MENU-NEUTRAL")
        pilot.input.key("w", False)
        pilot.done(seq)
        time.sleep(.7)
        pilot.input.focus(True)
        pilot.input.key("w", True)
        time.sleep(.5)
        pilot.input.focus(False)
        time.sleep(1)
        beat("FOCUS-NEUTRAL")
        pilot.input.key("w", False)
        pilot.input.focus(True)
        time.sleep(.7)
        brake()
        beat("NO-THROTTLE-CRUISE")
        pilot.input.tap("x")  # damping off: coast is deliberate, and X must still brake physically
        hold("w", 3)
        beat("BRAKE-BEFORE")
        pilot.input.key("Control_L", True)
        time.sleep(3)
        beat("BRAKE-HELD")
        pilot.input.key("Control_L", False)
        pilot.input.tap("x")
        pilot.act("shot fighter-after-brake")
        witness.act("shot fighter-witness")
        witness.input.key("w", True)
        EVIDENCE["witness_packet"] = witness.act("unseated-input")
        time.sleep(1)
        beat("WITNESS-NO-CONTROL")
        witness.input.key("w", False)
        hold("BackSpace", 1.4)
        beat("RELEASED")
        time.sleep(.7)
        pilot.input.tap("BackSpace")
        time.sleep(1)
        beat("LEASE-RETAKEN")
        EVIDENCE["computer_handoff"] = pilot.act("computer-handoff")
        time.sleep(2)  # Well beyond the old ten-tick fighter deadline.
        beat("COMPUTER-HOLD-AFTER-DEADLINE")
        brake()  # A fresh manual request intentionally takes over from HOLD.
        # A W still held across the profile change must not turn into capital pitch.
        pilot.input.key("w", True)
        time.sleep(.6)
        pilot.input.tap("F10")
        time.sleep(.6)
        beat("CAPITAL-MODE-HELD")
        pilot.input.key("w", False)
        time.sleep(.6)
        beat("CAPITAL")
        pilot.input.key("w", True)
        time.sleep(.6)
        beat("CAPITAL-PITCH-HELD")
        pilot.input.key("w", False)
        time.sleep(.6)
        EVIDENCE["capital_mode_boundary"] = pilot.act("key-boundary key.keyboard.f10")
        pilot.act("frames 4")
        beat("FIGHTER-RETAKEN")
        exit_sequence = pilot.start("watchexit")
        hold("backslash", 1.4)
        EVIDENCE["powered_exit_timing"] = pilot.done(exit_sequence)
        beat("POWERED-EXIT")
        time.sleep(.7)
        before_walk = pilot.act("status")
        pilot.input.key("w", True)
        time.sleep(1.5)
        walking = pilot.act("status")
        pilot.input.key("w", False)
        EVIDENCE["vanilla_walk"] = {"before": before_walk, "walking": walking}
        time.sleep(.7)
        pilot.input.tap("e")
        time.sleep(.7)
        EVIDENCE["vanilla_inventory"] = pilot.act("status")
        pilot.act("shot fighter-vanilla-inventory")
        pilot.act("close")
        time.sleep(.7)
        EVIDENCE["resit_attempts"] = [pilot.act("boardsit")]
        # Client SUCCESS is only a prediction. Require a real mount, permitting at most two more
        # ordinary right-clicks; never create a seat or grant a lease here. Retain every attempt.
        for _ in range(2):
            if "riding=true" in EVIDENCE["resit_attempts"][-1]:
                break
            time.sleep(1)
            EVIDENCE["resit_attempts"].append(pilot.act("sit"))
        if "riding=true" not in EVIDENCE["resit_attempts"][-1]:
            raise RuntimeError("powered resit failed")
        time.sleep(2)
        cx, cy, cz = map(int, chair.split(","))
        console("execute in voidcraft:space run fill %d %d %d %d %d %d air" %
                (cx-1, cy-2, cz-14, cx+1, cy-2, cz-12))
        wait(lambda: "generation=0" in pilot.act("status"), 40, "dead plant")
        beat("DEAD-PLANT")
        exit_sequence = pilot.start("watchexit")
        hold("backslash", 1.4)
        EVIDENCE["dead_exit_timing"] = pilot.done(exit_sequence)
        beat("DEAD-EXIT")
        console("stop")
        server.wait(timeout=90)
        EVIDENCE["server_exit"] = server.returncode
        EVIDENCE["finished"] = True
    except ComparisonFinished:
        pass
    finally:
        # Restore tracked source before touching X connections or terminating any subprocess.
        BOOTSTRAP.write_bytes(original)
        HARNESS.unlink(missing_ok=True)
        if probe_enabled:
            probe_config.write_bytes(probe_original)
            probe.unlink(missing_ok=True)
        (OUT / "evidence.json").write_text(json.dumps(EVIDENCE, indent=2) + "\n")
        for proc in reversed(PROCESSES):
            if proc.poll() is None:
                try:
                    os.killpg(proc.pid, signal.SIGTERM)
                except ProcessLookupError:
                    pass
        time.sleep(2)
        for proc in reversed(PROCESSES):
            try:
                os.killpg(proc.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
        for client in (pilot, witness):
            if client:
                screenshots = client.dir / "screenshots"
                if screenshots.exists():
                    shutil.copytree(screenshots, OUT / "screenshots" / client.name, dirs_exist_ok=True)
        for handle in HANDLES:
            handle.close()
    judge = "judge_comparison.py" if EVIDENCE.get("comparison") else "judge.py"
    subprocess.run([sys.executable, str(ROOT / "verification/halcyon-fighter-flight" / judge), str(OUT)], check=True)


if __name__ == "__main__":
    def terminate(signum, frame):
        raise SystemExit(128 + signum)
    signal.signal(signal.SIGTERM, terminate)
    main()
