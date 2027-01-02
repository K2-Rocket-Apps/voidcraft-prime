#!/usr/bin/env python3
"""Flies and films the Halcyon fighter scenario (ADR-0196) in a real client with real keyboard and mouse events.

  python3 verification/halcyon-fighter-arena/run.py [--out DIR] [--parts "name:style:cameras:ACTIVITY:seconds ..."]
                                                    [--pad] [--size 960x540] [--fps 24]

Copies FighterTour.java.txt into the client for the run and takes it out again. Needs Java 17, Xvfb and ffmpeg, and
nothing else under Gradle meanwhile. Writes one MP4 a part, client.log and summary.txt.
"""
import argparse
import ctypes as c
import ctypes.util
import os
import pathlib
import re
import signal
import socket
import struct
import subprocess
import sys
import threading
import time

ROOT = pathlib.Path(__file__).resolve().parents[2]
CLIENT = ROOT / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
HARNESS = CLIENT / "fighter/FighterTour.java"
BOOT = CLIENT / "VoidcraftClientBootstrap.java"
ANCHOR = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
PARTS = ("arcade-rings:1:0:RINGS:25 arcade-fight:1:0:VETERAN:30 arcade-cockpit:1:2:VETERAN:25 "
         "simlite-fight:2:2:VETERAN:35 simlite-cockpit:2:2:VETERAN:20 "
         "dogfight-fight:3:2:VETERAN:35 dogfight-wide:3:1:ACE:25 dogfight-nose:3:2:WAVES:25")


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
        if name.startswith("Button"):
            self.t.XTestFakeButtonEvent(self.d, int(name[6:]), int(down), c.c_ulong(0))
        else:
            code = self.x.XKeysymToKeycode(self.d, c.c_ulong(self.x.XStringToKeysym(name.encode())))
            self.t.XTestFakeKeyEvent(self.d, code & 255, int(down), c.c_ulong(0))
        self.x.XFlush(self.d)

    def move(self, dx, dy):
        self.t.XTestFakeRelativeMotionEvent(self.d, dx, dy, c.c_ulong(0))
        self.x.XFlush(self.d)


def obey(hands, sock):
    while True:
        try:
            words = sock.recv(256).decode().split()
        except OSError:
            return
        if words[0] == "m":
            hands.move(int(words[1]), int(words[2]))
        elif words[0] == "k":
            hands.key(words[1], words[2] == "1")
        else:
            hands.key(words[1], True)
            threading.Timer(0.16, hands.key, (words[1], False)).start()


def heard(out, sound, began):
    """Puts each film's share of the sound under it. The file is written as it is played, so its end is now."""
    head = sound.open("rb").read(36)
    start = sound.stat().st_mtime - sound.stat().st_size / struct.unpack("<I", head[28:32])[0]
    for name, at in began.items():
        film, whole = out / f"{name}.mp4", out / f"{name}-sound.mp4"
        if subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(film), "-ss", f"{max(0, at - start):.2f}",
                           "-i", str(sound), "-map", "0:v", "-map", "1:a", "-c:v", "libx264", "-crf", "23", "-preset",
                           "veryfast", "-c:a", "aac", "-shortest", str(whole)]).returncode:
            print(f"{name}: no sound added")


