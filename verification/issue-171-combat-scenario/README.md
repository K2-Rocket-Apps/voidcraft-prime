# Issue #171 — the first playable combat scenario: evidence

> **Amended by [ADR-0062](../../docs/decisions/0062-ship-handedness-port-is-plus-x.md).** Where this
> record names a side, face or flank, it uses the earlier convention that called `+X` starboard.

This is the verification record for [Issue #171](https://github.com/CrazyMan28/voidcraft-prime/issues/171).
The scenario itself — the ships, the crew, the sixteen beats and what each one means — is
[`docs/combat-scenario.md`](../../docs/combat-scenario.md). The design decisions, and the four live
defects this work fixed, are [ADR-0057](../../docs/decisions/0057-first-playable-combat-scenario-and-its-live-rig.md).

The engagement is proved twice:

- **In-process, on every `./gradlew build`.** `CascadeEngagementTest` and its authority, disclosure
  and budget siblings compose production systems in `VoidcraftBootstrap`'s phase order on the fake
  adapter and assert every beat from committed state.
- **Live, on demand.** `scripts/combat-scenario-smoke.sh` fights the same engagement on a real
  dedicated server with a real development client, records it to video, and asserts every beat it
  can observe from the server's own `inspect` output and the client's own log.

## Files

| File | What it is |
|---|---|
| [`engagement.mp4`](engagement.mp4) | The recorded live run: the Xvfb display at 12 fps, scaled to 960×540. The client is software-rendered (llvmpipe). |
| [`live-run.txt`](live-run.txt) | The assertion script's output for that run: every check, then the server tick windows and the client frame and byte figures. |
| [`CombatCrew.java.txt`](CombatCrew.java.txt) | The temporary client harness: control-file verbs, frame timing, and Netty byte counters. |
| [`CombatTickProbe.java.txt`](CombatTickProbe.java.txt) | The temporary server probe: whole-tick percentiles per `say MARKER-` window. |

Both `.java.txt` files are copied into the source tree by the smoke script for one run and restored
on exit, including on Ctrl-C. They are kept as `.txt` so no build picks them up. Neither is part of
the mod.

## Reproducing it

```sh
./gradlew build                                   # includes the in-process engagement
./gradlew test --tests 'dev.voidcraft.bootstrap.cascade.CascadeEngagement*' --offline
scripts/combat-scenario-smoke.sh                  # live; needs Xvfb and ffmpeg; about 15 minutes
r=build/reports/combat-scenario                  # re-judge the last live run's logs:
python3 scripts/combat-scenario-assert.py $r/state.txt $r/server.log $r/client.log $r/engagement.mp4 $r/summary.txt
```

The live run writes `build/reports/combat-scenario/`:

- `server.log` and `client.log`;
- `engagement.mp4`;
- `state.txt`, the ids and cells the script resolved;
- `summary.txt`, the assertion output.

[`docs/dev-commands.md`](../../docs/dev-commands.md) ("Fighting the Issue #171 engagement") is the
by-hand walkthrough of the same flow.

## Result

The live run recorded here, `scripts/combat-scenario-smoke.sh` on 2026-09-26, ended **`all beats hold`,
exit 0**. [`live-run.txt`](live-run.txt) is its full output. The in-process engagement passes on
every `./gradlew build`.

Getting there took six live runs. Each failure was a real one, and each is either fixed or recorded
below. None was fixed by loosening a check. The checks were in fact tightened after an independent
review found several that could pass without the beat happening.

## The sixteen beats

"In-process" is `CascadeEngagementTest` unless another class is named. "Live" is what
`combat-scenario-assert.py` read from the server's own output, or from the client's log.

| # | Beat | In-process | Live, and what it rests on |
|---|---|---|---|
| 1 | Board a ship | crew placed aboard by the Ship API proximity port | **Substituted:** `Gunner` is put aboard by a server-console `/tp`, not a walk. The client reports standing aboard, and the server logs a real client joining. |
| 2 | Take a station, hold a lease | four `PHYSICAL` seats and their leases | The Helm console seats the player: the server logs a `PHYSICAL` Helm seat holding a lease and the Helm token on it. The client has `HelmConsoleScreen` open. |
| 3 | Move the ship under Helm | Forward, Back, All Stop; the wrench integrated | The Forward key reaches the pipeline. The flight chain achieves `+Z` force, and the hull moves 34 m and stays upright (rotation x/z under 0.05). |
| 4 | Discover the enemy | contact plotted and deepened | The gunner's own client holds a contact, and the scan deepens to `DEEP`. |
| 5 | Acquire and hold a lock | lock `LOCKED` and held | Next Target reaches the pipeline, and the server logs the gunner's lock on the raider going `ACQUIRING->LOCKED`. |
| 6 | Fire a beam, see it leave | spinal ray swept against the raider (#226) | Fire reaches the pipeline. The raider's shield records a hit whose cause is the *Resolute*'s spinal mount. |
| 7 | Launch a torpedo, watch it fly | guided round in the registry (#235) | Launch reaches the pipeline, a round leaves the magazine, and a projectile hit lands on the raider. The camera shot is in the video. |
| 8 | Enemy shields react to both | two `ShieldImpactEvent`s on `STARBOARD` | The raider's shield records the beam and then the projectile. |
| 9 | A shield collapses or is bypassed | the region collapses | The raider's `STARBOARD` region reads charged before the beam and collapsed after it. |
| 10 | Hull damage on the enemy | armour cells gone | The torpedo's impact cell lies in the raider's built wall, and `execute if block` reports it is now air. |
| 11 | Return fire; own shields react | raider gunner locks and launches | **Substituted:** the raider's crew is `/voidcraftdev fire` from a `SERVER` seat at its own Tactical station, and it names its target. Its launch is APPLIED, and the *Resolute*'s `PORT` shield records the hit. |
| 12 | Understandable alerts | six alert kinds, each only to its seats | The player's client was shown `TORPEDO_INCOMING`, `HULL_BREACH`, and a shield alert. Per-seat routing is proved by `CascadeEngagementDisclosureTest`, not live: there is one client. |
| 13 | A real subsystem consequence | Deck 6 vacuum, conduit lost, thruster starved | A *Resolute* power network splits off with no generation, and a thruster it fed goes `POWER_STARVED`, neither of which was true before. This run the round also breached Deck 6 (`BREACHED 5 Pa`). That depends on the cell the round lands in, so it is reported, not required. |
| 14 | Repair or recover | conduit repaired through `RepairSystem` | The player holds the Conduit Splicer, and the server starts the repair the tool asked for. The destroyed conduit is a live component again, and the starved thruster is fed. |
| 15 | Keep fighting | two more volleys | The gunner fires and launches again from the console, and the raider is struck again. |
| 16 | A meaningful outcome | raider disabled: plant cut, blind, launch refused | Fire destroyed one of the raider's two cores, and every raider network carries 0 W where it carried 580 W. **Partly not demonstrable live:** the raider's developer seat names its target, so a blinded crew's `NO_DESIGNATION` refusal cannot occur. With [#239](https://github.com/CrazyMan28/voidcraft-prime/issues/239) open, its last launch order was still APPLIED with no power delivered. |

## Every substitution, in one place

**Live:**

- The player is put aboard with `/tp`. They are made an operator (a repair needs permission level 2), put in creative so the return fire cannot kill the only witness, and given night vision for the camera.
- The raider's crew is a developer seat (ADR-0055's `SERVER` access). It runs the station pipeline, lease and handler without proximity, and it names its target instead of designating one. No enemy AI exists (#46, #47).
- Before the fight, the server console caps every warp core on **both** ships at 450 W and restarts them (#241). These are developer commands with a server origin, not an Engineering station.
- One client takes every *Resolute* seat in turn. There is no pilot, engineer and damage controller at once, and per-seat alert and knowledge disclosure is proved in-process only.
- Neither ship is flown during the fight. The Helm beat is a single burn on packed ice, which the hull needs so that it neither tips nor stays stuck.

**In-process:** see "What the in-process run substitutes" in [`docs/combat-scenario.md`](../../docs/combat-scenario.md).

## What the live run found

The first live runs exposed three production defects. Every in-process gate had passed over them, because the fake adapter's model space sits at the world origin and is entirely resident. All three are fixed, each with a test that fails on the old code (ADR-0057 D4):

1. **Live sensors never detected anything.** `SensorSweep` (search and occlusion), `EwarSystem` and `DecoyContactMerge` measured from the shipyard's model origin, not from the hull.
2. **A spinal shot's own-hull walk went "unknown"** past the 144 m residency margin (ADR-0030).
3. **Every live spinal hit was refused `REGION_NOT_RESIDENT`** and retried forever, for the same reason.

The runs also found defects that are filed rather than folded in:

- [#239](https://github.com/CrazyMan28/voidcraft-prime/issues/239): an unpowered tube launches.
- [#240](https://github.com/CrazyMan28/voidcraft-prime/issues/240): a beam turret cannot reach a torpedo's arming run.
- [#241](https://github.com/CrazyMan28/voidcraft-prime/issues/241): a placed warp core declares more than it can shed.
- [#242](https://github.com/CrazyMan28/voidcraft-prime/issues/242): `smoke run`'s shield check aims at the shipyard's model origin, the same class of defect as 1.

And the rig had to change:

- The Helm burn yaws the hull about 1°. That moved the spinal mount's fixed axis 3 m by the raider's face, so the raider's wall is now 30 columns wide.
- Guided rounds steer at the raider's centre of mass, so the plant was moved onto the measured centre of mass.
- Where the return round lands varies by a cell. The repair beat therefore repairs whichever conduits were actually destroyed, found by comparing listings from before and after.

## Measurements, against ADR-0003

ADR-0003's absolute tick budgets need a registered `ref-server`, and none exists (#234, ADR-0037 D10). So no figure below is a budget pass. The host for all of them is 4 vCPU, 15 GB, Linux/amd64, Java 17.0.20.

**Tick time, in-process** (`CascadeEngagementBudgetTest`, the whole fight, 1111 ticks, Voidcraft's phases only):

- p50 0.56 ms, p95 0.98 ms, p99 2.14 ms, max 8.2 ms. S-Patrol's reference is 3, 6 and 12 ms.
- P9 (derive replication) is the largest phase, at p50 0.24 ms. P5 (power) is next, at p50 0.10 ms.

**Tick time, live** (`CombatTickProbe`, 10515 ticks). This brackets vanilla, Valkyrien Skies and Voidcraft together, on a host also running the client and `ffmpeg`, so it is an upper bound and cannot be attributed to Voidcraft:

- whole run: p50 8.9 ms, p95 18.1 ms, p99 30.6 ms, max 692 ms. The max is the client joining and its chunks loading.
- from the raider's arrival to the end, every window's p99 is 46 ms or less. The Helm window's is
  71 ms. The mean tick is 10 ms against a 50 ms tick, but the slowest ticks, up to 692 ms, did
  overrun.
- per-beat windows are in [`live-run.txt`](live-run.txt). Each `window=` line covers the ticks up to that marker.

**Per-observer bandwidth, in-process** (bytes each seat's client decodes, every Voidcraft channel). ADR-0003 D5's S-Patrol ceilings are 16 KiB per tick, 8 KiB/s mean and 24 KiB/s p95, asserted on every build:

| Seat | Peak tick | Mean B/s | p95 B/s | Largest channel |
|---|---|---|---|---|
| Pilot | 399 B | 464 | 848 | bridge readout |
| Gunner | 567 B | 539 | 1284 | science reports |
| Engineer | 679 B | 2740 | 3689 | bridge readout |
| Damage controller | 1914 B | 470 | 2287 | bridge readout, decompression |
| Raider gunner | 550 B | 675 | 1425 | science reports |

**Bandwidth, live** (Netty counters in the one client):

- Voidcraft payloads: mean 642 B/s, p95 1192 B/s, max 1985 B/s. Most of it is `science_report` (98.6 KB), then `bridge_readout` (15.5 KB) and `tactical_readiness` (6.6 KB).
- Everything the client received, vanilla chunks included: mean 9.7 KB/s.

**Frame time, live** (the client under Xvfb, software-rendered by llvmpipe, recording at the same time):

- 9103 frames: p50 37 ms, p95 82 ms, p99 107 ms.
- The 2.7 s maximum is the world loading on join.
- This measures a CPU rasteriser sharing four cores with the server, not a player's GPU. It is recorded, not judged.

## Presentation dependencies

Issue #171 names six presentation issues as blocking. All six have landed:

- #149 beam visuals
- #150 localized shield impacts
- #152 projectile interpolation
- #158 hull damage feedback
- #162 Tactical console
- #161 ship alerts and the combat HUD

The rest of the #147 slice is still open, and its absence shows in the video:

- #157 thruster exhaust
- #159 component failure presentation
- #165 Engineering console
- #167 station screen animation
- #168 combat audio — there are no real cue samples yet, and the Xvfb client has no audio device, so the recording is silent
- #169 combat camera feedback
- #170 effect budgets

## Who reviewed it

- Two independent agent reviews with different briefs ran before the live checks were finalised. One took the production fixes, the other the tooling's robustness and the docs' honesty.
- Between them they found:
  - the residency explanation was wrong;
  - four checks could pass vacuously;
  - the smoke script could leak processes or make a killed run's patches permanent;
  - the docs presented developer substitutes as crew.
- Every finding is fixed and re-verified by execution, or recorded above.
- Both reviewers are the same model family as the implementer. No cross-model review was run.
- Issue #171 asks for the manual walkthrough to be run by someone other than the implementer. **That has not happened.** The walkthrough is documented in `docs/dev-commands.md` for whoever does it.
