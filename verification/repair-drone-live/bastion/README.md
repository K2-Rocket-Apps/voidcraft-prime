# Repair flight and recovery qualification

The server witness observes the production drone system. `exercise.py` runs against an
already running **disposable** dedicated-server world and its console FIFO. It never
manufactures repair results or substitutes a navigation implementation.

## Build and run

The CI dedicated-server job runs `python3 scripts/repair-drone-smoke.py`. This creates
an isolated development server and a fresh world, installs the observer, spawns the six-drone
Bastion, and requires automatic deployment, actual hull restoration, correct material consumption,
and physical redocking. It also encodes and decodes the live ship's full Damage Control projection
through the production projector and codec while the bays operate. Small JSON/CSV/log evidence is
retained under `build/reports/runtime/repair-drone-smoke/`; the generated world is not uploaded.
This headless check is not a rendered console-click, LAN, or moving-carrier acceptance claim.

Build the witness against the actual Loom development classpath with `prepare.py` and
install it before starting the disposable server. The existing witness launch layout
uses the world `bastion-live`, a `server.log` and `console` FIFO in the run directory's
parent. Nothing else may use the same Gradle outputs while live verification runs.

```sh
python3 verification/repair-drone-live/bastion/prepare.py server RUN/mods CLASSPATH_FILE
python3 verification/repair-drone-live/bastion/exercise.py RUN --spawn
```

Use `--ship ID` for an already commissioned carrier. The default workload requires all
six Bastion drones outside simultaneously. `--units` sets the exact initial and final
roster size; `--peak-away` sets how many must be outside simultaneously for that case.
For the one-drone Endeavours use `--units 1 --peak-away 1`; for Strake use
`--units 2 --peak-away 2` when exercising both bays.

Each invocation atomically writes `drone-witness.properties` with a new run UUID, one
ship identity and the tested cells. Other ships, previous runs and unscoped old witness
files cannot satisfy the result. Rebuild older witnesses before using this version.

## Whole-hull cases

`--targets PATH` accepts a JSON array. Every target declares a unique `label`, an
`offset` of three integer block coordinates relative to **bay 1's physical dock cell**,
the exact hull block/material ID, its consumed `repairMaterial` and repair recipe `count`. The
consumed ID defaults to the hull ID only when `repairMaterial` is omitted. Positions are sampled
through the real carrier frame; the initial block must match the declared material.
Targets must come from the commissioned hull's census, not estimated world positions.

For example, one of the existing Bastion dorsal panels is:

```json
[{"label":"dorsal-port-aft","offset":[8,9,-1],"material":"voidcraft:ablative_plate",
  "repairMaterial":"voidcraft:hull_plating","count":1}]
```

For each of the five presets, run separate cases on the bow, stern, both flanks,
underside, and a reachable cell behind an actual superstructure obstruction. Include
damage far from its bay and simultaneous work using all installed drones. Keep the
stationary, moving/rotating, and two-client observations distinct. The original six
nearby dorsal cells alone do not qualify navigation across a whole hull.

This harness injects production damage at the sampled world positions. If a carrier
moves before the command reaches the server and the chosen cell is missed, the case
fails for missing observed damage. It does not silently treat another repaired cell
as the intended target. A moving case should damage the declared targets before
applying the test movement, then keep that movement through flight and recovery.

## Evidence required for success

- A fresh baseline of 160 consecutive simulation observations and the complete intact target set.
- The same exact commissioned drone roster throughout, with the required simultaneous
  deployment count, no destroyed drone and no adrift/retrieval state.
  Missing simulation ticks invalidate the run because they could conceal an unsafe state.
- Each declared ship-local cell observed as air after the damage command, followed by
  the correct restored material at the same cell.
- A matching authoritative task/action receipt for each cell, with exactly the declared
  material and quantity removed from its real repair escrow. The witness compares
  escrow immediately before and after `RepairDroneSystem.consume`; a stale action that
  leaves escrow intact produces no receipt. Global repair counts cannot replace this.
- Twenty healthy observations in `DOCKED_IDLE`, `DOCKED_CHARGING` or `SERVICING`, with
  each body within 0.00001 blocks of its own authoritative physical dock position.
  `POWERING_UP`, `PREFLIGHT` and `CLAMPED` never count as completed recovery. The witness
  records every drone-to-bay mapping and flags a settled body off its cradle; either a
  changed mapping or a pose mismatch fails the run. A fresh console receipt then
  independently checks every final pose against the initial dock sites, with positive
  health/battery and no task or fault.
- Completion before the deadline. Six repairs with drones still outside is a failure.

`exercise.json` records PASS or FAIL and any error. Raw `fleet-ticks.csv`, `panels.csv`
and `repair-consumption.csv` remain beside it for inspection. All cross-stream joins
use **simulation ticks**; the panel witness records server ticks separately so slow
motion cannot silently mix the two clocks. Preserve the exact tested build/commit,
world and client evidence with a live result. Script compilation or unit tests do not
constitute a live result.

## Gate regressions

```sh
python3 -m unittest discover -s verification/repair-drone-live/bastion -p 'test_*.py' -v
```

These deterministic fixtures exercise the judge, including timeout after all repair
counters succeeded, destruction mistaken for recovery, missing or stale data, wrong
ship/roster/target/material, duplicate consumption and incomplete final docking. They
are explicitly synthetic test inputs and are not gameplay or performance evidence.
