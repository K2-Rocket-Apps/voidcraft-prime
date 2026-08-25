# Issue #31 — the end-to-end torpedo cascade

What this directory records is one question: does a torpedo drive the whole chain
through the production path, or does the chain only look connected because each
subsystem was tested against a stub of its neighbour?

Everything below runs on every `./gradlew build`. There is no separate harness to
invoke, no committed capture to trust, and no scenario that skips a participating
system.

## Where the work lives

| Path | What it is |
|---|---|
| `modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/cascade/CascadeShip.java` | The canonical multi-deck hull, as ordinary blocks |
| `.../cascade/CascadeHarness.java` | The production composition, in ADR-0002's phase order |
| `.../cascade/CascadeRun.java` | One scripted shot, with the authoritative state recorded either side of it |
| `.../cascade/CascadeFixtureTest.java` | The fixture's own preconditions (5 cases) |
| `.../cascade/TorpedoCascadeIntegrationTest.java` | The cascade itself (16 cases) |
| `.../cascade/CascadeVariantsTest.java` | The seven required variants |
| `.../cascade/CascadeAuthorityTest.java` | Determinism, disclosure, save/reload (5 cases) |
| `.../cascade/CascadeBudgetBenchmarkTest.java` | Instrument-mode measurements (3 cases) |
| `.../cascade/RecordingEntityPort.java` | The one substituted collaborator; see below |

## The exact commands

```
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  ./gradlew build checkFormat checkArchitectureSources checkArchitectureBytecode
```

`BUILD SUCCESSFUL`. The cascade's own 36 cases:

```
./gradlew :test --tests '*cascade*'
```

| Suite | Cases |
|---|---|
| `CascadeFixtureTest` | 5 |
| `TorpedoCascadeIntegrationTest` | 16 |
| `CascadeVariantsTest` | 7 |
| `CascadeAuthorityTest` | 5 |
| `CascadeBudgetBenchmarkTest` | 3 |
| **Total** | **36**, 0 failures, 0 errors |

## What is not mocked, and the one thing that is

Not mocked: the launcher, the magazine, the projectile registry and its guidance
and fuse, the shield classifier and frequency resolution, the damage engine and
its material catalog, incremental component discovery, the compartment topology
engine, the gas solve, the decompression solve, the power graph and allocator,
the reactor, propulsion, Helm, and the bridge alert system. Discovery authors the
conduits, doors, and life-support units from the same blocks the damage engine
mutates. The ship is a real Ship API ship, driven through real lifecycle epochs.

Mocked: `RecordingEntityPort`, which stands in for the Minecraft entity index and
world-space velocity application that ADR-0035 Decision D2 puts behind the Ship
API adapter. It computes no decompression physics — the force law, the caps, the
category rules, and the direction all stay in production code, and it records the
authoritative decisions verbatim so the test asserts them rather than a
re-derivation. This is the "external presentation capture tooling" Issue #31's
non-goals permit.

## The chain, and what proves each link

| Stage | Asserted against |
|---|---|
| Launch | `LauncherSystem.requestLaunch` accepted; a real `ProjectileState` in the real registry |
| Flight and fuse | The round leaves the registry; a `DamagePlan` is committed against the target |
| Shield | `ShieldImpactEvent.region() == PORT`; the committed `EnergyAccount` balances incoming against absorbed plus residual |
| Hull | Ship API block samples: both flank layers gone |
| Breach | A published `CompartmentConnection` with `vacuum()` whose endpoints include Deck 6 port; the compartment reports `breached()`; durable breach cells retained |
| Topology version | Published version strictly advanced |
| Conduit | The component at the critical cell is `DESTROYED` at zero health and its block is gone |
| Power graph | Version advanced; the physically intact aft run is split onto a network with zero generation |
| Thruster | Delivered watts 8 → 0, starboard unchanged at 8 |
| Envelope | `AllocationOutcome.ACHIEVED` with no exclusions before; `POWER_STARVED` exclusion and a different achieved wrench after |
| Helm | `ControlAuthoritySnapshot` feasible 4 → 3, excluded 0 → 1; the mirrored lower pair goes from equal throttles to unequal ones |
| Atmosphere | Deck 6 port below 50 kPa, starboard above 90 kPa, Deck 1 above 90 kPa |
| Crew | The staged crewman on the breach's high-pressure side receives a velocity change; the one on the low side does not |
| Bulkhead | The armed door's committed extension goes open → closed, still `AUTOMATIC`, paid for with non-zero served watts |
| Bridge | An `ATMOSPHERE`-sourced alert is raised; `SEAL_BREACH` damage-control work is raised for the real cells |

## Measurements

Instrument mode, on this host — a four-vCPU container, JDK 17.0.19, single-ship
tier S. **These are not ADR-0003 budget claims.** ADR-0003 D6 reserves absolute
tick, memory, network, and save budgets for a registered `ref-server`, and none is
registered; that blocker is unchanged by this issue.

```
issue-31 idle-slice ticks=400 p50ns=250594 p95ns=413971 p99ns=642067 maxns=1257884
         pendingCells=0 compartments=7 activeConnections=7
issue-31 cascade detonationTick=20 convergenceTicks=1 peakPendingCells=0 breachCells=45
         topologyVersions=46 powerVersions=3
         afterP50ns=611341 afterP95ns=804619 afterP99ns=902591
issue-31 quiescence idleTicks=200 topologyVersionDrift=0 powerVersionDrift=0
```

