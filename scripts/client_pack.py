"""Assemble the official closed-alpha client pack from approved, pinned artifacts."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import subprocess
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parent.parent
INPUTS = {
    "fabric-api.jar": ("fabric-api-0.92.6+1.20.1.jar", "0ece50476da3692111ab04b75945c5458e70d98cd069e"
                       "efc044ab3e57977deeb"),
    "valkyrienskies.jar": ("valkyrienskies-120-2.4.11.jar",
                           "5854dc163849f010e57a2b01e94c4c67127df07668bfb647735e07bc7e4c45d4"),
}
URLS = {
    "fabric-api.jar": "https://cdn.modrinth.com/data/P7dR8mSH/versions/UapVHwiP/"
                      "fabric-api-0.92.6%2B1.20.1.jar",
    "valkyrienskies.jar": "https://cdn.modrinth.com/data/V5ujR2yw/versions/qJr3y5vI/valkyrienskies-120-2.4.11.jar",
}


def validate_voidcraft(data, expected):
    with zipfile.ZipFile(io.BytesIO(data)) as jar:
        metadata = json.loads(jar.read("fabric.mod.json"))
        if metadata.get("id") != "voidcraft":
            raise ValueError("not a Voidcraft jar")
        if any(name.startswith("org/valkyrienskies/") for name in jar.namelist()):
            raise ValueError("Voidcraft jar must not bundle Valkyrien Skies")
        for name in jar.namelist():
            if name.startswith("META-INF/jars/") and name.endswith(".jar"):
                with zipfile.ZipFile(io.BytesIO(jar.read(name))) as nested:
                    nested_names = nested.namelist()
                    nested_mod = json.loads(nested.read("fabric.mod.json")) if "fabric.mod.json" in nested_names else {}
                    if nested_mod.get("id") == "valkyrienskies" or any(
                            entry.startswith("org/valkyrienskies/") for entry in nested_names):
                        raise ValueError("Voidcraft jar must not bundle Valkyrien Skies")
        for dependency, version in expected.items():
            if metadata.get("depends", {}).get(dependency) != version:
                raise ValueError(f"Voidcraft metadata does not pin {dependency} to {version}")
            if metadata.get("custom", {}).get("voidcraft:dependency_pins", {}).get(dependency) != version:
                raise ValueError(f"Voidcraft runtime metadata does not pin {dependency} to {version}")
        return metadata["version"]


def verify_provenance(data, expected_sha256, source_commit, pins):
    if not re.fullmatch(r"[0-9a-f]{64}", expected_sha256):
        raise ValueError("expected jar SHA-256 must be 64 lowercase hexadecimal characters")
    if not re.fullmatch(r"[0-9a-f]{40}", source_commit):
        raise ValueError("source commit must be a full lowercase Git SHA")
    if hashlib.sha256(data).hexdigest() != expected_sha256:
        raise ValueError("Voidcraft jar does not match the trusted release SHA-256")
    version = validate_voidcraft(data, pins)
    if not version.endswith("." + source_commit):
        raise ValueError("Voidcraft build identity does not name the approved source commit")
    return version


def verify_checkout(root, source_commit):
    head = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=root, text=True).strip()
    unstaged = subprocess.run(["git", "diff", "--quiet"], cwd=root, check=False)
    staged = subprocess.run(["git", "diff", "--cached", "--quiet"], cwd=root, check=False)
    untracked = subprocess.check_output(["git", "ls-files", "--others", "--exclude-standard"], cwd=root, text=True)
    if head != source_commit or unstaged.returncode != 0 or staged.returncode != 0 or untracked.strip():
        raise ValueError("build the client pack from a clean checkout of the approved source commit")


def assemble(inputs, hashes, pins, instructions, license_text, third_party):
    required = {"voidcraft.jar", "fabric-api.jar", "valkyrienskies.jar"}
    if set(inputs) != required or set(hashes) != required - {"voidcraft.jar"}:
        raise ValueError("client pack requires exactly the declared artifacts and hashes")
    if set(third_party) != {"LGPL-3.0.txt", "GPL-3.0.txt", "Apache-2.0.txt"}:
        raise ValueError("client pack requires LGPL, GPL and Apache licence texts")
    for name, expected in hashes.items():
        if hashlib.sha256(inputs[name]).hexdigest() != expected:
            raise ValueError(f"checksum mismatch for {name}")
    validate_voidcraft(inputs["voidcraft.jar"], pins)
    with zipfile.ZipFile(io.BytesIO(inputs["voidcraft.jar"])) as jar:
        if "META-INF/LICENSE" not in jar.namelist() or jar.read("META-INF/LICENSE") != license_text:
            raise ValueError("Voidcraft jar does not contain the package's exact licence")
    for name, mod_id in (("fabric-api.jar", "fabric-api"), ("valkyrienskies.jar", "valkyrienskies")):
        with zipfile.ZipFile(io.BytesIO(inputs[name])) as jar:
            metadata = json.loads(jar.read("fabric.mod.json"))
            if metadata.get("id") != mod_id or metadata.get("version") != pins[mod_id]:
                raise ValueError(f"wrong version or identity for {name}")
    version = validate_voidcraft(inputs["voidcraft.jar"], pins)
    index = {
        "formatVersion": 1,
        "game": "minecraft",
        "versionId": version,
        "name": "Voidcraft Prime closed alpha",
        "summary": "Official invited-tester client pack",
        "dependencies": {"minecraft": "1.20.1", "fabric-loader": "0.17.2"},
        "files": [
            {"path": "mods/" + name,
             "hashes": {"sha1": hashlib.sha1(inputs[name]).hexdigest(),
                        "sha512": hashlib.sha512(inputs[name]).hexdigest()},
             "downloads": [URLS[name]], "fileSize": len(inputs[name]),
             "env": {"client": "required", "server": "unsupported"}}
            for name in ("fabric-api.jar", "valkyrienskies.jar")
        ],
    }
    contents = {
        "modrinth.index.json": (json.dumps(index, indent=2) + "\n").encode(),
        "INSTALL.md": instructions,
        "LICENSE-Voidcraft.txt": license_text,
        "client-overrides/mods/voidcraft.jar": inputs["voidcraft.jar"],
        "THIRD-PARTY.md": ("Fabric: https://fabricmc.net/\n"
                           "Fabric API source and Apache-2.0 terms: https://github.com/FabricMC/fabric\n"
                           "Valkyrien Skies 2.4.11 source: "
                           "https://github.com/ValkyrienSkies/Valkyrien-Skies-2/tree/"
                           "9a09dd2609d482948f261a02c8103c1ba44ba5c1\n"
                           "Valkyrien Skies is a separate, replaceable jar.\n").encode(),
    }
    contents.update({"licenses/" + name: data for name, data in third_party.items()})
    contents["SHA256SUMS.txt"] = "".join(
        f"{hashlib.sha256(data).hexdigest()}  {name}\n" for name, data in sorted(contents.items())
    ).encode()
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        for name, data in sorted(contents.items()):
            info = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            archive.writestr(info, data)
    return output.getvalue()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mod", type=Path, required=True, help="built Voidcraft jar")
    parser.add_argument("--mod-sha256", required=True, help="trusted internal release jar SHA-256")
    parser.add_argument("--source-commit", required=True, help="full source commit recorded in the release")
    parser.add_argument("--inputs", type=Path, required=True, help="directory with pinned upstream artifacts")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--fetch", action="store_true", help="fetch the pinned upstream artifacts first")
    args = parser.parse_args()
    if args.output.suffix != ".mrpack":
        raise ValueError("official client pack output must use the .mrpack extension")
    verify_checkout(ROOT, args.source_commit)
    properties = dict(line.split("=", 1) for line in (ROOT / "gradle.properties").read_text().splitlines()
                      if "=" in line and not line.startswith("#"))
    pins = {"fabric-api": properties["fabric_api_version"], "valkyrienskies": properties["vs_version"]}
    if properties["minecraft_version"] != "1.20.1" or properties["loader_version"] != "0.17.2":
        raise ValueError("update the package instructions and installer pins for the new Minecraft or Loader version")
    if args.fetch:
        args.inputs.mkdir(parents=True, exist_ok=True)
        for name, (filename, digest) in INPUTS.items():
            with urllib.request.urlopen(URLS[name], timeout=60) as response:
                data = response.read()
            if hashlib.sha256(data).hexdigest() != digest:
                raise ValueError(f"downloaded checksum mismatch for {name}")
            (args.inputs / filename).write_bytes(data)
    inputs = {name: (args.inputs / filename).read_bytes() for name, (filename, _) in INPUTS.items()}
    inputs["voidcraft.jar"] = args.mod.read_bytes()
    version = verify_provenance(inputs["voidcraft.jar"], args.mod_sha256, args.source_commit, pins)
    package = assemble(inputs, {name: digest for name, (_, digest) in INPUTS.items()}, pins,
                       (ROOT / "docs/players/install.md").read_bytes(), (ROOT / "LICENSE").read_bytes(),
                       {name: (ROOT / "docs/licenses" / name).read_bytes()
                        for name in ("LGPL-3.0.txt", "GPL-3.0.txt", "Apache-2.0.txt")})
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_bytes(package)
    print(f"Pack {args.output}: Voidcraft {version}; sha256 {hashlib.sha256(package).hexdigest()}")


if __name__ == "__main__":
    main()
