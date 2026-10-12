#!/usr/bin/env python3
"""Open the Issue #427 screens-only powered Endeavour for owner-controlled play."""

import argparse
import os
from pathlib import Path
import sys
import time
import uuid

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))

from scripts.client_evidence import EvidenceError, run_capture


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--expect-renderer", required=True)
    parser.add_argument("--ready-timeout", type=float, default=1800)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()

    suffix = f"{time.strftime('%Y%m%dT%H%M%SZ', time.gmtime())}-{uuid.uuid4().hex[:8]}"
    world_name = f"bridge-kit-review-{suffix}"
    env = dict(os.environ)
    java_options = [env.get("JAVA_TOOL_OPTIONS", ""), "-Dvoidcraft.bridgeKit.reviewWorld=true",
                    "-Dvoidcraft.devCommands=true", f"-Dvoidcraft.bridgeKit.reviewWorldName={world_name}"]
    env["JAVA_TOOL_OPTIONS"] = " ".join(option for option in java_options if option)
    output = args.output or ROOT / "build/reports/bridge-screens-only/review"

    try:
        capture = run_capture(
            tree=ROOT,
            harness=Path(__file__).with_name("BridgeScreensCapture.java.txt"),
            output=output,
            package_name="dev.voidcraft.adapter.fabric.client.bridgekit",
            class_name="BridgeScreensCapture",
            timeout=args.ready_timeout,
            display="host",
            expected_renderer=args.expect_renderer,
            marker_tag="BRIDGESCREENS",
            world_name=world_name,
            interactive=True,
            interactive_ready_prefix=f"REVIEW_READY world={world_name} ",
            environ=env,
        )
    except (EvidenceError, OSError) as failure:
        print(f"FAIL: {failure}", file=sys.stderr)
        return 1
    print(f"PASS: client closed; review world retained at run/saves/{world_name}")
    print(f"Evidence and any owner screenshots saved to {capture}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
