# ADR-0010: Incremental component discovery, causal topology, and permissioned inspection

- **Status:** **Proposed** — the fake Ship API, persistence restart, randomized oracle,
  lifecycle, ownership, retention, authority, and microbenchmark tests run on every build.
- **Decision date:** 2026-08-13
- **Owner:** [Issue #10](https://github.com/CrazyMan28/voidcraft-prime/issues/10)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0008](0008-ship-identity-persistence-and-migration.md),
  [ADR-0009](0009-component-registry.md)
- **Verification harness:** `IncrementalComponentDiscoveryTest`,
  `IncrementalDiscoveryRestartTest`, `BoundedInvalidationQueueTest`,
  `BoundedCausalJournalTest`, `PermissionedComponentInspectorTest`, and the
  Issue #9 and #10 microbenchmarks run by `./gradlew build`

## Context

ADR-0009 deliberately stopped at an event-emitting, spatially indexed component
registry. It did not answer which blocks author components, how an assembly or
edit reaches that registry, what work is retained when an edit burst exceeds a
localized queue, how a split successor keeps a component key, or how a developer
can follow the chain from a block through a component transition to downstream
dirty work.

Issue #10 fills that gap without adding a gameplay component. Tests use the same
probe/marker fixture as Issue #9. Production catalogs still start empty, but the
live server composes the registry, discovery, tick driver, and asynchronous
persistence before its first lifecycle reconciliation.

## Decision D1 — Physical discovery is an explicit rule catalog

`ComponentDiscoveryCatalog` maps a `BlockTypeId` to one
`ComponentDiscoveryRule`, the `ComponentTypeId` it is allowed to construct, and
the downstream `InvalidationTopic`s that type affects. The rule receives an
authoritative `BlockSample` and returns complete typed registry input. The
service refuses a rule that returns a different type, moves the placement away
from the sampled cell, or names a component type the registry catalog does not
know.

The catalog is empty at startup. There is no closed list of thrusters, conduits,
seals, sensors, or weapons in this issue. A later gameplay issue registers its
block rule together with the real type it implements.

One physical rule authors at most one discovery-managed component per cell.
Explicitly registered nonphysical components are not silently removed merely
because they share that cell. `ComponentOrigin.PHYSICAL` is durable identity
metadata; it remains physical after damage, repair, relocation, or ownership
migration instead of being guessed from the record's most recent cause.

## Decision D2 — Callbacks coalesce; P2 owns bounded sampling

`IncrementalComponentDiscovery` subscribes to `ShipStructureListener` and
`ShipLifecycleListener`. A callback appends a small causal root and coalesces one
`DiscoveryJob` per ship. It does not sample blocks or rebuild another system.

P2 calls `processDiscovery(tick, cellBudget)`. The inclusive region cursor reads
z-runs no larger than both the remaining tick budget and
`ShipBlockPort.maxSampleRegionCells()`. The cursor advances only after a
successful read. `REGION_NOT_RESIDENT` and other transient Ship API refusals
leave the exact cursor queued.

Overlapping and disjoint events for one ship reset that ship's cursor over their
union. A union above the configured threshold collapses to one whole-ship
obligation, resolved from `extentOf` and still walked under the cell budget.
The threshold is applied to the first event as well as later unions, and an
uncountable extreme-coordinate union also collapses instead of throwing.
This bounded representation retains correctness under a pathological burst
without retaining an unbounded list of edit cells. A configured active map plus
an equally bounded whole-ship overflow map retains a FIFO retry when the active
map is full. Exhausting both bounds is an explicit degraded rejection with
critical telemetry; it never reports that indexing completed.

The live adapter's server-side `Level.setBlock` hook observes successful block
changes authored by players, explosions, pistons, commands, or other server
mechanics. It only coalesces a region for the next P2 pump. Voidcraft plans
also publish their caused `CommittedPlan`; generic callbacks are retained and
may coalesce redundantly because `UPDATE_ALL` can author secondary neighbor
changes outside the requested plan. An off-game-thread call is ignored at this
boundary rather than mutating game-thread state.

An idle service has an empty job map. Calling its P2 pump performs no Ship API
read, registry query, solve, or discovery scan.

## Decision D3 — Reconciliation compares the final physical cell with the indexed live set

For each sampled cell the service compares the final `BlockTypeId` to the
discovery catalog and the registry's single-cell spatial query:

- matching type and matching discovery-managed component: keep its stable key
  and record a revalidation fact;
- component block where no matching managed record exists: remove stale managed
  records and register one new component;
- air or a noncomponent block: remove discovery-managed records at that cell;
- rapid remove/re-add before the cursor runs: observe the final block and keep
  the existing stable key.

A whole-ship reload first walks durable physical identities under the same call
budget and removes records outside a now-shrunken extent. It then samples the
current extent, so a boundary component removed between snapshot and restart
cannot survive merely because its old cell lies outside the new bound.

The production path never runs a full reconstruction oracle. The seeded test
does: 1,200 add/remove/set mutations are coalesced, the incremental service
converges under a 13-cell call budget, and its final cell set must equal the
offline authored-block set exactly.

## Decision D4 — Dirty events are typed, versioned, causal, and bounded

`TopologyInvalidation` identifies the stable ship, optional region and component,
whole-ship overload state, source, per-ship version, downstream topics, tick,
causal parent sequence, and exact retained cause count. Topics are routing
contracts (`COMPONENT_DISCOVERY`, `COMPONENT_INDEX`, `POWER_TOPOLOGY`,
`ATMOSPHERE_TOPOLOGY`, `DAMAGE_TOPOLOGY`, `SENSOR_TOPOLOGY`), not implementations
of those future systems.

`BoundedInvalidationQueue` coalesces compatible same-ship work. At capacity a
same-ship burst becomes one whole-ship obligation and keeps the exact cause
count. A new ship beyond admission is explicitly rejected. The composed service
sizes this queue above its admitted active-ship count, so a committed component
event cannot normally reach that configuration error.

Every committed registry event is converted by one synchronous `ComponentCausalPipeline`
into a component fact and a downstream invalidation. Registration/removal,
condition/placement transition, and ownership migration choose distinct typed
sources. Future systems consume the invalidation API; they do not rescan the
component registry to guess what changed.

Veto-capable registry listeners run before commit observers. A listener failure
rolls back without publishing facts or dirty work for a mutation that did not
happen. Relocation invalidates both the old and new ship-local cells; distant
cells remain separate instead of being widened into an enormous false region.

## Decision D5 — The causal journal implements ADR-0002's five bounds

`BoundedCausalJournal` assigns an ordered sequence per ship and retains:

1. a per-ship detail ring;
2. a per-ship aggregate table keyed by causal kind, system, and region;
3. a global detail cap;
4. a global aggregate cap; and
5. a bounded current-tick append list.

Every evicted detail folds independently of adjacency. A full aggregate table
folds its lowest-count, then oldest key into a residual bucket before admitting
the new key. A fact is counted as dropped only when no nonresidual fact remains
that can be folded; the alternating-key and global-cap tests keep
`droppedFacts == 0` under their admitted workloads.

A current-tick diagnostic overflow is aggregated. A current-tick presentation,
task, or alert overflow also flags that ship for resync. Parent context is
synchronous and game-thread-owned: a structure root parents its discovery or
removal, which parents the queued consequence. Inspection returns the newest
retained chain root first. Aggregation preserves the fact and time span, not a
false claim that evicted detail can still be followed field by field.

The default limits are ADR-0003's S tier: 256 details and 128 aggregates per
ship, 768/384 global caps, and 128 current-tick appends. Other tiers inject their
declared values.

## Decision D6 — Lifecycle keeps keys; ownership changes only through an explicit bounded plan

Leaving `ACTIVE` cancels a stale discovery cursor. Entering `DISCOVERED` queues a
whole-ship reload revalidation against that handle and the adapter permits only
block reads while this declared index build is in progress. The publication
gate holds `DISCOVERED -> ACTIVE` until the bounded cursor is empty. A newly
observed engine ship publishes `UNTRACKED -> DISCOVERED` after its record is
indexed, so the initial obligation exists before the gate is evaluated. Any
epoch change cancels the old cursor instead of applying it to a new incarnation.
Reload/restart therefore rebuild provenance from physical blocks while keeping
persisted `ComponentKey`s and revisions.

Entering `RECONCILING` marks ownership explicitly invalid and emits a whole-ship
ownership invalidation. Records remain retained under their last stable ship;
they are not silently deleted. A caller that has successor evidence queues
`enqueueOwnershipMigration`. P8 processes no more than its component budget and
calls `ComponentRegistry.transferOwnership`, which preserves the key, advances
the revision, reindexes both ships, and dirties both persisted snapshots.

Both source and successor are invalid for the duration of migration. The
identity cursor examines at most the supplied budget per call and never
materializes the whole region first; it includes explicit as well as physical
components, and missing records still consume work. The cursor advances only
after the whole returned page succeeds, so a throwing mapper or veto listener
cannot skip records on retry. Any lifecycle epoch transition cancels an
obsolete plan, and neither endpoint can be resolved while an incoming or
outgoing plan remains. Source and successor each receive a local migration root
so current-owner explanations retain valid same-ship parent chains. Because an
arbitrary placement mapper need not map an axis-aligned source region to one
axis-aligned successor region, the successor root deliberately carries no
source-local region; its child facts carry exact mapped successor placements.

`OwnershipPlacementMapper` is required when the successor uses different local
axes. The identity mapper is only for a split successor that preserves the same
model grid. The caller explicitly marks reconciliation resolved only after all
of its bounded assignments finish. Valkyrien Skies 2.4.11 still supplies no live
identity-level split/merge event; this service provides the safe consumer and
does not invent an engine signal.

## Decision D7 — Developer inspection is bounded and permissioned before allocation

`ComponentInspector` now reads at most its configured record limit directly
from the registry index; it no longer copies every component merely to return
64. A component inspection includes physical provenance/upstream block, last
record transition, declared dependencies, ownership validity, queued
invalidations, and a bounded causal chain. It still never returns raw extension
bytes.

`PermissionedComponentInspector` is the external diagnostic boundary. It calls
the server-owned `InspectionAuthority` before allocating rate state, then
enforces configured principal and per-tick request caps. Unauthorized requests
for an existing and a nonexistent key return the same `UNAUTHORIZED` refusal
and allocate no principal entry. Authenticated unknown keys may return
`NOT_FOUND`. Closing a session releases its bounded rate state. No ordinary
client projection contains this diagnostic view.

## Persistence compatibility

Issue #10 appends five real `ComponentCause` values — discovery, revalidation,
damage, repair, and ownership reconciliation — after Issue #9's ordinals 0..2.
Existing cause bytes keep the same meaning. Durable physical/explicit origin
adds one byte per record, so storage advances to schema version 2. The decoder
still reads version 1, deriving origin only for its legacy discovery,
revalidation, and ownership causes; version 2 never infers origin from the
latest transition.

Detailed provenance is reconstructible derived state and is not persisted. The
restart tests restore the same keys after damage, rebuild provenance from current
blocks, and remove persisted records outside a shrunken extent. Live P10 captures
no more than 256 immutable component records per tick into independently owned
chunks, writes and flattens them on one serialized worker, and returns
generation-checked acknowledgements to the game thread. A generation change
discards and restarts a partial capture before another page is read, preventing
mixed-moment files; a 262,144-record partial-state ceiling fails explicitly and
keeps the ship dirty instead of retaining unbounded chunks. Retirement removes
the live records and persists deletion of the old per-ship file. Shutdown may
take one final full snapshot outside the tick loop before waiting for the writer.

## Measured sanity fixtures

These are four-vCPU KVM remote-VM sanity measurements on OpenJDK 21.0.11, not
ADR-0003 reference-server claims. Tests keep a generous 5 s ceiling to detect
accidental pathological work without turning shared-host variance into a
product budget assertion.

| Shape | Fixture and correctness gate | Observed wall time |
|---|---|---:|
| Idle | 100,000 P2 pump calls after convergence; zero examined cells | 22.1 ms |
| Edit burst | 2,000 rapid remove/re-add events at one cell; one final sample, stable key, bounded queue | 326.1 ms |
| Spatial | Issue #9's 100,000 identity lookups plus 1,000 capability and 1,000 17-cell indexed region queries | 16.7 ms, 264.2 ms, and 19.4 ms |
| Inspection | 1,000 bounded ship inspections at 150, 1,500, and 6,000 components, with live topology; exact count and 64 rows | 277.4 ms, 113.5 ms, and 84.8 ms |

The first inspection fixture includes class loading and JIT warmup, so these are
not comparative microbenchmark percentiles. Exact nanosecond evidence remains
in Gradle's test XML. No absolute phase-budget claim is made because the
reference server ADR-0003 requires is still not registered.

## Rejected options

| Option | Reason rejected |
|---|---|
| Scan every component block every tick | Idle cost and authored-block scaling would violate the issue and ADR-0003 |
| Run discovery synchronously inside the structure listener | One assembly emits a burst; callbacks must only queue bounded localized work |
| Drop the newest edit when the region queue fills | The registry could converge to a state that never existed; whole-ship fallback retains correctness |
| Trust VS connectivity as split ownership | ADR-0005 measured that cutting the qualified fixture changes mass and emits no identity split |
| Keep merge placement unchanged implicitly | Different successor axes would silently mix coordinate spaces; the mapper makes conversion explicit |
| Expose `ComponentInspector` directly to clients | A component key grants no permission and diagnostics contain hidden state |
| Persist the causal detail ring or provenance | Both are bounded/reconstructible derived state; stable component records are the durable truth |

## What is still not proven

| Claim | Status |
|---|---|
| Live VS identity split or merge migration | impossible on the qualified release's observed surface; fake fixture proves the consumer contract |
| Absolute ADR-0003 tick budgets | blocked on the unregistered reference server |
| Real gameplay discovery rules | intentionally absent; later subsystem issues own their types and blocks |

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew test :voidcraft-domain:test :voidcraft-adapter-fake:test \
  :voidcraft-diagnostics:test :voidcraft-model:test :voidcraft-persistence:test checkFormat
./gradlew build
./gradlew checkArchitectureSources checkArchitectureBytecode verifySelectedPins
scripts/dedicated-server-smoke.sh
scripts/client-smoke.sh
bash scripts/gate-failure-experiments.sh
```

The dedicated-server and client smoke scripts remain required before merge
because model/domain additions can still expose a classloading error through the
bundled mod, even though this issue changes no client class.
