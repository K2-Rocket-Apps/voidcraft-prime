#!/usr/bin/env python3
"""Build a dev-only client witness and capture the Standard/Endeavour crew console acceptance steps."""

import argparse
import json
import os
from pathlib import Path
import re
import shutil
import signal
import struct
import subprocess
import tempfile
import time
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "verification/space-visuals/SpaceVisualsWitness.java.txt"


def prepare(client_dir, classpath_file):
    """Package the existing witness independently of the mod, using the named Loom client classpath."""
    jar = client_dir / "mods/repair-drone-ui-witness.jar"
    jar.parent.mkdir(parents=True, exist_ok=True)
    if jar.exists():
        raise FileExistsError(f"{jar} already exists")
    with tempfile.TemporaryDirectory() as scratch:
        tmp = Path(scratch)
        source = tmp / "SpaceVisualsWitness.java"
        shutil.copyfile(SOURCE, source)
        init = tmp / "DroneUiWitness.java"
        init.write_text("package dev.voidcraft.evidence;\n"
                        "public final class DroneUiWitness implements net.fabricmc.api.ClientModInitializer {\n"
                        "    public void onInitializeClient() {\n"
                        "        dev.voidcraft.adapter.fabric.client.SpaceVisualsWitness.register();\n"
                        "    }\n}\n")
        classes = tmp / "classes"
        classes.mkdir()
        cp = classpath_file.read_text().strip()
        if not cp:
            raise ValueError("Empty client classpath")
        javac = Path(os.environ["JAVA_HOME"]) / "bin/javac" if os.environ.get("JAVA_HOME") else "javac"
        arguments = tmp / "javac.args"
        arguments.write_text("\n".join(json.dumps(str(a)) for a in
                                        ["--release", "17", "-proc:none", "-cp", cp, "-d", classes, source, init]))
        subprocess.run([javac, "@" + str(arguments)], check=True)
        with zipfile.ZipFile(jar, "x") as archive:
            archive.writestr("fabric.mod.json", json.dumps({
                "schemaVersion": 1, "id": "repair_drone_ui_witness", "version": "1.0.0", "environment": "client",
                "entrypoints": {"client": ["dev.voidcraft.evidence.DroneUiWitness"]},
                "depends": {"fabricloader": "*", "voidcraft": "*"}
            }))
            for file in classes.rglob("*.class"):
                archive.write(file, file.relative_to(classes))
    return jar


class Operator:
    def __init__(self, directory, log, output):
        self.directory = directory
        self.log = log
        self.output = output
        self.controls = directory / "visuals-witness-control.txt"
        self.seq = int(time.time() * 1000)

    def do(self, command, timeout=20):
        self.seq += 1
        start = self.log.stat().st_size
        with self.controls.open("a", encoding="utf-8") as handle:
            handle.write(f"{self.seq} {command}\n")
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            with self.log.open("rb") as handle:
                handle.seek(start)
                text = handle.read().decode(errors="replace")
            found = re.search(rf"VISUALS-WITNESS {self.seq} .*? -> ([^\r\n]*)", text)
            if found:
                return found[1], text
            time.sleep(.1)
        raise TimeoutError(f"Witness did not answer {command!r}; see {self.log}")

    def wait(self, command, pattern, timeout=30):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            result, lines = self.do(command)
            match = re.search(pattern, result + "\n" + lines)
            if match:
                return match
            time.sleep(.3)
        raise RuntimeError(f"Expected {pattern!r} from {command!r}: {result}")

    def click(self, label):
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline:
            reply, _ = self.do("click " + label.replace(" ", "_"))
            if reply.startswith("clicked "):
                return
            time.sleep(.25)
        _, widgets = self.do("screen controls")
        available = [line for line in widgets.splitlines() if "WITNESS SCREEN controls " in line]
        raise RuntimeError(f"{label!r}: {reply}; {available}")

    def image(self, name):
        # A widget click runs on the client tick; let the new screen reach the framebuffer.
        time.sleep(.5)
        tag = f"drone-ui-{self.seq}-{name}"
        self.do("shot " + tag)
        path = self.directory / "screenshots" / f"{tag}.png"
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            if path.is_file() and path.read_bytes().endswith(bytes.fromhex("49454e44ae426082")):
                dest = self.output / f"minecraft-{name}.png"
                shutil.copyfile(path, dest)
                print(f"Captured {dest}", flush=True)
                return
            time.sleep(.1)
        raise RuntimeError(f"Incomplete framebuffer capture {path}")


