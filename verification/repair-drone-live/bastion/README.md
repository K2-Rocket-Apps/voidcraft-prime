# Repair flight and recovery qualification

The server witness observes the production drone system. `exercise.py` runs against an
already running **disposable** dedicated-server world and its console FIFO. It never
manufactures repair results or substitutes a navigation implementation.

## Build and run

The CI dedicated-server job runs `python3 scripts/repair-drone-smoke.py`. This creates
an isolated development server and a fresh world, installs the observer, spawns the six-drone
Bastion, and requires automatic deployment, actual hull restoration, correct material consumption,
and physical redocking. It then moves that pressurised carrier through the existing `ship space`
command, selects a fresh run UUID, samples its new world coordinates, and repeats damage and the
complete automatic repair cycle in `voidcraft:space`. This second phase requires a real launch
whose pump transfers gas on more than 600 ticks over more than 600 elapsed ticks before completing.
The observer reads actual chamber/cabin pressures and volumes before and after each bay operation;
the gate checks conserved gas at the production pump rate, the actual selected exterior target,
and pressure reaching the real door interlock threshold before the lift resumes.
It never overrides atmosphere, power, door policy, or repair decisions.

Both phases also encode and decode the live ship's full Damage Control projection through the
production projector and codec while the bays operate. Small JSON/CSV/log evidence is
retained under `build/reports/runtime/repair-drone-smoke/`; the generated world is not uploaded.
This headless check is not a rendered console-click, LAN, or moving-carrier acceptance claim.

Build the witness against the actual Loom development classpath with `prepare.py` and
install it before starting the disposable server. The existing witness launch layout
uses the world `bastion-live`, a `server.log` and `console` FIFO in the run directory's
parent. Nothing else may use the same Gradle outputs while live verification runs.

```sh
python3 verification/repair-drone-live/bastion/prepare.py server RUN/mods CLASSPATH_FILE
python3 verification/repair-drone-live/bastion/exercise.py RUN --spawn
python3 verification/repair-drone-live/bastion/exercise.py RUN --ship ID --space
```

Use `--ship ID` for an already commissioned carrier. The default workload requires all
six Bastion drones outside simultaneously. `--units` sets the exact initial and final
roster size; `--peak-away` sets how many must be outside simultaneously for that case.
For the one-drone Endeavours use `--units 1 --peak-away 1`; for Strake use
`--units 2 --peak-away 2` when exercising both bays.

Each invocation atomically writes `drone-witness.properties` with a new run UUID, one
ship identity and the tested cells. Other ships, previous runs and unscoped old witness
files cannot satisfy the result. Rebuild older witnesses before using this version.
`--space` waits for the real relocation acknowledgement before selecting the new run and baseline.
An observation at relocation completion captures the actual transformed hull bounds before temporary
arrival tickets are released. The script keeps those space chunks and a one-chunk margin loaded for
the zero-player fixture, using bounded vanilla commands; it never guesses bounds from a ship origin.
The CI launcher gives each repair-and-redock phase its own deadline (900 seconds by default), with a
30-minute limit for the complete isolated run including setup and both phases.

## Whole-hull cases

`--targets PATH` accepts a JSON array. Every target declares a unique `label`, an
`offset` of three integer block coordinates relative to **bay 1's physical dock cell**,
the exact hull block/material ID, its destroyed `damageRemnant`, consumed `repairMaterial` and recipe `count`. The
consumed ID defaults to the hull ID only when `repairMaterial` is omitted. Positions are sampled
through the real carrier frame; the initial block must match the declared material.
The damage remnant defaults to air. Ablative plating's production damage profile leaves
`voidcraft:slag`; the default targets explicitly declare it. An unrelated replacement or an unreadable
block never counts as observed damage.
Targets must come from the commissioned hull's census, not estimated world positions.

For example, one of the existing Bastion dorsal panels is:

