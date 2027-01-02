#!/usr/bin/env python3
"""Flies and films the swivel engine scenario (ADR-0197) in a real client with real keyboard and mouse events.

  python3 verification/swivel-engine/run.py [--out DIR] [--films stern,flank,flight,compare] [--size 960x540] [--fps 24]

Copies SwivelTour.java.txt into the client for the run and takes it out again. Needs Java 17, Xvfb and ffmpeg, and
nothing else under Gradle meanwhile. Writes one MP4 a film, client.log and summary.txt.
"""
import argparse
import ctypes as c
import ctypes.util
import os
import pathlib
import re
import signal
import struct
import subprocess
import sys
import time

ROOT = pathlib.Path(__file__).resolve().parents[2]
CLIENT = ROOT / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
HARNESS = CLIENT / "propulsion/SwivelTour.java"
BOOT = CLIENT / "VoidcraftClientBootstrap.java"
VIEW = CLIENT / "seat/SeatChaseView.java"
VIEW_ANCHOR = "    public static Optional<ChaseCamera.Pose> camera() {\n"
ANCHOR = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"

# A film is a list of steps: what is held, how the mouse moves each twentieth of a second, and for how long.
# "!" runs a command, "cam" holds the camera beside a part of her, "tap" presses a key once.
STOP = ("hold", "Control_L", 0, 0)
PUSHES = [("hold", key, 0, 0, seconds) for key, seconds in
          (("w", 2.5), ("s", 2.5), ("a", 2.5), ("d", 2.5), ("space", 2.5), ("c", 2.5), ("q", 2), ("e", 2))]
FILMS = {
    # Beside her stern, then beside an engine on her flank: every way a nozzle is asked to push.
    "stern": [("tap", "v"), ("cam", 9, 4, -39, 0.5, 0.5, -30)] + PUSHES + [STOP + (3,), ("cam",), ("tap", "v")],
    "flank": [("tap", "v"), ("cam", 14, 2.5, -31, 10, 0.5, -25.5)] + PUSHES + [STOP + (3,), ("cam",), ("tap", "v")],
    # From behind: ahead, a hard turn with the throttle open, a climb, and a stop.
    "flight": [("tap", "v"), ("hold", "w", 0, 0, 6), ("hold", "w", 60, 0, 5), ("hold", "w", 0, 0, 5),
               ("hold", "w", 0, -50, 3), ("hold", "w", -60, 20, 5), ("hold", "w", 0, 0, 4), STOP + (10,),
               ("tap", "v")],
    # The same stick in each: five seconds ahead, a turn with it held, then All Stop.
    "compare": [("tap", "v"), ("hold", "w", 0, 0, 5), ("hold", "w", 60, 0, 6), ("hold", "w", 0, 0, 5),
                STOP + (10,), ("tap", "v"), ("!", "voidcraftdev scenario swivel swap"), ("seat",), ("tap", "v"),
                ("hold", "w", 0, 0, 5), ("hold", "w", 60, 0, 6), ("hold", "w", 0, 0, 5), STOP + (10,),
                ("tap", "v"), ("!", "voidcraftdev scenario swivel swap"), ("seat",)],
}


class Hands:
    """XTest events: what a real keyboard and mouse send to the X server."""

    def __init__(self, display):
        self.x = c.CDLL(ctypes.util.find_library("X11"))
        self.t = c.CDLL(ctypes.util.find_library("Xtst"))
        self.x.XOpenDisplay.restype = c.c_void_p
        self.d = c.c_void_p(self.x.XOpenDisplay(display.encode()))
        self.x.XStringToKeysym.restype = c.c_ulong
        self.x.XDefaultRootWindow.restype = c.c_ulong
        # Xlib ends the whole program on any error otherwise, and the source tree would stay changed.
        self.handler = c.CFUNCTYPE(c.c_int, c.c_void_p, c.c_void_p)(lambda display, error: 0)
        self.x.XSetErrorHandler(self.handler)

    def focus(self):
        root, parent = c.c_ulong(), c.c_ulong()
        children, count = c.POINTER(c.c_ulong)(), c.c_uint()
        self.x.XQueryTree(self.d, c.c_ulong(self.x.XDefaultRootWindow(self.d)), c.byref(root), c.byref(parent),
                          c.byref(children), c.byref(count))
        for i in range(count.value):
            self.x.XSetInputFocus(self.d, c.c_ulong(children[i]), 1, c.c_ulong(0))
        self.x.XSync(self.d, 0)

    def key(self, name, down):
        code = self.x.XKeysymToKeycode(self.d, c.c_ulong(self.x.XStringToKeysym(name.encode())))
        self.t.XTestFakeKeyEvent(self.d, code & 255, int(down), c.c_ulong(0))
        self.x.XFlush(self.d)

    def move(self, dx, dy):
        self.t.XTestFakeRelativeMotionEvent(self.d, int(dx), int(dy), c.c_ulong(0))
        self.x.XFlush(self.d)