Read as: a settled thirteen-by-thirteen-by-nine hull with seven compartments,
flying under a held stick, costs about 250 µs of whole-slice work per tick at p50
on this host, with no classification backlog at all. The breach is absorbed one
tick after it lands and never builds a backlog, because ADR-0033's same-tick P8
classification path takes the committed mutations directly rather than waiting for
the next P2. After the cascade the ship is about 2.4× more expensive per tick and
then stops changing: two hundred idle ticks publish no further topology or power
version.

**One figure deserves to be read as a question rather than a result.** A single
breach published 46 compartment topology versions against 3 power graph versions,
for 45 breach cells. That is close to one version per breach cell, where the power
graph published one per actual connectivity change. It is bounded and it converges,
so it is not a defect this issue can call a failure — but it is the kind of ratio
that would matter at fleet scale, and Issue #48's profiling campaign is where it
should be looked at. Recorded here rather than left for someone to rediscover.

## Live dedicated-server evidence

Two live runs against a real dedicated server on this host, booting the mod jar this branch builds:

```
scripts/dedicated-server-smoke.sh
  PASS: dedicated server booted and shut down cleanly

verification/issue-26-guided-weapons-point-defense/scripts/run-ordnance-fixture-smoke.sh
  PASS: the launcher, magazine, and point-defense fixture components install,
        inspect, and remove correctly, with no regression to the pre-existing rig
```

The second matters to this issue specifically: it is Issue #26's own live harness, and it is what
shows that merging the guided-weapon path onto main's line did not break the live component,
power, thruster, reactor, shield, and station checks the pre-existing rig already made.

That script had never been executable — `100644` on `dev`, so its own documented usage line could
not run it. Fixed here, because it reaches `main` through this branch and evidence nobody can run
is not evidence.

## What is *not* proven here

Stated plainly, because the issue's definition of done asks for material gaps to be
named rather than absorbed:

1. **No dedicated-server, two-client run.** Issue #31 asks for a live server with
   Helm and Engineering clients, late join, disconnect/reconnect, and an
   unauthorized observer. What is proved by execution is the server-side authority
   those cases exist to protect: role- and permission-scoped projection, including
   that an unauthorized observer receives no version, no aperture, no cell, no
   task, and not even an affected-entity count. The wire and session halves are
   not exercised, and the blocker is concrete rather than a matter of effort: **no developer
   command fires any weapon on a live server**, for any weapon system in this repository — not
   the beam and spinal mounts of Issue #25, and not the launchers of Issue #26, whose own smoke
   script says so in its header. Driving this cascade live needs that command, plus a live
   equivalent of `CascadeShip`'s multi-deck hull with its conduit runs and blast door, which the
   developer fixture rig does not build. Both are production tooling, and both are outside what
   Issue #31 authorises itself to add. A follow-up issue should own them.
2. **No client-presentation capture.** "Lighting/audio/status and control
   readouts" are asserted at the authoritative source — the alert list, the
   damage-control task kinds, the door's committed state — not at a renderer.
3. **No absolute budget verdict.** See above; `ref-server` remains unregistered.
4. **No packet capture or allocation profile.** Bytes per client and allocation
   counts are not measured. The bounded-work claims that *are* checkable without
   reference hardware are the ones asserted.

## Defects this work found

Filed as findings rather than worked around, per the issue's instruction not to
weaken the gate:

1. **`ProjectileSystem` collision is point-sampled at end of tick.** A torpedo at
   its 8 m/tick cruise steps clean over a hull three metres thick and never
   samples a solid cell. The scenario stands its launch platform off by exactly
   the distance a round of that tuning travels before its fuse arms, so the first
   legally armed sample lands on the aimed-at cell — derived from
   `ProjectileTuning`, not tuned by hand. The underlying limitation is real and a
   swept test is the fix.
2. **A shield field box left at `ShieldFieldGeometry.standard()` misclassifies.**
   The default box is about model `(0, 0, 0)`; a hull whose model coordinates are
   entirely positive normalises against a box it is not centred in, and a
   port-flank hit classifies `DORSAL`. `DevFixtureRig.fitShieldField` already
   fixes this for the developer fixture; nothing fits it for a ship built any
   other way, which is the same defect Issue #25's live run found on a real hull.

Both are behaviours of shipped code, not of this issue's tests, and both are
recorded in ADR-0037.

## Findings against this issue's own fixture

Kept because they are the reason the assertions are worth anything:

- A Deck 1 power run crossing the deck's full width silently partitioned it into
  two compartments. A solid line across a deck is a wall whether or not it was
  meant as one.
- The starboard distribution reached one cell further inboard than its port
  mirror and split Deck 6 starboard in two.
- Two thrusters five metres above the centre of mass cannot answer a forward
  stick: an *undamaged* ship reported `INFEASIBLE`, so the cascade would have
  measured a change against an already-broken baseline. Four thrusters, mirrored
  above and below, fixed it.
- A blast door fed from inside the compartment it exists to seal loses its motor
  to the same hit that breaches the room, and can never close.
- The stand-off derived over `armDelayTicks` steps rather than `armDelayTicks + 1`
  put the round on the armour exactly one tick before its fuse was legal: it
  sampled the cell, was refused for being unarmed, and flew on through the ship.
