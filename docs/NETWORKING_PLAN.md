# Multiplayer and Networking Plan

Status: **replication contract and network budgets approved for Phase 0**. [ADR-0002](decisions/0002-boundaries-authority-tick-thread-model.md) accepted the authority boundary, tick phases, thread ownership, command validation order, and rejection taxonomy that this plan assumes. [ADR-0003](decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md) accepted the high-level dirty-delta/interest/snapshot replication contract, the per-observer bandwidth budgets, the late-join and resync budgets, and the interest-set bounds recorded below; where this document and ADR-0003 differ, **ADR-0003 is authoritative** and the machine-readable form is [`spec/voidcraft-budgets.txt`](../verification/issue-3-scale-and-budgets/spec/voidcraft-budgets.txt). Every gameplay issue still owns its own replication and abuse tests.

Three ADR-0002 decisions constrain everything below. Replication is derived only in phase P9, from committed state and the current tick's causal journal entries, so a presentation event can never precede the outcome it reports. Serialisation consumes a per-observer projection and a field the observer has not earned cannot reach a payload, which is checked rather than reviewed. And each replication class below has its own bounded queue and its own overflow policy: durable state and topology summaries may coalesce, high-rate presentation may drop oldest, and a causal event may do neither — if it cannot be delivered the observer is flagged for resync rather than left believing nothing happened.

## Authority rule

The logical server is authoritative for:

- ship/component identity, lifecycle, health, and persistence;
- station occupancy, permissions, control leases, and commands;
- thruster availability, allocation, force requests, and gameplay flight assists;
- power generation, storage, routing, allocation, heat, coolant, and failure;
- shield quadrants, frequency, overcharge, absorption, bypass, and collapse;
- weapon firing, ammunition, target locks, hits, damage, and block/component mutation;
- compartment topology, pressure, oxygen, flow, life support, bulkheads, and decompression outcomes;
- sensor contacts, knowledge, confidence, locks, and EWAR;
- navigation, orbit/surface transfer, warp state, NPC tasks, and enemy decisions.

Clients are authoritative only for local presentation preferences and raw input intent. They may predict camera/input feel and interpolate motion/effects; they may not submit outcomes.

## Command path

Every human, automation, NPC, and enemy action should enter through a shared typed command surface:

```text
actor + ship + station/role + sequence + requested action + target/context
  → authentication and rate limit
  → permission/control-lease check
  → proximity/station and lifecycle check
  → authoritative state/resource validation
  → command accepted/rejected with reason
  → simulation outcome
  → causal journal and relevant replication
```

Clients never send “target took 50 damage,” “shield is now 20%,” or “door sealed compartment.” They request fire, allocation, modulation, door operation, repair, or movement; the server resolves results. ADR-0002 Decision D5 makes that structural: the shared command surface is checked against outcome-shaped names, so adding such a command fails the architecture specification instead of passing review.

ADR-0002 also fixes the stage order. Identity, rate limit, payload shape, and sequence or replay checks all run **before** any authoritative state is read, so an unauthenticated or rate-limited actor cannot use rejection behaviour to discover what exists. Target existence and sensor entitlement are then merged into one `TARGET_UNAVAILABLE` reason for the same purpose.

## Replication classes

Six stream classes, matching ADR-0002 D6's six per-observer queues. Each declares
reliability, ordering, an overflow policy from the approved set, its share of the
per-observer byte budget, and where its entitlement comes from. The shares sum to
100, and each class's per-observer queue must carry the same overflow policy as
the class itself — a table that says "reliable" beside a queue that drops is
worse than no table, so the specification checker refuses the mismatch.

| Class | Examples | Reliability | Ordering | Overflow | Byte share | Entitlement |
|---|---|---|---|---|---:|---|
| Lifecycle snapshot | ship identity, loaded state, component schema/version | reliable | versioned, chunked | **REJECT_NEW** | 10% | membership + spatial |
| Durable state delta | component health, breaker state, shield capacity, station lease | reliable | per aggregate | COALESCE | 30% | role + membership |
| High-rate kinematic/presentation | transforms, velocities, beam endpoints, shield ripple parameters | unreliable | timestamped | DROP_OLDEST | 35% | spatial |
| Causal event | hit, penetration, conduit failure, breach, alarm, task creation | reliable | scoped sequence | **REJECT_NEW** | 10% | membership + spatial + severity |
| Topology summary | power region connectivity, compartment state, damaged route | reliable | per aggregate | COALESCE | 10% | role |
| Sensor knowledge | contact estimate, confidence, discovered subsystem/frequency | reliable | per observer | COALESCE | 5% | **per-observer projection** |

