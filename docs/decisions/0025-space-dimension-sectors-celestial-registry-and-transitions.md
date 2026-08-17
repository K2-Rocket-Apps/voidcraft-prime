# ADR-0025: One space dimension, a fixed sector lattice, a celestial registry, and staged transitions

- **Status:** **Proposed** — sector, coordinate, orbit, registry, interest, transition,
  persistence, replication, and fake-adapter prototype suites run on every `./gradlew build`.
  Two independent same-family reviews with different briefs found blockers that were fixed and
  re-verified by execution; see [`review/`](../../verification/issue-37-space-architecture/review/README.md).
  **Not accepted**: acceptance criterion 6 is only partly met, and the honest gaps below say
  which parts.
- **Decision date:** 2026-08-17
- **Owner:** [Issue #37](https://github.com/CrazyMan28/voidcraft-prime/issues/37)
- **Prerequisites:** [ADR-0001](0001-toolchain-vs-physics-baseline.md),
  [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md)
- **Verification harness:** `SectorLayoutTest`, `SpaceTransitionTest`,
  `LargeCoordinatePrecisionTest`, `CelestialGeometryTest`, `CelestialRegistryTest`,
  `SectorActivityTest`, `SpaceInterestManagerTest`, `SpaceTransitionPipelineTest`,
  `SpacePersistenceTest`, `SkyProjectorTest`, and `SpaceLargeCoordinateIntegrationTest`
  on every `./gradlew build`

## Context

Voidcraft needs somewhere for ships to be. Issue #37 asks for a world topology
that survives large distances, moving Valkyrien Skies hulls, multiplayer
interest, saves, rendering, and later planets and warp — chosen and prototyped
before content is built on top of it.

Three facts from earlier records constrain the answer more than anything about
space does.

1. **[ADR-0001](0001-toolchain-vs-physics-baseline.md) found no teleport
   contract.** Valkyrien Skies 2.4.11 publishes `unsafeSetTransform` as
   JetBrains `@Experimental`, and the record is explicit that it "does not supply
   a safe teleport transaction" and that "create/delete/teleport implementation
   APIs are internal". Moving a hull *at all* is unimplementable on the qualified
   engine; moving one between dimensions is further out of reach still.
2. **Minecraft stores world coordinates to about ±29,999,984 m**, and Valkyrien
   Skies allocates each ship a shipyard chunk claim elsewhere in the same level.
   The playable coordinate range is a shared, finite resource.
3. **[ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md) already
   fixed the coordinate model** — five named spaces, anchored transforms,
   differences taken before rotation — and measured its precision. Anything here
   has to compose with that rather than replace it.

Astronomical distances do not fit in any of that. One astronomical unit is
1.496e11 m; the nearest star is 4e16 m. Neither is a number Minecraft can hold,
and 4e16 is past the point where a `double` resolves whole metres.

## Scope

In: the choice of dimension topology, the coordinate/origin/scale policy, the
celestial registry's schema and lifecycle, chunk/interest/LOD strategy, the
transition transaction and its recovery, and a prototype measuring precision and
interest at representative distances.

Out: planets with surfaces, a galaxy map UI, warp, procedural generation,
seamless spherical terrain, and any in-game content. This record decides where
things are and what it costs to know that; it builds nothing to look at.

## Decision D1 — One space dimension, partitioned into sectors

The four options in the issue, against the criteria it names:

| | One space dimension | Per-system dimensions | Per-player instanced regions | Hybrid: dimension + data registry |
|---|---|---|---|---|
| **VS compatibility** | Ships never change dimension | **Fatal** — needs a cross-dimension ship transfer no VS release publishes | Same fatal problem, per instance | Same as one dimension |
| **Precision** | Bounded by the envelope, measured below | Each dimension small, so better | Better still | Bounded by the envelope |
| **Chunks** | Bounded by sector activity | Bounded per dimension, but every dimension costs a `ServerLevel` | Bounded, but multiplied by instances | Bounded by sector activity |
| **Multiplayer** | One shared reality | Shared within a system, hard across | **Fatal** — breaks design pillar 9 | One shared reality |
| **Persistence** | One registry file, one world save | A region folder per system | Per-instance saves that must reconcile | One registry file |
| **Rendering** | Needs an LOD answer for far bodies | Needs it too, plus a sky per dimension | Needs it too | Needs it too, answered in D6 |
| **Navigation/warp** | A transition inside one dimension | A dimension change per jump | Instance handoff | A transition inside one dimension |
| **Planets later** | A planet is a dimension when it gets a surface | Already a dimension | Unclear | A planet is registry data until it gets a surface |
| **Operations** | One level to inspect | N levels, N tick loops | Unbounded levels | One level to inspect |

**Selected: one space dimension with a fixed sector lattice, plus a celestial
registry that is data rather than block worlds.** That is the hybrid column, and
the reason it wins is not elegance — it is that the two per-dimension options
require a capability the qualified engine does not have. A design whose ordinary
case is "the engine cannot do this" is not a design.

A sector is a bookkeeping partition of the one dimension, not a place. Nothing
about a sector boundary is visible in-world; what changes at one is which chunk
tickets the server holds and which hulls it replicates to whom.

## Decision D2 — A symmetric integer lattice, and an envelope far inside Minecraft's

`SectorLayout(spanMetres, maxIndexMagnitude, maxNeighbourhoodRadius)`. Sector
`i` on an axis covers `[i·span − span/2, i·span + span/2)`, so sector centres are
exact integers and the lattice is symmetric about the dimension origin. The span
is required to be even, because half of it must be an exact integer for the
mapping to be integer arithmetic rather than a double division that can land on
the wrong side of a boundary.

Production layout: **1000 km sectors, 13 on a side, envelope ±6,500,000 m**, and
a hard cap of ±7,000,000 m on any configuration.

Two reasons for stopping at under a quarter of Minecraft's ±29,999,984 m:

- Valkyrien Skies puts shipyard claims elsewhere in the same level. Spending the
  whole coordinate range on the space ships fly through would collide with the
  space their blocks live in.
- The published precision figure has to be a bound on something. Measured on a
  4-vCPU Linux container under OpenJDK 17.0.19, over a ±128 m ship-scale grid
  through a non-identity `ShipFrame`, against a `BigDecimal`-exact reference:

```
issue-37-precision rung=origin    anchor=0.0 m        roundTripMax=5.684e-14 m referenceGapMax=3.661e-14 m
issue-37-precision rung=sector-1  anchor=1000000.0 m  roundTripMax=8.084e-11 m referenceGapMax=1.296e-10 m
issue-37-precision rung=sector-4  anchor=4000000.0 m  roundTripMax=3.133e-10 m referenceGapMax=5.117e-10 m
issue-37-precision rung=envelope  anchor=6499999.0 m  roundTripMax=6.509e-10 m referenceGapMax=1.107e-09 m
issue-37-precision rung=mc-limit  anchor=29999984.0 m roundTripMax=2.548e-09 m referenceGapMax=3.778e-09 m
```

**Published policy: round-trip and exact-reference error stay under 2 nm anywhere
inside the envelope.** That is nine orders below block resolution, and it is a
bound with under a factor of two of headroom rather than a comfortable one.
`LargeCoordinatePrecisionTest` asserts both figures *and* asserts that error grows
with the world anchor — a test that only checked a loose tolerance would pass at
any envelope and would therefore justify none.

**There is no floating origin and no rebasing.** Rebasing would have to move every
hull, every player, and every chunk claim atomically, through the teleport
contract ADR-0001 could not find; and a rebasing epoch would have to be agreed
between a save file, a reconnecting client, and the server. A fixed lattice needs
none of that, and the measurement above says it does not need to.

## Decision D3 — Registry coordinates are exact `long` metres, projected into the world by a per-system scale

`CoordinateSpace` gains a sixth member, `CELESTIAL`, extending ADR-0006 D2's
five. `CelestialPoint(long x, long y, long z)` is whole metres, bounded to
±4e18 m — about 423 light-years, and under half of `Long.MAX_VALUE` (4.611e18),
so the difference of any two registry points fits in a `long` and can never
overflow.

**`long`, not `double`, and the reason is multiplayer rather than tidiness.** A
double loses whole-metre resolution above 2^53 m — under one light-year — so a
registry in doubles would give a save file, two servers, and a reconnecting
client three different answers for the same star, diverging with distance.
Integers serialise bit-for-bit and compare without a tolerance.

`SystemDescriptor(key, origin, anchorSector, metresPerWorldMetre)` maps one
system into the dimension: its origin sits at the centre of its anchor sector,
and registry offsets are divided by the scale factor to reach world metres. At
1:100,000 an astronomical unit is 1,495,979 world metres — a real flight across a
real sector rather than a loading screen, and the factor is per system so a dense
inner system and a wide binary can each get a playable scale.

The conversion is lossy in exactly one direction and says so: world→registry
quantises to `metresPerWorldMetre` metres, ties away from zero so that symmetric
world positions give symmetric registry positions. That quantum is the accuracy
of any statement about where a ship is in registry terms, and it is published
rather than hidden in a rounding mode. A projection that would leave the envelope
is **refused, never clamped** — clamping would put two bodies at one world point
and let a ship arrive at the wrong one.

## Decision D4 — Orbits are integer elements evaluated as a pure function, in `StrictMath`

`OrbitElements(parent, radiusMetres, periodTicks, phaseTicksAtEpoch,
inclinationMilliradians, ascendingNodeMilliradians)` — every field an integer.
`CelestialEphemeris.positionAt(parent, orbit, tick)` is a pure function: nothing
integrates, nothing accumulates, nothing is stored.

That is what makes celestial simulation cost **zero per tick**. A body's position
is computed when somebody looks, from data that never changes, so a system with
nobody in it costs nothing at all and a reconnecting client agrees with the
server without being told anything.

`StrictMath`, not `Math`: `Math.sin` is permitted a 1-ulp error and may differ
between JVMs and platforms, while `StrictMath.sin` produces the same bits
everywhere. One ulp at 1e13 m is about two millimetres — invisible alone, and
exactly the sort of divergence that becomes "the client and the server put the
station in different places" once anything exact is built on it.

Circular rather than eccentric, for now: a circle needs no root-finding, so one
evaluation is a fixed handful of operations. Angles are milliradians, and the
record publishes what that costs — 1571 milliradians is the closest representable
quarter turn and overshoots π/2 by 2.04e-4 rad, which puts a 1e8 m orbit 2 m
short of the pole and 20 km off the plane. `CelestialGeometryTest` asserts those
figures exactly, so changing the quantum has to change that line.

Rounding is half-away-from-zero rather than `Math.round`'s tie-to-positive-
infinity: an orbit crosses zero on two axes every revolution, and the asymmetry
would show as half-metre jitter at the crossings. It is implemented by rounding
the magnitude and restoring the sign, not as `(long) (value + 0.5)` — a reviewer
found the latter, which is the defect `Math.round` itself was fixed for in Java
7, and which rounded the largest double below a half up to one.

## Decision D5 — The registry is server-owned data, validated in, quarantined on load, and bounded everywhere

`CelestialRegistry` holds systems, bodies, and orbits — no loaded chunks, no
per-tick state, and nothing a client supplied. A client never adds, moves, or
names a body, which makes "clients cannot choose coordinates" structural rather
than a convention.

**Validation happens on the way in.** An orbit whose parent is missing, in
another system, deeper than the configured chain, or wide enough to leave the
registry bound is refused at registration. Requiring the parent to be admitted
first also makes the orbit graph **acyclic by construction**, which is why there
is no `ORBIT_CYCLE` fault code and no cycle check in the evaluation path — a code
no operation can return would be a placeholder, and AGENTS.md forbids those.

**Load is the one path where invalid references are expected.** A content update
can remove a body another body's orbit named. Refusing the whole file would take
a working save down over one dangling key; dropping the body silently would lose
data. Instead it is **quarantined** — kept, excluded from every query, and
reported in a `RegistryLoadReport` — so an operator can repair the reference and
a later boot re-admits it. A persisted *cycle* presents as a set of bodies whose
parents never resolve, and every member is quarantined.

Bounds: `RegistryLimits` caps systems (512), bodies (8192), and orbit-chain depth
(4, hard maximum 8). `SectorPolicy` caps hulls per sector (32) and active sectors
server-wide (64), with a 200-tick dormancy grace so a hull crossing a boundary
and coming straight back does not make the server drop and retake a chunk ticket
twice in a second.

**Sector activity distinguishes a fact from a request**, and this is the one place
the design deliberately allows going over budget. A hull that drifts across a
boundary under its own thrust is reporting a fact: `placeShip` accepts it even
when the destination is at its hull count, because refusing would make the record
disagree with the world, which is worse. Capacity is enforced at `reserve` — the
call a transition makes before anything moves — and drift that pushes a sector
over budget is named in every `SectorTickResult` until it clears, so it is visible
rather than absorbed.

**Nothing about celestial data implies a loaded block world.** A planet is
registry data and a rendered projection until a later issue gives it a surface.
`SpaceLod` has three levels and none of them means loaded chunks; an earlier
revision carried a fourth, `SIMULATED`, that nothing could produce, and a
reviewer correctly called it the placeholder this record spends a paragraph
forbidding. It comes back with the code that assigns it. Hulls and emplaced
stations occupy blocks and are tracked by `SectorActivity`, which does not deal
in levels of detail.

## Decision D6 — Interest is a sector neighbourhood; detail is angular size; a client gets directions, not coordinates

`SpaceInterestManager.project(observerPosition, radiusSectors, tick)` returns an
`InterestSet`. The work is bounded three times: candidate systems come from an
index keyed by anchor sector over a capped neighbourhood (radius ≤ 2 in the
standard layout, hard maximum 4); each candidate's bodies are evaluated through
the registry's per-tick memo; and the result is truncated to the policy cap after
sorting by apparent size, with the number dropped reported so a client can say
"and more" rather than presenting a bounded list as complete.

Measured with 201 systems registered across many far sectors, of which two are
visible to the observer, after 500 warm-up calls, over 2000 timed calls:

```
issue-37-interest registryBodies=202 registrySystems=201 radius=2 projected=2 minUs=14 p50Us=18 p95Us=40 maxUs=471
```

The assertion that matters is not the timing — it is `projected=2`: 199 systems
the observer cannot see cost nothing, because `CelestialRegistry` indexes
systems by anchor sector. **Writing the benchmark is what revealed that
per-observer interest had been scanning every registered system**; the index was
added in response.

**No before/after figure is published, and an earlier revision of this record
published one.** A reviewer ran that single-mean harness four times and got
89–210 µs, which is not a distribution a 43-vs-140 comparison can be drawn from.
The harness now warms up and reports percentiles, there is no timing assertion,
and there is no reference server registered — ADR-0003's standing blocker — so
the figures above are a shape on one container, not a gate.

Detail is chosen by **angular radius, not distance**: a star a light-year away and
a station a kilometre away are the same amount of screen and the same amount of
work, and distance thresholds would need retuning for every new body size.
`LodPolicy.standard()` is 2e-5 rad (about four arcseconds) to be drawn at all,
1e-3 rad for a shell disc, 2e-2 rad for real geometry, and 64 objects maximum.

**A `CelestialProjection` carries a unit direction, an angular radius, and a
level of detail. Nothing else.** That is also how large coordinates stop being a
rendering problem: a body 1e13 m away has no representable `float` position, but
a unit direction and an angle do at every distance, so the client draws it on a
shell of its own choosing and no vertex is ever emitted at a magnitude a `float`
cannot hold.

An earlier revision also carried a projected distance, "for instruments and for
sorting". A reviewer pointed out that this made the claim above false: a client
knows its own position, so `observer + direction × distance` is the body's exact
world coordinate, and the projection was a complete position list in polar form.
The field is gone. A later navigation issue that wants a range reading should
disclose it under its own authority check, not as a side effect of drawing the
sky.

## Decision D7 — A sector transition is a three-stage transaction, and after commit there is no way back

`prepare` reserves the destination. `commit` re-checks that the hull is still
loaded, performs the relocation through `ShipRelocationPort`, and records the
hull's new sector. `settle` releases the reservation. Each stage is idempotent on
its own outcome, and `restore` is idempotent too, so a caller that retries after
an interruption cannot double-move a hull, double-release a reservation, or —
the case a reviewer found — take two reservations on a retried load and give one
back, leaving the destination permanently non-dormant.

The unsettled set is keyed by `TransitionId`, not by `ShipKey`. A ship-keyed
index silently drops a second in-flight transition for one hull, and a persisted
file can carry that shape; the dropped record then leaks its reservation while
`unsettled()` reports nothing in flight. That was a review finding too.

**`prepare` takes a caller-supplied arrival point and checks it only against the
envelope and capacity.** Destination authorisation — who may send a hull where —
is not in this pipeline and has no live caller yet. The seam is named here rather
than left implicit: whatever wires this into the tick loop owns that check, the
way `StationProtocol` owns ADR-0018's ten validation stages.

**Recovery is decided by stage alone**: a prepared transition rolls back because
nothing moved; a committed one settles because something did. Every unsettled
transition resolves one way or the other, which is what makes running recovery on
every boot safe.

`TransitionStage.COMMITTED` has exactly one successor. Undoing a committed move
would need a second relocation through the same port that may be unavailable, and
a rollback that failed halfway would leave the hull somewhere neither sector had
reserved. After commit the only direction is forward.

The reservation is held from prepare through to settle rather than dropped at
commit. Between those stages the destination counts the hull twice. That
over-counts capacity for a tick or two, which is the safe direction: the
alternative is a window in which a second transition reserves the place this one
is in the middle of using.

**`ShipRelocationPort` is a port because on the qualified engine it cannot be
implemented.** `ShipRelocationPort.unsupported()` declines with
`RELOCATION_UNSUPPORTED`, because ADR-0001 found no approved teleport contract in
Valkyrien Skies 2.4.11. It is the implementation a Valkyrien Skies adapter will
bind when this pipeline is wired into the tick loop; **nothing binds it today**,
and an earlier revision of this record called it "a real production
implementation with a real producer", which a reviewer correctly flagged as
untrue of code no production path reaches. What is true is that the transaction
around it is exercised against both a port that can move a hull and that one, and
`SpaceTransitionPipelineTest.RelocationRefused` proves a declined commit leaves
the hull where it was, keeps the transition prepared, and can still be rolled
back. A port that reports success and lands the hull somewhere else is a
`ShipApiContractViolation` and is thrown, per ADR-0006 D9 — no fault code
describes a record and a world that disagree.

Every stage and every refusal writes a `CausalOutcome.SectorTransition` entry on
`InvalidationTopic.SPACE_TOPOLOGY`, once per stage and never per tick: a hull
that never crosses a boundary appends nothing at all.

## Decision D8 — What is persisted, what is replicated, and what neither of them carries

**Persisted** (`space.dat`, one per world): the registry — quarantined bodies
included, so a repairable reference is not deleted by the first save after the
load that quarantined it — and the transitions that were in flight. The file
records the sector layout it was written under, and `SpaceSnapshot.requireLayout`
refuses a mismatch rather than reinterpreting every anchor and endpoint under a
different lattice. Both of those were review findings: the quarantine held only
a key and a fault, and the layout fields were written, read back, and compared to
nothing. The outer frame matches identity, components, power, and
shields — 8-byte CRC-32, 4-byte schema version, body — and a newer version is
refused rather than guessed at, per ADR-0008 D7. Version 1 is the registry alone;
version 2 appends in-flight transitions, and a version-1 file loads with none,
which is correct because a build that could not write transitions could not have
left one half-finished.

**Ship residency is deliberately not persisted.** Where a hull is comes from the
hull, through the Ship API, on the tick it loads. A second copy could disagree
with the first.

**Replicated**: a `SkyProjection`, coalesced on `(registry revision, refresh
bucket)`, so an observer sitting still in an unchanged system is sent one
projection and then nothing until the registry changes or their interval elapses.
Orbits keep moving so a projection is never permanently suppressed, but a sky
whose fastest object crosses a pixel in seconds does not need one update a tick.

An observer the server has not placed receives `SkyProjection.omitted()` — not a
default position, not the origin's sky. A client cannot supply coordinates, so an
observer with no server-held position has no sky, and the omission says exactly
that.

## Rejected options

- **Per-system dimensions.** Every departure would need a cross-dimension ship
  transfer that no qualified Valkyrien Skies release publishes, and each
  dimension costs a `ServerLevel` and a tick loop. Reconsider if a VS release
  ships a supported ship-teleport contract; the transition transaction in D7 is
  where that would plug in, and nothing above it would change.
- **Per-player instanced regions.** Breaks design pillar 9 — humans, NPCs, and
  enemies share one reality — and multiplies chunk cost by instance count.
- **A continuous floating origin.** Requires atomically rebasing every hull,
  player, and chunk claim through a teleport contract that does not exist, plus
  an epoch three parties must agree on. D2's measurement says the fixed lattice
  does not need it.
- **`double` registry coordinates.** Loses whole-metre resolution under one
  light-year and makes a save file, two servers, and a client disagree by an
  amount that grows with distance.
- **A full galaxy in the registry.** A galaxy is ~1e21 m; even kilometres would
  strain a `long`. The registry describes a ~423 light-year local volume, and
  that bound is enforced by the type rather than documented.
- **Eccentric orbits now.** Still a pure function, but needs root-finding per
  evaluation. A later record may add them; the elements type is where that lands.
- **Simulating celestial bodies per tick.** No amount of budget makes it
  necessary when position is a pure function of the tick.
- **Rendering far bodies at their projected world position.** No `float` holds
  1e13 m. D6's direction-and-angle projection is why the client never has to.

## Migration path

Nothing in this record replaces existing behaviour, so there is no data to
migrate. What it adds, and what a later issue inherits:

- `CoordinateSpace.CELESTIAL` extends ADR-0006 D2's five spaces to six. No Ship
  API port accepts or returns a value in it, and `ShipApiSurfaceTest`'s
  reachable-space assertion is unchanged.
- `CausalKind.SPACE_TRANSITION` and `InvalidationTopic.SPACE_TOPOLOGY` are
  appended; both enums are append-only.
- `CelestialKind` and `TransitionStage` are persisted by ordinal and are
  therefore append-only. Both say so in their own javadoc.
- `space.dat` is written at schema 2 from the first build that has it. There is
  no version-1 file in any existing world, because no build ever wrote one; the
  version-1 path exists so the migration mechanism is proven rather than
  asserted, and `SpacePersistenceTest.Migration` exercises it.

## Honest gaps

- **No hull can actually change sector on the qualified engine.** D7's transition
  is fully specified, fully tested, and fully unusable in production until
  Valkyrien Skies publishes a teleport contract. This is the same shape as
  ADR-0008 D5's split/merge fail-safe: a real policy with no live trigger, said
  out loud.
- **Acceptance criterion 6 is partly met, and this is the reason the record is
  Proposed rather than Accepted.** The issue asks for "a moving ship plus two
  clients at representative large coordinates with measured precision/render/
  network behaviour". Precision is measured against real code. The rest is not:
  this environment is headless, so the hull is *repositioned* to each waypoint
  rather than flown under thrust with physics stepping, and the "two clients" are
  two server-side observer positions with no client and no connection. A reviewer
  was right that calling five teleports a flight overstated it, and the wording
  here and in the prototype test has been corrected. Issues #12, #13, #18, and
  #19 recorded the same class of absence.
- **No chunk ticket is actually taken.** `SectorActivity` decides which sectors
  *would* hold one. Wiring that to a Minecraft `TicketType` is platform work for
  a later issue, and until it happens the chunk budget is a decision rather than
  an enforcement.
- **The interest figures are a container measurement, not reference hardware.**
  No reference server is registered — the blocker VISION.md has carried since
  ADR-0003 — so the percentiles above are a shape, not a gate, and nothing
  asserts them.
- **No rendering exists.** D6 specifies what a client is sent and why it is
  drawable at any distance. Nothing draws it.
- **Bandwidth is not measured.** The projection is bounded by construction (64
  bodies maximum) and coalesced, but no byte count has been taken, so ADR-0003's
  network budget is not yet checked against it.
- **`FIELD` and `STATION` kinds have no behaviour.** They are registry vocabulary
  a later content issue fills in.
- **One pre-existing gate experiment fails on this branch and on `main`.**
  `scripts/gate-failure-experiments.sh`'s `client-only-packaging` case does not
  fail on its seeded defect. It concerns `voidcraft-adapter-fabric-client` and
  `voidcraft-client`, which this issue does not touch; reproduced on the base
  commit and written up in the verification README rather than left for CI.
- **Nothing is wired.** No module outside these packages constructs a
  `CelestialRegistry`, a `SectorActivity`, a `SpaceTransitionPipeline`, a
  `SkyProjector`, or a `FileSpaceStore`; there is no binding in
  `voidcraft-bootstrap`, `voidcraft-application`, or `voidcraft-adapter-vs`. That
  is expected for an architecture issue — Issue #38 is the consumer — but it
  means none of this has run inside a tick loop.
- **Destination authorisation is a named seam, not code.** D7 says who owns it;
  nothing enforces it yet, because nothing calls `prepare` in production.
- **The codec re-implements the CRC-32 and version framing** that identity,
  components, power, and shields each carry their own copy of. A reviewer noted
  it is the fifth. Sharing it is a refactor across five subsystems' file formats
  and does not belong in this issue.

## Verification

Every suite runs on every `./gradlew build`.

| Area | Suite |
|---|---|
| Sector lattice, faults | `SectorLayoutTest` (24 cases) |
| Coordinate precision at distance | `LargeCoordinatePrecisionTest` |
| Registry coordinates, orbits, projection, LOD | `CelestialGeometryTest` (36 cases) |
| Transition value types and stage machine | `SpaceTransitionTest` |
| Registry validation, positions, load recovery | `CelestialRegistryTest` |
| Residency, dormancy, capacity | `SectorActivityTest` |
| Interest bounds, ordering, measurement | `SpaceInterestManagerTest` |
| Transaction, idempotency, recovery, causal record | `SpaceTransitionPipelineTest` |
| Codec round trip, migration, refusals, file store | `SpacePersistenceTest` |
| Coalescing, omission, truncation disclosure | `SkyProjectorTest` |
| Repositioned hull, two server-side observers, transition, dormant destination, unload, reconnect | `SpaceLargeCoordinateIntegrationTest` |
| Save, restart, restore, recover, quarantine round trip | `SpacePersistenceTest.Restart` |

Full evidence, including the measured output quoted above and the acceptance
criteria mapping, is in
[`verification/issue-37-space-architecture/`](../../verification/issue-37-space-architecture/README.md).

## Primary sources

- [ADR-0001](0001-toolchain-vs-physics-baseline.md) — the Valkyrien Skies 2.4.11
  public-API audit, including the absence of a teleport contract.
- [ADR-0002](0002-boundaries-authority-tick-thread-model.md) — module boundaries,
  tick phases, thread ownership, and the causal journal.
- [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md) —
  memory, queue, and network budgets, and the reference-hardware blocker.
- [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md) — coordinate
  spaces, the anchored transform, published tolerances, and the
  fault-versus-throw rule.
- [ADR-0008](0008-ship-identity-persistence-and-migration.md) — the persistence
  framing, the newer-schema refusal, and the precedent for a real policy with no
  live trigger.
