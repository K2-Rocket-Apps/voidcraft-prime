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

All of the above pass on this branch, **except** one pre-existing gate
experiment. `scripts/gate-failure-experiments.sh` reports
`FAIL client-only-packaging: gate exited 0 but the seeded defect should have
failed it` — experiment 11 of 16, which deletes every Java source under
`voidcraft-adapter-fabric-client` and `voidcraft-client` and expects
`verifyClientOnlyPackaging` to notice. It does not; it reports "22 client-only
entries are kept off the server" and exits 0, because resource and mixin entries
still populate the client source set after the Java is gone.

**This is not caused by Issue #37, and it was checked rather than assumed.**
Reproduced on the base commit `76233cd` in a clean worktree:

```bash
git worktree add --detach /tmp/base37 76233cd
find /tmp/base37/modules/voidcraft-adapter-fabric-client \
     /tmp/base37/modules/voidcraft-client -name '*.java' -delete
cd /tmp/base37 && ./gradlew verifyClientOnlyPackaging   # BUILD SUCCESSFUL, exit 0
```

Issue #37 touches neither of those modules. The experiment needs a stronger
seeded defect — deleting the client resources as well as the sources — and that
is a fix to the harness, belonging to whoever owns it rather than to this issue.
It is reported here rather than left for CI to surface.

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
| Prototype demonstrates a moving ship plus two clients at representative large coordinates with measured precision/render/network behaviour | **Partly met, and this is the criterion that keeps ADR-0025 at Proposed.** `SpaceLargeCoordinateIntegrationTest.waypointsAcrossTheEnvelope` puts a real fake-adapter hull at five waypoints out to 6,499,000 m with two server-side observers 5 km apart, measuring the ship-local round trip through the real `ShipFrame` at each; output below. `interestIsPerObserver` proves two observers in different sectors get different skies and that the far one gets none. **What is not met:** the hull is repositioned, not flown under thrust with physics stepping; the "two clients" are two observer positions the server holds, with no client and no connection; the prototype never touches `SkyProjector`, so no network behaviour is exercised; and render behaviour cannot be measured headless. A reviewer flagged the earlier wording here as overstating this, and it has been corrected rather than defended |
| Selected architecture has rejected options, migration path, and unresolved risks documented | ADR-0025 `Rejected options` (eight, each with what would reopen it), `Migration path` (five items, including why there is no data to migrate and why the version-1 codec path exists anyway), `Honest gaps` (eleven) |

## Required tests and experiments to evidence

| Required test / experiment | Where |
|---|---|
| Large-coordinate transform/physics/render precision prototype on supported backends | `LargeCoordinatePrecisionTest.precisionLadder` (five rungs against a `BigDecimal` reference) and `SpaceLargeCoordinateIntegrationTest.flightAcrossTheEnvelope` (through a real hull's frame). **Physics and render precision on a live backend did not run** — see below |
| Two-client near/far interest and origin/region transition | `SpaceLargeCoordinateIntegrationTest.flightAcrossTheEnvelope` (two observers at every waypoint, agreeing) and `interestIsPerObserver` (two observers in different sectors, disagreeing, with the far one seeing nothing). Region transition is `transitionAcrossSectorsAndRecovery`. **Two live clients did not run** |
| Save/restart, disconnect/reconnect, unloaded destination, interrupted transfer, and rollback | Save/restart is `SpacePersistenceTest.Restart.interruptedTransferRecovers`: prepare, save through `FileSpaceStore`, load, `requireLayout`, restore into a **fresh** `SectorActivity` and pipeline, recover — the whole chain, not two halves that never meet, which is what a reviewer found the earlier evidence to be. Also `Store` (save, reload, overwrite, corrupt file preserved). Reconnect: `SpaceLargeCoordinateIntegrationTest.reconnect` and `SkyProjectorTest.reconnect`. Unload: `unloadReleasesTheSector`; **unloaded destination** is `transitionIntoADormantDestination`, which proves a reservation wakes a dormant destination and holds it through the move. Interrupted transfer: the restart test above, plus `transitionAcrossSectorsAndRecovery` on a live pipeline. Rollback: `SpaceTransitionPipelineTest.Recovery.recoverPrepared`, `Idempotency.rollbackTwice`, `RelocationRefused.declinedThenRolledBack`, `commitAfterUnload` |
| Celestial registry serialization/migration and invalid reference recovery | `SpacePersistenceTest.RoundTrip` (exact, at the coordinate bound, empty, deterministic), `Migration` (a real version-1 file loads cold; a newer schema is refused; a file written under a different sector lattice is refused rather than reinterpreted), `Refusals` (checksum, truncation, short frame, absurd length, over-cap length, unknown enum ordinal). Invalid reference recovery is `CelestialRegistryTest.Load` — including that a quarantined body is **held** and round-trips through the file (`quarantineHoldsTheBody`, `Restart.quarantinedBodiesRoundTrip`), which it did not before a reviewer pointed out the first save would have deleted it |
| Chunk/activity, render LOD, memory, tick, and bandwidth measurements | Activity and LOD are covered above and measured by `issue-37-interest` and `issue-37-prototype`. **Memory, tick, and bandwidth were not measured** — see below |
| Adversarial review of the claims themselves | `review/` reviewer B, whose entire brief was cross-checking every number and every "this test proves X" against the test. It found ten false or overstated claims, including a published benchmark figure that did not reproduce |
| Independent architecture/physics review | [`review/`](review/README.md). Two same-family reviewers in separate contexts with deliberately different briefs found **disjoint** defect sets — one arithmetic and state-machine bugs, one false claims and dead surface — and every finding was fixed and re-verified by execution, or recorded as accepted-and-not-fixed with the reason. **Cross-model review did not happen**; AGENTS.md records that it is not required unless the repository owner asks, including on an issue carrying `review:cross-model`, and this issue does carry it |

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
container, not reference hardware — no reference server is registered, which is
the blocker VISION.md has carried since ADR-0003 — so the numbers above are a
shape rather than a gate.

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

## What did not run

Stated plainly, because AGENTS.md prefers an honest incomplete result to a false
completion claim, and because ADR-0025's `Honest gaps` section is the same list.

- **No live dedicated-server, two-client run, and no flight.** This environment
  is headless. Everything above ran against the fake adapter, the same absence
  Issues #12, #13, #18, and #19 documented for their own subsystems. This is why
  acceptance criterion 6 is recorded as partly met and ADR-0025 stays Proposed.
- **Nothing is wired into a tick loop.** No module outside these packages
  constructs any of this code. Issue #38 is the consumer.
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
