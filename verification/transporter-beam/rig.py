#!/usr/bin/env python3
"""Runs the transporter beam rig (#1114) in a real development client: see README.md.

  rig.py start            put the rig in, start the client, wait for its room
  rig.py do "at 24" ...   give it commands and wait until it has done them
  rig.py shaders          load the shaders again from the source tree
  rig.py stop             close the client this started, and take the rig out
"""
import os
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CLIENT = ROOT / "modules/voidcraft-adapter-fabric-client/src/main"
JAVA = CLIENT / "java/dev/voidcraft/adapter/fabric/client"
SOURCE = Path(__file__).with_name("TransporterBeamRig.java.txt")
PLACE = JAVA / "transporter/look/TransporterBeamRig.java"
BOOTSTRAP = JAVA / "VoidcraftClientBootstrap.java"
ENTRY = "public void onInitializeClient() {"
CALL = "\n        dev.voidcraft.adapter.fabric.client.transporter.look.TransporterBeamRig.register();"
GAME = ROOT / "run/transporter-beam-rig"
LOG = ROOT / "build/reports/transporter-beam/client.log"
PID = GAME / "rig.pid"
WITNESS = ROOT / "verification/transporter-same-ship/TransporterSameShipWitness.java.txt"
WITNESS_PLACE = JAVA / "transporter/TransporterSameShipWitness.java"
WITNESS_CALL = "\n        dev.voidcraft.adapter.fabric.client.transporter.TransporterSameShipWitness.register();"
SHADERS = "assets/voidcraft/shaders/core"


def log():
    return LOG.read_text("utf-8", errors="replace") if LOG.exists() else ""


def wait_for(pattern, seconds, after=0):
    until = time.time() + seconds
    while time.time() < until:
        text = log()[after:]
        if re.search(pattern, text):
            return text
        if re.search(r"BUILD FAILED|RIG FAILED|Game crashed", text):
            sys.exit("\n".join(re.findall(r".*(?:error:|FAILED|crashed).*(?:\n.*){0,3}", text)[:12]))
        time.sleep(0.4)
    sys.exit(f"nothing said {pattern!r} in {seconds} s:\n" + log()[-3000:])


def install(here):
    text = BOOTSTRAP.read_text("utf-8")
    if here and CALL not in text:
        shutil.copy(SOURCE, PLACE)
        shutil.copy(WITNESS, WITNESS_PLACE)
        BOOTSTRAP.write_text(text.replace(ENTRY, ENTRY + CALL + WITNESS_CALL, 1), "utf-8", newline="\n")
    elif not here:
        BOOTSTRAP.write_text(text.replace(CALL, "").replace(WITNESS_CALL, ""), "utf-8", newline="\n")
        PLACE.unlink(missing_ok=True)
        WITNESS_PLACE.unlink(missing_ok=True)


def start():
    shutil.rmtree(GAME / "saves/transporter-beam-rig", ignore_errors=True)
    GAME.mkdir(parents=True, exist_ok=True)
    LOG.parent.mkdir(parents=True, exist_ok=True)
    (GAME / "rig-control.txt").write_text("", "utf-8")
    (GAME / "tss-requests.txt").write_text("", "utf-8")
    (GAME / "options.txt").write_text("\n".join(["version:3465", "enableVsync:false", "maxFps:120", "guiScale:2",
        "onboardAccessibility:false", "pauseOnLostFocus:false", "renderDistance:6", "narrator:0",
        "soundCategory_master:0.0", "tutorialStep:none", "fov:0.0"]) + "\n", "utf-8")
    install(True)
    environment = dict(os.environ, JAVA_TOOL_OPTIONS="-Dvoidcraft.devCommands=true -Dvoidcraft.bridgeDiagnostics=true")
    gradle = str(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"))
    with LOG.open("w") as out:
        client = subprocess.Popen([gradle, "runClient", "--console=plain",
                                   f"--args=--gameDir {GAME.as_posix()} --width 1280 --height 720 --username Rig"],
                                  cwd=ROOT, stdout=out, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                                  env=environment, start_new_session=os.name != "nt")
    PID.write_text(str(client.pid), "utf-8")
    wait_for("RIG SAID READY", 900)
    print(re.findall(r"RIG SAID READY.*", log())[-1])


def do(commands):
    mark = f"done-{time.time_ns()}"
    after = len(log())
    with (GAME / "rig-control.txt").open("a", encoding="utf-8") as control:
        control.write("\n".join([*commands, f"say {mark}"]) + "\n")
    text = wait_for(f"RIG SAID {mark}", 240, after)
    for line in re.findall(r"RIG (?:COST|RELOADED|does|SAID).*|.*(?:shader|ERROR).*", text):
        print(line.strip()[:400])


def shaders():
    for target in (ROOT / "build/resources/client" / SHADERS,):
        for one in (CLIENT / "resources" / SHADERS).glob("transporter_*"):
            shutil.copy(one, target / one.name)
    after = len(log())
    with (GAME / "rig-control.txt").open("a", encoding="utf-8") as control:
        control.write("reload\n")
    text = wait_for("RIG RELOADED", 120, after)
    for line in re.findall(r"RIG RELOADED.*|.*(?:[Ss]hader|ERROR|error).*", text):
        print(line.strip()[:600])


def stop():
    if PID.exists():
        pid = PID.read_text("utf-8").strip()
        if os.name == "nt":
            subprocess.run(["taskkill", "/F", "/T", "/PID", pid], capture_output=True)
        else:
            subprocess.run(["pkill", "-TERM", "-s", pid], capture_output=True)
        PID.unlink()
    install(False)


if __name__ == "__main__":
    if len(sys.argv) < 2 or sys.argv[1] not in ("start", "do", "shaders", "stop"):
        sys.exit(__doc__)
    {"start": start, "do": lambda: do(sys.argv[2:]), "shaders": shaders, "stop": stop}[sys.argv[1]]()
