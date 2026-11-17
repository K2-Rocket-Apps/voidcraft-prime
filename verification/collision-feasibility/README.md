# Collision feasibility evidence (Issue #644, A1)

The raw evidence behind [ADR-0165](../../docs/decisions/0165-engine-contact-feasibility.md): what the pinned Valkyrien
Skies stack reports about contacts, and what it does to bodies that collide, measured on the A6 collision range
([`docs/collision-range.md`](../../docs/collision-range.md)) on a real dedicated server.

## Reproduce

Run nothing else under Gradle meanwhile (the range owns the build outputs). Java 17.

```
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh a1-ground a1-slide a1-wall a1-thin a1-overworld-wall a1-ships \
    a1-ship-speed a1-ship-speed-waited a1-blocks a1-unloaded a1-endeavour a1-strake a1-speed-limit
COLLISION_BACKEND=KRUNCH_JOLT  COLLISION_REPEATS=1 scripts/collision-range-smoke.sh <the same cases>
COLLISION_BACKEND=KRUNCH_PHYSX COLLISION_REPEATS=1 scripts/collision-range-smoke.sh <the same cases>
COLLISION_WORLD_RESIDENCY=false COLLISION_REPEATS=1 scripts/collision-range-smoke.sh a1-unloaded
python3 scripts/collision-feasibility-analyze.py build/reports/runtime/collision-range/feasibility-<tag>.json
```

Each run writes `feasibility-<tag>.json` (the recordings it made, in order, rewritten after each one),
`environment-<tag>.json` (commit, Java, host, the engine's server config including `physicsBackend`) and
`server-<tag>.log` beside its `range-*.jsonl` recordings.

To print every number the ADR quotes from what is committed here:

```
for m in verification/collision-feasibility/recordings/*/feasibility-*.json; do
    python3 scripts/collision-feasibility-analyze.py "$m"; done
python3 scripts/collision-feasibility-analyze.py --compare <manifest-a> <manifest-b>
python3 scripts/collision-feasibility-analyze.py --census verification/collision-feasibility/recordings/*/feasibility-*.json
```

The analyzer exits non-zero if any recording is incomplete or lost telemetry.

The analyzer reads the gzipped recordings in place. `analysis.txt`, `census.txt` and `compare.txt` are its output over every run
below, committed so a reader can check a number without running anything.

## What is here

| Path | What |
|---|---|
| `api/` | The pinned jars' SHA-256 (`jars.txt`), the public contact API as shipped (`CollisionEvent.kt.txt`, `ContactPoint.kt.txt`, `VsCoreApi-collision-events.kt.txt`, `VsBeta.kt.txt`, `PhysTickOnly.kt.txt`, `PhysLevel-collision-filter.kt.txt`), the implementation's shapes (`impl-shapes.javap.txt`) and its dispatch in bytecode (`dispatch.javap.txt`), and the engine settings every run used (`backend-config.txt`) |
| `recordings/<run>/` | One server boot each: its manifest, environment, server log (gzipped) and every recording (`range-*.jsonl.gz`, schema 3) |
| `analysis.txt` | `collision-feasibility-analyze.py` over every run |
| `census.txt` | `--census` over every run: recordings, engine events, points, separations, lost telemetry, recorder cost |
| `compare.txt` | `--compare` between boots that ran the same cases |

## The runs

Fifteen dedicated-server boots on 2026-11-17, on commit `92c32e92` (runs 1 to 12) or `5f937276` (13 to 15) plus this change's working tree (each run's
`environment-*.json` names its commit, Java, host and engine config). In order:

| Run | Backend | Cases | Recordings | Notes |
|---|---|---|---|---|
| `01-classic-trial-walls` | Classic | `a1-overworld-wall` | 4 | First trial of the recorder; compared with run 04 |
| `02-classic-trial-ships` | Classic | `a1-ships` | 5 | Its rest-touch case ran at 1 m/s and never touched (fixed to 2 m/s from run 04) |
| `03-jolt-trial` | Jolt | `a1-ships`, `a1-overworld-wall` | 9 | The first engine contact events seen |
| `04-classic-first-boot` | Classic | ground, slide, walls, thin walls, overworld wall, ships, ship speeds, blocks, unloaded, Endeavour (rest only) | 32 | The support loss of ADR-0165 F10 is its first and third recordings. Its manifest was rebuilt from the driver's own lines after the Endeavour case stopped at an aim point outside the range's bound; its "unloaded" pair ran with residency on, and the second force-loaded an area off the flight path |
| `05-classic-hulls-and-ground` | Classic | Endeavour, Strake (unpowered), ground twice | 16 | |
| `06-classic-residency-off` | Classic | `a1-unloaded` with `COLLISION_WORLD_RESIDENCY=false` | 2 | The mid-air freeze of F12 |
| `07-classic-ground-first-and-powered` | Classic | ground first after boot, Endeavour and Strake including powered | 15 | |
| `08-jolt-full` | Jolt | every case but the speed probe | 43 | |
| `09-physx` | PhysX | ground, walls, thin walls, overworld wall, ships, ship speeds, Strake | 32 | The PhysX support loss of F10 is its first and third recordings |
| `10-classic-speed-limit`, `11-jolt-speed-limit`, `12-physx-speed-limit` | each | `a1-speed-limit` | 8 each | The load freeze and Jolt's speed cap of F9 |
| `13-classic-ship-speed-waited-and-hulls` | Classic | `a1-ship-speed-waited`, Endeavour, Strake | 16 | After the independent review: struck hulls past the load freeze, and dives aimed from where each hull is (30.3°) |
| `14-jolt-ship-speed-waited`, `15-physx-ship-speed-waited` | each | `a1-ship-speed-waited` | 4 each | The same struck-hull cells on the other backends |

## Case definitions

All range plates are 7×7×1 `hull_plate` (49,000 kg) assembled by the range; terrain fixtures are the range's 33-wide
stone pad, 3-block `wall` and 1-block `thin` wall (`CollisionFixtures`). A `ram` sets the hull's velocity toward a
point with `/vs teleport` (orientation normalised to world axes) and then only observes.

| Case | What it does |
|---|---|
| `a1-ground` | Overworld: a plate dropped 10 m onto the stone pad, left resting 1,200 ticks, dropped again from 30 m |
| `a1-slide` | Overworld: a plate settled on the pad, then sent sliding along it at 8 m/s |
| `a1-wall` | Space: a plate into the 3-block wall at 5, 10, 30, 100, 300 and 1,000 m/s |
| `a1-thin` | Space: into the 1-block wall at 30, 100, 300 and 1,000 m/s |
| `a1-overworld-wall` | The same short run-up into the 3-block wall at 10 and 30 m/s, in the overworld and in space |
| `a1-ships` | Space, two plates: head-on (both at 10 m/s), a 10 m/s ram with 2 rad/s spin, a 45° graze, a near miss 1 m apart, a 2 m/s touch left in contact |
| `a1-ship-speed` | Space: a plate into a stationary plate at 30, 100, 300 and 1,000 m/s, launched as soon as both are active. Above 30 m/s the struck plate was still inside the engine's load freeze and was held (ADR-0165 F9); quote `a1-ship-speed-waited` instead |
| `a1-ship-speed-waited` | The same, 6 s after both hulls are active, so the struck plate is free |
| `a1-blocks` | Space: a plate flying at 10 m/s loses 14 of its 49 blocks to a vanilla `fill` in its shipyard |
| `a1-unloaded` | Overworld, 3,000 m from any player: a plate flown at 30 m/s down onto terrain, with and without a vanilla `forceload` of the landing area (with `COLLISION_WORLD_RESIDENCY=false`, nothing else holds it) |
| `a1-endeavour`, `a1-strake` | The spawned hull resting, two dives into the superflat ground and two near-level runs along it at 10 and 30 m/s, each aimed from where she is (`collide where`: 30.3°; runs 05, 07, 08 and 09 aimed from the spawn site, so their dive angles varied from 26.7° to 85.7°), then **powered**: Voidcraft's Helm flies her up, down into the ground, holds Down, stops, drives forward and stops |
| `a1-speed-limit` | Space, nothing to hit: launches at 10, 400, 500, 600, 800 and 1,000 m/s, 6 s after the hull is active (past the engine's 5 s load freeze) and at once |

## What this evidence does not show

- No player was aboard any hull; #513 (crew left behind) is not exercised.
- The Tempest and the Cosco were not run: their extents exceed the range's 1,000,000-cell census.
- One run per backend for most cells. Repeated across boots, 12 of 35 cases were identical. The rest differed, mostly
  in the third decimal, but a 30 m drop's restitution went from 0.111 to 0.089, the Endeavour's 30 m/s run along the
  ground peaked at 0.682 and 0.949 m/s upward, and the first Classic boot's 10 m drop fell through the pad where every
  later one rested (`compare.txt`, ADR-0165 F10 and F12).
- Timings are this container's (4 cores, Xeon @ 2.10 GHz), not the R710's.
- The engine's own contact events were recorded raw; nothing here turns them into a witness or damage.
