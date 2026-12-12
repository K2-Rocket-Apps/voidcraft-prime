#!/usr/bin/env python3
"""Issue #39: prove production startup refusal preserves a selected save. Isolated world; no concurrent Gradle."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
META = ROOT / "build/resources/main/fabric.mod.json"
MAIN = ROOT / "build/classes/java/main"
SOURCE = ROOT / "verification/issue-39-planets/recovery/PlanetBootAccessWitness.java.txt"
spec = importlib.util.spec_from_file_location("handoff_helpers", ROOT / "scripts/planet-handoff-probe.py")
helpers = importlib.util.module_from_spec(spec)
spec.loader.exec_module(helpers)


def snapshot(root):
    return {str(path.relative_to(root)): hashlib.sha256(path.read_bytes()).hexdigest()
            for path in sorted(root.rglob("*")) if path.is_file()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--prepare", action="store_true")
    args = parser.parse_args()
    if args.prepare:
        return subprocess.run([shutil.which("python"), str(ROOT / "scripts/planet-handoff-probe.py"),
                               "--prepare"], cwd=ROOT).returncode
    launch = json.loads((ROOT / "build/planet-handoff-launch.json").read_text(encoding="utf-8"))
    out = ROOT / "build/planet-boot-guard" / str(time.time_ns())
    out.mkdir(parents=True)
    source = out / "PlanetBootAccessWitness.java"
    source.write_bytes(SOURCE.read_bytes())
    shutil.copy2(__file__, out / Path(__file__).name)
    java = shutil.which("java")
    javac = str(Path(java).with_name("javac.exe" if os.name == "nt" else "javac"))
    original = META.read_bytes()
    generated = []
    checks = {}
    try:
        if list(MAIN.rglob("PlanetBootAccessWitness*.class")):
            raise RuntimeError("boot witness already installed")
        try:
            subprocess.run([javac, helpers.argfile(out / "compile.args", ["-proc:none", "-encoding", "UTF-8",
                "-cp", launch["classpath"], "-d", MAIN, source])], check=True)
        finally:
            generated.extend(MAIN.rglob("PlanetBootAccessWitness*.class"))
        subprocess.run([java, helpers.argfile(out / "fixtures.args", ["-cp", launch["classpath"],
            "dev.voidcraft.probe.PlanetBootAccessWitness", out / "fixtures"])], check=True)
        mod = json.loads(original)
        mod["entrypoints"]["main"].append("dev.voidcraft.probe.PlanetBootAccessWitness")
        META.write_text(json.dumps(mod), encoding="utf-8")
        (out / "original-metadata.bin").write_bytes(original)
        server = out / "server"
        server.mkdir()
        (server / "eula.txt").write_text("eula=true\n", encoding="utf-8")
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        (server / "server.properties").write_text("level-name=selected\nlevel-type=minecraft:flat\n"
            "generate-structures=false\nspawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\n"
            "view-distance=2\nsimulation-distance=2\nonline-mode=false\nenforce-secure-profile=false\n"
            f"server-ip=127.0.0.1\nserver-port={port}\n", encoding="utf-8")
        selected = server / "selected"
        journal = selected / "voidcraft/planets/journal.dat"
        journal.parent.mkdir(parents=True)
        journal.write_bytes((out / "fixtures/clear/journal.dat").read_bytes())
        # Invalid non-selected saves, including a CWD journal, cannot prevent a clean selected save from opening.
        for world in (server, server / "other", out / "access/direct", out / "access/validated"):
            file = world / "voidcraft/planets/journal.dat"
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_bytes(b"corrupt-journal-witness")
        access_before = snapshot(out / "access")
        entries = [entry for entry in launch["classpath"].split(os.pathsep) if not any(
            part in entry.lower().replace("\\", "/") for part in
            ("/classes/java/client", "/resources/client", "minecraft-clientonly", "-client-", "-client/"))]
        tokens = ["-Xmx4G", "-Dfabric.dli.config=" + str(ROOT / ".gradle/loom-cache/launch.cfg"),
            "-Dfabric.dli.env=server", "-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotServer",
            "-Dterminal.jline=false", "-Dterminal.ansi=false", "-Dvoidcraft.devCommands=false",
            "-Dvoidcraft.probe.accessRoot=" + str(out / "access"), "-cp", os.pathsep.join(entries),
            "net.fabricmc.devlaunchinjector.Main", "nogui"]
        environment = dict(os.environ)
        environment.pop("JAVA_TOOL_OPTIONS", None)
        environment.pop("JDK_JAVA_OPTIONS", None)
        print("Boot guard evidence:", out, flush=True)
        for mode in ("clear", "corrupt", "newer", "quarantined"):
            if mode != "clear":
                journal.write_bytes(b"corrupt-journal-witness" if mode == "corrupt" else
                    (out / "fixtures" / mode / "journal.dat").read_bytes())
            before = snapshot(selected)
            log_path = out / (mode + ".log")
            with log_path.open("w", encoding="utf-8") as log:
                process = subprocess.Popen([java, helpers.argfile(out / "server.args", tokens)], cwd=server,
                    stdin=subprocess.PIPE, stdout=log, stderr=subprocess.STDOUT, env=environment,
                    creationflags=helpers.HIDDEN, text=True)
                try:
                    deadline = time.monotonic() + 180
                    stopped = False
                    while process.poll() is None:
                        if time.monotonic() > deadline:
                            raise RuntimeError(mode + " boot timed out; inspect " + str(log_path))
                        if mode == "clear" and not stopped and 'Done (' in log_path.read_text(encoding="utf-8"):
                            process.stdin.write("stop\n")
                            process.stdin.flush()
                            stopped = True
                        time.sleep(0.5)
                finally:
                    helpers.stop(process)
                    process.stdin.close()
            contents = log_path.read_text(encoding="utf-8")
            if mode == "clear":
                checks["selected_clear_boots"] = process.returncode == 0 and 'Done (' in contents
                checks["both_factories_refuse"] = all("ISSUE39_ACCESS_REFUSED " + value in contents
                                                      for value in ("direct", "validated"))
                checks["factory_saves_unchanged"] = access_before == snapshot(out / "access")
            else:
                checks[mode + "_refused"] = ("VOIDCRAFT_PLANET_STARTUP_REFUSED" in contents
                                             and 'Done (' not in contents)
                checks[mode + "_save_unchanged"] = before == snapshot(selected)
                (out / (mode + "-before.json")).write_text(json.dumps(before, indent=2), encoding="utf-8")
                (out / (mode + "-after.json")).write_text(json.dumps(snapshot(selected), indent=2), encoding="utf-8")
            print(mode, "finished", flush=True)
        (out / "judge.json").write_text(json.dumps(checks, indent=2), encoding="utf-8")
        for name, passed in checks.items():
            print(("PASS " if passed else "FAIL ") + name, flush=True)
        return 0 if all(checks.values()) else 1
    finally:
        META.write_bytes(original)
        for path in generated:
            path.unlink(missing_ok=True)
        (out / "generated-restored.txt").write_text("Restored metadata and removed temporary witness.\n",
                                                   encoding="utf-8")


if __name__ == "__main__":
    raise SystemExit(main())
