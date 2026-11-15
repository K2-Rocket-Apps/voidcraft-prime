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
    out = ROOT / "build/reports/issue-626-adaptive-viewscreens"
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
    with tempfile.TemporaryDirectory(prefix="voidcraft-626-view-") as temp:
        temp = Path(temp)
        tour = temp / "ViewerTour.java"
        witness = temp / "AdaptiveViewWitness.java"
        tour_source = (ROOT / "verification/issue-286-viewscreen/ViewerTour.java.txt").read_text()
        start = tour_source.index("    private static void script(Minecraft client) {")
        end = tour_source.index("    private static void add(", start)
        fixture = """    private static void script(Minecraft client) {
        add("stand", 40, () -> stand(client, new double[] {2.5, 2.0, 11.2}, new double[] {2.5, 2.5, 12.5}));
        add("open", 80, () -> use(client, new int[] {2, 2, 12}, Direction.NORTH));
        add("full", 40, () -> key(client, GLFW.GLFW_KEY_F));
        add("measure", 0, () -> AdaptiveViewWitness.begin(client));
    }

"""
        tour.write_text(tour_source[:start] + fixture + tour_source[end:], encoding="utf-8")
        witness.write_bytes((ROOT / "verification/issue-626-adaptive-viewscreens/AdaptiveViewWitness.java.txt").read_bytes())
        args = temp / "compile.args"
        args.write_text("\n".join(smoke.quote_java(v) for v in
                                  ["-proc:none", "-cp", classpath, "-d", classes, tour, witness]), encoding="utf-8")
        compiled = subprocess.run([javac, "@" + str(args)], cwd=ROOT, capture_output=True, text=True)
        (out / "witness-compile.log").write_text(compiled.stdout + compiled.stderr, encoding="utf-8")
        if compiled.returncode:
            print("FAIL witness did not compile", flush=True)
            return 1
    print("PASS witness compiles", flush=True)
    metadata = resources / "fabric.mod.json"
    mod = json.loads(metadata.read_text(encoding="utf-8"))
    mod["entrypoints"]["client"] = [x for x in mod["entrypoints"]["client"] if x != smoke.WITNESS]
    mod["entrypoints"]["client"].append("dev.voidcraft.adapter.fabric.client.viewscreen.AdaptiveViewWitness")
    metadata.write_text(json.dumps(mod, indent=2) + "\n", encoding="utf-8")
    (game / "options.txt").write_text("guiScale:2\nonboardAccessibility:false\npauseOnLostFocus:false\n"
                                      "renderDistance:6\nsimulationDistance:6\nmaxFps:60\nnarrator:0\n"
                                      "tutorialStep:none\nsoundCategory_master:0.0\n", encoding="utf-8")
    tokens = [java, "-Xmx4G", "-Dvoidcraft.bridgeDiagnostics=true",
              "-Dvoidcraft.adaptive.samples=" + os.environ.get("ADAPTIVE_SAMPLES", "120"), "-Dfabric.dli.config=" + str(launch), "-Dfabric.dli.env=client",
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
        deadline = time.monotonic() + int(os.environ.get("ADAPTIVE_TIMEOUT", "3600"))
        try:
            while process.poll() is None and time.monotonic() < deadline:
                if "ADAPTIVE PASS" in smoke.text(log):
                    break
                time.sleep(1)
            if "ADAPTIVE PASS" not in smoke.text(log):
                print("FAIL viewscreen witness did not reach its assertions", flush=True)
                return 1
            process.wait(timeout=60)
            lines = [line for line in smoke.text(log).splitlines() if "ADAPTIVE " in line]
            (out / "report.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
            screenshots = game / "screenshots"
            if screenshots.exists():
                shutil.copytree(screenshots, out / "screenshots", dirs_exist_ok=True)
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
