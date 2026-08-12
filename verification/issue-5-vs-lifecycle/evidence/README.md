# Issue #5 committed runtime evidence

Each directory here is one run of
[`scripts/run-vs-lifecycle-smoke.sh`](../scripts/run-vs-lifecycle-smoke.sh).
`matrix.txt` lists every cell that was attempted and how it ended.

The root build re-judges everything in this directory on every build:

```bash
./gradlew checkLifecycleEvidence
```

## What a run directory contains

| File | What it is |
|---|---|
| `run-environment.txt` | matrix, requested backend, profile, host, JDK, CPU, and the run's ship id, mass, and force |
| `evidence-server.jsonl` | the dedicated-server probe's observations, one JSON object per line |
| `evidence-clientA.jsonl`, `evidence-clientB.jsonl` | the same from each client process, including across a reconnect |
| `log-signatures.txt` | the native-loader, physics-thread, mod-resolution, and failure lines extracted from the logs |
| `server-minecraft.log.gz`, `client-*-minecraft.log.gz` | the game's own log lines, with the Gradle noise removed |
| `driver.log` | what the scenario driver did, and when |

Every JSONL record carries `seq`, `epochMs`, `source`, `event`, and `thread`.
The thread is part of the envelope rather than an optional extra because half of
what this harness exists to show is which thread observed what.

**Connectivity events are sampled, not logged in full.** Assembling the fixture
emits several hundred of them in about two seconds, so the probe records the
first twenty-five of each kind per phase and counts the rest. The true totals are
on every `mark` record as `splitEventsTotal` and `mergeEventsTotal`, with
`splitEventsSincePreviousMark` and `mergeEventsSincePreviousMark` for the phase
just ended — those counters, not the individual `vs-split-event` records, are
what the checker reads.

## `unsupported/`

Cells that did not complete, and the negative native and backend experiments.
This directory is deliberately outside the set the checker judges: a run that did
not finish must not be presented as a run that passed. What it found is written
up in
[ADR-0005](../../../docs/decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md).

## Reading the evidence by hand

```bash
# The lifecycle of the fixture ship, phase by phase.
python3 - <<'PY'
import json
for line in open("conservative-krunch-classic-full/evidence-server.jsonl", encoding="utf-8"):
    record = json.loads(line)
    if record["event"] == "ship-world" and record["label"] != "watch":
        ships = record.get("ships") or []
        ship = ships[0] if ships else None
        print(record["label"], record["allShipCount"], record["loadedShipCount"],
              None if ship is None else round(ship["positionInWorld"][1], 2))
PY

# Which thread applied force, and which thread wrote the evidence.
grep -o '"physicsThread":"[^"]*"' conservative-krunch-classic-full/evidence-server.jsonl | sort -u
```
