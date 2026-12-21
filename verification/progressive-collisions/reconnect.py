"""Attribute the #686 net gain offline, without changing the live multiplayer stability verdict.

Run after runServer and the two-client test, from the repository root:
python3 verification/progressive-collisions/reconnect.py REPORT_DIRECTORY SAVED_WORLD
"""
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile


def read_world(world, requests):
    loom = Path(".gradle/loom-cache")
    game = re.search(r"fabric.gameJarPath=(.*)", (loom / "launch.cfg").read_text())[1]
    modules = ["build/subprojects/voidcraft-" + m + "/classes/java/main" for m in ("model", "persistence")]
    cp = ":".join([game, *modules, (loom / "remapClasspath.txt").read_text().strip()])
    with tempfile.TemporaryDirectory() as folder:
        code = Path(folder, "CollisionSavedCensus.java")
        code.write_text(Path(__file__).with_name(code.name + ".txt").read_text())
        raw = subprocess.check_output(["java", "-cp", cp, str(code), world, *requests], text=True)
    return {int(chunk.splitlines()[0]): chunk.splitlines()[1:] for chunk in raw.split("SHIP ")[1:]}


def explain(lines, damage, before, after, prior):
    tasks = {}
    blocks = {}
    digest = hashlib.sha256()
    for line in lines:
        if line.startswith("TASK "):
            _, cell, cause = line.split()
            if cell in tasks:
                raise ValueError("duplicate repair target")
            tasks[cell] = cause
        else:
            cell, block = re.match(r"^(-?\d+,-?\d+,-?\d+)=Block\{([^}]+)\}", line).groups()
            blocks[cell] = block
            digest.update((line + "\n").encode())
    saved = digest.hexdigest()[:16]
    if saved != after["digest"] or saved != prior or len(blocks) != after["blocks"]:
        raise ValueError("saved, guest-absent and rejoined hulls do not match")
    restored = {}
    fields = air = 0
    for cell, (material, cause) in damage.items():
        if cell not in blocks:
            air += 1
        elif blocks[cell] == "voidcraft:breach_field":
            fields += 1
        elif blocks[cell] == material:
            restored[cell] = material
        else:
            raise ValueError("unexplained replacement at " + cell)
    if tasks != {cell: cause for cell, (_, cause) in damage.items() if cell not in restored}:
        raise ValueError("outstanding repair orders do not account for every remaining damaged cell")
    if len(restored) != after["blocks"] - before["blocks"]:
        raise ValueError("unexplained net change in the block count")
    return dict(restored=restored, air=air, pendingRepairs=len(tasks), breachFields=fields, savedDigest=saved,
                digestBeforeGuestReturned=prior, rejoinedDigest=after["digest"])


def replay(report, world):
    census = json.loads((report / "collision-sync.json").read_text())
    checkpoints = census["samples"]["server"]
    if any(sample != checkpoints for sample in census["samples"].values()):
        raise ValueError("client/server disagreement")
    log = (report / "server.log").read_text()
    absent = log.split("SHIPCOLS-DAMAGED", 1)[1].split("ColumnsGuest left the game", 1)[1]
    absent, _ = absent.split("ColumnsGuest joined the game", 1)
    filename, = re.findall(r"collision started report=(range-[\d-]+\.jsonl)", log)
    trace = Path("build/reports/runtime/collision-range", filename)
    damage = {}
    for r in map(json.loads, trace.read_text().splitlines()):
        if r["type"] == "crush":
            cells = damage.setdefault(r["ship"], {})
            for change in r["changes"]:
                if not change["after"]:
                    cell = ",".join(str(change["cell"][k]) for k in "xyz")
                    cells[cell] = (change["material"], f"collision:{r['episode']}:{r['slice']}")
    # Backend IDs differ between runs. Join by the actual shipyard coordinates of the destroyed blocks.
    requests = []
    pairs = {}
    for backend, sample in checkpoints["REJOINED"].items():
        lo, hi = [list(map(int, point.split(","))) for point in sample["shipBox"].split("..")]
        ship, = [key for key, cells in damage.items() if cells and all(
            all(a <= c < b for a, c, b in zip(lo, map(int, cell.split(",")), hi)) for cell in cells)]
        pairs[ship] = backend
        requests.append(f"{ship}:{sample['shipBox']}")
    if len(pairs) != 2 or set(pairs) != set(damage):
        raise ValueError("expected both damaged hulls")
    records = read_world(world, requests)
    results = []
    for ship, backend in pairs.items():
        before, after = (checkpoints[key][backend] for key in ("DAMAGED", "REJOINED"))
        matches = re.findall(rf"SHIPCOLS-SERVER t=(\d+) ship={backend} .*?digest=([a-f0-9]+)", absent)
        tick, prior = matches[-1]
        result = explain(records[ship], damage[ship], before, after, prior)
        results.append(dict(result, ship=ship, backend=backend, lastAbsentTick=int(tick)))
    return dict(trace=filename, originalErrors=census["errors"], ships=results)


if __name__ == "__main__":
    print(json.dumps(replay(Path(sys.argv[1]), Path(sys.argv[2])), indent=2))
