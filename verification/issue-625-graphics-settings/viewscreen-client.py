#!/usr/bin/env python3
"""Measure live viewscreen target changes in an isolated native development client."""
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("lumen_smoke", ROOT / "scripts/lumen-ui-smoke.py")
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)


def main():
    out = ROOT / "build/reports/issue-625-viewscreen"
    out.mkdir(parents=True, exist_ok=True)
    run = Path(tempfile.mkdtemp(prefix="run-", dir=out))
    game = run / "client"
    game.mkdir()
    source_client = ROOT / "build/classes/java/client"
    source_resources = ROOT / "build/resources/main"
    classes, resources = run / "classes-client", run / "resources-main"
    shutil.copytree(source_client, classes)
    shutil.copytree(source_resources, resources)
    cfg = (ROOT / ".gradle/loom-cache/launch.cfg").read_text(encoding="utf-8")
    cfg = cfg.replace(str(source_client), str(classes)).replace(str(source_resources), str(resources))
    launch = run / "launch.cfg"
    launch.write_text(cfg, encoding="utf-8")
    lines = (ROOT / "build/loom-cache/argFiles/runClient").read_text().splitlines()
    classpath = lines[lines.index("-classpath") + 1].strip('"')
    classpath = classpath.replace(str(source_client), str(classes)).replace(str(source_resources), str(resources))
    java = shutil.which("java")
    javac = str(Path(java).with_name("javac.exe" if os.name == "nt" else "javac"))
    with tempfile.TemporaryDirectory(prefix="voidcraft-625-view-") as temp:
        temp = Path(temp)
        tour = temp / "ViewerTour.java"
        witness = temp / "GraphicsViewWitness.java"
        seat = temp / "GraphicsSeatWitness.java"
        seat.write_bytes((ROOT / "verification/issue-625-graphics-settings/GraphicsSeatWitness.java.txt").read_bytes())
        tour.write_bytes((ROOT / "verification/issue-286-viewscreen/ViewerTour.java.txt").read_bytes())
        witness.write_bytes((ROOT / "verification/issue-625-graphics-settings/GraphicsViewWitness.java.txt").read_bytes())
        args = temp / "compile.args"
        args.write_text("\n".join(smoke.quote_java(v) for v in
                                  ["-proc:none", "-cp", classpath, "-d", classes, tour, witness, seat]), encoding="utf-8")
        compiled = subprocess.run([javac, "@" + str(args)], cwd=ROOT, capture_output=True, text=True)
        (out / "witness-compile.log").write_text(compiled.stdout + compiled.stderr, encoding="utf-8")
        if compiled.returncode:
            print("FAIL witness did not compile", flush=True)
            return 1
    print("PASS witness compiles", flush=True)
    metadata = resources / "fabric.mod.json"
    mod = json.loads(metadata.read_text(encoding="utf-8"))
    mod["entrypoints"]["client"] = [x for x in mod["entrypoints"]["client"] if x != smoke.WITNESS]
    mod["entrypoints"]["client"].append("dev.voidcraft.adapter.fabric.client.viewscreen.GraphicsViewWitness")
    metadata.write_text(json.dumps(mod, indent=2) + "\n", encoding="utf-8")
    (game / "options.txt").write_text("guiScale:2\nonboardAccessibility:false\npauseOnLostFocus:false\n"
                                      "renderDistance:6\nsimulationDistance:6\nmaxFps:60\nnarrator:0\n"
                                      "tutorialStep:none\nsoundCategory_master:0.0\n", encoding="utf-8")
    tokens = [java, "-Xmx4G", "-Dfabric.dli.config=" + str(launch), "-Dfabric.dli.env=client",
              "-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient", "-Dvoidcraft.devCommands=true",
              "-cp", classpath, "net.fabricmc.devlaunchinjector.Main", "--gameDir", str(game), "--width", "1280",
              "--height", "720", "--username", "GraphicsView"]
    args = run / "client.args"
    args.write_text("\n".join(smoke.quote_java(v) for v in tokens[1:]), encoding="utf-8")
    log = out / "client.log"
    with log.open("w", encoding="utf-8") as stream:
        process = subprocess.Popen([tokens[0], "@" + str(args)], cwd=game, stdin=subprocess.DEVNULL,
                                   stdout=stream, stderr=subprocess.STDOUT,
                                   creationflags=0x08000000 if os.name == "nt" else 0)
        deadline = time.monotonic() + 1200
        try:
            while process.poll() is None and time.monotonic() < deadline:
                if "GFXVIEW PASS" in smoke.text(log):
                    break
                time.sleep(1)
            if "GFXVIEW PASS" not in smoke.text(log):
                print("FAIL viewscreen witness did not reach its assertions", flush=True)
                return 1
            process.wait(timeout=60)
            lines = [line for line in smoke.text(log).splitlines() if "GFXVIEW " in line]
            (out / "report.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
            print("\n".join(lines), flush=True)
            return 0 if process.returncode == 0 else 1
        finally:
            if process.poll() is None:
                if os.name == "nt":
                    subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"], capture_output=True)
                else:
                    process.kill()


if __name__ == "__main__":
    raise SystemExit(main())
