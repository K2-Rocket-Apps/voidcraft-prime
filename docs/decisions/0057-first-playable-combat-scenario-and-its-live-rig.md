# ADR-0057: The first playable combat scenario — one engagement, two runs, and what the live run fixed

> **Amended by [ADR-0062](0062-ship-handedness-port-is-plus-x.md) (2026-09-27):** ship-local `+X` is
> port and `-X` starboard, the right-handed reading of a bow at `+Z`. Where this record names a
> side, face or flank, it uses the earlier convention that called `+X` starboard.

- **Status:** **Accepted** — Issue #171's scenario: a two-ship engagement asserted beat by beat
  in-process on every `./gradlew build`, and the same engagement fought on a real dedicated server
  by a real client, recorded to video. The live run found three production defects that every
  in-process gate had passed over. They are fixed here, each with a test that fails on the old code.
- **Decision date:** 2026-09-26
- **Owner:** [Issue #171](https://github.com/CrazyMan28/voidcraft-prime/issues/171), with
  [#226](https://github.com/CrazyMan28/voidcraft-prime/issues/226) and
  [#235](https://github.com/CrazyMan28/voidcraft-prime/issues/235)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md),
  [ADR-0055](0055-live-fire-server-seats-and-the-cascade-rig.md),
  [ADR-0056](0056-ship-alerts-aggregation-relevance-and-combat-hud.md)
- **Scenario definition:** [`docs/combat-scenario.md`](../combat-scenario.md)
- **Verification record:**
  [`verification/issue-171-combat-scenario/`](../../verification/issue-171-combat-scenario/README.md)
- **Verification harness:** `CascadeEngagementTest`, `CascadeEngagementAuthorityTest`,
  `CascadeEngagementDisclosureTest`, `CascadeEngagementBudgetTest` (in-process, every build);
  `CrossHullBeamIntegrationTest` (#226, including shipyard-scale model spaces);
  `SensorSweepTest.aShipWhoseModelSpaceIsAFarShipyardStillAcquiresATargetInFrontOfIt`;
  `WeaponRaycastGoldenTest.anUnreadableCellBeyondTheShipsOwnBlocksIsOpenSpace`;
  `scripts/combat-scenario-smoke.sh` (live, one dedicated server and one client under Xvfb).

## Context

Every system a fight needs had shipped and had its own gate: helm, sensors, locks, beams, torpedoes,
shields, damage, atmosphere, power, repair, alerts. None of those gates had ever seen two crewed
ships fight each other. Issue #171 asks for exactly that, as sixteen beats a player would recognise,
demonstrated on a real dedicated server with a real client, reproducible, recorded, measured, and
with the automatable part running as an integration test.

## Decision D1 — The engagement is asserted in-process first, on the cascade harness

`CascadeEngagement` extends Issue #31's `CascadeHarness` to two ships and five seated crew and runs
`VoidcraftBootstrap`'s phases, in its order, on every tick of the fight. Crew act only through
`StationGateway`, with the same button ids a console sends. Every beat is asserted from committed
state: a registry, an allocation, a projectile registry, a shield bank, a block sample, a lock
registry, or a ledger. The authority test replays forged and out-of-seat commands, and the disclosure
test records every seat's entitlement on every tick against the permission table. The budget test
measures tick time per phase, and bytes per observer per channel, against ADR-0003. This is the part
`./gradlew build` can run. [`docs/combat-scenario.md`](../combat-scenario.md) names what it
substitutes.

## Decision D2 — The live run drives a real client through the console, and the raider through its station

`scripts/combat-scenario-smoke.sh` boots one dedicated server and one development client under Xvfb.
Two evidence classes are copied in from `verification/issue-171-combat-scenario/` for the one run,
each registered by one line patched into its bootstrap, and all of it is restored by a trap on exit.
The script refuses to start while a previous run's copies are still installed.

- **`CombatCrew`** is client-side. It reads verbs from a control file: use a block, press a console
  button by its menu id, look, select a hotbar slot, pose a free camera, report, and mark. It also
  counts raw and Voidcraft-payload bytes at the Netty pipeline and times frames.
- **`CombatTickProbe`** is server-side. It times whole server ticks between `say MARKER-` windows.

The player, `Gunner`, is put aboard by a server-console `/tp`. From there the client right-clicks
the Helm and Tactical consoles, presses the same buttons a person would, and repairs with a Conduit
Splicer in hand. To do that the player is made an operator (a repair needs permission level 2) and
put in creative, so the return fire cannot kill the only witness. The raider's crew is not a second client. It fires through `/voidcraftdev
fire`, which is ADR-0055's server-origin seat at its own Tactical station: the same pipeline, lease
and handler, without proximity. That is the largest substitution the live run makes, and it is why
beat 16's live evidence is the plant and the allocation, not a refused `NO_DESIGNATION`. `fire`
names its target, so a blinded raider crew cannot be demonstrated with a developer seat. With
[#239](https://github.com/CrazyMan28/voidcraft-prime/issues/239) still open, an unpowered tube also
launches. The verification record lists every substitution.

`scripts/combat-scenario-assert.py` then decides each beat from the server's own `inspect` output and
the client's own log. The video is `ffmpeg`'s capture of the Xvfb display.

## Decision D3 — The live rig is built from placed blocks; its geometry was iterated, no system was tuned

`scripts/combat-scenario-layout.py` emits the `/setblock` commands. The *Resolute* is Issue #31's
cascade hull (`fixture cascade`) with a weapon pod on a conduit plate above it. The pod carries three
warp cores, a spinal mount, a launcher and magazine, a survey array and a shield emitter. The bridge
is moved to the roof, so the player never stands inside the region the return fire opens. The hull
is 2.4 kt, landed on a flat world.

Four live-only facts shaped the rig, and none of them tunes a system:

- **Ground friction tips a tall hull.** Main engines low on the hull pitched it up, and engines high
  on it tipped it over. The hull stands on packed ice. It carries four main engines at its centre
  of mass's height, balanced about its `x`, and Forward moves it about 11 m upright.
- **A warp core cannot shed its declared output.** A `reactor_core` declares 1024 W, but it removes
  408 heat per tick against 75 per 100 W, so it sustains about 538 W. The allocator loads cores in
  order, so the first core scrams inside the first minute of a fight. Before the fight the server
  console therefore caps every core on **both** ships with `reactor settarget <core> 450` and
  `restart`. These are developer commands with a server origin, not an Engineering station, so no
  crew member does it; the raider's plant is touched only then. The mismatch is filed as
  [#241](https://github.com/CrazyMan28/voidcraft-prime/issues/241).
- **The raider's wall is thirty columns wide.** The Helm beat slides the hull across the ice, and
  in one run the hull picked up about 1° of yaw over 33 m. That carried the spinal mount's fixed
  axis 3 m sideways by the raider's face and off a fifteen-wide wall. The wall now reaches ten
  columns either side of the launcher's line.
- **Valkyrien Skies integrates nothing without a player.** Headless calibration runs never moved a
  hull or updated a world bounding box. Every calibration after the first was run with the client
  connected.
- **`shipLoadDistance` defaults to 128 m.** The raider stands off at the torpedo's arming run, so
  the run raises it to 320 m in the run's own VS config, and restores it afterwards.

## Decision D4 — Three production defects the live run found are fixed, each with a failing-first test

Each of these passed every in-process gate, because the fake adapter's model space sits at the
origin and every cell of it is resident. A Valkyrien Skies ship's model space is its shipyard,
about 28.6 million blocks from the world origin. The adapter keeps the ship's bound plus nine chunks
(144 m) resident, a margin [ADR-0030](0030-ship-shipyard-chunk-residency-keep-alive.md) D2 sized for a beam's 128-cell walk.

1. **Sensors searched from the shipyard.** `SensorSweep` (twice), `EwarSystem` and
   `DecoyContactMerge` took the observer's position as `frame.toWorld(ModelPoint.ORIGIN)`, which is
   the shipyard origin mapped back to the world. That is millions of metres from the hull, so no
   live sensor ever detected anything. They now use `frame.worldAnchor()`, the position every
   candidate is measured from. Test:
   `SensorSweepTest.aShipWhoseModelSpaceIsAFarShipyardStillAcquiresATargetInFrontOfIt`.
2. **A spinal shot leaving its own hull read "unknown".** A spinal mount walks 256 cells
   (`WeaponTuning.spinalDefaults`), past the 144 m margin. `WeaponRaycast` treated the
   non-resident cells at the far end of that walk as unreadable, so the shot neither hit nor
   cleared. A cell outside the ship's own block extent whose read is refused `REGION_NOT_RESIDENT`
   is now open space. A cell inside the extent that cannot be read still refuses, and so does any
   other fault. The extent is fetched lazily, on the first such cell. Test:
   `WeaponRaycastGoldenTest.anUnreadableCellBeyondTheShipsOwnBlocksIsOpenSpace`.
3. **Every live spinal hit was refused and retried forever.** `LiveDamageHull` walks the struck
   ship's hull and out the far side for the same 256 cells. There it met `REGION_NOT_RESIDENT`,
   refused the whole plan, and the pending hit was retried each tick. It now uses the same rule:
   outside the extent is empty. Test: `CrossHullBeamIntegrationTest.shipyardScaleModelSpaces`, with
   `FakeShipWorld`'s new `residentOnlyWithinHull`. That test fails with either fix 2 or fix 3
   reverted.

Raising the residency margin to 256 m instead was rejected. It would force-load roughly three times
the chunks around every ship, every tick, so that two consumers could read air. The rule lives in
those two consumers rather than in the adapter because they are the two whose walk length is set by
weapon tuning, which ADR-0030 D2 says the adapter has no business knowing. Other consumers of
`ShipBlockPort.sample` keep their existing handling of an unreadable cell.

Separately, and not a defect: `inspect component <ship>` is capped at a number a fitted combat hull
exceeds. The scripts, and a person looking for one reactor among the conduits, now ask
`inspect component <ship> <type>`.

## Decision D5 — What the in-process run measures is the budget claim; the live run is evidence, not a benchmark

ADR-0003 reserves absolute tick budgets for a registered `ref-server`, and none exists. The
in-process budget test reports per-phase percentiles and asserts ADR-0003 D5's per-observer
replication ceilings. The live run reports:

- whole-tick percentiles per beat window, which bracket vanilla and Valkyrien Skies too, so they
  are an upper bound on Voidcraft's own cost;
- the client's frame-time percentiles under Xvfb's software renderer;
- the client's received bytes, raw and Voidcraft payloads.

These numbers are recorded with their host and harness in the verification record. None of them is
claimed as a budget pass.

## Consequences

- A contributor can watch the whole engagement again with one script. The script fails if any beat
  it can observe fails.
- The three live fixes change behaviour on every Valkyrien Skies server: sensors work, and spinal
  shots commit. Before this record, a live spinal hit could never land and a live sensor never
  plotted a contact.
- Two defects found while building the scenario are filed rather than folded in:
  [#239](https://github.com/CrazyMan28/voidcraft-prime/issues/239) (a tube launches with no power
  delivered) and [#240](https://github.com/CrazyMan28/voidcraft-prime/issues/240) (a beam turret's
  range is shorter than a torpedo's arming run), and
  [#241](https://github.com/CrazyMan28/voidcraft-prime/issues/241) (a placed warp core declares more
  than it can shed).

## What was not verified

See the verification record's beat table. In short:

- no enemy AI flies the raider;
- neither ship is flown during the fight;
- the raider crew is a developer seat, not a second client, and it names its own target;
- nobody engineers: both ships' reactor caps are developer commands before the fight;
- frame times come from a software renderer, not a GPU.