class Tour:
    def __init__(self, a, out):
        self.a, self.out, self.log = a, out, out / "client.log"
        self.began = {}
        self.game = None
        self.hands = None

    def seen(self, word, after=0):
        text = self.log.read_text(errors="replace")
        if "SWIVELTOUR FAILED" in text or "FAILED at step" in text or self.game.poll() is not None:
            sys.exit("FAIL: see " + str(self.log))
        return text.count(word) > after

    def until(self, word, seconds, after=0):
        end = time.time() + seconds
        while not self.seen(word, after):
            if time.time() > end:
                sys.exit(f"FAIL: no '{word}' in {seconds} s")
            time.sleep(0.3)

    def order(self, line):
        part = ROOT / "run/swivel-tour.part"
        part.write_text(line + "\n")
        part.rename(ROOT / "run/swivel-tour.txt")
        time.sleep(0.2)

    def play(self, name):
        film = subprocess.Popen(
            ["ffmpeg", "-y", "-loglevel", "error", "-f", "x11grab", "-draw_mouse", "0", "-video_size", self.a.size,
             "-framerate", self.a.fps, "-i", self.a.display, "-c:v", "libx264", "-preset", "ultrafast", "-crf", "20",
             "-pix_fmt", "yuv420p", str(self.out / f"{name}.mp4")], stdin=subprocess.DEVNULL)
        self.began[name] = time.time()
        with open(self.out / "steps.txt", "a") as notes:
            for step in FILMS[name]:
                notes.write(f"{name} {time.time() - self.began[name]:.1f} {step}\n")
                self.step(step)
        film.send_signal(signal.SIGINT)
        film.wait()

    def step(self, step):
        kind = step[0]
        if kind == "tap":
            self.hands.key(step[1], True)
            time.sleep(0.16)
            self.hands.key(step[1], False)
            time.sleep(0.4)
        elif kind == "cam":
            self.order(" ".join(map(str, step)))
        elif kind == "!":
            self.seats = self.log.read_text(errors="replace").count("SWIVELTOUR seated")
            self.order(step[1])
        elif kind == "seat":
            self.until("SWIVELTOUR seated", 60, self.seats)
            time.sleep(1.5)
        else:
            _, key, dx, dy, seconds = step
            self.hands.key(key, True)
            end = time.time() + seconds
            while time.time() < end:
                if dx or dy:
                    self.hands.move(dx, dy)
                time.sleep(0.05)
            self.hands.key(key, False)


def heard(tour, sound):
    """Puts each film's share of the sound under it. The file is written as it is played, so its end is now."""
    head = sound.open("rb").read(36)
    start = sound.stat().st_mtime - sound.stat().st_size / struct.unpack("<I", head[28:32])[0]
    for name, at in tour.began.items():
        film, whole = tour.out / f"{name}.mp4", tour.out / f"{name}-sound.mp4"
        if subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(film), "-ss", f"{max(0, at - start):.2f}",
                           "-i", str(sound), "-map", "0:v", "-map", "1:a", "-c:v", "libx264", "-crf", "23", "-preset",
                           "veryfast", "-c:a", "aac", "-shortest", str(whole)]).returncode:
            print(f"{name}: no sound added")


