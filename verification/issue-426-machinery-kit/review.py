#!/usr/bin/env python3
"""Open the Issue #426 machinery gallery for an owner-controlled client review."""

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
    world_name = f"machinery-kit-review-{suffix}"
    env = dict(os.environ)
    java_options = [env.get("JAVA_TOOL_OPTIONS", ""), "-Dvoidcraft.kit.reviewWorld=true",
                    "-Dvoidcraft.devCommands=true", f"-Dvoidcraft.kit.reviewWorldName={world_name}"]
    env["JAVA_TOOL_OPTIONS"] = " ".join(option for option in java_options if option)
    output = args.output or ROOT / "build/reports/issue-426-machinery-kit/review"

    try:
        capture = run_capture(
            tree=ROOT,
            harness=Path(__file__).with_name("MachineryKitCapture.java.txt"),
            output=output,
            package_name="dev.voidcraft.adapter.fabric.client.machinerykit",
            class_name="MachineryKitCapture",
            timeout=args.ready_timeout,
            display="host",
            expected_renderer=args.expect_renderer,
            marker_tag="MACHINERYKIT",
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
