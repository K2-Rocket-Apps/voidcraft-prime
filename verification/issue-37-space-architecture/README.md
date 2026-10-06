# Issue #37 — Space dimension, coordinates, celestial registry, chunks, and the VS boundary

Evidence for [Issue #37](https://github.com/CrazyMan28/voidcraft-prime/issues/37).
The governing decision record is
[ADR-0025](../../docs/decisions/0025-space-dimension-sectors-celestial-registry-and-transitions.md).
This is an architecture-and-prototype issue: the deliverable is the accepted
contract later space issues implement against, plus a prototype that proves the
contract is executable, bounded, and exact at distance.

## What runs, and when

Every suite below runs on **every** `./gradlew build`.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.space.*'
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.celestial.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.space.*'
./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.space.*'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.space.*'
./gradlew :voidcraft-adapter-fake:test \
    --tests 'dev.voidcraft.adapter.fake.SpaceLargeCoordinateIntegrationTest'
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
./gradlew checkLifecycleEvidence checkForceEvidence
scripts/dedicated-server-smoke.sh
scripts/client-smoke.sh
scripts/gate-failure-experiments.sh
scripts/space-live-run.sh   # live, two clients, on a reference server you have been given
```

All of the above pass. **The gate experiment this record used to report as failing is fixed.**
When this record was first written, `scripts/gate-failure-experiments.sh` reported
`FAIL client-only-packaging: gate exited 0 but the seeded defect should have failed it`:
the experiment deleted every Java source under `voidcraft-adapter-fabric-client` and
`voidcraft-client`, and resource and mixin entries still populated the client source set, so
`verifyClientOnlyPackaging` had something to assert and passed. #203 replaced that seed with the
gate's real failure input — the client class and resource collections overridden to empty in the
disposable copy's `runtime-checks.gradle` — and it was re-checked on `a7d2996f` for this record:
`verifyClientOnlyPackaging` now fails with "the client source set produced no classes, so this
check would assert nothing", which is the seeded reason.

Suite sizes, as reported by the JUnit XML on the run that produced the numbers
below:

| Suite | Cases |
|---|---|
| `dev.voidcraft.model.space.SectorLayoutTest` | 24 |
| `dev.voidcraft.model.space.SpaceTransitionTest` | 6 |
| `dev.voidcraft.model.space.LargeCoordinatePrecisionTest` | 2 |
| `dev.voidcraft.model.celestial.CelestialGeometryTest` | 36 |
| `dev.voidcraft.domain.space.CelestialRegistryTest` | 23 |
| `dev.voidcraft.domain.space.SectorActivityTest` | 16 |
| `dev.voidcraft.domain.space.SpaceInterestManagerTest` | 11 |
| `dev.voidcraft.domain.space.SpaceTransitionPipelineTest` | 29 |
| `dev.voidcraft.persistence.space.SpacePersistenceTest` | 19 |
| `dev.voidcraft.replication.space.SkyProjectorTest` | 12 |
| `dev.voidcraft.adapter.fake.SpaceLargeCoordinateIntegrationTest` | 6 |
| **Total** | **184** |

Seventeen of those cases exist because an independent reviewer found the defect
they pin. See [`review/`](review/README.md).

## Acceptance criteria to evidence

| Criterion | Evidence |
|---|---|
| ADR compares options against precision, VS compatibility, chunks, multiplayer, persistence, rendering, navigation, planets, warp, and operations | ADR-0025 D1's four-column table covers all ten criteria by row. The decision turns on one of them: ADR-0001 found no approved teleport contract in Valkyrien Skies 2.4.11, so both per-dimension options need a capability the qualified engine does not have. `Rejected options` names each loser, why, and what would reopen it |
| Coordinate/origin/scale units, bounds, transforms, and large-distance precision policy are explicit | ADR-0025 D2 and D3. Units: world metres (`double`) and registry metres (exact `long`). Bounds: `SectorLayout.MAX_ENVELOPE_METRES` = 7,000,000 with a standard envelope of ±6,500,000, and `CelestialPoint.MAX_METRES` = 4e18. Transforms: `SectorLayout.sectorOf`/`centreOf` and `SystemDescriptor.worldPointOf`/`celestialPointOf`. Policy: **under 2 nm** round-trip and exact-reference error anywhere inside the envelope, asserted by `LargeCoordinatePrecisionTest.precisionLadder` — which also asserts error *grows* with the anchor, so the envelope justifies itself. `SectorLayoutTest.centresRoundTrip` and `partitionIsTotal` prove the lattice is exact and seamless; `boundariesAreHalfOpen` pins the boundary rule on both signs |
| Celestial registry schema and ownership/loading/persistence lifecycle are defined | ADR-0025 D3, D4, D5, D8. Schema: `CelestialKey`, `CelestialKind`, `CelestialBody` (exactly one of an orbit and a fixed position, enforced in the constructor), `OrbitElements` (all-integer), `SystemDescriptor`. Ownership: server game thread, `CelestialRegistry` is the only writer, and `SpaceInterestManagerTest.noRegistryCoordinates` pins `CelestialProjection`'s exact component list, so neither a registry coordinate nor a distance can reappear on it unnoticed — a reviewer showed that a direction plus a distance is a position in polar form, and the distance field was removed. Loading: `CelestialRegistry.load` admits in passes and quarantines what will not resolve — `CelestialRegistryTest.Load` (`outOfOrderLoad`, `danglingReferenceIsQuarantined`, `cycleIsQuarantined`, `repair`). Persistence: `SpaceCodec` at schema 2 with a version-1 migration, checksum framing, and a newer-version refusal |
| Chunk/activity/interest/LOD strategy prevents the whole system from remaining loaded or replicated | ADR-0025 D5 and D6. Nothing celestial is ever loaded: `SpaceLod` has three levels and none of them means loaded chunks, pinned by name in `CelestialGeometryTest.noLevelMeansLoaded` — a reviewer deleted a fourth, `SIMULATED`, that nothing could produce. Sectors: `SectorPolicy` caps 32 hulls a sector and 64 active sectors, `SectorActivityTest.Dormancy` proves an emptied sector deactivates after its grace and that returning inside the grace cancels it, `Capacity` proves reservations are refused at both caps, and `serverBudgetOverrunIsVisible` proves that drift past the server-wide sector budget — the count that maps to chunk tickets — is reported every tick rather than absorbed. Interest: `SpaceInterestManagerTest.neighbourhoodExcludesDistantSystems` and `measuredInterestCost` — 201 registered systems, 2 visible, and the count is 2 not 201. Replication: `SkyProjectorTest.coalescing` proves a settled observer is sent nothing between refresh buckets, and `truncationIsDisclosed` proves a bounded list is not presented as a complete one |
| Transition transaction and recovery hooks cover unload, reconnect, failure, and future orbit/warp | ADR-0025 D7. `SpaceTransitionPipelineTest` — `HappyPath` (prepare reserves without moving, commit moves, settle releases), `Idempotency` (commit twice calls the engine once; settle and rollback twice release one reservation), `Refusals` (six named refusals including stage order in both directions), `RelocationRefused` (the qualified engine's port declines, the hull does not move, the transition stays prepared and can still be rolled back; a port that lands the hull elsewhere throws `ShipApiContractViolation`), `Recovery` (prepared rolls back, committed settles, recovery is idempotent, restored transitions retake reservations and continue their ids, a doubled restore takes one reservation, two unsettled transitions for one hull both survive, a hull unloaded mid-transfer is not resurrected by the commit, terminal records are pruned). Unload and reconnect are `SpaceLargeCoordinateIntegrationTest.unloadReleasesTheSector` and `reconnect`. Future warp plugs into the same `ShipRelocationPort` |
| Prototype demonstrates a moving ship plus two clients at representative large coordinates with measured precision/render/network behaviour | **Met live** on the R710 reference server: a Valkyrien Skies hull flown 300 m under the Helm at 100 km, across the 500 km sector line and at the 6,500 km envelope, two real clients aboard holding on, with deck precision, client frame time, server tick, space-runtime cost and sky bytes measured on both clients — [Live run on the R710](#live-run-on-the-r710-reference-server). In process, `SpaceLargeCoordinateIntegrationTest` still repositions a fake-adapter hull to five waypoints with two server-side observers, and `interestIsPerObserver` proves two observers in different sectors get different skies. What "render" does not cover: nothing draws the sky bodies yet |
| Selected architecture has rejected options, migration path, and unresolved risks documented | ADR-0025 `Rejected options` (eight, each with what would reopen it), `Migration path` (five items, including why there is no data to migrate and why the version-1 codec path exists anyway), `Honest gaps` (nine) |

## Required tests and experiments to evidence

| Required test / experiment | Where |
|---|---|
| Large-coordinate transform/physics/render precision prototype on supported backends | `LargeCoordinatePrecisionTest.precisionLadder` (five rungs against a `BigDecimal` reference) and `SpaceLargeCoordinateIntegrationTest.flightAcrossTheEnvelope` (through a real hull's frame). **Live:** deck-relative camera precision measured on two clients at three rungs on the R710 — see [Live run](#live-run-on-the-r710-reference-server) |
| Two-client near/far interest and origin/region transition | `SpaceLargeCoordinateIntegrationTest.flightAcrossTheEnvelope` (two observers at every waypoint, agreeing) and `interestIsPerObserver` (two observers in different sectors, disagreeing, with the far one seeing nothing). Region transition is `transitionAcrossSectorsAndRecovery`. **Live:** two clients together at each rung, then Pilot at 6,500 km and Watcher back at 100 km, each sent its own sky; a hull flown across the 500 km line |
| Save/restart, disconnect/reconnect, unloaded destination, interrupted transfer, and rollback | Save/restart is `SpacePersistenceTest.Restart.interruptedTransferRecovers`: prepare, save through `FileSpaceStore`, load, `requireLayout`, restore into a **fresh** `SectorActivity` and pipeline, recover — the whole chain, not two halves that never meet, which is what a reviewer found the earlier evidence to be. Also `Store` (save, reload, overwrite, corrupt file preserved). Reconnect: `SpaceLargeCoordinateIntegrationTest.reconnect` and `SkyProjectorTest.reconnect`. Unload: `unloadReleasesTheSector`; **unloaded destination** is `transitionIntoADormantDestination`, which proves a reservation wakes a dormant destination and holds it through the move. Interrupted transfer: the restart test above, plus `transitionAcrossSectorsAndRecovery` on a live pipeline. Rollback: `SpaceTransitionPipelineTest.Recovery.recoverPrepared`, `Idempotency.rollbackTwice`, `RelocationRefused.declinedThenRolledBack`, `commitAfterUnload` |
| Celestial registry serialization/migration and invalid reference recovery | `SpacePersistenceTest.RoundTrip` (exact, at the coordinate bound, empty, deterministic), `Migration` (a real version-1 file loads cold; a newer schema is refused; a file written under a different sector lattice is refused rather than reinterpreted), `Refusals` (checksum, truncation, short frame, absurd length, over-cap length, unknown enum ordinal). Invalid reference recovery is `CelestialRegistryTest.Load` — including that a quarantined body is **held** and round-trips through the file (`quarantineHoldsTheBody`, `Restart.quarantinedBodiesRoundTrip`), which it did not before a reviewer pointed out the first save would have deleted it |
| Chunk/activity, render LOD, memory, tick, and bandwidth measurements | Activity and LOD are covered above and measured by `issue-37-interest` and `issue-37-prototype`. **Live:** heap, server tick, space-runtime cost and sky bytes per player, measured at every stage on the R710 |
| Adversarial review of the claims themselves | `review/` reviewer B, whose entire brief was cross-checking every number and every "this test proves X" against the test. It found ten false or overstated claims, including a published benchmark figure that did not reproduce |
| Independent architecture/physics review | [`review/`](review/README.md). Two same-family reviewers in separate contexts with deliberately different briefs found **disjoint** defect sets — one arithmetic and state-machine bugs, one false claims and dead surface — and every finding was fixed and re-verified by execution, or recorded as accepted-and-not-fixed with the reason. **Cross-model review did not happen**: the issue carries `review:cross-model`, and the repository owner waived it for this issue on 2026-10-05 |

## Measured behaviour

Host: 4-vCPU Linux x86-64 container, OpenJDK 17.0.19, JDK 17 toolchain.

### Coordinate precision across the envelope

`LargeCoordinatePrecisionTest`, ±128 m ship-scale grid through a non-identity
`ShipFrame` with a non-zero model anchor, compared against a `BigDecimal`
evaluation of the same formula:

```
issue-37-precision rung=origin    anchor=0.0 m        roundTripMax=5.684e-14 m referenceGapMax=3.661e-14 m
issue-37-precision rung=sector-1  anchor=1000000.0 m  roundTripMax=8.084e-11 m referenceGapMax=1.296e-10 m
issue-37-precision rung=sector-4  anchor=4000000.0 m  roundTripMax=3.133e-10 m referenceGapMax=5.117e-10 m
issue-37-precision rung=envelope  anchor=6499999.0 m  roundTripMax=6.509e-10 m referenceGapMax=1.107e-09 m
issue-37-precision rung=mc-limit  anchor=29999984.0 m roundTripMax=2.548e-09 m referenceGapMax=3.778e-09 m
```

Worst case at the envelope is 1.1 nm, against a published bound of 2 nm. At
Minecraft's own limit it is 3.8 nm — still far below block resolution, which is
why the envelope is justified by shipyard-claim headroom as much as by
arithmetic. Reproduce with:

```bash
./gradlew :voidcraft-model:test \
    --tests 'dev.voidcraft.model.space.LargeCoordinatePrecisionTest' --rerun-tasks -i \
    | grep issue-37-precision
```

### Per-observer interest cost

`SpaceInterestManagerTest.measuredInterestCost`: 201 systems spread across many
far sectors, one observer, radius 2 (125 sectors), 500 warm-up calls then 2000
timed ones. Three consecutive runs:

```
issue-37-interest registryBodies=202 registrySystems=201 radius=2 projected=2 minUs=14 p50Us=18 p95Us=40 maxUs=471
issue-37-interest registryBodies=202 registrySystems=201 radius=2 projected=2 minUs=14 p50Us=19 p95Us=41 maxUs=297
issue-37-interest registryBodies=202 registrySystems=201 radius=2 projected=2 minUs=14 p50Us=18 p95Us=46 maxUs=437
```

**The assertion is `projected=2`, not a time.** 199 systems the observer cannot
see cost nothing, because `CelestialRegistry` indexes systems by anchor sector.
Writing this benchmark is what revealed that per-observer interest had been
scanning the whole registry; the index was the fix.

**An earlier version of this section published "140 µs before, 43 µs after".**
That comparison was drawn from a single un-warmed mean, and a reviewer ran it
four times and got 89–210 µs. The harness now warms up and reports percentiles,
nothing asserts a time, and no before/after figure is claimed. This is a
container, not the reference server, so the numbers above are a shape rather
than a gate; the space runtime's live cost on the R710 is in
[Live run](#live-run-on-the-r710-reference-server).

### The prototype waypoints

`SpaceLargeCoordinateIntegrationTest.waypointsAcrossTheEnvelope` — one
fake-adapter hull repositioned to five waypoints, two server-side observers 5 km
apart:

```
issue-37-prototype x=100000.0 z=100000.0  sector=0,0,0 roundTrip=8.978e-12 m pilotBodies=2 observerBodies=2 activeSectors=1
issue-37-prototype x=499999.0 z=100000.0  sector=0,0,0 roundTrip=2.790e-11 m pilotBodies=2 observerBodies=2 activeSectors=1
issue-37-prototype x=500001.0 z=100000.0  sector=1,0,0 roundTrip=2.790e-11 m pilotBodies=2 observerBodies=2 activeSectors=2
issue-37-prototype x=3000000.0 z=1500000.0 sector=3,0,2 roundTrip=2.068e-10 m pilotBodies=0 observerBodies=0 activeSectors=3
issue-37-prototype x=6499000.0 z=6499000.0 sector=6,0,6 roundTrip=5.472e-10 m pilotBodies=0 observerBodies=0 activeSectors=4
```

Three things to read out of that. The sector changes at exactly 500,000 m, which
is the boundary rule. The round trip grows with distance and stays under 2 nm.
And `pilotBodies` drops to zero once the hull leaves Sol's neighbourhood — the
interest bound doing its job, not a bug.

**The first revision of this test reported 3.66e-15 m at every waypoint.** The
fake plate ship's default orientation is a quarter turn about Y, which maps its
half-integer model offsets onto exactly representable world offsets, so the
arithmetic came back exact and the measurement meant nothing. The fixture now
uses a skewed rotation and non-half-integer sample points, and the test asserts
the error is greater than zero so a future change cannot quietly re-degenerate
it.

Reproduce with:

```bash
./gradlew :voidcraft-adapter-fake:test \
    --tests 'dev.voidcraft.adapter.fake.SpaceLargeCoordinateIntegrationTest' \
    --rerun-tasks -i | grep issue-37-prototype
```

It is a set of waypoints, not a flight: the hull is repositioned, no physics
steps, and the observers are server-side positions rather than connected
clients. The earlier wording here called it a flight with two clients, and a
reviewer was right that this overstated it.

## Live run on the R710 reference server

`scripts/space-live-run.sh`, run 8, 2026-10-06. Server: the R710 VM ADR-0003 D1 registers as
`ref-server` (8 vCPU Xeon X5690 3.47 GHz, 32 GiB, 12 GiB heap, Ubuntu 24.04, OpenJDK 17.0.20,
`sync-chunk-writes=false`), host otherwise idle. Clients: two real Fabric clients, Pilot and Watcher,
on the owner's desktop GPU over the LAN, each carrying the `SpaceWitness` probe
([`live/SpaceWitness.java.txt`](live/SpaceWitness.java.txt)) that measures from inside the client.
Evidence: [`live/r710-run8/`](live/r710-run8/) — the run's summary, the server console, host facts and
disk/network measurements (`host-measurements.txt`), every client measurement line, screenshots. Video was recorded and sent to the owner; it is not committed.

```bash
LIVE_SSH="-F <ssh config> vc" LIVE_DISPLAY=:0 LIVE_OUT=build/reports/space-live-run/run8 \
    scripts/space-live-run.sh
```

### A flown hull at three rungs

A 7×7 plate is assembled in `voidcraft:space`, both players stand on it holding on (sneak, ADR-0107),
and the Helm's autopilot flies it 300 m. Deck step is the camera's frame-to-frame displacement in the
ship's own frame — what a passenger would see jitter — measured on both clients in two windows: while
the hull flies (about 10.5 m/s) and after it has arrived and stopped.

| Rung | Arrived | Deck step p95 / max, flying | Deck step p95 / max, arrived | Server tick p50 / p95 | Sky bytes a tick |
|---|---|---|---|---|---|
| origin, 100 km | (100 300.00, 100.00, 1 000.00), at rest, level | 17–18 nm / 62 nm | 5.3 nm / 30 nm | 5.2 / 6.5 ms | 4.6 |
| boundary, 499 850 → 500 150 m | (500 150.00, 100.00, 1 000.00), sector (1,0,0) | 17–18 nm / 65 nm | 3.7 nm / 44 nm | 6.7 / 8.2 ms | 4.7 |
| envelope, 6 499 000 m | (6 499 300.00, 100.00, 6 499 000.00) | 17–19 nm / 57 nm | 4.2 nm / 44 nm | 8.2 / 10.1 ms | 0.86 |

Every rung held to the same nanometre scale, and the envelope is no worse than 100 km, which is
ADR-0025 D2's bound on a real engine. Clients ran at 2,400–3,200 frames a second on the rungs. Earlier
runs found the hull falling in space under Valkyrien Skies' own gravity, and then, once that was
removed, climbing at about 9 m/s on the Helm's weight support; ADR-0025 D9's zero gravity and
`DimensionGravity` are the fixes, and run 8 shows the result: arrival on target, zero velocity, level.

### Spacewalk, interest, reconnect, restart

- **Suited spacewalk at 6,500 km** (ADR-0107): Pilot, in survival in all four suit pieces, pushes off
  the deck. Health stays 20, the tank drains (air 297 → 277), and the drift holds at exactly 0.15 m a
  tick (3 m/s) straight up from the hull, 54 m by the last reading. No drift-check rewind was logged.
- **Near/far interest:** with Pilot at the envelope and Watcher sent back to 100 km, each client was
  sent its own sky — Watcher's the Sun and Earth, Pilot's empty, six sectors from Sol — and when
  Watcher rejoined Pilot at the envelope both were empty again.
- **Reconnect:** Watcher disconnected and rejoined, and was sent its sky again on arrival.
- **Save and restart with the hull and both players at the envelope:** the server boots
  `seeded=false` (not reseeded), the hull and both players are back in sector (6,0,6), and the sky
  resumes. The restart window's worst tick was 71 ms.

### Endeavours on the reference server

The alpha's ship class (#323, #335): Endeavours built in a ring 90 m apart in the overworld with both
players online, one flown on its autopilot, more put weapons-free on each other with ENGAGE ALL.

| Endeavours | Built (first request → last spawned) | "Can't keep up" while building | Fighting, tick p50 / p95 / max | "Can't keep up" while fighting | Client fps, Pilot / Watcher |
|---|---|---|---|---|---|
| 1 | 2 s | none | 12–14 / 14–18 / 25 ms | none | 2,410–2,490 / 2,250–2,320 |
| 4 | 13 s | none | 19–23 / 24–28 / 44 ms | once, 2.1 s behind | 1,700–2,410 / 1,490–2,130 |
| 6 | 22 s | once, 2.0 s behind | 27–29 / 33–36 / 62 ms | three times, 2.0–2.1 s behind | 1,490–2,380 / 960–2,220 |

Build times are the server console's own timestamps. The tick figures are 100-tick windows sampled at
30, 60 and 90 s; Minecraft's "can't keep up" warning (two seconds behind schedule, at most once every
15 s) fills the gap between them, and it says the six-ship fight is **not** as smooth as its p95: it fell
two seconds behind about every 40 s. Where those stalls come from was not investigated in this issue.
The round was asked for eight; six is `ShipSpawnService.MAX_SPAWNED`, the developer spawn command's cap,
and two spawns were refused (the script now treats that refusal as one and asks for six). The ships
engaged: one of the six fired 201 beam volleys and pressed torpedo salvo 48 times (192 presses were
answered that nothing could fire yet), and fought seven targets until its sensors lost them; none was
destroyed in the 90 s.

**Before run 8, building an Endeavour froze this server for 20–38 s whenever players were online**,
and once passed the 60 s watchdog. The cause was Minecraft's default `sync-chunk-writes=true` on the
R710's disk, where a synchronous 4 KiB write takes 23 ms — found by thread dumps, proven by an A/B, and
recorded with the owner's decision in [`live/r710-build-stall.md`](live/r710-build-stall.md).

## What did not run

- **Nothing draws the sky.** Clients receive and decode their projection; no renderer draws it.
- **No hull is relocated.** ADR-0001 found no approved teleport contract in Valkyrien Skies 2.4.11,
  so `ShipRelocationPort.unsupported()` is the live implementation; a hull flies across a sector
  line, but D7's relocation is proven only against the fake adapter.
- **No chunk ticket is taken.** `SectorActivity` decides which sectors would hold one; binding that to
  a Minecraft `TicketType` is platform work for a later issue.
- **One run, no gate.** The live figures are one run on one host; nothing in CI asserts them (#234).
- **No hand flight.** The Helm flew on its autopilot, driven by developer commands, and the players
  were put aboard with `/tp`.

## Gate-failure experiments

The repository's `scripts/gate-failure-experiments.sh` proves each committed gate
still fails on a seeded defect. This issue adds no new gate, so it adds no new
experiment. What it does add is three defects its own tests caught before any
review saw them, which is the same evidence in a different form:

| Defect | Found by | Fix |
|---|---|---|
| `SectorIndex.chebyshevDistanceTo` returned `int`, so the distance between extreme indices wrapped to a negative | `SectorLayoutTest.chebyshevDoesNotOverflow` | Returns `long`; the test now asserts the exact 4,294,967,295 |
| `MAX_ENVELOPE_METRES` of 7,500,000 missed the stated quarter of Minecraft's 29,999,984 m limit by sixteen metres | `SectorLayoutTest.envelopeIsFarInsideMinecraft` | Cap lowered to 7,000,000, standard envelope to ±6,500,000 |
| Per-observer interest scanned every registered system rather than the observer's neighbourhood | `SpaceInterestManagerTest.measuredInterestCost` | `CelestialRegistry` indexes systems by anchor sector; 140 µs to 43 µs |
