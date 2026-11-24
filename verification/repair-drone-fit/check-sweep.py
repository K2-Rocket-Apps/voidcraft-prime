"""Sample occupied Blockbench meshes inside the preset hull dumps written by the Stage 1 Census tool."""

import json
import sys
from pathlib import Path

from capture import attach, evidence, js

source = Path(sys.argv[1])
results = {}
for ship, grade, ships in [
    ("endeavour", "standard", ["endeavour", "endeavour2", "endeavour3"]),
    ("endeavour", "light", ["endeavour", "endeavour2", "endeavour3"]),
    ("endeavour", "capital", ["endeavour2"]),
    ("strake", "standard", ["strake"]),
    ("strake", "light", ["strake"]),
    ("bastion", "capital", ["bastion"]),
    ("bastion", "standard", ["bastion"]),
    ("bastion", "light", ["bastion"]),
]:
    hulls = {}
    for name in ships:
        cells = {}
        for line in (source / (name + ".tsv")).read_text().splitlines():
            x, y, z, block, facing = line.split("\t")
            cells[int(x), int(y), int(z)] = block
        controllers = sorted(
            cell
            for cell, block in cells.items()
            if block == "voidcraft:drone_bay_controller"
        )
        assert len(controllers) == {"endeavour": 1, "strake": 2, "bastion": 6}[ship]
        for index, (ox, oy, oz) in enumerate(controllers):
            local = []
            for (x, y, z), block in cells.items():
                if abs(x - ox) > 6 or abs(z - oz) > 6 or not oy <= y <= oy + 16:
                    continue
                dx, dz = x - ox, z - oz
                edge = 2 if ship == "bastion" else 1
                # The active leaf geometry is sampled separately; keep neighbouring, closed bay cells solid.
                if (
                    block == "voidcraft:drone_bay_leaf"
                    and -1 <= dx <= edge
                    and -1 <= dz <= edge
                ):
                    continue
                if ship == "bastion":
                    dx -= 1
                    dz -= 1
                elif ship == "strake" and ox < 0:
                    dx = -dx
                    dz = -dz
                local.append(f"{dx},{y - oy},{dz}")
            hulls[f"{name} {index + 1}"] = local
    attach(ship, grade)
    [(mode, duration)] = js(
        (evidence / "capture-viewport.js").read_text(), ship=ship, grade=grade
    )
    results[ship + " " + grade] = js(
        (evidence / "check-sweep.js").read_text(),
        hulls=hulls,
        duration=duration,
        gridOffset=0 if ship == "bastion" else 8,
    )
    print(
        ship,
        grade,
        [
            (k, len(v))
            for k, v in results[ship + " " + grade]["hullIntersections"].items()
        ],
        flush=True,
    )
path = evidence / "blockbench-sweep.json"
path.write_text(json.dumps(results, indent=2) + "\n")


def failed(report):
    return (
        any(report["hullIntersections"].values())
        or report["droneMechanismIntersections"]
        or report.get("adjacentIrisGapUnits", 1) <= 0
        or min(report["clampContact"].values()) < -0.03
    )


if any(failed(report) for report in results.values()):
    sys.exit("Occupied sweep or clamp contact failed")
