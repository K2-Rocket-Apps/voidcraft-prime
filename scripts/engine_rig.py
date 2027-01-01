"""Check both remapped jars before launching the Phase 3 production rig."""

import argparse
import json
from pathlib import Path
import re
import subprocess
import sys
import zipfile

from engine_judge import decode, require


ROOT = Path(__file__).resolve().parents[1]


LEGACY = "valkyrienskies"
OLD_ONLY = {
    "voidcraft.mixins.json", "voidcraft.crew-gravity.mixins.json",
    "voidcraft.vs.client.mixins.json", "voidcraft.crew-gravity.client.mixins.json",
    "voidcraft.spawn-check.mixins.json",
}
GUARDS = {
    ("*", "mixins", "dev.voidcraft.adapter.fabric.planet.mixin.LevelStorageSourceMixin"),
    ("*", "server", "dev.voidcraft.adapter.fabric.planet.mixin.ServerWorldChoiceMixin"),
    ("client", "client", "dev.voidcraft.adapter.fabric.client.mixin.WorldOpenFlowsMixin"),
}


def descriptor(jar, engine, head):
    require(len(jar.namelist()) == len(set(jar.namelist())), f"duplicate entries in {jar.filename}")
    mod = decode(jar.read("fabric.mod.json"))
    require(mod["id"] == "voidcraft", f"expected voidcraft in {jar.filename}")
    require(mod.get("custom", {}).get("voidcraft:engine") == engine, f"expected {engine} engine in {jar.filename}")
    version = re.fullmatch(r"(.+)\+build\.[0-9]+\.([a-f0-9]{40})", mod["version"])
    require(version and version[2] == head, f"wrong commit in {jar.filename} ({mod['version']})")
    deps = dict(mod["depends"])
    require(deps.get("fabric-api") and deps.get("geckolib"), "missing required dependencies")
    require((LEGACY in deps) == (engine == "old"), f"wrong engine dependency in {jar.filename}")
    if engine == "own":
        require(mod.get("breaks", {}).get(LEGACY) == "*", "missing engine exclusion in breaks")
        require(OLD_ONLY.isdisjoint(jar.namelist()), "old mixin file in own jar")
    deps.pop(LEGACY, None)
    return version[1], deps, mod["mixins"]


def mixins(jar, entries):
    configs = {}
    classes = set()
    for entry in entries:
        if isinstance(entry, str):
            entry = {"config": entry}
        name = entry["config"]
        env = entry.get("environment", "*")
        require(name in jar.NameToInfo and name not in configs, f"missing or duplicate mixin config {name}")
        config = decode(jar.read(name))
        # Loom derives the refmap filename from the archive name. Verify the actual target
        # before comparing the shared mixins, including which side of the game uses it.
        reference = None
        if "refmap" in config:
            filename = config["refmap"]
            require(isinstance(filename, str) and filename in jar.NameToInfo, f"missing refmap for {name}")
            match = re.fullmatch(r"(client-)?voidcraft-prime(?:-own)?-refmap\.json", filename)
            require(match, f"unexpected refmap {filename}")
            raw = jar.read(filename)
            mapped = decode(raw)
            require(isinstance(mapped, dict) and isinstance(mapped.get("mappings"), dict),
                    f"invalid refmap {filename}")
            reference = match[1], raw
            del config["refmap"]
        configs[name] = env, config, reference
        for side in ("client", "mixins", "server"):
            for simple in config.get(side, []):
                qualified = config["package"] + "." + simple
                require(qualified.replace(".", "/") + ".class" in jar.NameToInfo, f"missing class {qualified}")
                if config.get("required") is True:
                    classes.add((env, side, qualified))
    missing = GUARDS - classes
    require(not missing, f"missing required world guard {sorted(missing)}")
    return configs


def packages(old, own, head):
    """Refuse a stale or mixed pair before invoking the game or creating a test world."""
    require(re.fullmatch(r"[a-f0-9]{40}", head), "expected a full commit id")
    with zipfile.ZipFile(old) as before, zipfile.ZipFile(own) as after:
        old_version, old_deps, old_entries = descriptor(before, "old", head)
        own_version, own_deps, own_entries = descriptor(after, "own", head)
        require(old_version == own_version, "different mod versions")
        require(old_deps == own_deps, "mismatched dependencies")
        old_configs = mixins(before, old_entries)
        own_configs = mixins(after, own_entries)
        require(OLD_ONLY <= old_configs.keys(), "missing old mixin config")
        require(own_configs == {k: v for k, v in old_configs.items() if k not in OLD_ONLY},
                "mismatched common mixins")
        old_classes = {n for n in before.namelist() if n.endswith(".class")}
        own_classes = {n for n in after.namelist() if n.endswith(".class")}
        require(old_classes == own_classes, f"class list mismatch {sorted(old_classes ^ own_classes)[:5]}")
        for name in sorted(old_classes):
            require(before.read(name) == after.read(name), f"different class bytes {name}")
        return {"commit": head, "classes": len(old_classes),
                "oldMixins": len(old_configs), "ownMixins": len(own_configs)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    pair = commands.add_parser("packages", help="compare the two remapped jars without running Minecraft")
    pair.add_argument("old", type=Path)
    pair.add_argument("own", type=Path)
    pair.add_argument("--commit", help="expected full git commit, defaults to HEAD")
    args = parser.parse_args()
    try:
        head = args.commit or subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
        print(json.dumps(packages(args.old, args.own, head), sort_keys=True))
    except (ValueError, OSError, TypeError, KeyError, zipfile.BadZipFile, subprocess.CalledProcessError) as error:
        print(f"FAIL {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
