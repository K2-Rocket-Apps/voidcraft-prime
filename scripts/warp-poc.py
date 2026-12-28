#!/usr/bin/env python3
"""The warp proof of concept: the bridge demo Movie's normal warp in real Minecraft, ready to play.

One command boots a local dedicated server with the developer commands, builds the Endeavour in voidcraft:space,
opens a real client on this machine's own display, joins it, puts you on her bridge facing her bow, confirms a route
to Alpha Centauri and charges her warp field. Then the warp is yours:

    /voidcraftdev warp here engage      jump (stand anywhere aboard her)

or press ENGAGE on the Helm's warp panel. Walk round her while she is in warp, stand on her hull, or watch from
outside (stand off her before engaging: she leaves without you). When she arrives, the script turns her round and
charges her for the trip home; engage again whenever you like. Close the game window to stop everything.

    python scripts/warp-poc.py              play it
    python scripts/warp-poc.py --auto       play it, and she jumps by herself 15 s after each charge (you just watch)
    python scripts/warp-poc.py --film DIR   film it by itself into DIR from the Movie's own camera spots, a jump a view,
                                            and lay each beside the Movie, moment for moment, when --movie names its
                                            clips; --only side,bridge films just those views

The transit takes about 30 s, like the Movie's (seconds_per_light_year=5 for the Endeavour's light coils).
Run nothing else under Gradle meanwhile.
"""

from __future__ import annotations

