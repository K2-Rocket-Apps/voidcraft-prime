#!/usr/bin/env python3
"""#518: real-client camera/occlusion check with two moving ships and both chase hooks.

Run without concurrent Gradle work. --prepare exports the pinned client launch. The optional
--negative disables only the camera collision call in generated classes, reproducing hull entry.
All generated classes/metadata are restored on exit. Windows uses a hidden real OpenGL window;
Linux requires DISPLAY. No synthesized or modified images.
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
WITNESS = "dev.voidcraft.adapter.fabric.client.bridge.CameraWitness"
INIT = """
allprojects { afterEvaluate { p -> if (p == rootProject) {
    tasks.register('exportCameraLaunch') {
        dependsOn 'clientClasses', 'configureClientLaunch'
        doLast {
            def launch = tasks.named('runClient').get()
            p.file('build/camera-launch.json').text = groovy.json.JsonOutput.toJson([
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
    parser.add_argument("--negative", action="store_true")
    parser.add_argument("--out", type=Path, default=ROOT / "build/reports/helm-camera-live")
    parser.add_argument("--java", default=shutil.which("java"))
    parser.add_argument("--timeout", type=int, default=600)
    args = parser.parse_args()
    out = args.out.resolve()
    if (out / "saves").exists():
        parser.error("choose a fresh --out directory")
    out.mkdir(parents=True, exist_ok=True)
    metadata = ROOT / "build/resources/main/fabric.mod.json"
    classes = ROOT / "build/classes/java/client"
    package = classes / "dev/voidcraft/adapter/fabric/client/bridge"
    original_metadata = None
    backups = {}
    process = None
    report = []

    def check(name, passed, detail=""):
        line = ("PASS " if passed else "FAIL ") + name + (": " + detail if detail else "")
        report.append(line)
        print(line, flush=True)
        if not passed:
            raise RuntimeError(line)

    try:
        with tempfile.TemporaryDirectory(prefix="voidcraft-camera518-") as temporary:
            temp = Path(temporary)
            if args.prepare:
                init = temp / "launch.init.gradle"
                init.write_text(INIT, encoding="utf-8")
                gradle = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
                prepared = subprocess.run([str(gradle), "exportCameraLaunch", "--init-script", str(init),
                                           "--console=plain"], cwd=ROOT)
                check("pinned client launch prepared", prepared.returncode == 0)
            launch = json.loads((ROOT / "build/camera-launch.json").read_text())
            original_metadata = metadata.read_bytes()
            for pattern in ("CameraWitness*.class", "HelmFlightView*.class"):
                for path in package.glob(pattern):
                    backups[path] = path.read_bytes()
            source = temp / "CameraWitness.java"
            source.write_bytes((ROOT / "verification/issue-518-helm-camera/CameraWitness.java.txt").read_bytes())
            sources = [source]
            if args.negative:
                helm = ROOT / ("modules/voidcraft-adapter-fabric-client/src/main/java/"
                               "dev/voidcraft/adapter/fabric/client/bridge/HelmFlightView.java")
                code = helm.read_text(encoding="utf-8")
                old = "VsChaseCameraCollision.clearFraction(client.level, anchor, eye, radius)"
                check("negative control changes exactly the collision call", code.count(old) == 1)
                mutation = temp / "HelmFlightView.java"
                mutation.write_text(code.replace(old, "1.0"), encoding="utf-8")
                sources.append(mutation)
            compile_args = temp / "compile.args"
            compile_tokens = ["-proc:none", "-encoding", "UTF-8", "-cp", launch["classpath"], "-d", classes, *sources]
            compile_args.write_text("\n".join(map(quote, compile_tokens)), encoding="utf-8")
            javac = Path(args.java).with_name("javac.exe" if os.name == "nt" else "javac")
            compiled = subprocess.run([str(javac), "@" + str(compile_args)], capture_output=True, text=True, cwd=ROOT)
            (out / "witness-compile.log").write_text(compiled.stdout + compiled.stderr, encoding="utf-8")
            check("witness compiles against real client", compiled.returncode == 0, compiled.stderr[-3000:])
            mod = json.loads(original_metadata)
            mod["entrypoints"]["client"].append(WITNESS)
            metadata.write_text(json.dumps(mod), encoding="utf-8")
            (out / "options.txt").write_text("onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\n"
                                           'renderDistance:16\nmaxFps:30\nrenderClouds:"false"\n', encoding="utf-8")
            tokens = ["-Xmx6G", *[arg for arg in launch["jvmArgs"] if not arg.startswith("@")],
                      "-Dvoidcraft.devCommands=true", "-Dvoidcraft.cameraNegative=" + str(args.negative).lower(),
                      "-cp", launch["classpath"], launch["mainClass"], "--gameDir", out,
                      "--username", "CameraWitness"]
            arguments = out / "launch.args"
            arguments.write_text("\n".join(map(quote, tokens)), encoding="utf-8")
            environment = dict(os.environ)
            environment.pop("JAVA_TOOL_OPTIONS", None)
            environment.pop("JDK_JAVA_OPTIONS", None)
            (ROOT / "run").mkdir(exist_ok=True)
            log_path = out / "client.log"
            with log_path.open("w", encoding="utf-8") as log:
                process = subprocess.Popen([args.java, "@" + str(arguments)], cwd=ROOT / "run", env=environment,
                                           stdout=log, stderr=subprocess.STDOUT,
                                           creationflags=0x08000000 if os.name == "nt" else 0)
                deadline = time.monotonic() + args.timeout
                progress = time.monotonic()
                while process.poll() is None and time.monotonic() < deadline:
                    time.sleep(1)
                    if time.monotonic() - progress > 40:
                        lines = [line for line in log_path.read_text(errors="replace").splitlines()
                                 if "CAMERAWITNESS" in line]
                        print(lines[-1][-230:] if lines else "Minecraft starting", flush=True)
                        progress = time.monotonic()
            contents = log_path.read_text(errors="replace")
            check("client exits cleanly", process.poll() == 0, str(process.poll()))
            check("no witness or Minecraft failure", "CAMERAWITNESS FAIL" not in contents
                  and "Mixin apply failed" not in contents and not list((out / "crash-reports").glob("*.txt")))
            for phase in range(8):
                check("moving ships phase " + str(phase), "CAMERAWITNESS PASS phase=" + str(phase) in contents)
                picture = out / "screenshots" / ("camera-" + str(phase) + ".png")
                check("real framebuffer " + str(phase), picture.exists() and picture.stat().st_size > 1000)
            check("completed both camera hooks", "CAMERAWITNESS DONE" in contents)
            check("disconnect clears camera state", "CAMERAWITNESS PASS disconnect clears camera state" in contents)
            (out / "witness.txt").write_text("\n".join(line for line in contents.splitlines()
                                                     if "CAMERAWITNESS" in line) + "\n", encoding="utf-8")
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
            for pattern in ("CameraWitness*.class", "HelmFlightView*.class"):
                for path in package.glob(pattern):
                    if path in backups:
                        path.write_bytes(backups[path])
                    else:
                        path.unlink()
        (out / "report.txt").write_text("\n".join(report) + "\n", encoding="utf-8")
    return int(any(line.startswith("FAIL ") for line in report))


if __name__ == "__main__":
    raise SystemExit(main())