def main():
    parse = argparse.ArgumentParser()
    parse.add_argument("--out", default=str(ROOT / "build/reports/swivel-engine"))
    parse.add_argument("--films", default=",".join(FILMS))
    parse.add_argument("--size", default="960x540")
    parse.add_argument("--fps", default="24")
    parse.add_argument("--display", default=":86")
    a = parse.parse_args()
    out = pathlib.Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    (out / "steps.txt").unlink(missing_ok=True)
    if HARNESS.exists():
        sys.exit("FAIL: the harness is already in the source tree; a run was not cleaned up")
    source, view = BOOT.read_text(), VIEW.read_text()
    if ANCHOR not in source or VIEW_ANCHOR not in view:
        sys.exit("FAIL: the client bootstrap's tick registration or the chase view's camera moved")
    run = ROOT / "run"
    run.mkdir(exist_ok=True)
    subprocess.run(["rm", "-rf", str(run / "saves/swivel-tour")], check=True)
    options = run / "options.txt"
    kept = options.read_text() if options.exists() else None
    options.write_text("onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\nrenderDistance:6\n"
                       "simulationDistance:5\nnarrator:0\ntutorialStep:none\nenableVsync:false\nmaxFps:60\n"
                       "graphicsMode:0\nparticles:1\nrawMouseInput:false\nbobView:false\nsoundCategory_music:0.0\n")
    started = []
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(1))
    tour = Tour(a, out)
    failed = None
    try:
        HARNESS.write_text((pathlib.Path(__file__).parent / "SwivelTour.java.txt").read_text())
        BOOT.write_text(source.replace(
            ANCHOR, "        dev.voidcraft.adapter.fabric.client.propulsion.SwivelTour.register();\n" + ANCHOR, 1))
        VIEW.write_text(view.replace(VIEW_ANCHOR, VIEW_ANCHOR
                                     + "        var close = dev.voidcraft.adapter.fabric.client.propulsion.SwivelTour"
                                     + ".pose();\n        if (close.isPresent()) {\n            SELECTION.resolve(true);\n"
                                     + "            return close;\n        }\n", 1))
        started.append(subprocess.Popen(["Xvfb", a.display, "-screen", "0", a.size + "x24", "-nolisten", "tcp"],
                                        stderr=subprocess.DEVNULL))
        time.sleep(2)
        wide, high = a.size.split("x")
        # No sound device here: OpenAL writes what would be heard to a file instead, which is put with the pictures.
        sound = out / "sound.wav"
        sound.unlink(missing_ok=True)
        conf = out / "alsoft.conf"
        conf.write_text(f"[general]\ndrivers = wave\nfrequency = 44100\n[wave]\nfile = {sound}\n")
        env = dict(os.environ, DISPLAY=a.display, ALSOFT_CONF=str(conf), ALSOFT_DRIVERS="wave")
        with open(tour.log, "w") as log:
            tour.game = subprocess.Popen(
                ["./gradlew", "runClient", "--no-daemon", "--console=plain", "-Dorg.gradle.workers.max=3",
                 "-Dvoidcraft.devCommands=true", "-Dvoidcraft.bridgeDiagnostics=true",
                 f"--args=--width {wide} --height {high}"], cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT,
                start_new_session=True)
        tour.until("SWIVELTOUR ask", 400)
        tour.until("SWIVELTOUR seated", 300)
        tour.hands = Hands(a.display)
        tour.hands.focus()
        time.sleep(3)
        for name in a.films.split(","):
            tour.play(name)
        if sound.exists():
            heard(tour, sound)
    except SystemExit as stop:
        failed = stop
    finally:
        if tour.game and tour.game.poll() is None:
            os.killpg(tour.game.pid, signal.SIGTERM)
            try:
                tour.game.wait(20)
            except subprocess.TimeoutExpired:
                os.killpg(tour.game.pid, signal.SIGKILL)
        for process in started:
            process.terminate()
        HARNESS.unlink(missing_ok=True)
        BOOT.write_text(source)
        VIEW.write_text(view)
        if kept is not None:
            options.write_text(kept)
    text = tour.log.read_text(errors="replace")
    (out / "summary.txt").write_text("\n".join(re.findall(r"SWIVELTOUR.*", text)) + "\n")
    if failed:
        raise failed
    print("DONE")


if __name__ == "__main__":
    main()