import argparse
import glob
import math
import os
import queue
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RUN = ROOT / "run"
LEVEL = "voidcraft-warp-poc"
PLAYER = "Pilot"
GRADLEW = str(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"))


# The Movie's fixed cameras (movie.js DIR): right of her, above her and ahead of her, in her own axes.
SPOTS = {"front": (0.42, 0.16, 1.0), "side": (1.0, 0.14, 0.12), "behind": (-0.3, 0.34, -1.0),
         "above": (0.22, 1.0, -0.42)}
CAMERAS = ["cam-movie", "cam-front", "cam-side", "cam-behind", "cam-above"]
VIEWS = [*SPOTS, "arrive", "bridge", "hull", "turn", *CAMERAS]
# The Endeavour's longest measure, metres, and how many of them off the Movie stands (2.6 * 0.85 + 0.7).
LENGTH = 61
STAND_OFF = 2.91
# The Movie's clip for each view and when in it she snaps, seconds; she drops out 31 s later.
MOVIE = {"front": ("out-front.mp4", 11.83), "side": ("out-side.mp4", 15.03), "behind": ("out-behind.mp4", 13.10),
         "above": ("out-above.mp4", 12.47), "bridge": ("movie-you.mp4", 11.67)}
MOVIE_TRANSIT = 31.0
GOING = [-2.4, -1.6, -0.9, -0.3, 0.0, 0.07, 0.15, 0.3, 0.7, 1.4]
# How long her drive runs up before the jump, seconds, for each kind of warp.
SPIN_UP = {"normal": 3.0, "transwarp": 3.4, "riptide": 3.1}
COMING = [-0.4, -0.15, -0.05, 0.05, 0.2, 0.4, 0.7, 1.1, 1.8, 2.8]


class Log:
    """A process's output, kept and searchable while it runs."""

    def __init__(self, name: str, path: Path) -> None:
        self.name = name
        self.lines: list[str] = []
        self.times: list[float] = []
        self.lock = threading.Lock()
        self.file = open(path, "w", encoding="utf-8", errors="replace")

    def pump(self, stream) -> None:
        for raw in iter(stream.readline, b""):
            line = raw.decode("utf-8", errors="replace").rstrip("\r\n")
            with self.lock:
                self.lines.append(line)
                self.times.append(time.time())
            self.file.write(line + "\n")
            self.file.flush()

    def find(self, pattern: str, since: int = 0) -> re.Match | None:
        rx = re.compile(pattern)
        with self.lock:
            for line in self.lines[since:]:
                m = rx.search(line)
                if m:
                    return m
        return None

    def when(self, pattern: str, since: int = 0) -> float | None:
        """The wall-clock moment a line was printed."""
        rx = re.compile(pattern)
        with self.lock:
            for line, at in zip(self.lines[since:], self.times[since:]):
                if rx.search(line):
                    return at
        return None

    def mark(self) -> int:
        with self.lock:
            return len(self.lines)

    def wait(self, pattern: str, timeout: float, since: int = 0) -> re.Match | None:
        end = time.time() + timeout
        while time.time() < end:
            m = self.find(pattern, since)
            if m:
                return m
            time.sleep(0.25)
        return None


def gradle(task: str) -> list[str]:
    """The Gradle command for a run task. The dependency lock was written on Linux and pins Netty's epoll natives,
    which a Windows client classpath never resolves; on Windows only, this launcher's own run is let through with a
    lenient lock (an init script under build/, never committed). Everything else stays strict."""
    command = [GRADLEW, task, "--console=plain"]
    if os.name == "nt":
        init = ROOT / "build" / "warp-poc-lenient-locks.init.gradle"
        init.parent.mkdir(parents=True, exist_ok=True)
        init.write_text("import org.gradle.api.artifacts.dsl.LockMode\n"
                        "allprojects { afterEvaluate { dependencyLocking { lockMode = LockMode.LENIENT } } }\n")
        command += ["--init-script", str(init)]
    return command


def free_port() -> int:
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    port = s.getsockname()[1]
    s.close()
    return port


def ffmpeg() -> str | None:
    found = shutil.which("ffmpeg")
    if found:
        return found
    local = os.environ.get("LOCALAPPDATA", "")
    hits = glob.glob(os.path.join(local, "Microsoft", "WinGet", "Packages", "Gyan.FFmpeg*", "*", "bin", "ffmpeg.exe"))
    return hits[0] if hits else None


def prepare(port: int, film: bool) -> Path:
    (RUN / "config").mkdir(parents=True, exist_ok=True)
    shutil.rmtree(RUN / LEVEL, ignore_errors=True)
    (RUN / "eula.txt").write_text("eula=true\n")
    # About 30 s down the lane to Alpha Centauri on the Endeavour's light coils, as in the Movie; she drops out at rest.
    (RUN / "config" / "voidcraft-warp.properties").write_text(
        f"enabled=true\nseconds_per_light_year={os.environ.get('WARP_POC_SECONDS', '1.5') if film else 5}\narrival_standoff_metres=120000\narrival_speed=0\n")
    (RUN / "server.properties").write_text("\n".join([
        f"level-name={LEVEL}", "level-type=minecraft\\:flat", "generate-structures=false", "spawn-npcs=false",
        "spawn-animals=false", "spawn-monsters=false", f"view-distance={16 if film else 8}", "simulation-distance=6", "max-players=4",
        "online-mode=false", "enforce-secure-profile=false", "sync-chunk-writes=false", "server-ip=127.0.0.1",
        f"server-port={port}", ""]))
    client = RUN / "warp-poc-client"
    client.mkdir(parents=True, exist_ok=True)
    # The viewer's "use old sounds" setting: the classic Voidcraft set (no alarms); the warp's sounds play in it.
    (client / "config").mkdir(parents=True, exist_ok=True)
    (client / "config" / "voidcraft-sound-set.txt").write_text("classic\n")
    options = client / "options.txt"
    if not options.exists():
        options.write_text("gamma:1.0\ntutorialStep:none\nrenderDistance:10\nfov:0.0\nguiScale:2\n"
                           "onboardAccessibility:false\nskipMultiplayerWarning:true\n")
    # Filming needs its own view settings, and the game saves them: the player's are put aside, and are back in play.
    own = client / "options-play.txt"
    if film and not own.exists():
        shutil.copyfile(options, own)
    elif not film and own.exists():
        own.replace(options)
    # Filming runs with the game window in the background: it must not pause when it loses focus.
    keep = {"pauseOnLostFocus": "false"}
    if film:
        keep |= {"renderDistance": "16", "fov": "0.0", "bobView": "true", "fovEffectScale": "1.0"}
    lines = [l for l in options.read_text().splitlines() if l.split(":")[0] not in keep]
    options.write_text("\n".join(lines + [f"{k}:{v}" for k, v in keep.items()]) + "\n")
    return client


class Rig:
    def __init__(self, film: Path | None, movie: Path | None = None, only: list[str] | None = None) -> None:
        self.film = film
        self.times = False
        self.kind = "normal"
        self.movie = movie
        self.only = only or VIEWS
        self.reports = ROOT / "build" / "reports" / "warp-poc"
        self.reports.mkdir(parents=True, exist_ok=True)
        self.port = free_port()
        self.client_dir = prepare(self.port, film is not None)
        self.cue = self.client_dir / "warp-film.txt"
        self.cue.unlink(missing_ok=True)
        self.server_log = Log("server", self.reports / "server.log")
        self.client_log = Log("client", self.reports / "client.log")
        self.server: subprocess.Popen | None = None
        self.client: subprocess.Popen | None = None
        self.recorder: subprocess.Popen | None = None
        self.ears: subprocess.Popen | None = None
        self.take: Path | None = None
        self.ship = ""
        self.cell = (0, 0, 0)

    # -- processes ------------------------------------------------------------------------------------------------

    def boot(self) -> None:
        print("==> booting the server (a minute or two)", flush=True)
        self.see_far()
        self.server = subprocess.Popen(gradle("runServer") + ["-Dvoidcraft.devCommands=true", "-Dvoidcraft.environment=off"],
                                       cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                       stderr=subprocess.STDOUT)
        threading.Thread(target=self.server_log.pump, args=(self.server.stdout,), daemon=True).start()
        end = time.time() + 900
        while not self.server_log.find(r"For help, type"):
            if self.server.poll() is not None or time.time() > end:
                raise SystemExit("the server did not start: see " + str(self.reports / "server.log"))
            time.sleep(0.5)

    @staticmethod
    def see_far() -> None:
        """Valkyrien Skies sends a ship only to players within 128 m of her: too near to watch her jump from."""
        settings = ROOT / "run" / "config" / "valkyrienskies" / "vs-core-server.toml"
        if settings.exists():
            text = settings.read_text(encoding="utf-8")
            text = re.sub(r"(?m)^shipLoadDistance = .*$", "shipLoadDistance = 640.0", text)
            text = re.sub(r"(?m)^shipUnloadDistance = .*$", "shipUnloadDistance = 720.0", text)
            settings.write_text(text, encoding="utf-8")

    def say(self, command: str) -> None:
        assert self.server and self.server.stdin
        self.server.stdin.write((command + "\n").encode())
        self.server.stdin.flush()

    def join(self) -> None:
        print("==> opening the game window", flush=True)
        args = (f"--gameDir {self.client_dir} --username {PLAYER} --width 1600 --height 900 "
                f"--quickPlayMultiplayer 127.0.0.1:{self.port}")
        self.client = subprocess.Popen(gradle("runClient") + [f"--args={args}"]
                                       + (["-Dvoidcraft.warp.film=true"] if self.film else [])
                                       + (["-Dvoidcraft.warp.times=true"] if self.times else []), cwd=ROOT,
                                       stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        threading.Thread(target=self.client_log.pump, args=(self.client.stdout,), daemon=True).start()
        came = self.server_log.wait(rf"{PLAYER} joined the game|name={PLAYER}.*lost connection", 900)
        if not came or "joined" not in came.group(0):
            raise SystemExit("the game did not join: see " + str(self.reports / "client.log"))
        self.say(f"op {PLAYER}")
        self.say(f"gamemode creative {PLAYER}")

    # -- the ship -------------------------------------------------------------------------------------------------

    def build_ship(self) -> None:
        print("==> building the Endeavour in voidcraft:space", flush=True)
        mark = self.server_log.mark()
        self.say("execute in voidcraft:space run voidcraftdev ship spawn endeavour 600 64 40000")
        m = self.server_log.wait(r"spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\)", 900, mark)
        if not m:
            raise SystemExit("the Endeavour was not built: see the server log")
        self.ship = m.group(1)
        cx, cy, cz = (int(m.group(i)) for i in (2, 3, 4))
        # Behind her Helm, as far from where her pose is told as that spot is now, on her own axes: she moves on.
        px, py, pz, bx, bz = self.pose()
        ox, oz = cx + 0.5 - px, cz + 10.5 - pz
        self.seat = (ox * bz - oz * bx, cy + 2 - py, ox * bx + oz * bz)
        # The slab she was built on hangs in space under her and would be in every shot.
        for low in (60, 64, 68):
            self.say(f"execute in voidcraft:space run fill {cx - 40} {low} {cz - 60} {cx + 40} {low + 3} {cz + 40} air")
            self.say(f"execute in voidcraft:space run fill {cx - 40} {low} {cz + 41} {cx + 40} {low + 3} {cz + 140} air")

    def board(self, facing_bow: bool = True) -> None:
        # On her bridge behind the Helm, facing her bow out of the forward windows.
        px, py, pz, bx, bz = self.pose()
        right, up, ahead = self.seat
        self.say(f"execute in voidcraft:space run tp {PLAYER} {px + bz * right + bx * ahead:.2f} {py + up:.2f} "
                 f"{pz - bx * right + bz * ahead:.2f} {math.degrees(math.atan2(-bx, bz)):.1f} {2 if facing_bow else 0}")

    def state(self, wanted: str, timeout: float) -> bool:
        end = time.time() + timeout
        while time.time() < end:
            mark = self.server_log.mark()
            self.say(f"voidcraftdev warp {self.ship} inspect")
            if self.server_log.wait(rf"warp ship#{self.ship}: {wanted}", 3, mark):
                return True
        return False

    def charge(self, destination: str, limit: float = 120) -> bool:
        print(f"==> confirming a route to {destination} and charging her warp field", flush=True)
        self.say(f"voidcraftdev helm {self.ship} stop")
        self.state("IDLE", 90)
        self.say(f"voidcraftdev nav plan {self.ship} confirm {destination} fastest")
        time.sleep(2)
        if self.kind != "normal":
            # An order given in the same tick as the next one is dropped by it: this waits for its answer.
            mark = self.server_log.mark()
            self.say(f"voidcraftdev warp {self.ship} {self.kind}")
            if not self.server_log.wait(rf"WARP-COMMAND .*intent={self.kind.upper()} .*answer=NONE", 15, mark):
                raise SystemExit(f"her drive did not take {self.kind}")
        self.say(f"voidcraftdev warp {self.ship} arm")
        if not self.state("READY", limit):
            print("    the field did not come READY: `voidcraftdev warp here inspect` says why", flush=True)
            return False
        self.say(f"voidcraftdev warp {self.ship} confirm")
        time.sleep(1)
        return True

    def tell(self, text: str) -> None:
        safe = text.replace("\\", "\\\\").replace('"', '\\"')
        self.say(f'tellraw {PLAYER} {{"text":"{safe}","color":"aqua"}}')

    def engage(self) -> None:
        self.say(f"voidcraftdev warp {self.ship} engage")

    # -- filming --------------------------------------------------------------------------------------------------

    def record(self, name: str) -> None:
        """The game's own finished frames (WarpFilm), so nothing on the screen, a lock included, is in the take."""
        tool = ffmpeg()
        size = self.client_log.find(r"WARP-FILM size=(\d+x\d+)")
        if not tool or not size or not self.film:
            print("    cannot film: no ffmpeg, or the game has not said its size", flush=True)
            return
        self.film.mkdir(parents=True, exist_ok=True)
        out = self.film / f"{name}.mp4"
        port = free_port()
        self.recorder = subprocess.Popen(
            [tool, "-hide_banner", "-nostats", "-y", "-f", "rawvideo", "-pixel_format", "bgra", "-video_size",
             size.group(1), "-framerate", "30", "-use_wallclock_as_timestamps", "1", "-i",
             f"tcp://127.0.0.1:{port}?listen=1", "-c:v", "libx264", "-preset", "veryfast", "-crf", "18", "-pix_fmt",
             "yuv420p", "-vf", "vflip,fps=30,scale=trunc(iw/2)*2:trunc(ih/2)*2", str(out)],
            stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
            stderr=open(self.reports / f"ffmpeg-{name}.log", "w"))
        time.sleep(1)
        self.cue.write_text(str(port))
        self.take = out
        self.listen()
        time.sleep(1)
        print(f"    filming {out}", flush=True)

    def listen(self) -> None:
        """What the speakers play, recorded alongside (Windows loopback, through uv's throwaway environment)."""
        uv = shutil.which("uv")
        if not uv or not self.take:
            self.ears = None
            return
        stop = self.take.with_suffix(".stop")
        stop.unlink(missing_ok=True)
        self.ears = subprocess.Popen(
            [uv, "run", "--quiet", "--with", "soundcard", "--with", "numpy", "python",
             str(ROOT / "scripts" / "warp-sound" / "loopback.py"), str(self.take.with_suffix(".wav")), str(stop)],
            stdout=subprocess.DEVNULL, stderr=open(self.reports / "loopback.log", "a"))

    def cut(self) -> None:
        if self.recorder:
            if self.ears:
                self.take.with_suffix(".stop").write_text("")
            self.cue.unlink(missing_ok=True)
            try:
                self.recorder.wait(timeout=30)
            except subprocess.TimeoutExpired:
                self.recorder.kill()
            self.recorder = None
            if self.ears:
                try:
                    self.ears.wait(timeout=30)
                except subprocess.TimeoutExpired:
                    self.ears.kill()
                self.ears = None
                wav, video = self.take.with_suffix(".wav"), self.take
                if wav.exists():
                    mixed = video.with_name(video.stem + "-sound.mp4")
                    subprocess.run([ffmpeg(), "-loglevel", "error", "-y", "-i", str(video), "-i", str(wav),
                                    "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-shortest", str(mixed)])
                    if mixed.exists():
                        video.unlink()
                        mixed.rename(video)
                        wav.unlink()

    # -- runs -----------------------------------------------------------------------------------------------------

    def stage(self) -> None:
        self.boot()
        self.build_ship()
        self.join()
        time.sleep(6)
        self.board()
        time.sleep(8)

    def play(self, auto: float | None = None) -> None:
        self.stage()
        destination = "voidcraft:centauri"
        while True:
            ready = self.charge(destination, 45)
            if not ready:
                # The player may have flown a route of their own: from where they are now, the other way may be the one.
                destination = "voidcraft:sol" if "centauri" in destination else "voidcraft:centauri"
                ready = self.charge(destination)
            if ready:
                print("==> READY. In the game: /voidcraftdev warp here engage (or ENGAGE on the Helm's warp panel)",
                      flush=True)
                self.tell("Warp field charged for " + ("Alpha Centauri" if "centauri" in destination else "Sol")
                          + ". Type /voidcraftdev warp here engage to jump.")
                if auto is not None:
                    self.tell(f"Auto: she jumps by herself in {auto:.0f} s. Stand where you want to watch from.")
                    time.sleep(max(0.0, auto - 5))
                    self.tell("Auto: jumping in 5 s.")
                    time.sleep(5)
                    self.engage()
            mark = self.server_log.mark()
            while not self.server_log.find(rf"WARP-ARRIVE ship=ship#{self.ship}", mark):
                if self.client and self.client.poll() is not None:
                    return
                time.sleep(1)
            time.sleep(4)
            destination = "voidcraft:sol" if "centauri" in destination else "voidcraft:centauri"

    def pose(self) -> tuple[float, float, float, float, float]:
        """Where she is: x, y, z and her bow's level direction (bx, bz)."""
        mark = self.server_log.mark()
        self.say(f"voidcraftdev inspect flight {self.ship}")
        m = self.server_log.wait(r"pose: at \((-?[\d.]+), (-?[\d.]+), (-?[\d.]+)\) heading (-?[\d.]+)", 10, mark)
        if not m:
            raise SystemExit("could not find her")
        px, py, pz, heading = (float(v) for v in m.groups())
        h = math.radians(heading)
        return px, py, pz, -math.sin(h), math.cos(h)

    def wait_arrival(self, mark: int, limit: float = 150) -> None:
        end = time.time() + limit
        while not self.server_log.find(rf"WARP-ARRIVE ship=ship#{self.ship}", mark) and time.time() < end:
            self.alive()
            time.sleep(0.5)

    def film_it(self) -> None:
        """One jump a view, each from the Movie's own camera."""
        self.boot()
        self.join()
        self.build_ship()
        time.sleep(4)
        self.say(f"title {PLAYER} times 0 1 0")
        destinations = ["voidcraft:centauri", "voidcraft:sol"]
        for n, view in enumerate(self.only):
            print(f"==> {view}", flush=True)
            if view in ("bridge", "hull", *CAMERAS):
                self.say(f"gamemode creative {PLAYER}")
            self.shoot(view, destinations[n % 2])

    def spot(self, view: str, x: float, y: float, z: float, bx: float, bz: float) -> None:
        """Stands the camera where the Movie's stands, looking at her middle."""
        right, up, ahead = SPOTS[view]
        far = LENGTH * STAND_OFF / math.sqrt(right * right + up * up + ahead * ahead)
        # Her model's own x is (bz, -bx) on a level compass when her bow, its z, is (bx, bz).
        ex = x + (bz * right + bx * ahead) * far
        ey = y + up * far
        ez = z + (-bx * right + bz * ahead) * far
        self.say(f"gamemode spectator {PLAYER}")
        self.say(f"execute in voidcraft:space run tp {PLAYER} {ex:.2f} {ey - 1.62:.2f} {ez:.2f} "
                 f"facing {x:.2f} {y - 1.62:.2f} {z:.2f}")

    def before_the_way_out(self, x: float, y: float, z: float, bx: float, bz: float) -> None:
        """Stands ahead of where she will come to, looking back past it at what she comes out of."""
        right, up, ahead, look = 1.8 * LENGTH, 0.4 * LENGTH, 2.5 * LENGTH, -2.0 * LENGTH
        self.say(f"gamemode spectator {PLAYER}")
        self.say(f"execute in voidcraft:space run tp {PLAYER} {x + bz * right + bx * ahead:.2f} {y + up - 1.62:.2f} "
                 f"{z - bx * right + bz * ahead:.2f} facing {x + bx * look:.2f} {y - 1.62:.2f} {z + bz * look:.2f}")

    def shoot(self, view: str, destination: str) -> None:
        aboard = view in ("bridge", "hull", *CAMERAS)
        if view == "turn":
            # Her swing onto her lane while she charges, from above her quarter.
            px, py, pz, bx, bz = self.pose()
            self.spot("behind", px, py, pz, bx, bz)
            time.sleep(4)
            self.record(view)
            self.charge(destination)
            time.sleep(2)
            self.cut()
            self.engage()
            self.wait_arrival(self.server_log.mark())
            time.sleep(3)
            return
        if aboard:
            self.board()
            time.sleep(3)
        if view == "hull":
            px, py, pz, bx, bz = self.pose()
            self.say(f"execute as {PLAYER} at @s run tp @s ~ ~14 ~ facing {px + bx * 400:.1f} ~ {pz + bz * 400:.1f}")
            time.sleep(4)
        if not self.charge(destination):
            raise SystemExit("could not charge her field for " + destination)
        px, py, pz, bx, bz = self.pose()
        if not aboard:
            self.spot("side" if view == "arrive" else view, px, py, pz, bx, bz)
            time.sleep(5)
        if view in CAMERAS:
            (self.client_dir / "warp-film-camera.txt").write_text(view.removeprefix("cam-").upper())
            time.sleep(1)
        self.record(view)
        time.sleep(1.5)
        mark, seen = self.server_log.mark(), self.client_log.mark()
        self.engage()
        if view == "arrive":
            there = self.server_log.wait(rf"WARP-PREPARE ship=ship#{self.ship} arrival \d+ chunks round "
                                         rf"\[(-?\d+), (-?\d+)\]", 15, mark)
            self.server_log.wait(rf"WARP-EVENT ship=ship#{self.ship} kind=DEPART", 15, mark)
            time.sleep(1)
            if there:
                ax, az = int(there.group(1)) * 16 + 8, int(there.group(2)) * 16 + 8
                if self.kind != "normal":
                    self.before_the_way_out(ax, py, az, bx, bz)
                else:
                    self.spot("side", ax, py, az, bx, bz)
        self.wait_arrival(mark)
        time.sleep(4.5 if aboard or view == "arrive" else 0.5)
        self.alive()
        clip = self.take
        self.cut()
        began = self.client_log.when(r"WARP-CLIENT (event=ENGAGE|state=ENGAGING)", seen)
        ended = self.client_log.when(r"WARP-CLIENT (event=(ARRIVE|DROP_OUT)|state=(ARRIVING|DROPPING_OUT|COOLDOWN))",
                                     seen)
        if clip and began and view != "arrive":
            self.sheet(view, "going", clip, began + SPIN_UP[self.kind], GOING)
        if clip and ended and (aboard or view == "arrive"):
            self.sheet(view, "coming", clip, ended, COMING)

    def sheet(self, view: str, part: str, clip: Path, moment: float, clocks: list[float]) -> None:
        """The game's frames under the Movie's, at the same moments of the jump."""
        log = (self.reports / f"ffmpeg-{view}.log").read_text(errors="replace")
        start = re.search(r"start: (\d+\.\d+)", log)
        if not start:
            print(f"    no start time for {clip}", flush=True)
            return
        tool, width = ffmpeg(), 380
        at = moment - float(start.group(1))
        print(f"    {view} {part}: the moment is {at:.2f} s into {clip.name}", flush=True)
        rows = [(clip, at)]
        name, snap = MOVIE.get("side" if view == "arrive" else view, (None, 0.0))
        if self.movie and name and self.kind == "normal":
            rows.insert(0, (self.movie / name, snap + (MOVIE_TRANSIT if part == "coming" else 0.0)))
        inputs, joins = [], []
        half = len(clocks) // 2
        for row in (0, 1):
            for source, zero in rows:
                for k in clocks[row * half:(row + 1) * half]:
                    inputs += ["-ss", f"{max(0.0, zero + k):.3f}", "-i", str(source)]
        count = len(inputs) // 4
        height = 214
        for i in range(count):
            joins.append(f"[{i}:v]scale={width}:{height}:force_original_aspect_ratio=decrease,"
                         f"pad={width}:{height}:(ow-iw)/2:(oh-ih)/2,setsar=1,trim=end_frame=1[v{i}]")
        grid = "|".join(f"{(i % half) * (width + 4)}_{(i // half) * (height + 4)}" for i in range(count))
        graph = ";".join(joins) + ";" + "".join(f"[v{i}]" for i in range(count)) + \
            f"xstack=inputs={count}:layout={grid}:fill=gray"
        out = clip.with_name(f"{view}-{part}.jpg")
        subprocess.run([tool, "-loglevel", "error", "-y", *inputs, "-filter_complex", graph, "-frames:v", "1",
                        "-q:v", "3", str(out)])

    def alive(self) -> None:
        if self.client and self.client.poll() is not None:
            self.cut()
            raise SystemExit("the game closed: see build/reports/warp-poc/client.log and its crash report")

    def stop(self) -> None:
        self.cut()
        if self.server and self.server.poll() is None:
            try:
                self.say("stop")
                self.server.wait(timeout=60)
            except Exception:
                self.server.kill()
        if self.client and self.client.poll() is None:
            self.close(self.client)

    @staticmethod
    def close(process: subprocess.Popen) -> None:
        """Ends a Gradle run and the game under it; ending Gradle alone leaves the game's window open."""
        if os.name == "nt":
            subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"], capture_output=True)
        else:
            process.terminate()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--film", type=Path, help="film a jump a view, by itself, into this directory")
    parser.add_argument("--auto", nargs="?", type=float, const=15.0, default=None, metavar="SECONDS",
                        help="jump by herself this many seconds after each charge (default 15)")
    parser.add_argument("--only", help="with --film: only these views, by name: " + ", ".join(VIEWS))
    parser.add_argument("--movie", type=Path, help="with --film: the Movie's clips, to lay each view beside")
    args = parser.parse_args()
    only = [v.strip() for v in args.only.split(",")] if args.only else None
    if only and not set(only) <= set(VIEWS):
        parser.error("--only takes: " + ", ".join(VIEWS))
    rig = Rig(args.film, args.movie, only)
    try:
        if args.film:
            rig.film_it()
        else:
            rig.play(args.auto)
    except KeyboardInterrupt:
        pass
    finally:
        rig.stop()
    return 0


if __name__ == "__main__":
    sys.exit(main())
