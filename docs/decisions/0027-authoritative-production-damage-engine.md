# ADR-0027: Authoritative production block and component damage

- **Status:** Accepted
- **Decision date:** 2026-08-20
- **Owner:** Issue #24
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0010](0010-incremental-component-discovery-causal-topology.md),
  [ADR-0020](0020-authoritative-damage-pipeline.md),
  [ADR-0021](0021-shield-power-overcharge-collapse.md), and
  [ADR-0022](0022-shield-frequency-warfare-and-impact-feedback.md)
- **Verification:** `DamageEngineIntegrationTest`, `DamageStateTest`,
  `DamagePersistenceTest`, `AsyncDamagePersistenceTest`,
  `DamagePipelineBenchmarkTest`, and
  [`verification/issue-24-damage-engine`](../../verification/issue-24-damage-engine/README.md)

## Context

ADR-0020 proved the bounded resolver on an in-memory hull and deliberately left
nine production policies to Issue #24. Issues #21 and #22 subsequently supplied
the real shield bank, frequency match, charge drain, overflow, and collapse
mechanism. The remaining gap was composition: no live tick path turned a
server-authored interaction into an actual Ship API block transaction,
component-health changes, durable partial integrity, later explosions, and
exact downstream obligations.

This record resolves all nine policies. Weapon firing, atmosphere flow, fire,
repair, salvage inventories, and sensor contact discovery remain outside the
issue.

## Decision

### D1 — Production ingress is a request, never an outcome

`DamageRequest` carries a ship incarnation, bound frame version, world impact,
optional direction, energy, server-known attacker frequency, kind, range or
blast radius, cause, and monotonic sequence. It cannot carry cells, components,
shield results, protection verdicts, or mutations. `DamageEngine.submit`
refuses `CLIENT` before frame, queue, ship, or block reads.

The request is converted once into model-space impact and direction and queued
under per-ship and server caps. A retry reprojects those local values through
the current P1-fixed frame and resolves a fresh plan; it never commits a stale
plan. The accepted-sequence watermark is durable, so replay remains refused
after a clean restart. A retry counter saturates for diagnostics but transient
unload, residency, or budget refusal never discards authoritative work.

Ray requests declare an explicit range. Reaching that range is complete;
reaching the independent scan cap first is `truncated`.

### D2 — Shield classification and charge drain are part of the P7/P8 plan

External requests use `ShieldSystem.resolve` and
`ShieldPowerSystem.planImpact` in P7. The latter runs ADR-0022's real frequency
curve against the real region state and captures the bank revision and exact
successor without mutation. Its absorbed energy and bypass permille feed
ADR-0020's integer ledger. P8 preflights both shield plans, applies the
classification and bank successor through bounded reversible tokens without
publishing them, and then commits the hull/component/integrity transaction. A
later hull refusal or exception restores the bank revision, charge, hit and
impact sequences, last-event views, and current-tick hit list. Only after every
resource succeeds are shield causal and presentation effects published.
Internal secondary blasts skip the shield explicitly.

The queued FIFO head is first resolved in P7. P8 commits that head, then may
resolve and commit further heads in bounded rounds. Each successor sees the
committed shield bank and hull from its predecessor; planning an entire volley
against one shield revision would make later commits stale. Per-ship and server
budgets still bound the total work in one tick.

Damage commits before the ordinary shield P8 driver. If an impact advances the
bank revision, a P5-staged recharge based on the older revision is conservatively
dropped rather than overwriting the impact.

### D3 — Remaining integrity is authoritative, sparse, and durable

Every non-pristine cell stores `(cell, block type, maximum, remaining)` in
`DamageState`. A partial hit pays only whole integrity cost; energy below the
next integrity point is the ledger's `stopped` term rather than being falsely
reported as toughness. Resolution overlays same-tick integrity with its block
type and maximum, exactly as it overlays block and component state. A block
replaced by slag begins at the slag profile's full integrity on the next hit.

The sparse entry is removed when a cell is destroyed or restored to maximum.
If the live block type or the material maximum changes, only that cell's stale
entry is discarded. There is no reconciliation scan. Admission computes the
atomic plan's final sparse footprint and refuses `STATE_CAPACITY` before P7
staging when it would exceed the configured per-ship cap; removals in the same
plan are credited. The configured cap cannot exceed the codec's 1,000,000-entry
ceiling, and startup refuses a snapshot above the configured value.

### D4 — The first production material table is deliberately small