def wave_marker(source):
    """Locate the next stereo PCM frame written by the recording client's OpenAL Soft wave backend."""
    with source.open("rb") as handle:
        header = handle.read(12)
        if header[:4] != b"RIFF" or header[8:] != b"WAVE":
            raise ValueError(f"{source} is not a RIFF WAVE")
        pcm = False
        while chunk := handle.read(8):
            tag, size = struct.unpack("<4sI", chunk)
            if tag == b"fmt ":
                fmt = handle.read(size)
                kind, channels, rate, _, alignment, bits = struct.unpack_from("<HHIIHH", fmt)
                pcm = kind == 1 or (kind == 0xfffe and fmt[24:40] == bytes.fromhex("0100000000001000800000aa00389b71"))
                if not pcm or (channels, rate, alignment, bits) != (2, 48000, 4, 16):
                    raise ValueError(f"{source} must contain stereo 48 kHz signed 16-bit PCM")
                handle.seek(size % 2, 1)
            elif tag == b"data":
                if not pcm:
                    raise ValueError(f"No PCM format before sample data in {source}")
                start = handle.tell()
                return start + (source.stat().st_size - start) // 4 * 4
            else:
                handle.seek(size + size % 2, 1)
    raise ValueError(f"No sample data in {source}")


def attach_wave(video, wave, offset, capture_log, wall_time):
    """Mux the matching mix interval without re-encoding any recorded frame."""
    capture_log.seek(0)
    line = re.search(rb"Duration: N/A, start: (\d+\.\d+)", capture_log.read())
    if line is None:
        raise RuntimeError("Missing X11 first-frame timestamp")
    start = offset + round((float(line[1]) - wall_time) * 48000) * 4
    duration = float(subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration",
                     "-of", "default=nw=1:nk=1", str(video)], text=True))
    end = start + round(duration * 48000) * 4
    deadline = time.monotonic() + 3
    while wave.stat().st_size < end and time.monotonic() < deadline:
        time.sleep(.05)
    if start < 0 or wave.stat().st_size < end:
        raise RuntimeError("The recording client's audio mix does not cover the recorded video")
    fd, name = tempfile.mkstemp(dir=video.parent, suffix=".mp4")
    os.close(fd)
    try:
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", str(video), "-f", "s16le", "-ar", "48000",
                        "-ac", "2", "-skip_initial_bytes", str(start), "-i", str(wave), "-map", "0:v:0",
                        "-map", "1:a:0", "-t", str(duration), "-c:v", "copy", "-c:a", "aac", "-b:a", "160k",
                        "-movflags", "+faststart", name], check=True)
        os.replace(name, video)
    finally:
        Path(name).unlink(missing_ok=True)