**Two classes may neither coalesce nor drop.** A lifecycle snapshot or a causal
event that cannot be delivered flags the observer for **resync** rather than
leaving it believing nothing happened.

**UI query and response is not a stream class.** It is a request/response channel
with permission, rate, and staleness handling and its own bounded queue, kept out
of the six so that "six classes" means six.

**Sensor knowledge is entitlement-bound in the specification, not only in
review.** Its entitlement source is declared as the per-observer projection and
the checker refuses any other value.

### Per-observer budgets

Voidcraft traffic only; vanilla Minecraft and Valkyrien Skies traffic is
additional and is not budgeted here. When Voidcraft's own ship engine
([ADR-0183](decisions/0183-voidcraft-owns-its-ship-engine.md)) sends ship movement and hull
blocks, they count in these numbers.

| Tier | Observers | Mean | p95 | Burst multiple | Hard per-tick ceiling | Interest-set maximum |
|---|---:|---:|---:|---:|---:|---:|
| S — Patrol | 8 | 8 KiB/s | 24 KiB/s | 3× | 16 KiB | 256 |
| L — Capital | 32 | 24 KiB/s | 64 KiB/s | 3× | 16 KiB | 1,024 |
| M — Mega | 48 | 40 KiB/s | 96 KiB/s | 3× | 20 KiB | 2,048 |
| Fleet | 64 | 48 KiB/s | 128 KiB/s | 3× | 24 KiB | 2,048 |

A tier's burst rate may not exceed its own per-tick ceiling times 20, and
aggregate egress — observers times p95 — may not exceed half the reference
server's uplink. At the fleet tier that is 8,192 KiB/s against an allowance of
61,035 KiB/s at the registered reference server's 1,000 Mbit/s (ADR-0003 D1,
amended 2026-10-06; 15,258 KiB/s at the 250 Mbit/s assumed before it).

## Interest management

Relevance is multidimensional:

- spatial: nearby ships, chunks, entities, effects, and windows/external views;
- membership: crew of the ship receive operational state even when not near every component;
- station/role: Engineering needs power/heat/damage details, Tactical needs shields/weapons/locks, Science needs authorized contact knowledge;
- target relationship: selected/locked contacts receive only the knowledge the observer has earned;
- event severity: major shipwide alerts may override normal regional filtering;
- diagnostic privilege: development/admin tools may request deeper state through audited, rate-limited paths.

Interest sets change incrementally. Joining a station or selecting a system triggers a versioned snapshot followed by deltas. Leaving removes subscriptions and bounds queued data.

An interest set is bounded per observer by tier — 256 at S, 1,024 at L, 2,048 at M and Fleet — and observer registration is refused at the configured cardinality limit **before** any of the six per-stream queues is allocated. Detecting excess after allocation is not admission control.

## State versioning and resynchronization

Each replicated aggregate needs a stable identity and monotonic version or sequence within a documented lifecycle. Clients detect gaps and request scoped resync rather than waiting for accidental correction.

Late join/reconnect flow:

1. authenticate and determine ship/role/spatial interest;
2. receive schema/protocol compatibility and lifecycle identities;
3. receive chunked, versioned baseline snapshots;
4. buffer or sequence deltas that occur during snapshot transfer;
5. atomically activate the baseline and replay valid later deltas;
6. request scoped repair if a gap/checksum mismatch remains.

Snapshot generation must not freeze the server or allocate an unbounded duplicate of a mega-ship. Derived indexes may be rebuilt locally from compact authoritative state where safe.

