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
```

Suite sizes, as reported by the JUnit XML on the run that produced the numbers
below:

| Suite | Cases |
|---|---|
| `dev.voidcraft.model.space.SectorLayoutTest` | 22 |
| `dev.voidcraft.model.space.SpaceTransitionTest` | 6 |
| `dev.voidcraft.model.space.LargeCoordinatePrecisionTest` | 2 |
| `dev.voidcraft.model.celestial.CelestialGeometryTest` | 35 |
| `dev.voidcraft.domain.space.CelestialRegistryTest` | 20 |
| `dev.voidcraft.domain.space.SectorActivityTest` | 15 |
| `dev.voidcraft.domain.space.SpaceInterestManagerTest` | 11 |
| `dev.voidcraft.domain.space.SpaceTransitionPipelineTest` | 26 |
| `dev.voidcraft.persistence.space.SpacePersistenceTest` | 15 |
| `dev.voidcraft.replication.space.SkyProjectorTest` | 10 |
| `dev.voidcraft.adapter.fake.SpaceLargeCoordinateIntegrationTest` | 5 |
| **Total** | **167** |

## Acceptance criteria to evidence

| Criterion | Evidence |
|---|---|
| ADR compares options against precision, VS compatibility, chunks, multiplayer, persistence, rendering, navigation, planets, warp, and operations | ADR-0025 D1's four-column table covers all ten criteria by row. The decision turns on one of them: ADR-0001 found no approved teleport contract in Valkyrien Skies 2.4.11, so both per-dimension options need a capability the qualified engine does not have. `Rejected options` names each loser, why, and what would reopen it |
| Coordinate/origin/scale units, bounds, transforms, and large-distance precision policy are explicit | ADR-0025 D2 and D3. Units: world metres (`double`) and registry metres (exact `long`). Bounds: `SectorLayout.MAX_ENVELOPE_METRES` = 7,000,000 with a standard envelope of ±6,500,000, and `CelestialPoint.MAX_METRES` = 4e18. Transforms: `SectorLayout.sectorOf`/`centreOf` and `SystemDescriptor.worldPointOf`/`celestialPointOf`. Policy: **under 2 nm** round-trip and exact-reference error anywhere inside the envelope, asserted by `LargeCoordinatePrecisionTest.precisionLadder` — which also asserts error *grows* with the anchor, so the envelope justifies itself. `SectorLayoutTest.centresRoundTrip` and `partitionIsTotal` prove the lattice is exact and seamless; `boundariesAreHalfOpen` pins the boundary rule on both signs |
| Celestial registry schema and ownership/loading/persistence lifecycle are defined | ADR-0025 D3, D4, D5, D8. Schema: `CelestialKey`, `CelestialKind`, `CelestialBody` (exactly one of an orbit and a fixed position, enforced in the constructor), `OrbitElements` (all-integer), `SystemDescriptor`. Ownership: server game thread, `CelestialRegistry` is the only writer, and `SpaceInterestManagerTest.noRegistryCoordinates` proves structurally that no registry position can reach a client. Loading: `CelestialRegistry.load` admits in passes and quarantines what will not resolve — `CelestialRegistryTest.Load` (`outOfOrderLoad`, `danglingReferenceIsQuarantined`, `cycleIsQuarantined`, `repair`). Persistence: `SpaceCodec` at schema 2 with a version-1 migration, checksum framing, and a newer-version refusal |
| Chunk/activity/interest/LOD strategy prevents the whole system from remaining loaded or replicated | ADR-0025 D5 and D6. Nothing celestial is ever loaded: `LodPolicy.lodFor` cannot return `SIMULATED` at any angular size, asserted by `CelestialGeometryTest.simulatedIsNeverChosenByAngle` across the whole range. Sectors: `SectorPolicy` caps 32 hulls a sector and 64 active sectors, `SectorActivityTest.Dormancy` proves an emptied sector deactivates after its grace and that returning inside the grace cancels it, and `Capacity` proves reservations are refused at both caps. Interest: `SpaceInterestManagerTest.neighbourhoodExcludesDistantSystems` and `measuredInterestCost` — 201 registered systems, 2 visible, and the count is 2 not 201. Replication: `SkyProjectorTest.coalescing` proves a settled observer is sent nothing between refresh buckets, and `truncationIsDisclosed` proves a bounded list is not presented as a complete one |
| Transition transaction and recovery hooks cover unload, reconnect, failure, and future orbit/warp | ADR-0025 D7. `SpaceTransitionPipelineTest` — `HappyPath` (prepare reserves without moving, commit moves, settle releases), `Idempotency` (commit twice calls the engine once; settle and rollback twice release one reservation), `Refusals` (six named refusals including stage order in both directions), `RelocationRefused` (the qualified engine's port declines, the hull does not move, the transition stays prepared and can still be rolled back; a port that lands the hull elsewhere throws `ShipApiContractViolation`), `Recovery` (prepared rolls back, committed settles, recovery is idempotent, restored transitions retake reservations and continue their ids, terminal ones are pruned). Unload and reconnect are `SpaceLargeCoordinateIntegrationTest.unloadReleasesTheSector` and `reconnect`. Future warp plugs into the same `ShipRelocationPort` |
| Prototype demonstrates a moving ship plus two clients at representative large coordinates with measured precision/render/network behaviour | `SpaceLargeCoordinateIntegrationTest.flightAcrossTheEnvelope` — a real fake-adapter hull flown to five waypoints out to 6,499,000 m with two observers 5 km apart, measuring the ship-local round trip through the real `ShipFrame` at each. Output below. `interestIsPerObserver` proves two observers in different sectors get different skies and that the far one gets none. **Precision and interest are measured; render and network behaviour are not — see "What did not run"** |
| Selected architecture has rejected options, migration path, and unresolved risks documented | ADR-0025 `Rejected options` (eight, each with what would reopen it), `Migration path` (five items, including why there is no data to migrate and why the version-1 codec path exists anyway), `Honest gaps` (seven) |

## Required tests and experiments to evidence

| Required test / experiment | Where |
|---|---|
| Large-coordinate transform/physics/render precision prototype on supported backends | `LargeCoordinatePrecisionTest.precisionLadder` (five rungs against a `BigDecimal` reference) and `SpaceLargeCoordinateIntegrationTest.flightAcrossTheEnvelope` (through a real hull's frame). **Physics and render precision on a live backend did not run** — see below |
| Two-client near/far interest and origin/region transition | `SpaceLargeCoordinateIntegrationTest.flightAcrossTheEnvelope` (two observers at every waypoint, agreeing) and `interestIsPerObserver` (two observers in different sectors, disagreeing, with the far one seeing nothing). Region transition is `transitionAcrossSectorsAndRecovery`. **Two live clients did not run** |
| Save/restart, disconnect/reconnect, unloaded destination, interrupted transfer, and rollback | `SpacePersistenceTest.Store` (save, reload, overwrite, corrupt file preserved). Reconnect: `SpaceLargeCoordinateIntegrationTest.reconnect` and `SkyProjectorTest.reconnect`. Unload: `unloadReleasesTheSector`. Interrupted transfer: `transitionAcrossSectorsAndRecovery` kills the server between commit and settle and recovery rolls forward. Rollback: `SpaceTransitionPipelineTest.Recovery.recoverPrepared`, `Idempotency.rollbackTwice`, `RelocationRefused.declinedThenRolledBack` |
| Celestial registry serialization/migration and invalid reference recovery | `SpacePersistenceTest.RoundTrip` (exact, at the coordinate bound, empty, deterministic), `Migration` (a real version-1 file loads cold; a newer schema is refused), `Refusals` (checksum, truncation, short frame, absurd length, unknown enum ordinal). Invalid reference recovery is `CelestialRegistryTest.Load` |
| Chunk/activity, render LOD, memory, tick, and bandwidth measurements | Activity and LOD are covered above and measured by `issue-37-interest` and `issue-37-prototype`. **Memory, tick, and bandwidth were not measured** — see below |
| Independent architecture/physics review | Recorded in [`review/`](review/README.md) |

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

`SpaceInterestManagerTest.measuredInterestCost`, 2000 iterations, one observer,
radius 2 (125 sectors):

```
issue-37-interest registryBodies=202 registrySystems=201 radius=2 projected=2 meanMicros=43
```

**The first run of this benchmark reported 140 µs**, because per-observer
interest was scanning every registered system to find the ones in the
neighbourhood. The measurement is what found it; `CelestialRegistry` now indexes
systems by anchor sector and the figure above is after that fix. 43 µs is the
cost of one observer's full refresh — not a per-tick cost, since `SkyProjector`
coalesces on registry revision and refresh bucket.

This is a container measurement, not reference hardware. No reference server is
registered, so it is a shape rather than a gate.

### The prototype flight

`SpaceLargeCoordinateIntegrationTest.flightAcrossTheEnvelope` — one fake-adapter
hull, two observers 5 km apart, five waypoints:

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

## What did not run

Stated plainly, because AGENTS.md prefers an honest incomplete result to a false
completion claim, and because ADR-0025's `Honest gaps` section is the same list.

- **No live dedicated-server, two-client run.** This environment is headless.
  Everything above ran against the fake adapter, the same absence Issues #12,
  #13, #18, and #19 documented for their own subsystems.
- **No hull can change sector on the qualified engine.** ADR-0001 found no
  approved teleport contract in Valkyrien Skies 2.4.11, so
  `ShipRelocationPort.unsupported()` is the live implementation. The transaction
  is proven against both a port that can move a hull and the one that cannot;
  what is unproven is a real Valkyrien Skies hull moving.
- **No chunk ticket is taken.** `SectorActivity` decides which sectors would hold
  one. Binding that to a Minecraft `TicketType` is platform work for a later
  issue, so the chunk budget is a decision rather than an enforcement.
- **Render behaviour was not measured.** ADR-0025 D6 specifies what a client is
  sent and why it is drawable at any distance; nothing draws it.
- **Bandwidth was not measured.** The projection is bounded by construction (64
  bodies maximum) and coalesced, but no byte count was taken, so ADR-0003's
  network budget is not yet checked against it.
- **Memory and tick cost were not measured.** The bounds exist and are enforced;
  the occupancy under them has not been profiled.
- **No physics-backend precision run.** ADR-0011's force and cadence work was
  done on a live server; this issue's precision figures are pure-arithmetic ones
  through `ShipFrame`, not Krunch integrating at 6.5e6 m.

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