`ProductionMaterialCatalog` defines stable rows for fragile blocks, wood,
masonry, metals, ceramic armor, obsidian, current Voidcraft system blocks, and
TNT. Unknown modded blocks use a bounded structural profile; the Ship API never
consults Minecraft hardness. Water, bubble columns, lava and fire take no energy
from a hit: it passes their cells as it passes empty ones, and nothing that
looks for a hull along a line or in a burst stops at them (`OpenCells.holdsBlock`:
the aiming ray, the own-hull check, the ship sweep, the tractor's hold, a flak
fuse and burst, the Nullstar and vanilla explosions). Destruction leaves air
in this first table. TNT is
the only declared volatile material and proposes a radius-4, energy-64 blast.

No salvage inventory hook is added. A block becomes its declared remnant and
the committed causal/topology event is the extension boundary; inventing item
ownership, drops, or duplication rules would implement the issue's salvage
non-goal without an inventory contract.

### D5 — Secondary explosions are durable later-tick work

A destroyed volatile cell proposes a bounded secondary. P8 queues it for the
next tick at the committed source cell, with a derived bounded cause. It is an
`INTERNAL_SECONDARY`, so it cannot consume shields, and `SECONDARY_BLAST` may
not propose another blast. Radius, scan, per-plan units, per-tick units,
per-ship queue, server queue, and server interaction counts all remain
independent enforced bounds. Server work is flat, not tier-weighted, until a
registered reference server supplies evidence for another policy.

The parent is committed before derived work is offered. Every secondary that
fits is durable; if sustained primary traffic has already consumed the bounded
queue, excess proposals are explicitly `REFUSED` in the ten-stage trace rather
than mislabeled as deferred work that will never run. Backpressure therefore
never grows the queue past its configured cap and never hides a dropped derived
effect.

### D6 — Live mutation is preflighted and whole-or-none

`LiveDamageHull` samples only cells in the plan through `ShipBlockPort`, queries
components through the registry's spatial index, and validates block identity,
component placement, health, and revision immediately before P8. The outer
engine also revalidates the staged shield frame and bank revision before any
resource changes. Shield classification/bank state, the one `BlockMutationPlan`,
revision-checked component updates, and integrity state all carry bounded
inverses. Any refusal or exception restores all completed steps and unstages
the P7 view.

Both block adapters implement the Ship API's narrow
`commitWithoutStructureNotification` transaction primitive. Damage uses it for
the forward block batch and its inverse, so a provisional removal cannot reach
a structure listener before a later component step fails. The coordinator's
exact typed invalidation is the sole structural publication after the composite
commit. Adapters capture only the plan's cells and restore write failures; no
whole-ship copy is taken.

Before P7 admits a live plan, the engine reserves representability on the
bounded invalidation queue. A committed dirty region therefore cannot be lost
because another ship filled that queue between planning and fan-out. Damage
uses the queue's strict region offer: an incompatible same-ship event defers
the hit instead of invoking the queue's conservative whole-ship overload
fallback.

The production tick must acknowledge this outbox after its synchronous block
and component listeners and P2 topology consumers have run. No shipped system
polls it for gameplay; leaving published entries in its 64 slots permanently
made later dirty damage regions defer forever. One such head then blocked the
durable FIFO for both TNT and weapons, so their shield impacts and alerts never
committed even though the bubble still physically stopped TNT. P2 now retires
the bounded published entries before P7 needs another exact-region reservation.
Any later polling consumer must be wired into this acknowledgment point rather
than leaving entries resident without a service loop.

The developer inspector's `queued=` value now shows only publications waiting
for the next P2; the causal journal retains the longer history.

### D7 — One exact dirty region fans out from committed state only

After a successful commit, the existing `DamageFanOut` produces a versioned
`TopologyInvalidation` over the plan's bounding region. Block loss obliges
component discovery/index, power, atmosphere, sensor, shield where applicable,
and station consumers; component loss additionally obliges propulsion and
shield state. Partial integrity still carries `DAMAGE_TOPOLOGY`. No consumer is
invoked for a refused or rolled-back plan, and no path scans the ship.

`DISCONNECTED` remains a topology observation, not an inferred Valkyrien Skies
identity event. It emits the exact dirty obligation and does not quiesce the
ship. A measured successor may use ADR-0010's ownership migration; without one,
the current identity remains. This resolves ADR-0020's split policy without
inventing an engine signal the qualified release does not publish.

### D8 — Lifecycle rebinds queues but never guesses ownership

