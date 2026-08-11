# Multiplayer and Networking Plan

Status: planning baseline. [ADR-0002](decisions/0002-boundaries-authority-tick-thread-model.md) accepted the authority boundary, tick phases, thread ownership, command validation order, and rejection taxonomy that this plan assumes; Issue #3 sets measured network budgets; every gameplay issue owns its replication and abuse tests.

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

| Class | Examples | Delivery strategy |
|---|---|---|
| Lifecycle snapshot | ship identity, loaded state, component schema/version | Reliable, versioned, chunked for late join/resync |
| Durable state delta | component health, breaker state, shield capacity, station lease | Reliable/coalesced dirty delta |
| High-rate kinematic/presentation | transforms, velocities, beam endpoints, shield ripple parameters | Rate-limited snapshots/events with interpolation; only critical transitions reliable |
| Causal event | hit, penetration, conduit failure, breach, alarm, task creation | Ordered/idempotent within a scoped stream; event references authoritative entity/state versions |
| Topology summary | power region connectivity, compartment state, damaged route | Role- and interest-specific aggregate delta; raw graph only for privileged diagnostics |
| Sensor knowledge | contact estimate, confidence, discovered subsystem/frequency | Per-observer projection; never serialize hidden truth |
| UI query response | selected component details, route estimate, damage report | Request/response with permission, rate, and staleness handling |

## Interest management

Relevance is multidimensional:

- spatial: nearby ships, chunks, entities, effects, and windows/external views;
- membership: crew of the ship receive operational state even when not near every component;
- station/role: Engineering needs power/heat/damage details, Tactical needs shields/weapons/locks, Science needs authorized contact knowledge;
- target relationship: selected/locked contacts receive only the knowledge the observer has earned;
- event severity: major shipwide alerts may override normal regional filtering;
- diagnostic privilege: development/admin tools may request deeper state through audited, rate-limited paths.

Interest sets change incrementally. Joining a station or selecting a system triggers a versioned snapshot followed by deltas. Leaving removes subscriptions and bounds queued data.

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

## Prediction and interpolation

- Helm input may receive client-side camera/control prediction, but the server and VS physics remain authoritative; reconciliation must be visible and bounded.
- Client rendering interpolates ship transforms and transient shield/weapon effects using server timestamps.
- UI may optimistically show a command as pending, never as successfully applied before acknowledgment.
- Damage, power, atmosphere, shields, ammunition, repair, sensors, and warp transitions are not client-predicted outcomes.
- Presentation events reference committed outcomes so resync can cancel or correct stale visuals without changing gameplay.

## Sensor secrecy

The server maintains truth and a per-observer knowledge projection. Network serializers consume the projection, not the truth object. A client with a basic contact must not receive hidden component coordinates, exact shield frequency, cargo, crew, structural weakness, or target-quality fields “for UI convenience.”

Automated tests inspect serialized payloads at every scan tier and after contact decay, observer transfer, station change, disconnect, and EWAR spoof/degradation.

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

- Per-client outbound queues are bounded; superseded state coalesces, low-priority presentation may drop, and durable state triggers resync rather than unlimited backlog.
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

