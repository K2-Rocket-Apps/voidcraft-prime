"""Compare both complete client hulls against the server before and after a crash, then after a reconnect."""
import json
import pathlib
import re
import runpy
import sys

census = runpy.run_path("scripts/multiplayer-ship-columns-judge.py")
root = pathlib.Path(sys.argv[1])
markers = ("INTACT", "DAMAGED", "REJOINED")
result = {}
errors = []
for name in ("server", "client-a", "client-b"):
    seen = {}
    active = {}
    source = "SERVER" if name == "server" else "CLIENT"
    checks = result[name] = {}
    for line in census["read"](root / (name + ".log")):
        if line.startswith("CLIENT-START "):
            active.clear()
            seen.clear()
        match = census[source].search(line)
        if match and census["CENSUS"].search(match.group(1)):
            sample = census["census"](match.group(1))
            seen[sample["ship"]] = sample
        columns = census[source + "_COLUMNS"].search(line)
        if columns:
            ship = int(columns[columns.lastindex - 1])
            active[ship] = columns[columns.lastindex]
        for marker in markers:
            if line.rstrip().endswith("SHIPCOLS-" + marker) and marker not in checks:
                checks[marker] = {k: dict(v, columns=active.get(k)) for k, v in seen.items()}
                seen = {}
        if re.search("Exception in server tick loop|crash report saved", line, re.I):
            errors.append(name + " crashed")
    for marker in markers:
        ships = checks.get(marker, {})
        if set(ships) != {1, 2} or any(b["hidden"] or not b.get("columns") for b in ships.values()):
            errors.append(f"{name} missing hull or columns at {marker}")
        if ships != result["server"].get(marker):
            errors.append(f"{name} differs from server at {marker}")
    if checks.get("DAMAGED") != checks.get("REJOINED"):
        errors.append(name + " changed during reconnect")
for ship in (1, 2):
    before = result["server"].get("INTACT", {}).get(ship, {}).get("blocks", 0)
    after = result["server"].get("DAMAGED", {}).get(ship, {}).get("blocks", 0)
    if after <= 0 or before - after < 10:
        errors.append(f"no substantial net hull loss on {ship}")
status = (root / "processes.txt").read_text()
if "WAIT-TIMEOUT" in status or "SERVER_STATUS=0" not in status or status.count("CLIENT_GROUP_b=") != 2:
    errors.append("server, reconnect or timing failure")
(root / "collision-sync.json").write_text(json.dumps(dict(samples=result, errors=errors), indent=2) + "\n")
print("FAIL " + ", ".join(errors) if errors else "PASS both hulls before and after collision and rejoin")
sys.exit(bool(errors))
