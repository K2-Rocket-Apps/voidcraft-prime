#!/usr/bin/env python3
"""Disposable Issue #39 two-client experiment. Generated witnesses are always restored on exit."""
import argparse
import hashlib
import json
import os
import platform
from pathlib import Path
import shutil
import socket
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
EVIDENCE = ROOT / "verification/issue-39-planets/handoff"
WORK = ROOT / "build/planet-handoff-probe"
META = ROOT / "build/resources/main/fabric.mod.json"
MAIN = ROOT / "build/classes/java/main"
CLIENT = ROOT / "build/classes/java/client"
HIDDEN = 0x08000000 if os.name == "nt" else 0


def quote(value):
    return '"' + str(value).replace("\\", "\\\\").replace('"', '\\"') + '"'


def argfile(path, arguments):
    path.write_text("\n".join(map(quote, arguments)), encoding="utf-8")
    return "@" + str(path)


def stop(process):
    if process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=15)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait(timeout=15)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument("--prepare", action="store_true")
    modes.add_argument("--control", action="store_true")
    modes.add_argument("--run", action="store_true")
    parser.add_argument("--out", type=Path)
    options = parser.parse_args()
    WORK.mkdir(parents=True, exist_ok=True)
    if options.prepare:
        wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
        return subprocess.run([str(wrapper), "exportPlanetHandoffLaunch", "--init-script",
                               str(EVIDENCE / "launch.init.gradle"), "--no-watch-fs", "--console=plain"],
                               cwd=ROOT).returncode
    mode = "preview" if options.run else "control"
    out = (options.out or WORK / (mode + "-" + str(int(time.time())))).resolve()
    if not out.is_relative_to(WORK.resolve()) or out.exists():
        raise RuntimeError("--out must be a fresh directory beneath build/planet-handoff-probe")
    out.mkdir(parents=True)
    launch = json.loads((ROOT / "build/planet-handoff-launch.json").read_text())
    classpath = launch["classpath"]
    java = shutil.which("java")
    javac = str(Path(java).with_name("javac.exe" if os.name == "nt" else "javac"))
    source = out / "sources"
    source.mkdir()
    for path in (ROOT / "scripts/planet-handoff-probe.py", ROOT / "scripts/planet-handoff-judge.py",
                 EVIDENCE / "analyze.py", EVIDENCE / "test_judge.py"):
        shutil.copy2(path, source / path.name)
    for name in ("PlanetHandoffWitness", "PlanetHandoffClient", "PlanetFrameMixin", "PlanetPreview",
                 "PlanetScreenMixin", "PlanetBootGuard", "PlanetShipWorldMixin", "PlanetServerNetworkMixin"):
        (source / (name + ".java")).write_bytes((EVIDENCE / (name + ".java.txt")).read_bytes())
    (out / "run-metadata.json").write_text(json.dumps({"mode": mode, "platform": platform.platform(),
        "python": platform.python_version(), "java": subprocess.run([java, "-version"],
            capture_output=True, text=True, timeout=10).stderr.strip(),
        "sources": {path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in source.iterdir()},
        "capture_overhead_included": True, "client_fps_cap": 30}, indent=2), encoding="utf-8")
    originals = {META: META.read_bytes()}
    mixin_path = META.parent / "issue39-handoff.mixins.json"
    originals[mixin_path] = mixin_path.read_bytes() if mixin_path.exists() else None
    # Preserve exact originals even if the host kills Python before its finally block can run.
    (out / "generated-originals.json").write_text(json.dumps({str(path.relative_to(ROOT)):
        None if contents is None else contents.hex() for path, contents in originals.items()}), encoding="utf-8")
    generated = []
    processes = []
    logs = []
    try:
        for target, names in ((MAIN, ["PlanetHandoffWitness", "PlanetBootGuard", "PlanetServerNetworkMixin"]),
                              (CLIENT, ["PlanetHandoffClient", "PlanetFrameMixin", "PlanetPreview",
                                        "PlanetScreenMixin", "PlanetShipWorldMixin"])):
            package = target / "dev/voidcraft/probe"
            for name in names:
                if list(package.rglob(name + "*.class")):
                    raise RuntimeError("witness already installed: " + name)
            args = ["-proc:none", "-cp", classpath, "-d", target,
                    *[source / (name + ".java") for name in names]]
            try:
                subprocess.run([javac, argfile(out / (target.name + "-compile.args"), args)], check=True)
            finally:
                for name in names:
                    generated.extend(package.rglob(name + "*.class"))
        mod = json.loads(originals[META])
        mod["entrypoints"]["main"].append("dev.voidcraft.probe.PlanetHandoffWitness")
        mod["entrypoints"]["client"].append("dev.voidcraft.probe.PlanetHandoffClient")
        mod["entrypoints"].setdefault("preLaunch", []).append("dev.voidcraft.probe.PlanetBootGuard")
        mod["mixins"].append(mixin_path.name)
        META.write_text(json.dumps(mod), encoding="utf-8")
        mixin_path.write_text(json.dumps({"required": True, "package": "dev.voidcraft.probe.mixin",
                                         "compatibilityLevel": "JAVA_17",
                                         "client": ["PlanetFrameMixin", "PlanetScreenMixin", "PlanetShipWorldMixin"],
                                         "server": ["PlanetServerNetworkMixin"],
                                         "injectors": {"defaultRequire": 1}}), encoding="utf-8")
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        server = out / "server"
        server.mkdir()
        (server / "eula.txt").write_text("eula=true\n", encoding="utf-8")
        (server / "server.properties").write_text(
            "level-name=world\nlevel-type=minecraft:flat\ngenerate-structures=false\n"
            "spawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\nview-distance=3\n"
            "simulation-distance=3\nonline-mode=false\nenforce-secure-profile=false\n"
            f"server-ip=127.0.0.1\nserver-port={port}\n", encoding="utf-8")
        entries = [entry for entry in classpath.split(os.pathsep) if not any(
            part in entry.lower().replace("\\", "/") for part in
            ("/classes/java/client", "/resources/client", "minecraft-clientonly", "-client-", "-client/"))]
        environment = dict(os.environ)
        environment.pop("JAVA_TOOL_OPTIONS", None)
        environment.pop("JDK_JAVA_OPTIONS", None)

        def start(name, cwd, tokens):
            log = (out / (name + ".log")).open("w", encoding="utf-8")
            logs.append(log)
            process = subprocess.Popen([java, argfile(out / (name + ".args"), tokens)], cwd=cwd,
                                       stdout=log, stderr=subprocess.STDOUT, env=environment,
                                       creationflags=HIDDEN)
            processes.append(process)
            return process

        server_tokens = ["-Xmx4G",
            "-Dfabric.dli.config=" + str(ROOT / ".gradle/loom-cache/launch.cfg"), "-Dfabric.dli.env=server",
            "-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotServer",
            "-Dterminal.jline=false", "-Dterminal.ansi=false", "-Dvoidcraft.devCommands=true",
            "-Dvoidcraft.probe.preview=" + str(options.run).lower(),
            "-Dvoidcraft.probe.out=" + str(out), "-cp", os.pathsep.join(entries),
            "net.fabricmc.devlaunchinjector.Main", "nogui"]
        server_process = start("server", server, server_tokens)
        print("Probe evidence:", out, flush=True)
        deadline = time.monotonic() + 180
        while "For help, type" not in (out / "server.log").read_text(errors="replace"):
            if server_process.poll() is not None or time.monotonic() > deadline:
                raise RuntimeError("dedicated server failed to start; inspect server.log")
            time.sleep(0.5)
        for name in ("A", "B"):
            game = out / ("client-" + name)
            game.mkdir()
            (game / "options.txt").write_text("onboardAccessibility:false\npauseOnLostFocus:false\n"
                "renderDistance:3\nmaxFps:30\nfullscreen:false\n", encoding="utf-8")
            tokens = ["-Xmx3G", *[arg for arg in launch["jvmArgs"] if not arg.startswith("@")],
                      "-Dvoidcraft.probe.out=" + str(out), "-Dvoidcraft.probe.client=" + name,
                      "-Dvoidcraft.probe.address=127.0.0.1:" + str(port), "-cp", classpath,
                      launch["mainClass"], "--gameDir", game, "--username", "Planet" + name,
                      "--width", "640", "--height", "360"]
            start("client-" + name, ROOT / "run", tokens)
        deadline = time.monotonic() + 300
        while any(process.poll() is None for process in processes):
            if time.monotonic() > deadline:
                raise RuntimeError("probe timeout; inspect process logs")
            if any(process.poll() not in (None, 0) for process in processes[1:]):
                raise RuntimeError("client exited with an error; inspect client logs")
            if server_process.poll() is not None:
                for process in processes[1:]:
                    stop(process)
                break
            time.sleep(0.5)
        print("Process exit codes:", [process.poll() for process in processes], flush=True)
        if any(process.poll() != 0 for process in processes):
            raise RuntimeError("probe process failed; inspect process logs")
        if all(process.poll() == 0 for process in processes):
            world = server / "world"

            def fingerprints():
                return {str(path.relative_to(world)): hashlib.sha256(path.read_bytes()).hexdigest()
                        for path in world.rglob("*") if path.is_file()}

            before = fingerprints()
            marker = server / "issue39-unresolved.json"
            marker.write_text('{"probe":true,"ownership":"unresolved"}\n', encoding="utf-8")
            guard = start("guard", server, [token for token in server_tokens
                                           if token != "-Dvoidcraft.devCommands=true"])
            guard.wait(timeout=45)
            guarded = guard.returncode != 0 and "ISSUE39_GUARD: refusing world startup" in (
                out / "guard.log").read_text(errors="replace") and before == fingerprints()
            (out / "guard.json").write_text(json.dumps({"passed": guarded, "files": before,
                "developer_commands": False, "exit_code": guard.returncode}, indent=2), encoding="utf-8")
            print(("PASS" if guarded else "FAIL") + " early boot refusal; saved world unchanged", flush=True)
            if not guarded:
                raise RuntimeError("quarantine boot guard did not preserve the world")
        verdict = subprocess.run([shutil.which("python3") or shutil.which("python"),
                                 str(source / "planet-handoff-judge.py"), "--evidence", str(out)],
                                 capture_output=True, text=True)
        (out / "judge.txt").write_text(verdict.stdout + verdict.stderr, encoding="utf-8")
        print(verdict.stdout + verdict.stderr, end="", flush=True)
        return verdict.returncode
    finally:
        for process in reversed(processes):
            stop(process)
        for log in logs:
            log.close()
        for path, original in originals.items():
            if original is None:
                path.unlink(missing_ok=True)
            else:
                path.write_bytes(original)
        for path in generated:
            path.unlink(missing_ok=True)
        (out / "generated-restored.txt").write_text("Restored generated metadata and removed witness classes.\n",
                                                  encoding="utf-8")


if __name__ == "__main__":
    raise SystemExit(main())
