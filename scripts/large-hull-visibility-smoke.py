#!/usr/bin/env python3
"""Issue #494: real Minecraft photos and exact server/client block and active-column comparison.

Run with no concurrent Gradle process. --prepare exports the pinned Loom launch and compiles the
normal client; otherwise a previous --prepare must exist. The witness is installed only in generated
outputs and is restored on exit. Windows rendering uses a hidden real GLFW/OpenGL window; Linux
needs DISPLAY (a real display or Xvfb). No image synthesis, remesh, reconnect or distance reload.
"""
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
WITNESS = "dev.voidcraft.adapter.fabric.client.bridge.LargeHullWitness"
INIT = """
allprojects { afterEvaluate { p -> if (p == rootProject) {
    tasks.register('exportLargeHullLaunch') {
        dependsOn 'clientClasses', 'configureClientLaunch'
        doLast {
            def launch = tasks.named('runClient').get()
            p.file('build/large-hull-launch.json').text = groovy.json.JsonOutput.toJson([
                classpath: launch.classpath.asPath, jvmArgs: launch.jvmArgs,
                args: launch.args, mainClass: launch.mainClass.get()])
        }
    }
} } }
"""


def quote(value):
    return '"' + str(value).replace("\\", "\\\\").replace('"', '\\"') + '"'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--prepare", action="store_true")
    parser.add_argument("--unpatched", action="store_true",
                        help="negative control: disable only the mapper hook in generated outputs (Strake only)")
    parser.add_argument("--ships", nargs="+", choices=["strake", "tempest", "cosco", "endeavour", "endeavour4",
                                                       "endeavour5", "thessaly", "concordance", "aeternum"],
                        default=["strake", "tempest", "cosco", "endeavour"])
    parser.add_argument("--out", type=Path, default=ROOT / "build/reports/large-hull-visibility")
    parser.add_argument("--java", default=shutil.which("java"))
    parser.add_argument("--heap", default="8G")
    parser.add_argument("--timeout", type=int, default=2400)
    args = parser.parse_args()
    if args.unpatched and args.ships != ["strake"]:
        parser.error("--unpatched requires --ships strake")
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    report = []
    process = None
    metadata = ROOT / "build/resources/main/fabric.mod.json"
    classes = ROOT / "build/classes/java/client"
    original_metadata = None
    mixins = ROOT / "build/resources/main/voidcraft.mixins.json"
    original_mixins = None
    old_classes = {}
    classes_backed_up = False
    witness_dir = classes / "dev/voidcraft/adapter/fabric/client/bridge"

    def check(name, good, detail=""):
        line = ("PASS " if good else "FAIL ") + name + (": " + detail if detail else "")
        report.append(line)
        print(line, flush=True)
        if not good:
            raise RuntimeError(line)

    try:
        with tempfile.TemporaryDirectory(prefix="voidcraft-hull494-") as temporary:
            temp = Path(temporary)
            if args.prepare:
                init = temp / "launch.init.gradle"
                init.write_text(INIT, encoding="utf-8")
                gradle = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
                prepared = subprocess.run([str(gradle), "exportLargeHullLaunch", "--init-script", str(init),
                                           "--console=plain"], cwd=ROOT)
                check("pinned client launch prepared", prepared.returncode == 0)
            launch = json.loads((ROOT / "build/large-hull-launch.json").read_text())
            classpath = launch["classpath"]
            check("launch classpath exists", all(Path(entry).exists() for entry in classpath.split(os.pathsep)))
            original_metadata = metadata.read_bytes()
            old_classes = {file: file.read_bytes() for file in witness_dir.glob("LargeHullWitness*.class")}
            classes_backed_up = True
            source = temp / "LargeHullWitness.java"
            source.write_bytes((ROOT / "verification/issue-494-large-hulls/LargeHullWitness.java.txt").read_bytes())
            compile_args = temp / "compile.args"
            compile_args.write_text("\n".join(map(quote, ["-proc:none", "-cp", classpath, "-d", classes, source])))
            javac = str(Path(args.java).with_name("javac.exe" if os.name == "nt" else "javac"))
            compiled = subprocess.run([javac, "@" + str(compile_args)], capture_output=True, text=True, cwd=ROOT)
            (out / "witness-compile.log").write_text(compiled.stdout + compiled.stderr, encoding="utf-8")
            check("witness compiles against the real client", compiled.returncode == 0, compiled.stderr[-3000:])
            mod = json.loads(original_metadata)
            mod["entrypoints"]["client"].append(WITNESS)
            metadata.write_text(json.dumps(mod), encoding="utf-8")
            if args.unpatched:
                original_mixins = mixins.read_bytes()
                config = json.loads(original_mixins)
                config["mixins"].remove("VsActiveChunksSerializationMixin")
                mixins.write_text(json.dumps(config), encoding="utf-8")
            for ship in args.ships:
                directory = out / ship
                directory.mkdir(exist_ok=True)
                check(ship + " fresh world directory", not (directory / "saves").exists(),
                      "choose a new --out directory when repeating a run")
                (directory / "options.txt").write_text(
                    "onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\n"
                    'renderDistance:32\nsimulationDistance:5\nmaxFps:30\nrenderClouds:"false"\n', encoding="utf-8")
                config = directory / "config/valkyrienskies/vs-core-server.toml"
                config.parent.mkdir(parents=True, exist_ok=True)
                config.write_text("shipLoadDistance = 800.0\nshipUnloadDistance = 900.0\n", encoding="utf-8")
                tokens = ["-Xmx" + args.heap, *[arg for arg in launch["jvmArgs"] if not arg.startswith("@")],
                          "-Dvoidcraft.devCommands=true", "-Dvoidcraft.hullWitnessShip=" + ship,
                          "-cp", classpath, launch["mainClass"], "--gameDir", str(directory),
                          "--username", "HullWitness"]
                argument_file = directory / "launch.args"
                argument_file.write_text("\n".join(map(quote, tokens)), encoding="utf-8")
                environment = dict(os.environ)
                environment.pop("JAVA_TOOL_OPTIONS", None)
                environment.pop("JDK_JAVA_OPTIONS", None)
                log_path = directory / "client.log"
                print("Starting Minecraft witness for " + ship, flush=True)
                (ROOT / "run").mkdir(exist_ok=True)
                with log_path.open("w", encoding="utf-8") as log:
                    process = subprocess.Popen([args.java, "@" + str(argument_file)], cwd=ROOT / "run",
                                               env=environment, stdout=log, stderr=subprocess.STDOUT,
                                               creationflags=0x08000000 if os.name == "nt" else 0)
                    deadline = time.monotonic() + args.timeout
                    last_progress = time.monotonic()
                    while process.poll() is None and time.monotonic() < deadline:
                        time.sleep(1)
                        if time.monotonic() - last_progress > 40:
                            lines = log_path.read_text(errors="replace").splitlines()
                            useful = [line for line in lines if "HULLWITNESS" in line or "Cosco" in line
                                      or "Tempest" in line]
                            print(ship + ": " + (useful[-1][-230:] if useful else "client starting"), flush=True)
                            last_progress = time.monotonic()
                    contents = log_path.read_text(errors="replace")
                    check(ship + " client exits cleanly", process.poll() == 0, str(process.poll()))
                    check(ship + " no Minecraft crash report", not list((directory / "crash-reports").glob("*.txt"))
                          and "Exception in server tick loop" not in contents)
                if args.unpatched:
                    check(ship + " unpatched regression reproduced",
                          "HULLWITNESS FAIL strake serverBlocks=10782 clientBlocks=10782"
                          " serverActive=42 clientActive=40 missing=" in contents)
                    check(ship + " negative control has no witness exception",
                          "HULLWITNESS FAIL exception" not in contents)
                else:
                    check(ship + " exact block and active-column comparison", "HULLWITNESS PASS " + ship in contents)
                    check(ship + " no witness failure", "HULLWITNESS FAIL" not in contents)
                check(ship + " capture completed", "HULLWITNESS DONE " + ship in contents)
                angles = ("starboard-high", "port-high", "bow-quarter", "dorsal")
                if ship == "aeternum":
                    angles += ("ventral", "bow", "stern")
                for angle in angles:
                    picture = directory / "screenshots" / (ship + "-" + angle + ".png")
                    check(ship + " " + angle + " Minecraft framebuffer", picture.is_file() and picture.stat().st_size > 1000)
                (directory / "witness.txt").write_text("\n".join(line for line in contents.splitlines()
                                                               if "HULLWITNESS" in line) + "\n", encoding="utf-8")
    except Exception as failure:
        report.append("FAIL " + str(failure))
        print(report[-1], flush=True)
    finally:
        if process is not None and process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=20)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
        if original_metadata is not None:
            metadata.write_bytes(original_metadata)
        if original_mixins is not None:
            mixins.write_bytes(original_mixins)
        if classes_backed_up:
            for file in witness_dir.glob("LargeHullWitness*.class"):
                if file in old_classes:
                    file.write_bytes(old_classes[file])
                else:
                    file.unlink()
        (out / "report.txt").write_text("\n".join(report) + "\n", encoding="utf-8")
    return 1 if any(line.startswith("FAIL ") for line in report) else 0


if __name__ == "__main__":
    raise SystemExit(main())
