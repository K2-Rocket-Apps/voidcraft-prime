#!/usr/bin/env python3
"""Run isolated clients with distinct profiles across two independently hosted LAN worlds."""
import importlib.util
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("lumen_smoke", ROOT / "scripts/lumen-ui-smoke.py")
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)


def main():
    java = shutil.which("java")
    out = ROOT / "build/reports/issue-625-two-clients"
    out.mkdir(parents=True, exist_ok=True)
    run = Path(tempfile.mkdtemp(prefix="run-", dir=out))
    host_dir, host2_dir, guest_dir = run / "host", run / "host2", run / "guest"
    for directory in (host_dir, host2_dir, guest_dir):
        (directory / "config").mkdir(parents=True)
        (directory / "options.txt").write_text(
            "guiScale:4\nonboardAccessibility:false\npauseOnLostFocus:false\nrenderDistance:4\n"
            "simulationDistance:5\nmaxFps:30\nnarrator:0\ntutorialStep:none\nsoundCategory_master:0.0\n",
            encoding="utf-8")
    targets_low = dict(coveragePercent=50, hologramPixelsPerMetre=600, impactSequences=8, trailPoints=128,
                       shieldEffects=6, hullSparksPerTick=12)
    targets_high = dict(coveragePercent=100, hologramPixelsPerMetre=1200, impactSequences=24, trailPoints=512,
                        shieldEffects=24, hullSparksPerTick=36)
    for directory, name, width, height, enabled, share, targets in (
            (host_dir, "low_pc", 512, 288, False, 5, targets_low),
            (host2_dir, "low_pc", 512, 288, False, 5, targets_low),
            (guest_dir, "cinematic", 3840, 2160, True, 10, targets_high)):
        profile = dict(viewscreenWidth=width, viewscreenHeight=height, motes=enabled, sunlight=enabled,
                       workSharePercent=share, targets=targets)
        (directory / "config/voidcraft-graphics.json").write_text(
            json.dumps(dict(schemaVersion=1, selected=name, lastNamed=name, profile=profile)), encoding="utf-8")

    # Work with private copies: no witness class or metadata is written into Gradle's build outputs.
    source_client = ROOT / "build/classes/java/client"
    source_resources = ROOT / "build/resources/main"
    class_root = run / "classes-client"
    resource_root = run / "resources-main"
    shutil.copytree(source_client, class_root)
    shutil.copytree(source_resources, resource_root)
    metadata = resource_root / "fabric.mod.json"
    original = metadata.read_bytes()
    launch_config = run / "launch.cfg"
    launch_text = (ROOT / ".gradle/loom-cache/launch.cfg").read_text(encoding="utf-8")
    launch_text = launch_text.replace(str(source_client), str(class_root)).replace(str(source_resources),
                                                                                   str(resource_root))
    launch_config.write_text(launch_text, encoding="utf-8")
    clients = []
    result = []

    def check(label, ok):
        result.append(("PASS " if ok else "FAIL ") + label)
        print(result[-1], flush=True)
        if not ok:
            raise RuntimeError(label)

    try:
        lines = (ROOT / "build/loom-cache/argFiles/runClient").read_text().splitlines()
        classpath = lines[lines.index("-classpath") + 1].strip('"')
        classpath = classpath.replace(str(source_client), str(class_root)).replace(str(source_resources),
                                                                                  str(resource_root))
        with tempfile.TemporaryDirectory(prefix="voidcraft-625-witness-") as temp:
            source = Path(temp) / "LumenUiWitness.java"
            source.write_bytes((ROOT / "verification/lumen-ui/LumenUiWitness.java.txt").read_bytes())
            args = Path(temp) / "compile.args"
            args.write_text("\n".join(smoke.quote_java(v) for v in
                                      ["-proc:none", "-cp", classpath, "-d", class_root, source]), encoding="utf-8")
            javac = str(Path(java).with_name("javac.exe" if os.name == "nt" else "javac"))
            compiled = subprocess.run([javac, "@" + str(args)], cwd=ROOT, capture_output=True, text=True)
            (out / "witness-compile.log").write_text(compiled.stdout + compiled.stderr, encoding="utf-8")
            check("witness compiles", compiled.returncode == 0)
        mod = json.loads(original)
        if smoke.WITNESS not in mod["entrypoints"]["client"]:
            mod["entrypoints"]["client"].append(smoke.WITNESS)
        metadata.write_text(json.dumps(mod, indent=2) + "\n", encoding="utf-8")
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]

        def launch(name, directory, extra, username=None):
            tokens = [java, "-Xmx3G", "-Dfabric.dli.config=" + str(launch_config),
                      "-Dfabric.dli.env=client", "-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient",
                      "-Dvoidcraft.devCommands=true", "-Dvoidcraft.lumenUiHidden=true", "-cp", classpath,
                      "net.fabricmc.devlaunchinjector.Main", "--gameDir", str(directory), "--width", "854",
                      "--height", "480", "--username", username or name] + extra
            client = smoke.Client(run, directory, name, tokens, result)
            clients.append(client)
            client.wait("LUMENUI INSTALLED", 300)
            client.wait("Sound engine started", 300)
            return client

        host = launch("GraphicsHost", host_dir, [])
        host.control("world-basic")
        host.wait("LUMENUI WORLD-READY", 900)
        start = host.control("publish " + str(port), 1)
        check("host publishes LAN world", "CHECK lan-published PASS" in smoke.text(host.log)[start:])
        guest = launch("GraphicsGuest", guest_dir, ["--quickPlayMultiplayer", "127.0.0.1:" + str(port)])
        deadline = time.monotonic() + 300
        while time.monotonic() < deadline:
            start = guest.control("check profile cinematic", 1)
            recent = smoke.text(guest.log)[start:]
            if "CHECK profile-cinematic PASS" in recent:
                break
            if "screen=DisconnectedScreen" in recent:
                guest.shot("connection-failure")
                raise RuntimeError("guest reached the disconnected screen; see the client screenshot")
            time.sleep(2)
        else:
            raise RuntimeError("guest did not connect")
        host.control("command execute in minecraft:overworld run tp @s 0 101 0", 8)
        host.control("command tp GraphicsGuest 0 101 1", 4)
        for client, preset in ((host, "low_pc"), (guest, "cinematic")):
            start = client.control("check profile " + preset, 0.5)
            check(client.process.pid.__str__() + " connected with " + preset,
                  "CHECK profile-" + preset + " PASS" in smoke.text(client.log)[start:])
        host.control("command setblock 0 100 0 minecraft:diamond_block", 2)
        for client in (host, guest):
            start = client.control("check shared-block", 0.5)
            check(str(client.process.pid) + " observed the same server block",
                  "CHECK shared-block PASS" in smoke.text(client.log)[start:])
        guest.stop()
        guest = launch("GraphicsGuestAgain", guest_dir, ["--quickPlayMultiplayer", "127.0.0.1:" + str(port)],
                       username="GraphicsGuest")
        deadline = time.monotonic() + 300
        while time.monotonic() < deadline:
            start = guest.control("check profile cinematic", 1)
            recent = smoke.text(guest.log)[start:]
            if "CHECK profile-cinematic PASS" in recent:
                break
            if "screen=DisconnectedScreen" in recent:
                guest.shot("connection-failure")
                raise RuntimeError("guest reached the disconnected screen; see the client screenshot")
            time.sleep(2)
        else:
            raise RuntimeError("guest did not reconnect")
        check("guest reconnect keeps its profile", True)
        guest.stop()
        host.stop()
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            second_port = sock.getsockname()[1]
        host2 = launch("GraphicsHost2", host2_dir, [])
        host2.control("world-basic")
        host2.wait("LUMENUI WORLD-READY", 900)
        start = host2.control("publish " + str(second_port), 1)
        check("second host publishes an independent LAN world",
              "CHECK lan-published PASS" in smoke.text(host2.log)[start:])
        guest2 = launch("GraphicsGuestSecondServer", guest_dir,
                        ["--quickPlayMultiplayer", "127.0.0.1:" + str(second_port)], username="GraphicsGuest")
        deadline = time.monotonic() + 300
        while time.monotonic() < deadline:
            start = guest2.control("check profile cinematic", 1)
            recent = smoke.text(guest2.log)[start:]
            if "CHECK profile-cinematic PASS" in recent:
                break
            if "screen=DisconnectedScreen" in recent:
                guest2.shot("second-connection-failure")
                raise RuntimeError("second guest reached the disconnected screen; see the client screenshot")
            time.sleep(2)
        else:
            raise RuntimeError("guest did not connect to the second host")
        check("profile survives connection to a second server", True)
    except Exception as failure:
        result.append("FAIL " + str(failure).splitlines()[0])
        print(result[-1], flush=True)
    finally:
        for client in reversed(clients):
            if not client.stream.closed:
                client.stop()
        (out / "report.txt").write_text("\n".join(result) + "\n", encoding="utf-8")
    return 1 if any(line.startswith("FAIL ") for line in result) else 0


if __name__ == "__main__":
    raise SystemExit(main())