Issue #30 applies this to decompression through
[ADR-0035](decisions/0035-decompression-effects-and-powered-automatic-bulkheads.md).
The server alone selects affected entities and applies their velocity change, which Minecraft's
normal entity synchronization carries to clients. Interior source, pressure, aperture, bulkhead,
and task state is a separate bounded projection: it requires both an owner/allied relationship and
Damage Control permission, carries a monotonic material-state version, reports omissions, and sends
nothing after that version has been successfully queued unchanged. Unauthorized observers receive
no version, count, breach flag, connection id, or cell. Bridge severity remains crew-visible, while individual
atmosphere alert entries remain role-gated.

The production P9 path derives recipients from open Damage Control-permitted station sessions and
queues `voidcraft:decompression_state` on Fabric's reliable play channel. Role loss sends an erase;
disconnect clears both delivery cursors; reconnect and late join receive the current retained
version; the client rejects duplicate and stale versions. The maximum 32/64/64-row payload is
4,335 bytes, measured through the real encoder, below the smallest 16 KiB per-observer tick ceiling.
Absolute throughput percentiles remain a `ref-server` measurement rather than a workstation claim.

Issue #110 applies the same shape to the bridge through
[ADR-0045](decisions/0045-bridge-readout-channel-and-role-scoped-console-disclosure.md).
`voidcraft:bridge_readout` carries one seat's alert list, station detail and crew roster under a
single transport version, to every seated, online crew member of the ship; the domains that seat's
role holds decide which members arrive filled in, and a non-crew observer is in no frame at all.
Two gates bound it rather than one, because a console's own state changes most ticks: a four-tick
minimum interval per observer/ship pair, consulted before anything is projected, and a change
comparison taken at the precision a console draws rather than the precision the simulation carries.
The widest payload the contract can hold is 8,309 bytes, measured through the real encoder, below
the 12 KiB ceiling the packet declares for itself; a payload over that ceiling is refused and
logged rather than queued, and the coordinator retries it at the next interval.

A physical console's own integer arrays are not on this or any Voidcraft channel: a console block
syncs through vanilla `ContainerData`, which is a fixed-width array scoped by an open menu. That is
a real gate and it is not a role gate, which is why the role-scoped disclosure travels beside it
rather than through it.

### Late-join and resync budgets

A baseline transfer is chunked at **8 KiB per chunk, one chunk per observer per tick**, with at most **four concurrent transfers**.

| Tier | Baseline size | Declared completion | Feasible at the declared chunk rate |
|---|---:|---:|---:|
| S — Patrol | 128 KiB | 2 s | 0.80 s |
| L — Capital | 768 KiB | 6 s | 4.80 s |
| M — Mega | 2,048 KiB | 15 s | 12.80 s |
| Fleet | 1,536 KiB | 10 s | 9.60 s |

The feasibility is checked against the **constrained client** — 5 Mbit/s down, 1 Mbit/s up, 150 ms RTT — not against the reference client: baseline plus steady traffic may not exceed half of that downlink. A late join that only works on a fast connection is a late join that excludes players.

The resync delta buffer holds **256** entries and refuses rather than grows; an overflow **abandons and restarts the baseline**. Replay is bounded at **64 deltas per tick**, and the observer stays in the replaying state until its buffer has fully drained, so an older buffered delta can never overwrite a newer live one. A baseline may not be restarted for the same observer more often than once per **10 seconds**, and in a soak more than **two resyncs per observer per hour** is a defect rather than a tuning knob.

## Prediction and interpolation

- Helm input may receive client-side camera/control prediction, but the server and VS physics remain authoritative; reconciliation must be visible and bounded.
- Client rendering interpolates ship transforms and transient shield/weapon effects using server timestamps.
- UI may optimistically show a command as pending, never as successfully applied before acknowledgment.
- Damage, power, atmosphere, shields, ammunition, repair, sensors, and warp transitions are not client-predicted outcomes.
- Presentation events reference committed outcomes so resync can cancel or correct stale visuals without changing gameplay.

## Sensor secrecy

The server maintains truth and a per-observer knowledge projection. Network serializers consume the projection, not the truth object. A client with a basic contact must not receive hidden component coordinates, exact shield frequency, cargo, crew, structural weakness, or target-quality fields “for UI convenience.”

Automated tests inspect serialized payloads at every scan tier and after contact decay, observer transfer, station change, disconnect, and EWAR spoof/degradation.

