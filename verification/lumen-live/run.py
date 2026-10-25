#!/usr/bin/env python3
"""Run the LumenTour real-client harness (ADR-0141) and keep its evidence.

Works on Windows on the host display and on Linux under Xvfb, through scripts/client_evidence.py, which stages the
harness into the client source tree, backs up and restores run/options.txt, run/screenshots and the tour's world,
launches ./gradlew runClient, and waits for LUMENTOUR DONE or LUMENTOUR FAILED.

    python verification/lumen-live/run.py [--ai] [--timeout 1800] [--output build/reports/lumen-live]

--ai runs LumenAiTour instead: the player's local model (Gemma 4 E4B on the recommended backend) given plain-word
orders on the Endeavour, judged by the server's own inspect output.
"""

from __future__ import annotations

import argparse
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

import client_evidence  # noqa: E402  (a sibling script, not a package)

SHOTS = ("07-computer-station-endeavour", "13-helm-taken-back")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--timeout", type=float, default=1800)
    parser.add_argument("--output", type=Path, default=ROOT / "build/reports/lumen-live")
    parser.add_argument("--display", choices=("host", "xvfb"))
    parser.add_argument("--ai", action="store_true", help="run the real-model tour (LumenAiTour)")
    args = parser.parse_args(argv)
    environ = dict(os.environ)
    # The tour spawns ships and reads the server's own inspections: both are developer commands.
    options = environ.get("JAVA_TOOL_OPTIONS", "")
    environ["JAVA_TOOL_OPTIONS"] = (options + " -Dvoidcraft.devCommands=true").strip()
    try:
        capture = client_evidence.run_capture(
            tree=ROOT,
            harness=ROOT / ("verification/lumen-live/LumenAiTour.java.txt" if args.ai
                            else "verification/lumen-live/LumenTour.java.txt"),
            output=args.output,
            package_name="dev.voidcraft.adapter.fabric.client.computer",
            class_name="LumenAiTour" if args.ai else "LumenTour",
            timeout=args.timeout,
            display=args.display,
            environ=environ,
            marker_tag="LUMENAI" if args.ai else "LUMENTOUR",
            world_name="lumen-ai-tour" if args.ai else "lumen-tour",
            expected_shots=("ai-bridge-following",) if args.ai else SHOTS,
        )
    except (client_evidence.EvidenceError, OSError) as failed:
        print(f"FAIL: {failed}", file=sys.stderr)
        return 1
    print(f"PASS: Lumen live evidence saved to {capture}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
