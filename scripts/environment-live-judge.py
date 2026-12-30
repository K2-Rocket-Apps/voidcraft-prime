#!/usr/bin/env python3
"""Judges ``build/reports/runtime/environment-live-smoke.json`` (issue #1055) with PASS/FAIL per assertion.

Every number comes from the server's own ``inspect environment`` and ``inspect shield`` lines the smoke recorded.
Exit 0 only when every case that ran passes every assertion and the run recorded no error.
"""

from __future__ import annotations

import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
RESULTS = ROOT / "build" / "reports" / "runtime" / "environment-live-smoke.json"
FACE = re.compile(r"(FORWARD|AFT|PORT|STARBOARD|DORSAL|VENTRAL):(\d+)/s:shield(\d+):field(\d+):hull(\d+)")
SHIELD = re.compile(r"(FORWARD|AFT|PORT|STARBOARD|DORSAL|VENTRAL):charge=([0-9.]+)/([0-9.]+)"
                    r":enabled=(\w+):collapsed=(\w+)")

failures = 0


def check(name: str, ok: bool, detail: str = ""):
    global failures
    print(("PASS " if ok else "FAIL ") + name + (f"  [{detail}]" if detail else ""))
    if not ok:
        failures += 1


def number(line: str, key: str, default: float = float("nan")) -> float:
    found = re.search(re.escape(key) + r"=(-?[0-9.]+)", line)
    return float(found[1]) if found else default


def faces(line: str) -> dict:
    return {m[1]: {"rate": int(m[2]), "shield": int(m[3]), "field": int(m[4]), "hull": int(m[5])}
            for m in FACE.finditer(line)}


def heaviest(line: str) -> str | None:
    found = faces(line)
    return max(found, key=lambda face: found[face]["rate"]) if found else None


def collapsed(reading: dict, face: str) -> bool:
    for line in reading.get("shield", []):
        for m in SHIELD.finditer(line):
            if m[1] == face and m[5] == "true":
                return True
    return False


def last(case: dict) -> str:
    readings = case.get("readings", [])
    return readings[-1]["environment"] if readings else ""


def lit_share(line: str, key: str) -> int:
    found = faces(line)
    face = heaviest(line)
    return found[face][key] if face else -1


def main() -> int:
    if not RESULTS.exists():
        print(f"FAIL no results at {RESULTS}")
        return 1
    results = json.loads(RESULTS.read_text(encoding="utf-8"))
    print(f"# environment live judge  {results.get('meta', {})}")
    check("the run recorded no error", "error" not in results, results.get("error", ""))

    if "earth" in results:
        line = last(results["earth"])
        check("earth: her faces were surveyed", "surveyed=gen" in line, line)
        check("earth: the lit shield face takes it all", lit_share(line, "shield") >= 990, line)
        check("earth: nothing is struck or scorched", number(line, "scorched") == 0, line)
    if "mercury" in results:
        line = last(results["mercury"])
        check("mercury: a lit face carries the load",
              heaviest(line) is not None, line)
        check("mercury: her standard emitters hold the lit face", lit_share(line, "shield") >= 900, line)
        check("mercury: her hull stays under the warning line", number(line, "hull") < 75.0, line)
        check("mercury: nothing is scorched", number(line, "scorched") == 0, line)
    if "light" in results:
        case = results["light"]
        line = last(case)
        face = heaviest(line)
        fell = any(collapsed(r, face) for r in case["readings"]) if face else False
        check("light: emitters were swapped", case["setup"].get("swapped", 0) > 0, str(case["setup"]))
        check("light: the lit face falls with light emitters", fell or lit_share(line, "shield") < 900, line)
        if "mercury" in results:
            check("light: she runs hotter than with standard emitters",
                  number(line, "hull") > number(last(results["mercury"]), "hull"), line)
    if "capital" in results:
        case = results["capital"]
        line = last(case)
        face = heaviest(line)
        check("capital: the lit face holds with capital emitters", lit_share(line, "shield") >= 990, line)
        check("capital: it never collapsed", not any(collapsed(r, face) for r in case["readings"]), face or "")
    if "deep" in results:
        case = results["deep"]
        line = last(case)
        face = heaviest(line)
        check("deep: the lit face collapses at 200 km", any(collapsed(r, face) for r in case["readings"]), line)
        check("deep: strikes went through the damage pipeline", number(line, "strikes") > 0, line)
        check("deep: the lit plating is scorched", number(line, "scorched") > 0, line)
    if "polarized" in results:
        readings = results["polarized"]["readings"]
        took = max((lit_share(r["environment"], "field") for r in readings), default=-1)
        check("polarized: the hull field takes part of the load", took > 0, readings[-1]["environment"]
              if readings else "")
    if "rotation" in results:
        before = heaviest(results["rotation"]["before"][-1]["environment"]) if results["rotation"]["before"] else None
        after = heaviest(results["rotation"]["after"][-1]["environment"]) if results["rotation"]["after"] else None
        check("rotation: the load moves to another face when she turns", before is not None and after is not None
              and before != after, f"{before} -> {after}")
    if "cooling" in results:
        case = results["cooling"]
        check("cooling: her reactors were scrammed", len(case["setup"].get("scrammed", [])) > 0, str(case["setup"]))
        if "deep" in results:
            check("cooling: with her loops down the interior runs hotter",
                  number(last(case), "interior") > number(last(results["deep"]), "interior") + 5.0,
                  f"{number(last(case), 'interior')} vs {number(last(results['deep']), 'interior')}")
    if "size" in results:
        small = sum(f["rate"] for f in faces(results["size"]["small"]["environment"]).values())
        large = sum(f["rate"] for f in faces(results["size"]["large"]["environment"]).values())
        check("size: the larger hull takes more energy each second", large > small > 0, f"{small} vs {large}")
    if "armour" in results:
        for name in ("endeavour", "strake"):
            line = results["armour"][name]["environment"]
            check(f"armour: {name} was struck at 100 km", number(line, "strikes") > 0, line)
    print(f"{'PASS' if failures == 0 else 'FAIL'}: {failures} failure(s)")
    return 0 if failures == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
