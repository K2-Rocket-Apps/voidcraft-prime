# ADR-0035: Localized decompression effects and powered automatic bulkheads

- **Status:** **Proposed** — Issue #30's server-authoritative P3/P5/P6/P8 path, exact connection
  geometry, bounded entity adapter, durable bulkhead policy, real role-scoped Fabric delivery,
  alarms, diagnostics, and work-bound benchmarks run in the normal Gradle test graph. Decision D3's
  station command contract is owned and proved by [Issue #100](https://github.com/CrazyMan28/voidcraft-prime/issues/100).
  Absolute ADR-0003 timing and bandwidth percentiles remain blocked because no `ref-server` is
  registered.
- **Decision date:** 2026-08-25
- **Owner:** [Issue #30](https://github.com/CrazyMan28/voidcraft-prime/issues/30)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0016](0016-power-generation-storage-allocation.md),
  [ADR-0032](0032-incremental-compartment-topology.md),
  [ADR-0033](0033-production-compartment-topology-wiring.md), and
  [ADR-0034](0034-compartment-atmosphere-pressure-oxygen-and-life-support.md)

## Context

ADR-0034 publishes authoritative compartment pressures and active aperture flow, but deliberately
stops before physical gameplay. Issue #30 connects that state to three real consequences: nearby
entities move toward an aperture, crew receive causal alarms and damage-control work, and an armed
blast door may spend delivered power to isolate a pressure path. The connection must preserve the
same lifecycle, coordinate-space, secrecy, and bounded-work rules as its prerequisites.

## Decision D1 — Effects read exact aperture geometry and matching pressure versions

`CompartmentConnection` now carries the sorted, exact ship-local connector cells and a
`bulkheadCapable` bit derived from the seal catalog. `areaCells` must equal the number of unique
cells. A source position is the centroid of those cells; its direction is from an entity toward
that centroid, and its pressure direction names the highest-pressure endpoint and either the
lowest-pressure endpoint or vacuum.

The decompression solve runs only when all of these describe the same authoritative ship:

- the cached topology is ownership-valid and clean;
- its version has not regressed within the current ship epoch;
- ADR-0034 produced a non-degraded gas solve for that exact topology version; and
- P1 published the current `ShipFrame`.

Any mismatch publishes a named degraded view with no source, entity effect, or bulkhead movement.
Lifecycle fences clear queued commands, staged mutations, motor demand, and version memory.

## Decision D2 — Entity effects are local, bounded, configurable, and server applied

For every retained source, the server asks the Ship API adapter for entities inside an 8 m
ship-local radius. The adapter transforms the centre to world space and uses Minecraft's abortable
AABB entity index. It stops after the 65th raw entity (including excluded spectators), sorts only
the eligible portion of that bounded set into
distance/UUID order, returns at most 64, maps them back into ship-local space, and reports the
overflow. It also performs a block raycast to the aperture. There is no world-wide entity scan,
unbounded local materialization, or client request/result in the path.

For an unobstructed configured category on the high-pressure side, one source contributes

```text
dv = min(1200 N × severity × distanceFalloff × min(2, sqrt(area)) × 0.05 s / effectiveMass,
         1.5 m/s)
```

toward the aperture. Contributions are summed once per entity and clamped to 2 m/s before the
adapter rotates the vector into world space and applies it on the logical server. Players use an
80 kg effective mass; item stacks and living entities use bounded mass estimates. Players, living
entities, and items are enabled by default; `OTHER` remains opt-in. Category set,
gradient thresholds, radius, force, timestep, area scale, per-source and aggregate caps, and every
work budget are fields of `DecompressionTuning`, not hidden literals. Minecraft's authoritative
entity movement replication gives all connected clients the same outcome; no suction physics is
predicted on a client.

The production per-ship limits are 32 sources, 64 candidates per source, 128 affected entities,
32 door actions, and 64 damage-control tasks per tick. Exhaustion is retained in the view and
diagnostics rather than silently described as complete.

## Decision D3 — Automatic bulkheads are durable policy plus a real powered movement

`DoorExtension` schema 2 stores both physical position and `DoorControlMode`:
`MANUAL_OPEN`, `MANUAL_CLOSED`, or `AUTOMATIC`. Schema 1 migrates to the equivalent manual policy,
so loading an old open door never silently arms it. Unknown state, policy, length, and future schema
are refused. The policy survives the ordinary component store and restart path.

`voidcraft:atmosphere.request_door` is an `ACTION` in the `DAMAGE_CONTROL` station domain. The
normal session, role, lease, lifecycle, target, and queue gates run before its handler stages an
`OPEN`, `CLOSE`, or `AUTOMATIC` request. Pressure doors may be moved manually; only a connection
whose physical block grading is `bulkheadCapable` may be armed automatic.

**Issue #100 owns that command contract** and supersedes ADR-0033's row about deferring it. Two
things follow from owning it rather than inheriting it. Stage 9 resolves the named component *as a
door*: a component that does not exist and a component that is not a door both answer
`TARGET_UNAVAILABLE`, because telling them apart would let anyone holding a Damage Control lease
enumerate component keys and read back each one's type, and because a type mismatch is permanent
rather than the transient `COMPONENT_UNAVAILABLE` a client is entitled to retry. The same merge
applies to the intake's own `COMPONENT_UNKNOWN` and `NOT_A_DOOR`. Those two are unreachable through
the station path once stage 9 filters them — `StationCommandBus.dispatch` calls `resolveTarget` and
`apply` as adjacent statements on the game thread inside one P3 drain, so no mutation can land
between them. They stay because `DoorCommandPort` is a module boundary whose implementation must
refuse any caller safely, not because a race exists between the two stages.

The command surface carries a component key and one of three enum requests, and nothing else. No
cell, no aperture, and no outcome is client-nominated: an admitted request is a request, and an
unpowered door publishes `UNPOWERED` and stays shut while its operator's command reads `APPLIED`.
That is the difference between admitting an operator and agreeing with them, and it is asserted
rather than described.

Door movement follows the established transient-power cadence:

1. P3 retains ordered actions and reserves 12 W against each motor that may move.
2. P5 routes that demand through the real power graph at `CRITICAL` priority.
3. P6 reads the served share, component damage, obstruction query, policy, and current pressure.
4. P8 commits the final `DoorExtension` through `CompartmentTopologySystem.setDoorControl`.
5. The component listener changes one mirror cell, and the existing bounded P4 topology path
   republishes the sealed connection.

An unpowered, obstructed, or damaged door stays where it is and publishes that causal outcome.
Automatic obstruction and power loss retain bounded retry demand; recovery closes the door on a
later valid tick. Manual policy wins over automation, ordered actions do not coalesce, an already
closed door does not move again, and automation never reopens a door.

Every staged P8 mutation carries the component revision P6 observed. Same-tick damage or another
mutation makes that revision stale, refuses the door commit, and replaces the provisional P6
success with the position and damage state that actually survived P8 before presentation runs.
A later same-tick command that returns a door to its original state removes any earlier staged
mutation, so the last ordered intention is also the committed one.

## Decision D4 — Presentation and disclosure derive from the retained outcome

The P6 `DecompressionShipView` is the single source for all non-physical consequences:

- `BridgeAlertSystem` emits localized cause keys such as
  `voidcraft:atmosphere.decompression.breach`, linked to the real connection and severity. Helm,
  Engineering, and the viewport receive the ship alert level through their existing server-synced
  status path.
- Damage-control hooks name `SEAL_BREACH`, `ISOLATE_PRESSURE_PATH`, `CLEAR_BULKHEAD`,
  `RESTORE_BULKHEAD_POWER`, or `REPAIR_BULKHEAD` with the real cell and causal ids.
- `DecompressionProjector` exposes bounded sources, pressure gradients, cells, bulkhead decisions,
  tasks, versions, omission counts, and affected-entity count only to an owner/ally that also has
  Damage Control permission. An unauthorized observer gets no version, count, breach flag,
  connection, or interior cell. Individual entity ids and velocity vectors are never projected.
- The ordinary bridge alert list independently gates atmosphere detail on Damage Control rather
  than Engineering power permission. Ship-wide severity remains visible to crew.
- Permissioned diagnostics report source cause and high-to-low direction, force cap, aperture,
  motor power and decision, affected entity/category/vector, version mismatch, and budget
  exhaustion under a per-principal rate limit.

Projection `stateVersion` changes only with material authoritative state. P9's
`DecompressionReplicationCoordinator` derives recipients from open station sessions whose role has
Damage Control permission, coalesces unchanged versions, and sends the bounded projection over the
real `voidcraft:decompression_state` Fabric play channel. Leaving the role sends an explicit erase;
disconnect resets the server cursor and client store; reconnect, late join, and server restart send
the retained current version. The client rejects duplicate or older versions and never derives an
outcome. The variable lists cap at 32 sources, 64 bulkheads, and 64 tasks and report omissions.

## Decision D5 — Performance evidence is work-bound until a reference host exists

The committed tests exercise 200 entities around one breach and retain 64; an adapter-level probe
feeds 10,000 candidates and proves the indexed scan aborts after 65. Eighty simultaneous breaches
are admitted in rotating 32-connection pages, with a second-tick assertion that later hazards are
not starved. Projection tests retain 32/64/64 rows, and the actual maximum wire payload is 4,335
bytes, below ADR-0003's smallest 16 KiB per-observer tick ceiling. These are guards on scaling
shape, cap enforcement, and serialized bytes. Host-local elapsed nanoseconds remain instrument
evidence rather than asserted phase or bandwidth-percentile compliance.

Entity search follows the abortable aperture AABB index rather than world population. Source
derivation reads bounded rotating pages from the gas solver's retained active-connection snapshot,
not blocks or the complete topology. Topology updates remain one dirty connector cell; unchanged
retained versions produce no packet. Absolute P6/P9 percentiles, allocation, and sustained
multi-client bandwidth still require the registered `ref-server` and its network harness. This
record does not relabel a development workstation as that host.

## What this record does not decide

| Deliberately out | Where it belongs |
|---|---|
| Suffocation, medical damage, or detailed respiration | A crew/entity-health issue consuming ADR-0034 oxygen |
| Fire, heat, smoke, and secondary hazards | [Issue #32](https://github.com/CrazyMan28/voidcraft-prime/issues/32) |
| Physical repair interactions and emergency cabling | [Issue #33](https://github.com/CrazyMan28/voidcraft-prime/issues/33) |
| NPC damage-control execution | A later crew issue consuming the shared task hooks |
| Decorative suction particles without a retained source | Rejected: presentation must not imply flow the server did not resolve |
| Absolute tick or bandwidth compliance | ADR-0003 `ref-server`; no host is registered yet |

## Amendment — Issue #797: rich task context must fit the actual packet budget

The 2026-11-25 drone-console crash on build `2bef40a08f85b702aee321a9224ed40d6256f065`
followed the capital bay opening its inner hatch. The fatal exception was the decompression
encoder's 8 KiB check, not a pathfinding exception. Its row caps admitted 64 rich task records
whose six text fields and three list counts were absent from the original maximum-wire fixture.
The previous D5 byte measurement is historical; the current sparse-context control is 6,319 bytes.
A fully populated legal ASCII fixture is 17,199 bytes and reproduces the exact exception using
the original encoder and the real Minecraft `FriendlyByteBuf`.

`DecompressionWireBudget` now owns byte accounting for the unchanged wire shape, including UTF-8
length prefixes. Accounting is exact for well-formed text and conservative for malformed UTF-16
surrogate sequences that Netty replaces more compactly than the JDK encoder.
Sources and bulkhead rows are kept first; their maximum fixed footprint is
3,247 bytes. Tasks retain the longest fitting prefix in the existing `DamageControlWork.ORDER`
provided by the merged production view. The omitted-task count includes both count-cap and
byte-cap omissions. No task is removed from the authoritative repair, hazard, or atmosphere
systems. The projector applies this limit before change detection, and payload construction
also enforces it for direct transport callers. The 8 KiB packet limit and schema are unchanged.

The decompression coordinator separately limits this channel to 8 KiB per observer per publish,
including 9-byte revocation messages. This is a channel allowance, not a measurement of all
other replication channels combined. Revocations precede state. Deferred pairs retain their
queue position while their latest state replaces an older pending snapshot; unsuccessful
attempts rotate behind other pending pairs. Only successful sends advance the transport version.
Role loss and disconnect discard pending state. A transient transport exception is retried and
warned at most once per five seconds per coordinator, instead of escaping the server tick.

`DecompressionStatePacketTest` now exercises fully populated 32-character fields, three occupied
context lists, and actual round trips. With maximum source and bulkhead rows, the retained task
counts and measured bytes are: ASCII 22 / 8,043; three-byte UTF-8 text 8 / 8,063; supplementary
characters 12 / 8,167. It also retains the sparse control and checks malformed incoming packets.
`DecompressionDeliveryIntegrationTest` runs the production projector and coordinator through the
actual codec for two simulated recipients, aggregate budgets, fair deferral, exception/false
retries, unchanged-state coalescing, entitlement revocation, and preservation of all server tasks.
These are executable in-process checks, not a claim of a live two-client Minecraft run.
