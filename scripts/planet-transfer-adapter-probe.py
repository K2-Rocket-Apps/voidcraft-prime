#!/usr/bin/env python3
"""Issue #39: isolated dedicated-server qualification of the production transfer adapter. No running Gradle."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import platform
import shutil
import socket
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
EVIDENCE = ROOT / "verification/issue-39-planets/adapter"
WORK = ROOT / "build/planet-transfer-adapter"
META = ROOT / "build/resources/main/fabric.mod.json"
MAIN = ROOT / "build/classes/java/main"
spec = importlib.util.spec_from_file_location("handoff_helpers", ROOT / "scripts/planet-handoff-probe.py")
helpers = importlib.util.module_from_spec(spec)
spec.loader.exec_module(helpers)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--prepare", action="store_true")
    parser.add_argument("--seed-reload-loss", action="store_true",
                        help="Witness-only seeded defect: disarm the transfer's momentum compatibility hook")
    args = parser.parse_args()
    if args.prepare:
        return subprocess.run([shutil.which("python"), str(ROOT / "scripts/planet-handoff-probe.py"),
                               "--prepare"], cwd=ROOT).returncode
    launch = json.loads((ROOT / "build/planet-handoff-launch.json").read_text(encoding="utf-8"))
    out = WORK / str(int(time.time()))
    out.mkdir(parents=True)
    sources = out / "sources"
    sources.mkdir()
    names = ["PlanetTransferWitness", "PlanetTransferPhaseMixin", "PlanetTransferCommitMixin"]
    for name in names:
        (sources / (name + ".java")).write_bytes((EVIDENCE / (name + ".java.txt")).read_bytes())
    shutil.copy2(__file__, sources / Path(__file__).name)
    java = shutil.which("java")
    javac = str(Path(java).with_name("javac.exe" if os.name == "nt" else "javac"))
    mixin = META.parent / "issue39-transfer-adapter.mixins.json"
    originals = {META: META.read_bytes(), mixin: mixin.read_bytes() if mixin.exists() else None}
    (out / "generated-originals.json").write_text(json.dumps({str(path.relative_to(ROOT)):
        None if data is None else data.hex() for path, data in originals.items()}), encoding="utf-8")
    generated = []
    process = None
    log = None
    try:
        for name in names:
            if list(MAIN.rglob(name + "*.class")):
                raise RuntimeError("witness already installed: " + name)
        try:
            subprocess.run([javac, helpers.argfile(out / "compile.args", ["-proc:none", "-encoding", "UTF-8",
                "-cp", launch["classpath"], "-d", MAIN, *[sources / (name + ".java") for name in names]])], check=True)
        finally:
            for name in names:
                generated.extend(MAIN.rglob(name + "*.class"))
        mod = json.loads(originals[META])
        mod["entrypoints"]["main"].append("dev.voidcraft.adapter.vs.PlanetTransferWitness")
        mod["mixins"].append(mixin.name)
        META.write_text(json.dumps(mod), encoding="utf-8")
        mixin.write_text(json.dumps({"required": True, "package": "dev.voidcraft.probe.mixin",
            "compatibilityLevel": "JAVA_17", "mixins": names[1:],
            "injectors": {"defaultRequire": 1}}), encoding="utf-8")
        server = out / "server"
        server.mkdir()
        (server / "eula.txt").write_text("eula=true\n", encoding="utf-8")
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        (server / "server.properties").write_text("level-name=world\nlevel-type=minecraft:flat\n"
            "generate-structures=false\nspawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\n"
            "view-distance=3\nsimulation-distance=3\nonline-mode=false\nenforce-secure-profile=false\n"
            f"server-ip=127.0.0.1\nserver-port={port}\n", encoding="utf-8")
        entries = [entry for entry in launch["classpath"].split(os.pathsep) if not any(
            part in entry.lower().replace("\\", "/") for part in
            ("/classes/java/client", "/resources/client", "minecraft-clientonly", "-client-", "-client/"))]
        tokens = ["-Xmx4G", "-Dfabric.dli.config=" + str(ROOT / ".gradle/loom-cache/launch.cfg"),
            "-Dfabric.dli.env=server", "-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotServer",
            "-Dterminal.jline=false", "-Dterminal.ansi=false", "-Dvoidcraft.devCommands=true",
            "-Dvoidcraft.probe.seedReloadLoss=" + str(args.seed_reload_loss).lower(),
            "-Dvoidcraft.probe.out=" + str(out), "-cp", os.pathsep.join(entries),
            "net.fabricmc.devlaunchinjector.Main", "nogui"]
        environment = dict(os.environ)
        environment.pop("JAVA_TOOL_OPTIONS", None)
        environment.pop("JDK_JAVA_OPTIONS", None)
        (out / "metadata.json").write_text(json.dumps({
            "platform": platform.platform(), "python": platform.python_version(),
            "seed_reload_loss": args.seed_reload_loss,
            "java": subprocess.run([java, "-version"], capture_output=True, text=True).stderr.strip(),
            "sources": {path.name: hashlib.sha256(path.read_bytes()).hexdigest()
                        for path in sources.iterdir()}}, indent=2),
            encoding="utf-8")
        log = (out / "server.log").open("w", encoding="utf-8")
        process = subprocess.Popen([java, helpers.argfile(out / "server.args", tokens)], cwd=server,
            stdout=log, stderr=subprocess.STDOUT, env=environment, creationflags=helpers.HIDDEN)
        print("Adapter evidence:", out, flush=True)
        deadline = time.monotonic() + 240
        while process.poll() is None:
            if time.monotonic() > deadline:
                raise RuntimeError("adapter witness timed out; inspect server.log")
            time.sleep(0.5)
        result = json.loads((out / "result.json").read_text(encoding="utf-8"))
        events = [json.loads(line) for line in (out / "events.jsonl").read_text(encoding="utf-8").splitlines()]
        inspections = [event for event in events if event["event"] == "inspection"]
        native = [event for event in events if event["event"] == "native_result"]
        resumed = [event for event in events if event["event"] == "destination_observed"]
        checks = {
            "witness_completed": process.returncode == 0 and result.get("passed") is True,
            "five_columns_refused": len(inspections) == 3 and inspections[0]["progress"] == "REFUSED"
                and inspections[0]["columns"] == 5 and inspections[0]["native_calls"] == 0,
            "513_blocks_refused": len(inspections) == 3 and inspections[1]["progress"] == "REFUSED"
                and inspections[1]["blocks"] == 513 and inspections[1]["columns"] == 4
                and inspections[1]["native_calls"] == 0,
            "512_blocks_admitted": len(inspections) == 3 and inspections[2]["progress"] == "READY"
                and inspections[2]["blocks"] == 512 and inspections[2]["columns"] == 4,
            "one_native_invocation": (out / "server.log").read_text(encoding="utf-8").count(
                "planet native transfer ship=") == 1,
            "terrain_and_cargo": len(native) == 1 and native[0]["source_blocks"] == 0
                and native[0]["destination_blocks"] == 512 and native[0]["diamonds"] == 13,
            "orientation": len(native) == 1 and 0 <= native[0]["basis_error"] <= 1e-12,
            "bounded_census": len(native) == 1 and 0 < native[0]["max_inspected_per_tick"] <= 128,
            "motion_after_reload": len(resumed) == 1 and resumed[0]["linear_speed"] > 1
                and resumed[0]["angular_speed"] > 0.01 and resumed[0]["elapsed_ticks"] >= 60
                and resumed[0]["displacement"] > 1 and resumed[0]["rotated_basis_distance"] > 0.01,
        }
        (out / "judge.json").write_text(json.dumps(checks, indent=2), encoding="utf-8")
        for name, passed in checks.items():
            print(("PASS " if passed else "FAIL ") + name, flush=True)
        print(json.dumps(result), flush=True)
        return 0 if all(checks.values()) else 1
    finally:
        if process is not None:
            helpers.stop(process)
        if log is not None:
            log.close()
        for path, original in originals.items():
            if original is None:
                path.unlink(missing_ok=True)
            else:
                path.write_bytes(original)
        for path in generated:
            path.unlink(missing_ok=True)
        (out / "generated-restored.txt").write_text("Restored metadata and removed temporary witness classes.\n",
                                                   encoding="utf-8")


if __name__ == "__main__":
    raise SystemExit(main())
