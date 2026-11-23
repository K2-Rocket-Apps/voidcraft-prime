#!/usr/bin/env python3
"""Build a dev-only client witness and capture the Standard/Endeavour crew console acceptance steps."""

import argparse
import json
import os
from pathlib import Path
import re
import shutil
import signal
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
        reply, _ = self.do("click " + label.replace(" ", "_"))
        if not reply.startswith("clicked "):
            raise RuntimeError(f"{label!r}: {reply}")

    def image(self, name):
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


def capture(server, origin, ship, player, client_dir, client_log, output, display=None):
    """Call after commissioning, before the damage strike. Restore automatic dispatch before returning."""
    output.mkdir(parents=True, exist_ok=True)
    ui = Operator(client_dir, client_log, output)
    ui.do("hidegui off")

    def open_seat(dx, dz, stand_x, stand_z, console, screen):
        x, y, z = origin
        server.send(f"tp {player} {x + stand_x + .5} {y + 2} {z + stand_z + .5} "
                    f"facing {x + dx + .5} {y + 2.5 - 1.62} {z + dz + .5}")
        time.sleep(2)
        reply, _ = ui.do("usecross")
        if f"block.voidcraft.{console}_console" not in reply:
            raise RuntimeError(f"Expected {console} at the crosshair: {reply}")
        ui.wait("screen attendance", rf"SCREEN attendance {screen}")
        ui.wait("drone-feedback", rf"ship={ship} locked=false auto=\w+ units=1")

    recorder = None
    video = output / "minecraft-endeavour-console-cycle.mp4"
    if display:
        info = subprocess.check_output(["xdpyinfo", "-display", display], text=True)
        size = re.search(r"dimensions:\s*(\d+x\d+)", info)[1]
        recorder = subprocess.Popen(["ffmpeg", "-nostdin", "-loglevel", "error", "-n", "-f", "x11grab", "-framerate",
                                     "30", "-video_size", size, "-i", display, "-c:v", "libx264", "-preset",
                                     "veryfast", "-pix_fmt", "yuv420p", str(video)])
    try:
        server.send(f"gamemode creative {player}")
        open_seat(-5, 11, -3, 11, "damage_control", "DamageControlConsoleScreen")
        ui.click("DRONES")
        ui.wait("screen fleet", r"SCREEN fleet DroneConsoleScreen.*\[Launch\]")
        ui.image("endeavour-fleet")
        ui.click("Dispatch")
        auto, _ = ui.do("drone-feedback")
        original = re.search(r"auto=(true|false)", auto)[1] == "true"
        if original:
            ui.click("Auto  ON")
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
        if original:
            ui.click("Dispatch")
            ui.click("Auto  OFF")
            ui.wait("drone-feedback", r"auto=true .*feedback=accepted.AUTO")
        ui.do("close")
        ui.do("close")
        open_seat(0, 12, 0, 10, "captain", "CaptainConsoleScreen")
        ui.image("endeavour-msd")
        match = ui.wait("screen msd", r"SCREEN msd CaptainConsoleScreen.*?\[(Drones\s+0 / 1 out)\]")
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
    print(f"PASS Standard/Endeavour Damage Control and Captain console interactions: {output}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--client-dir", type=Path, required=True, help="Disposable recording client's game directory")
    parser.add_argument("--classpath-file", type=Path, required=True, help="Dev client's named Java classpath")
    args = parser.parse_args()
    print(prepare(args.client_dir, args.classpath_file))