Leaving `ACTIVE` fences frames, live hulls, and uncommitted P7 plans. Sparse
integrity and queued model-space requests survive `SUSPENDED`, reload, and epoch
or frame-version changes; a fresh active frame rebinds them. `RETIRED` deletes
the state and its file because no safe successor can be inferred. Queue service
uses a rotating ship order, so a fleet larger than the per-tick interaction
budget cannot starve high ship keys.

### D9 — Persistence is checksummed, bounded, and fail-closed

Schema 1 stores counters, replay and commit watermarks, sorted sparse integrity,
and FIFO queue entries in one atomic file per ship under `voidcraft/damage`.
CRC mismatch, truncation, trailing bytes, invalid ordinals/counts, malformed
geometry, duplicate cells, unordered ids, and newer schemas are refused without
deleting the source. Startup installation is all-or-none and rebases persisted
primary work to immediate eligibility while retaining a later-tick boundary for
internal secondaries.

P10 never copies a whole damaged ship or writes a file on the game thread.
`AsyncDamagePersistence` captures at most 256 sorted immutable integrity/queue
records per call. A generation change cancels and restarts that capture; the
configured integrity admission ceiling is at most 1,000,000 and the queue adds
at most 4,096 records, matching the capture and codec limits. One daemon writer
serializes atomic per-ship writes, and completion is
acknowledged on the game thread only when the exact generation still matches.
Retirement is serialized through the same writer. Shutdown takes final immutable
dirty snapshots, queues them behind any in-flight write, and waits up to 30
seconds for the final flush.

### D10 — Diagnostics and disclosure remain aggregate and bounded

Each interaction retains a bounded trace with all ten named stages. A commit
reports real energy terms, up to four affected material ids, block/component
counts, secondary queue result, mutation result, invalidation result, and cause.
A refusal or deferral names its stage and marks every other stage completed or
skipped; protection includes the server policy's reason token. The production
inspector adds per-ship/server queue counts and at most sixteen recent traces.
Causal and presentation publication happens only after the core commit; a
publisher exception cannot roll physical state back or cause replay, and a
saturating failure count marks `CAUSAL_FEEDBACK` degraded. Neither surface
carries a cell list.

Owner/allied damage projections remain aggregate-only and unauthorized
observers receive an omitted value. A change-only overload coalesces against the
last acknowledged sequence. Sensor/contact interest is still Issue #34's
contract; this issue does not manufacture discovery state to claim that scope.

## Performance evidence

The structural assertions are portable: a tier-S plan commits at most 96 units,
walks at most 1,024 hit cells, and visits at most 256 split cells; total occupancy
reads are bounded by the hit walk plus seven probes per split visit. On Windows 11,
OpenJDK 17.0.20, 16 reported processors, after 200 warmups and 2,000 measured
resolve-only samples per fixture, the measured p95 values were 180 µs for an
eight-plate ray, 468 µs for radius 3, 2,537 µs for the radius-16 dense case, and
310 µs for a 600-cell bar cut. Their allocation p95 values were respectively
88,776, 126,912, 980,000, and 125,248 bytes. The pathological case still
produced 96 units, 246 split visits, and `truncated=true`. Each fixture reports
and independently reproduces a deterministic correctness checksum.

A separate production-composition fixture ran 50 warmups and 500 measured
submit/resolve/commit cycles through the real fake Ship API, component registry,
shield bank, topology queue, and causal journal. It reported p50 522 µs, p95
1,170 µs, allocation p50 23,904 bytes, allocation p95 24,192 bytes, at most 17
named-cell Ship API samples, and zero chunk loads.

These are local measurements, not absolute gates. ADR-0003's `ref-server` is
still unregistered, so claiming an absolute production timing budget would be
false. Network cost is not part of these clocks and no performance improvement
is claimed.

## Consequences

- The live bootstrap now owns `DamageEngine`, `DamageTickDriver`, and
  `AsyncDamagePersistence`; damage resolution starts in P7, continues serially
  with commits first in P8 under the same tick budgets, captures
  persistence in P10, and flushes at shutdown.
- Clean restart of queued damage rehydrates the head, commits the physical
  consequence once, removes it, and preserves the replay watermark.
- The production protection policy is injected at composition. Issue #120 adds
  a world-local server claim snapshot and durable attacker provenance. The
  bootstrap denies damage when the provider, attacker, or target claim is
  missing, and rechecks current entitlement at P8 commit. See
  [`damage-protection.md`](../damage-protection.md). Tests inject `ALLOW_ALL`
  only into explicit fixtures.
- Atmosphere, task, sensor, station, power, shield, and presentation systems
  receive obligations or causal outcomes, but this issue does not implement
  their later simulations.