```json
[{"label":"dorsal-port-aft","offset":[8,9,-1],"material":"voidcraft:ablative_plate",
  "damageRemnant":"voidcraft:slag","repairMaterial":"voidcraft:hull_plating","count":1}]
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
- Each declared ship-local cell observed as air or its exact declared damage remnant after the command, followed by
  the correct restored material at the same cell.
- A matching authoritative task/action receipt for each cell, with exactly the declared
  material and quantity removed from its real repair escrow. The witness compares
  escrow immediately before and after `RepairDroneSystem.consume`; a stale action that
  leaves escrow intact produces no receipt. Global repair counts cannot replace this.
- The complete repair queue empty in two consecutive full-owner Damage Control observations
  20 simulation ticks apart. Flight, target restoration and material receipts are judged through
  the latest queue tick, with fleet observations covering it and no more than 20 ticks ahead.
  All observed fleet rows still undergo the catastrophic-failure checks, including rows beyond that frontier.
  Both visible and omitted task counts must be zero. Named target repairs cannot hide collateral
  tasks waiting while the fleet charges or cools down; the harness waits for that work within the same deadline.
- Twenty healthy observations in `DOCKED_IDLE`, `DOCKED_CHARGING` or `SERVICING`, with
  each body within 0.00001 blocks of its own authoritative physical dock position.
  `POWERING_UP`, `PREFLIGHT` and `CLAMPED` never count as completed recovery. The witness
  records every drone-to-bay mapping and flags a settled body off its cradle; either a
  changed mapping or a pose mismatch fails the run. A fresh console receipt then
  independently checks every final pose against the initial dock sites, with positive
  health/battery and no task or fault.
- Completion before the deadline. Six repairs with drones still outside is a failure.
- The vacuum phase additionally joins each pump observation to the actual drone, assigned task and
  PREFLIGHT entry tick. More than 600 positive transfers must belong to one stalled pressure hold
  within the same continuing launch, starting above 50 kPa and ending within the actual door rating,
  followed by actual lift movement and successful launch completion. Successful motion or a fault-free
  step ends the hold; shorter holds separated by motion cannot be added together.
  Power/topology waits without gas movement are allowed but contribute no progress. Repeated aborted
  attempts, a progress flag without pressure change, nonconserved gas, and an Overworld run cannot
  qualify. The normal repair receipts and physical redocking checks still apply to this phase.

`exercise.json` and `exercise-space.json` retain the two phases independently, including FAIL and any
error. Raw `fleet-ticks.csv`, `panels.csv`, `repair-consumption.csv`, `bay-pump.csv`, and
`decompression-wire.csv` remain beside them for inspection. `space-arrival.csv` retains the exact
arrival bounds under a separate relocation UUID. All cross-stream joins
use **simulation ticks**; the panel witness records server ticks separately so slow
motion cannot silently mix the two clocks. Preserve the exact tested build/commit,
world and client evidence with a live result. Script compilation or unit tests do not
constitute a live result.

For failure diagnosis, `drone-navigation.csv` samples the selected fleet's existing bounded console
report every 20 simulation ticks: each drone's state, pose, battery, assignment, faults, return margin,
navigation wait, obstruction and capped route. `bay-obstructions.csv` observes the actual entity UUID
returned by the physical collision check at the same interval, records its type, position and bounds,
and identifies a fleet drone only when the production `belongsTo` check proves the association.
These observers do not move bodies, alter collision policy or change navigation decisions. On failure,
the script also captures the production read-only drone command before shutdown. The original error
is retained if that diagnostic command is unavailable; `timedOut` describes actual deadline expiry.

## Gate regressions

```sh
python3 -m unittest discover -s verification/repair-drone-live/bastion -p 'test_*.py' -v
```

These deterministic fixtures exercise the judge, including timeout after all repair
counters succeeded, destruction mistaken for recovery, missing or stale data, wrong
ship/roster/target/material, duplicate consumption and incomplete final docking. They
are explicitly synthetic test inputs and are not gameplay or performance evidence.