def capture(server, origin, ship, player, client_dir, client_log, output, display=None, manual_damage=None,
            audio_wave=None):
    """Visit both consoles. Pass a server-side damage callback to also exercise manual repair from the Work tab."""
    output.mkdir(parents=True, exist_ok=True)
    ui = Operator(client_dir, client_log, output)
    ui.do("hidegui off")

    def open_seat(dx, dz, stand_x, stand_z, console, screen):
        x, y, z = origin
        server.send(f"tp {player} {x + stand_x + .5} {y + 2} {z + stand_z + .5} "
                    f"facing {x + dx + .5} {y + 2.5 - 1.62} {z + dz + .5}")
        # A busy server may acknowledge a command before the client receives its teleport.
        position = rf"{x + stand_x + .5:.1f},-?[0-9.]+,{z + stand_z + .5:.1f}"
        ui.wait("report station", rf"REPORT station pos=\({position}\)")
        time.sleep(.5)
        reply, _ = ui.do("usecross")
        if f"block.voidcraft.{console}_console" not in reply:
            raise RuntimeError(f"Expected {console} at the crosshair: {reply}")
        ui.wait("screen attendance", rf"SCREEN attendance {screen}")
        ui.wait("drone-feedback", rf"ship={ship} locked=false auto=\w+ units=1")

    recorder = None
    recording_log = None
    video = output / "minecraft-endeavour-console-cycle.mp4"
    if display:
        info = subprocess.check_output(["xdpyinfo", "-display", display], text=True)
        size = re.search(r"dimensions:\s*(\d+x\d+)", info)[1]
        if audio_wave is not None:
            offset = wave_marker(audio_wave)
            wall_time = time.time()
            recording_log = tempfile.TemporaryFile()
        recorder = subprocess.Popen(["ffmpeg", "-nostdin", "-loglevel", "info" if recording_log else "error", "-n", "-f", "x11grab", "-framerate",
                                     "30", "-video_size", size, "-i", display, "-c:v", "libx264", "-preset",
                                     "veryfast", "-pix_fmt", "yuv420p", str(video)], stderr=recording_log)
    try:
        # The installed Standard's dock is (5, 2, -13); its Endeavour roof leaves close at Y=5.
        # Capture both sides of those leaves before visiting a station or issuing a fleet order.
        x, y, z = origin
        server.send("time set noon")
        server.send(f"gamemode spectator {player}")
        ui.do("hidegui on")
        server.send(f"tp {player} {x + 10.5} {y + 10} {z - 17.5} facing {x + 5.5} {y + 4} {z - 12.5}")
        time.sleep(2)
        ui.do("aim 45 48")
        ui.do("drone-hull refresh")
        # A late join can track the drone tens of seconds before VS has a compiled mesh for its carrier.
        ui.wait("drone-hull", r"drawable=[1-9]\d* bays=[1-9]\d*", timeout=90)
        ui.image("endeavour-installed-bay-roof")
        server.send(f"tp {player} {x + 5.55} {y + 2.1} {z - 10.9} facing {x + 5.5} {y + 1.1} {z - 13.1}")
        time.sleep(2)
        ui.image("endeavour-installed-cradle")
        ui.do("hidegui off")
        server.send(f"gamemode creative {player}")
        open_seat(-5, 11, -3, 11, "damage_control", "DamageControlConsoleScreen")
        ui.click("DRONES")
        ui.wait("screen fleet", r"SCREEN fleet DroneConsoleScreen.*\[Launch\]")
        ui.image("endeavour-fleet")
        ui.click("Dispatch")
        auto, _ = ui.do("drone-feedback")
        original = re.search(r"auto=(true|false)", auto)[1] == "true"
        if original:
            control = ui.wait("screen dispatch", r"SCREEN dispatch DroneConsoleScreen.*?\[([^\[\]]*?Auto[^\[\]]*?ON)\]")
            ui.click(control[1])
            ui.wait("drone-feedback", r"auto=false .*feedback=accepted.AUTO")
        ui.image("endeavour-manual-dispatch")
        ui.click("Fleet")
        ui.click("Launch")
        ui.wait("drone-feedback", r"feedback=fault.task_unavailable")
        ui.image("endeavour-launch-refusal")
        ui.click("Work orders")
        ui.image("endeavour-work-orders")
        ui.click("Stores")
        ui.image("endeavour-stores")
        if manual_damage is not None:
            # The callback commits real damage through the ordinary server path, with AUTO still off.
            manual_damage()
            ui.click("Work orders")
            ui.wait("screen work", r"SCREEN work DroneConsoleScreen.*\[Assign to drone\]")
            ui.image("endeavour-selected-work-order")
            ui.click("Assign to drone")
            ui.wait("drone-feedback", r"feedback=accepted.ASSIGN")
            ui.image("endeavour-manual-assignment")
            # The server can commit a 30-tick repair between client renders. Keep the whole witness
            # window, so an observed post-commit state remains valid while its PNG is written.
            mark = server.mark()
            deadline = time.monotonic() + 180
            active_frame = False
            while time.monotonic() < deadline:
                server.send(f"voidcraftdev drones {ship}")
                if server.wait(r"grade=STANDARD .*state=(VERIFYING|RETRACT_TOOLS)", .15, since=mark):
                    break
                if not active_frame and server.wait(r"grade=STANDARD .*state=REPAIRING", .1, since=mark):
                    ui.image("endeavour-active-work-order")
                    active_frame = True
            else:
                raise RuntimeError("No committed repair verification/retraction followed the manual order")
            ui.click("Stores")
            ui.image("endeavour-stores-after-repair")
        if original:
            ui.click("Dispatch")
            control = ui.wait("screen dispatch", r"SCREEN dispatch DroneConsoleScreen.*?\[([^\[\]]*?Auto[^\[\]]*?OFF)\]")
            ui.click(control[1])
            ui.wait("drone-feedback", r"auto=true .*feedback=accepted.AUTO")
        ui.do("close")
        ui.do("close")
        open_seat(0, 12, 0, 10, "captain", "CaptainConsoleScreen")
        ui.image("endeavour-msd")
        marker = ui.wait("drone-marker first", r"marker (\d+) x=(\d+) y=(\d+)")
        ui.do(f"mouse {marker[2]} {marker[3]}")
        ui.wait("screen selected", r"SCREEN selected DroneConsoleScreen.*\[Emergency recall\]")
        ui.image("endeavour-msd-selected-drone")
        ui.do("close")
        match = ui.wait("screen msd", r"SCREEN msd CaptainConsoleScreen.*?\[(Drones\s+[01] / 1 out)\]")
        ui.click(match[1])
        ui.wait("screen captain", r"SCREEN captain DroneConsoleScreen.*\[Emergency recall\]")
        ui.click("Emergency recall")
        ui.wait("drone-feedback", r"feedback=accepted.EMERGENCY_RECALL")
        ui.image("endeavour-captain-recall")
        ui.do("close")
        ui.do("close")
    finally:
        if recorder is not None:
            recorder.send_signal(signal.SIGINT)
            status = recorder.wait(timeout=15)
            if status not in (0, 255) or not video.is_file() or video.stat().st_size < 1024:
                raise RuntimeError(f"Screen recording failed ({status})")
            if recording_log:
                with recording_log:
                    attach_wave(video, audio_wave, offset, recording_log, wall_time)
    print(f"PASS Standard/Endeavour Damage Control and Captain console interactions: {output}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--client-dir", type=Path, required=True, help="Disposable recording client's game directory")
    parser.add_argument("--classpath-file", type=Path, required=True, help="Dev client's named Java classpath")
    args = parser.parse_args()
    print(prepare(args.client_dir, args.classpath_file))