[ADR-0031](decisions/0031-per-observer-sensor-knowledge-and-disclosure.md) makes all of that specific and executable, and where this document and ADR-0031 differ, **ADR-0031 is authoritative**. [ADR-0039](decisions/0039-physical-sensors-scan-progression-and-subsystem-targeting.md) is the sensor that drives it, and adds one wire-facing rule of its own: a disclosed subsystem travels as a per-observer index, and the join to a real component identity and revision is performed server-side, so no client ever holds another ship's `ComponentKey`. It fixes the field-level disclosure matrix (twenty-seven planned datums, each with a precision per scan tier, a role gate, and an entry cap), the contact state machine and decay policy, per-observer contact and byte budgets per ADR-0003 tier, the reconnect and permission-change policy, the query channel's refusal taxonomy, and the electronic-warfare hook.

Two of its decisions matter to anyone writing replication code here. The projection type validates itself against the matrix, so a projector cannot ship a field its observer has not earned even by mistake. And the wire codec lives in `voidcraft-contract`, whose only ADR-0002 dependency edge is `voidcraft-model`, while the truth objects live in `voidcraft-domain` — so the serializer *cannot* name a truth type, and the architecture gate is what keeps that edge from being added. “Serializers consume a projection” is a classpath fact rather than a review note.

## Abuse and validation

At minimum validate:

- actor/session identity and ship membership;
- station proximity or authorized remote/automation context;
- role permission and exclusive/shared control lease;
- command sequence/replay window and rate limit;
- target existence, lifecycle version, range, arc, line of sight, and sensor entitlement;
- resource/ammunition/power/heat/cooldown and current component state;
- block/chunk ownership and server protection policy;
- payload sizes, list counts, indices, enum/range values, and malformed data;
- reconnect and stale command behavior;
- admin/diagnostic capability and audit trail.

Rejected commands return bounded, non-sensitive reasons. Logging and metrics distinguish user error, stale state, rate limit, malformed packets, and suspected abuse without flooding logs.

## Failure and backpressure

- Per-client outbound queues are bounded by the capacities in ADR-0003 D4; superseded state coalesces, high-rate presentation drops oldest, and a lossless class refuses and flags the observer for resync rather than accumulating unlimited backlog.
- Topology/damage bursts generate aggregate or staged updates within budgets.
- A slow/disconnected client cannot delay server simulation or physics.
- Unknown schema/version fails safely with an actionable compatibility error.
- Partial orbit/warp/surface transfers have a recoverable authoritative stage and idempotent retry/rollback policy.
- Server shutdown and ship unload terminate subscriptions and reject late async/network results.

## Testing matrix

- Dedicated server with zero client-only classloading.
- Two clients competing for and transferring a station control lease.
- Late join during combat and during a topology snapshot.
- Disconnect/reconnect during flight, damage, decompression, repair, and warp transition.
- Packet loss/reorder/duplication simulation where transport semantics permit.
- Stale version and replayed command rejection.
- Large damage burst with bounded queues and correct eventual resync.
- Unauthorized client attempts to infer hidden sensor/frequency/subsystem state.
- Multi-ship/multi-observer interest changes and bandwidth measurement.
- Long soak with save/restart, chunk unload, ship split/merge, and AI crew.

## Observability

Expose development metrics per ship/client/stream:

- commands accepted/rejected by reason and rate;
- snapshot/delta/event bytes and packets;
- dirty entities considered versus transmitted;
- queue depth, coalesced/dropped presentation updates, resync count/size/time;
- sequence gaps, stale results, and checksum failures;
- interest-set size by source (spatial, crew, station, target, diagnostic);
- client interpolation delay and server reconciliation magnitude;
- hidden-field serialization assertions in tests.

Metrics are bounded and disabled or sampled appropriately in production. They support player-facing explanations and profiling without exposing secret opponent state.

The subset of these that a profiling report must carry is fixed by ADR-0003 D9 and refused if absent: queue high-water, coalesced, dropped and rejected counts, deferred work, returned obligations, degradation events, physics rejections, dropped journal facts, per-observer mean and p95 bandwidth, packets per observer per second, snapshot size and time, and resync count.
