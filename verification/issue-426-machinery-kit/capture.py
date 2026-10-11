#!/usr/bin/env python3
"""Capture Issue #426's complete real-client matrix with independent required shot names."""

import argparse
import json
import os
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))

from scripts.client_evidence import EvidenceError, run_capture


FAMILIES = (
    "beam-mount", "phaser-array", "spinal-mount", "spinal-mount-capital", "launcher-mount",
    "launcher-magazine", "point-defense", "maneuvering-thruster", "main-engine", "lift-engine",
    "power-generator", "power-consumer", "power-breaker", "power-conduit", "power-storage",
    "reactor-core", "shield-emitter", "search-array", "survey-array", "jammer-array", "decoy-launcher",
)


def required_shots(profile):
    if profile == "cosco":
        return ("08-cosco-count-overview", "09-cosco-close-machinery", "10-cosco-whole-ship")
    kit = json.loads((ROOT / "art/machinery-kit/kit.json").read_text(encoding="utf-8"))
    ids = [asset["id"] for asset in kit["assets"] if not asset["source_only"]]
    if len(ids) != 51 or len(set(ids)) != 51:
        raise EvidenceError("The capture contract requires 51 distinct registered machinery IDs")
    directional = []
    for name in ids:
        manifest = json.loads((ROOT / "art/blockbench" / name / "asset.json").read_text(encoding="utf-8"))
        if "facings" in manifest:
            directional.append(name)
    return (
        "01-powered-endeavour",
        *(f"02-gallery-row-{row:02d}" for row in range(9)),
        *(f"03-item-world-{name}" for name in ids),
        *(f"04-six-facings-{name}" for name in directional),
        *(f"{prefix}-{family}-{condition}" for family in FAMILIES
          for prefix, condition in (("05", "active"), ("06", "offline"), ("07", "damaged"))),
        "154-live-placed-nozzle-burn",
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--profile", choices=("endeavour", "cosco"), default="endeavour")
    parser.add_argument("--expect-renderer", required=True)
    parser.add_argument("--timeout", type=float, default=1800)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    env = dict(os.environ)
    options = [env.get("JAVA_TOOL_OPTIONS", ""), "-Dvoidcraft.devCommands=true",
               "-Dvoidcraft.bridgeDiagnostics=true"]
    options.append(f"-Dvoidcraft.kit.coscoCountOnly={str(args.profile == 'cosco').lower()}")
    env["JAVA_TOOL_OPTIONS"] = " ".join(option for option in options if option)
    world = "machinery-kit-capture" + ("-cosco" if args.profile == "cosco" else "")
    output = args.output or ROOT / "build/reports/issue-426-machinery-kit" / args.profile
    try:
        capture = run_capture(
            tree=ROOT, harness=Path(__file__).with_name("MachineryKitCapture.java.txt"), output=output,
            package_name="dev.voidcraft.adapter.fabric.client.machinerykit", class_name="MachineryKitCapture",
            timeout=args.timeout, display="host", expected_renderer=args.expect_renderer,
            marker_tag="MACHINERYKIT", world_name=world, expected_shots=required_shots(args.profile),
            environ=env,
        )
    except (EvidenceError, OSError) as failure:
        print(f"FAIL: {failure}", file=sys.stderr)
        return 1
    print(f"PASS: {args.profile} matrix saved to {capture}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
