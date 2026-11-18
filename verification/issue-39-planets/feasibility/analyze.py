"""Recompute research measurements from archived log excerpts; not an acceptance gate."""
import hashlib
import json
from pathlib import Path
import re

BASE = Path(__file__).resolve().parent
ROOT = BASE.parents[2]
measurements = json.loads((BASE / "measurements.json").read_text(encoding="utf-8"))

for run in measurements["runs"]:
    text = (BASE / (run["variant"] + ".txt")).read_text(encoding="utf-8")
    commands = [int(value) for value in re.findall(r"durationMicros=(\d+)", text)]
    if commands != run["command_microseconds"]:
        raise SystemExit(f"FAIL {run['variant']}: command durations disagree")
    errors = text.count("Received ship create packet for already loaded ship")
    if errors != run["duplicate_create_log_occurrences"]:
        raise SystemExit(f"FAIL {run['variant']}: protocol diagnostic count disagrees")
    intervals = []
    for stage, direction in [(3, "outbound"), (5, "return")]:
        entries = re.findall(rf"PROBE client stage={stage} state=(\S+) nano=(\d+)", text)
        loading = [int(at) for state, at in entries if state.endswith("/ReceivingLevelScreen")]
        game = [int(at) for state, at in entries if state.endswith("/game")]
        if len(loading) != 1 or len(game) != 1 or game[0] <= loading[0]:
            raise SystemExit(f"FAIL {run['variant']}: incomplete {direction} screen interval")
        elapsed = (game[0] - loading[0]) / 1_000_000
        if abs(elapsed - run["observed_loading_screen_ms"][direction]) > 0.000001:
            raise SystemExit(f"FAIL {run['variant']}: {direction} screen duration disagrees")
        intervals.append(elapsed)
    raw = ROOT / "build/issue39-probe" / run["run"] / "client.log"
    provenance = "full raw log unavailable; archived excerpt checked"
    if raw.exists():
        raw_bytes = raw.read_bytes()
        if hashlib.sha256(raw_bytes).hexdigest() != run["log_sha256"]:
            raise SystemExit(f"FAIL {run['variant']}: full raw log hash disagrees")
        lines = raw_bytes.decode("utf-8", errors="replace").splitlines()
        for entry in text.splitlines():
            number, value = entry.split(": ", 1)
            if lines[int(number) - 1] != value:
                raise SystemExit(f"FAIL {run['variant']}: excerpt differs from raw log")
        provenance = "full raw log hash and excerpt checked"
    print(f"{run['variant']}: command ms={commands[0] / 1000:.3f}/{commands[1] / 1000:.3f}; "
          f"loading-screen ms={intervals[0]:.3f}/{intervals[1]:.3f}; diagnostics={errors}")
    print(f"  {provenance}")

print("CONSISTENT research measurements. This does not establish Issue #39 acceptance.")