def main():
    parse = argparse.ArgumentParser()
    parse.add_argument("--out", default=str(ROOT / "build/reports/halcyon-fighter-arena"))
    parse.add_argument("--parts", default=PARTS)
    parse.add_argument("--pad", action="store_true")
    parse.add_argument("--size", default="960x540")
    parse.add_argument("--fps", default="24")
    parse.add_argument("--display", default=":87")
    parse.add_argument("--timeout", type=int, default=1200)
    a = parse.parse_args()
    out = pathlib.Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    if HARNESS.exists():
        sys.exit("FAIL: the harness is already in the source tree; a run was not cleaned up")
    source = BOOT.read_text()
    if ANCHOR not in source:
        sys.exit("FAIL: the client bootstrap's tick registration moved")
    run = ROOT / "run"
    run.mkdir(exist_ok=True)
    subprocess.run(["rm", "-rf", str(run / "saves/fighter-tour")], check=True)
    options = run / "options.txt"
    kept = options.read_text() if options.exists() else None
    options.write_text("onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\nrenderDistance:6\n"
                       "simulationDistance:5\nnarrator:0\ntutorialStep:none\nenableVsync:false\nmaxFps:60\n"
                       "graphicsMode:0\nparticles:2\nrawMouseInput:false\nbobView:false\nsoundCategory_music:0.0\n")
    # The filming controller also hides the game's overlays unless this file is there.
    gui = run / "warp-gui.txt"
    if a.pad:
        gui.touch()
    started = []
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(1))
    game = None
    log_path = out / "client.log"
    try:
        HARNESS.write_text((pathlib.Path(__file__).parent / "FighterTour.java.txt").read_text())
        BOOT.write_text(source.replace(
            ANCHOR, "        dev.voidcraft.adapter.fabric.client.fighter.FighterTour.register();\n" + ANCHOR, 1))
        started.append(subprocess.Popen(["Xvfb", a.display, "-screen", "0", a.size + "x24", "-nolisten", "tcp"],
                                        stderr=subprocess.DEVNULL))
        time.sleep(2)
        wide, high = a.size.split("x")
        # No sound device here: OpenAL writes what would be heard to a file instead, which is put with the pictures.
        sound = out / "sound.wav"
        sound.unlink(missing_ok=True)
        conf = out / "alsoft.conf"
        conf.write_text(f"[general]\ndrivers = wave\nfrequency = 44100\n[wave]\nfile = {sound}\n")
        env = dict(os.environ, DISPLAY=a.display, FIGHTER_PARTS=a.parts, ALSOFT_CONF=str(conf), ALSOFT_DRIVERS="wave")
        args = ["./gradlew", "runClient", "--no-daemon", "--console=plain", "-Dorg.gradle.workers.max=3",
                "-Dvoidcraft.devCommands=true", "-Dvoidcraft.bridgeDiagnostics=true",
                f"--args=--width {wide} --height {high}"] + (["-Dvoidcraft.warp.film=true"] if a.pad else [])
        with open(log_path, "w") as log:
            game = subprocess.Popen(args, cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT,
                                    start_new_session=True)
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.bind(("127.0.0.1", 47196))
        hands = None
        film = None
        began = {}
        end = time.time() + a.timeout
        seen = 0
        while time.time() < end and game.poll() is None:
            time.sleep(0.3)
            text = log_path.read_text(errors="replace")
            lines = [line for line in text[seen:].splitlines() if "FIGHTERTOUR" in line or "FAILED at step" in line]
            seen = text.rfind("\n") + 1
            done = False
            for line in lines:
                if "FIGHTERTOUR ask" in line:
                    hands = Hands(a.display)
                    hands.focus()
                    threading.Thread(target=obey, args=(hands, sock), daemon=True).start()
                elif match := re.search(r"FIGHTERTOUR part (\S+)", line):
                    if film:
                        film.send_signal(signal.SIGINT)
                        film.wait()
                    began[match.group(1)] = time.time()
                    film = subprocess.Popen(
                        ["ffmpeg", "-y", "-loglevel", "error", "-f", "x11grab", "-draw_mouse", "0", "-video_size",
                         a.size, "-framerate", a.fps, "-i", a.display, "-c:v", "libx264", "-preset", "ultrafast",
                         "-crf", "22", "-pix_fmt", "yuv420p", str(out / (match.group(1) + ".mp4"))],
                        stdin=subprocess.DEVNULL)
                elif "FIGHTERTOUR DONE" in line or "FIGHTERTOUR FAILED" in line or "] FAILED at step" in line:
                    done = True
            if done:
                break
        if film:
            film.send_signal(signal.SIGINT)
            film.wait()
        sock.close()
        if sound.exists():
            heard(out, sound, began)
    finally:
        if game and game.poll() is None:
            os.killpg(game.pid, signal.SIGTERM)
            try:
                game.wait(20)
            except subprocess.TimeoutExpired:
                os.killpg(game.pid, signal.SIGKILL)
        for process in started:
            process.terminate()
        HARNESS.unlink(missing_ok=True)
        if a.pad:
            gui.unlink(missing_ok=True)
        BOOT.write_text(source)
        if kept is not None:
            options.write_text(kept)
    text = log_path.read_text(errors="replace")
    summary = "\n".join(re.sub(r"^.*FIGHTERTOUR", "FIGHTERTOUR", line) for line in text.splitlines()
                        if "FIGHTERTOUR" in line or "FIGHTER tick" in line)
    (out / "summary.txt").write_text(summary + "\n")
    print("\n".join(line for line in summary.splitlines() if " end " in line or "DONE" in line or "FAILED" in line))
    sys.exit(0 if "FIGHTERTOUR DONE" in text and "FIGHTERTOUR FAILED" not in text else 1)


if __name__ == "__main__":
    main()
