"""Run the private-level memory experiment in a fresh loopback-only server copy."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import time
import zipfile


def fingerprint(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def package_files(package):
    """Allow the three pinned mods and server launcher. Never copy a world or a config."""
    lines = (package / "MANIFEST.txt").read_text(encoding="utf8").splitlines()
    if "engine=own" not in lines or "minecraft=1.20.1" not in lines:
        raise ValueError("Expected a packaged Minecraft 1.20.1 server for the own engine")
    files = {}
    for line in lines:
        if not re.match(r"[0-9a-f]{64}  ", line):
            continue
        value, name = line.split("  ", 1)
        if not re.fullmatch(r"fabric-server-launch\.jar|mods/[a-zA-Z0-9_.+-]+\.jar", name) or name in files:
            raise ValueError(f"Unexpected package file {name}")
        source = package / name
        if source.is_symlink() or not source.resolve().is_relative_to(package) or fingerprint(source) != value:
            raise ValueError(f"Package check failed for {name}")
        files[name] = source
    if len(files) != 4 or "fabric-server-launch.jar" not in files:
        raise ValueError("Need the launcher and exactly three verified mods")
    return files


def stage(package, dest, fixture, eula):
    files = package_files(package)
    if not re.search(r"^eula=true$", eula.read_text(encoding="utf8"), re.MULTILINE):
        raise ValueError("Provide an existing operator-accepted test EULA file")
    with zipfile.ZipFile(fixture) as jar:
        if len(jar.read("endeavour.txt").splitlines()) != 2388:
            raise ValueError("Trial jar lacks the Endeavour design")
    dest.mkdir()
    (dest / "mods").mkdir()
    for name, source in files.items():
        shutil.copyfile(source, dest / name)
    # A local smoke test may already have populated Fabric's vanilla server cache.
    cached = Path(".fabric/server/1.20.1-server.jar")
    if (package / cached).is_file():
        if not (package / cached).resolve().is_relative_to(package):
            raise ValueError("Invalid server cache path")
        (dest / cached).parent.mkdir(parents=True)
        shutil.copyfile(package / cached, dest / cached)
    shutil.copyfile(fixture, dest / "mods/leveltrial.jar")
    shutil.copyfile(eula, dest / "eula.txt")
    (dest / "server.properties").write_text(
        "level-name=level-trial\nlevel-type=minecraft\\:flat\n"
        'generator-settings={"biome":"minecraft:plains","layers":[{"block":"minecraft:bedrock","height":1},'
        '{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}]}\n'
        "generate-structures=false\nspawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\n"
        "view-distance=4\nsimulation-distance=4\nmax-players=1\nonline-mode=false\nenable-status=false\n"
        "server-ip=127.0.0.1\nserver-port=0\n", encoding="utf8")
    (dest / "inputs.txt").write_text(
        "".join(f"{fingerprint(file)}  {name}\n" for name, file in files.items())
        + f"{fingerprint(fixture)}  mods/leveltrial.jar\n", encoding="utf8")


def launch(dest, deck=False, cube_fault=False):
    log = dest / "console.log"
    command = ["java", "-XX:ActiveProcessorCount=2", "-XX:+UseSerialGC", "-Xms1200m", "-Xmx3200m",
               "-Djava.awt.headless=true", "-Dvoidcraft.levelTrial=true", "-jar", "fabric-server-launch.jar", "nogui"]
    if deck:
        command.insert(1, "-Dvoidcraft.deckTrial=true")
    if cube_fault:
        command.insert(1, "-Dvoidcraft.cubeFault=true")
    print(" ".join(command), flush=True)
    with log.open("xb") as output:
        server = subprocess.Popen(command, cwd=dest, stdin=subprocess.PIPE, stdout=output, stderr=subprocess.STDOUT,
                                  creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0)
        try:
            deadline = time.monotonic() + 420
            while server.poll() is None and time.monotonic() < deadline:
                if re.search("LEVEL_TRIAL (PASS|FAIL)", log.read_text(encoding="utf8", errors="replace")):
                    break
                time.sleep(1)
        finally:
            if server.poll() is None:
                server.stdin.write(b"stop\n")
                server.stdin.flush()
            try:
                code = server.wait(timeout=150)
            except subprocess.TimeoutExpired:
                server.kill()
                server.wait()
                raise
    text = log.read_text(encoding="utf8", errors="replace")
    for line in text.splitlines():
        if "LEVEL_TRIAL" in line or "Caused by:" in line:
            print(line)
    if code or "LEVEL_TRIAL PASS" not in text or "LEVEL_TRIAL FAIL" in text or "Saving worlds" not in text:
        raise RuntimeError(f"Trial failed, see {log}")
    if deck and ("LEVEL_TRIAL DECK plate=32x32 samples=1201" not in text or "LEVEL_TRIAL DECK host chunks" not in text):
        raise RuntimeError(f"Missing deck evidence, see {log}")
    if deck:
        for token in ("TURNING DUCT samples=1201 held=1201 standing=blocked side=0.2", "FURNISHED complete",
                      "CONTINUOUS ticks=1200 stride=0.0 ", "CONTINUOUS ticks=1200 stride=0.125 ",
                      "DUCT standing=blocked crawl=4", "EDGE idle=held off=released fall=0.08"):
            if "LEVEL_TRIAL " + token not in text:
                raise RuntimeError(f"Missing {token} in {log}")
    print("Server saved and exited cleanly")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("package", type=Path, help="output from package-dedicated-server.sh for the own engine")
    parser.add_argument("--eula", type=Path, required=True, help="existing operator-accepted eula.txt")
    parser.add_argument("--deck", action="store_true", help="run ship block shape checks instead of the memory trial")
    parser.add_argument("--cube-fault", action="store_true", help="deliberately replace the deck shapes with full cubes")
    args = parser.parse_args()
    if args.cube_fault and not args.deck:
        parser.error("--cube-fault requires --deck")
    build = Path(__file__).resolve().parents[3] / "build/level-trial"
    fixture = build / "leveltrial.jar"
    dest = Path(tempfile.mkdtemp(prefix="trial-", dir=build)) / "server"
    print(dest, flush=True)
    stage(args.package.resolve(), dest, fixture, args.eula)
    launch(dest, args.deck, args.cube_fault)


if __name__ == "__main__":
    main()
