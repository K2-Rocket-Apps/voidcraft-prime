#!/usr/bin/env python3
"""Compare the two remapped jars from one revision before the packaged launch tests."""
import argparse
import hashlib
import json
from zipfile import ZipFile

LEGACY = {
    "voidcraft.spawn-check.mixins.json",
    "voidcraft.mixins.json",
    "voidcraft.vs.client.mixins.json",
    "voidcraft.crew-gravity.mixins.json",
    "voidcraft.crew-gravity.client.mixins.json",
}


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def inspect(path, engine):
    with ZipFile(path) as jar:
        names = set(jar.namelist())
        meta = json.loads(jar.read("fabric.mod.json"))
        require(meta.get("custom", {}).get("voidcraft:engine") == engine, f"{path} has the wrong binding")
        own = engine == "own"
        require(("valkyrienskies" in meta["depends"]) != own, f"{path} has the wrong dependencies")
        require((meta.get("breaks", {}).get("valkyrienskies") == "*") == own, f"{path} has the wrong breaks")
        mixins = {}
        for entry in meta["mixins"]:
            name = entry if isinstance(entry, str) else entry["config"]
            config = json.loads(jar.read(name))
            require(name not in mixins, f"{path} activates {name} twice")
            # Loom names the mapping file after the archive. Compare what it maps as well as the config.
            refmap = config.get("refmap")
            require(refmap in names, f"{path} missing refmap for {name}")
            mixins[name] = (entry, {**config, "refmap": json.loads(jar.read(refmap))})
            for side in ("mixins", "server", "client"):
                for simple in config.get(side, []):
                    source = (config["package"] + "." + simple).replace(".", "/") + ".class"
                    require(source in names, f"{path} missing {source} from {name}")
            if name == "voidcraft.gravity.mixins.json":
                require(config["mixins"] == ["LivingEntityPlanetGravityMixin"], "lost planet gravity")
            if name == "voidcraft.client.mixins.json":
                require(not any("Gravity" in c for c in config["client"]), "client still installs crew gravity")
        require("voidcraft.gravity.mixins.json" in mixins, "missing gravity config")
        require("voidcraft.client.mixins.json" in mixins, "missing client config")
        if own:
            require(not LEGACY.intersection(jar.namelist()), f"{path} includes unused mixin configs")
        else:
            require(LEGACY.issubset(mixins), f"{path} missing old mixin configs")
        classes = {n: hashlib.sha256(jar.read(n)).digest() for n in jar.namelist() if n.endswith(".class")}
        require(any(n.startswith("dev/voidcraft/engine/") for n in classes), "solver was not bundled")
        return classes, mixins


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("old")
    parser.add_argument("own")
    args = parser.parse_args()
    old, original = inspect(args.old, "old")
    own, current = inspect(args.own, "own")
    changed = [n for n in sorted(old.keys() | own.keys()) if old.get(n) != own.get(n)]
    require(not changed, f"{len(changed)} classes differ, including {changed[:5]}")
    require(current == {k: v for k, v in original.items() if k not in LEGACY}, "shared mixin configs changed")
    print(f"Verified {len(own)} identical classes and {len(current)} shared mixin configs")


if __name__ == "__main__":
    main()
