# ADR-0016: Power generation, storage, priorities, and allocation

- **Status:** **Proposed** — a declared-capacity P5 allocator conserves integer
  watts, sheds by priority, charges and discharges storage, attaches actuator
  loads by adjacency, degrades on a dirty or ownership-invalid view, persists
  stored energy and non-default priorities dirty-only, and writes actuator
  power fractions before P6. Proved by unit, system, persistence, projection,
  inspector, and fake-adapter tests on every `./gradlew build`. Absolute ADR-0003
  P5 budgets remain blocked on the unregistered `ref-server`. Heat, coolant,
  and overload remain Issue #17.
- **Decision date:** 2026-08-15
- **Owner:** [Issue #16](https://github.com/CrazyMan28/voidcraft-prime/issues/16)
- **Prerequisites:** [ADR-0012](0012-incremental-power-network-topology.md),
  [ADR-0014](0014-placement-aware-propulsion-and-control-allocation.md),
  [ADR-0015](0015-server-authoritative-helm-assists-and-replication.md)
- **Verification harness:** `PowerAllocatorTest`, `PowerAllocationSystemTest`,
  `PowerTickDriverTest`, `PowerAllocationPersistenceTest`,
  `PowerReplicationTest`, `PowerInspectorTest`, and
  `PowerAllocationIntegrationTest` on every `./gradlew build`

## Context

Issue #15 published conducting networks as a `PowerPublishedView`. P5 still had
to turn declared generation, storage, and demand into served watts without
walking the live graph, without a Kirchhoff solver, and without inventing a
path on a dirty or ownership-invalid view. Actuators already existed as Issue
#12 components that cannot carry a second extension, so they are not power
nodes and still have to draw from a network. Weapons and shields will spike
demand on the same tick that consumes the watts; a client must not invent that
load.

This issue does not place in-game block/item models, integrate heat, overload
relays, or author a crew Engineering console. Those remain later issues.

## Decision D1 — Watts and watt-ticks

`PowerNode.declaredCapacity()` is watts of generation or demand, or watt-ticks
of storage capacity. One tick of N watts moves N watt-ticks into or out of
storage. Link ratings remain topology edge bounds, not allocated flow.

## Decision D2 — Allocation is a declared-capacity pool per published network

Each conducting published network is one pool. A node belongs to at most one
network; `PowerPublishedView` construction refuses duplicate membership.
Generators in the pool produce their full declared watts. Consumers and
attached loads draw from that pool.
This is ADR-0012 D6's contract, not a per-edge current solver. Cost is
`O(nodes + attached)` with no search and no per-tick graph walk. P5 reads
`PowerPublishedView` only.

The conservation identity holds per network as exact integer arithmetic:

```text
generation + storageDischarge == consumption + storageCharge + unused + isolated
```

The `isolated` term on a conducting network is zero. Ship-level
`isolatedDemand` is provenance for loads that sit in no conducting network and
is not added into any network's generation account.

## Decision D3 — Priorities then identity

Consumers inside a pool are ordered by `PowerPriority` ordinal, then by node
or component id. Lower bands shed first. The last underserved load in that
order may receive a remainder (`PRIORITY`). A fully served load cannot carry a
shed reason. Missing priorities default to `NORMAL` for graph consumers and
`HIGH` for attached actuators.

CLIENT priority commands need the same engineering authority breaker commands
do, a strictly increasing sequence, and eight distinct commands per tick. The
ninth is `RATE_LIMITED`. SERVER origins skip that gate. Setting priority on a
conduit, breaker, generator, or storage node is `NOT_A_CONSUMER`.

## Decision D4 — Storage charges xor discharges

Surplus generation charges storage up to remaining room, in node-id order, and
unused is the leftover. Deficit discharges storage after generation is
exhausted, in the same order. A tick never charges and discharges. Exact match
leaves stored energy untouched. A dirty or ownership-invalid view freezes
storage and produces no generation.

## Decision D5 — Attached loads join by adjacency

Thrusters are attached loads, not power-graph nodes. A load occupying the same
cell as a conducting published node, or a face-adjacent cell, joins that
node's network; a tie picks the smaller network id. Otherwise the demand is
isolated and the actuator's power fraction is zero. Inoperative and destroyed
actuators are skipped. P5 writes `ThrusterExtension.powerFraction` only when
the change is at least `1e-6`, so generation does not churn on an idle tick.

## Decision D6 — Degrade rather than invent a path

`PowerAllocationContract.solvable` is false when `ownershipValid == false` or
`dirty == true`. The solver then returns generation 0, frozen storage, and
every load `DEGRADED` / isolated. A missing published view is allocated as
empty rather than skipped, so attached actuators cannot keep a stale fraction.
The same inputs produce the same outputs.

## Decision D7 — Transients are server-owned and same-tick

`reserveTransient` adds extra watts to a consumer or actuator for the next
solve and expires at the end of that solve. CLIENT origins are refused before
any state is allocated. Weapons and shields will call this from the same tick
that consumes the watts; this issue supplies the reservation, not those
systems.

## Decision D8 — Persist stored energy and non-default priorities only

Schema version 1 (`VCPA`) writes ship key, stored watt-ticks, and commanded
priority bands. Derived flows rebuild in P5. The outer frame matches the power
graph store: CRC-32, schema version, body. Foreign magic, unsupported version,
truncated bytes, and a checksum mismatch are refused and the file is left in
place. Dirty-only writes; an idle charged battery does not re-persist. Files
live under `voidcraft/power-alloc`. Retirement deletes the file.

## Decision D9 — P5 before P6, aggregate replication

Bootstrap pumps P4, then P5 for each active ship, then the flight solve, so
actuator feasibility sees this tick's watts. Owners and allies receive
allocated generation, consumption, charge, discharge, and unused on the same
bounded topology-summary projection Issue #15 already used. Unauthorized
observers still receive an omitted projection. Members, cells, and routes stay
off the wire.

## Amendment 1 — Battery sizes, limits, the reserve and the life support lock (PR #1065)

- **Sizes and limits.** A battery holds 100 ticks of its class's reactor core: 38,400, 102,400, 409,600,
  1,638,400 and 6,553,600 watt-ticks from light to strategic (`PowerBlockRatings`). It discharges at most that
  core's watts a tick and charges at a thousandth of its size a tick, so charging a bank never trips a breaker
  (`EndeavourBatteryScenarioTest`). A battery saved at an old size is read at the new size with its energy kept.
- **Reserve.** A fifth of every stock battery is held back for attached life support; no other load may draw it.
  With the plant dead and the lock off, her other loads run down to the reserve in the time usable energy over
  measured load predicts, within a second.
- **Lock.** Per network, once a ship is out of the fight, a network's plant is dead, or she is CRITICAL and short of
  air, that network's stored energy feeds only life support (`LifeSupportLock`). Only a network with both storage
  and life support is locked. It lifts by itself after `RECOVERY_TICKS` on generation alone, or by an Engineering or
  Captain order (`power.release_life_support_lock`, Lumen's `breaker_order` `life_support_lock_off`), which holds
  until power returns. Alert `LIFE_SUPPORT_LOCK`; the Engineering panel shows cause and seconds left.
- **Seconds left.** The clock is timed at life support's full draw, not at what it drew this tick: an idle unit asks
  for nothing, so a measured clock read 0:00 with full batteries. The lock solves the tick once more with every
  working life-support unit at its rated watts (`PowerAllocationSystem.rateLifeSupport`, the atmosphere's own
  tuning) and divides each locked network's energy by the discharge that solve takes, the plant's share and the
  battery discharge limit included; the shortest network wins. When no battery would be drawn on, the clock is
  `Status.UNTIMED` (the panel shows `--:--`). It reads 0 only with the lock off or the batteries empty. A unit that
  starts asking under the lock is fed from the batteries
  (`aUnitThatStartsAskingUnderTheLockIsFedFromTheBatteries`).
- **Restart.** The lock, an off order and a recovery timer are not saved: after a restart the lock is judged again
  from scratch within a tick. Who last moved a breaker (`BreakerMover`) is not saved either; every breaker reads
  as built after a restart.
- **Write bound.** Stored energy is saved at most once every 100 ticks per ship while it changes, and flushed at
  shutdown (`PowerAllocationSystem.ENERGY_SAVE_TICKS`). The earlier "1% change" rule was dropped: it could not meet
  the bound on a discharging bank. Writes go to a unique temporary file, an atomic move and a directory force that
  Windows refuses and is tolerated (`FilePowerAllocationStoreWindowsTest`).
- **Auto.** Auto judges a tie against generation alone, so a draining or full battery neither blocks nor undoes a
  tie it closed (`theAeternumUnderAutoKeepsATieClosedForADeadBusWithFullBatteries`). A breaker the crew moved by
  hand is theirs; Auto does not use it until Engineering switches Auto off and on again.
- **Engineering panel.** Its own pair of channels (`voidcraft:power_panel_view`, `voidcraft:power_panel_order`):
  a report (version 2, which adds the life-support reserve the ship goes dark at) of at most 32 breakers and
  4,096 bytes every 10 ticks to the console's open screen, and a 27-byte order (version 2) that becomes the same
  station command a key sends. A breaker order carries the breaker's number
  and its cell; the server ignores it when that number now names another cell, because numbers shift when a breaker
  is lost. The panel sends one order a breaker at a time and none from a report older than 1.5 s. Breaker and lock
  changes also send `ship_cue` sounds, at most 8 breaker cues a ship a tick. A breaker is named after the nearest
  room mark in its own or a neighbouring compartment, a tie going to the lower cell (x, then y, then z), so the name
  does not depend on the order the marks were registered in (`PowerPanelLabelTest`). The emergency keys (OFF, AUTO,
  COMBAT, MANUAL) are on the panel's POWER page and send the console's existing menu buttons
  (`BUTTON_ENGINEERING_EMERGENCY_BASE` + mode).

## Rejected options

| Option | Reason rejected |
|---|---|
| Kirchhoff / edge-flow solver | ADR-0012 D6; no near-term consumer; cost would be the graph |
| Adding `isolatedDemand` into the per-network identity | Isolated loads are not on that network; it failed conservation tests |
| Making thrusters power-graph nodes | They cannot carry a second extension; adjacency is the smallest contract |
| Client-origin transient reservation | A client must not invent load |
| Persisting derived flows | They rebuild from the published view and stored energy |
| Heat, overload, reactor cascades | Issue #17 |

## Honest gaps

- No in-game block/item models. Capacities are uniform defaults.
- `PowerAllocationCommands` is proved by tests and not composed in bootstrap:
  no engineering command ingress exists before Issues #18 and #49.
- Weapons and shields do not yet call `reserveTransient`.
- Absolute P5 budgets remain blocked on `ref-server`.
- Live Valkyrien Skies two-client power is a documented absence, the same
  honesty Issues #12, #13, and #15 used.

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.power.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.power.*'
./gradlew :voidcraft-application:test --tests 'dev.voidcraft.application.power.*'
./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.power.*'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.power.*'
./gradlew :voidcraft-diagnostics:test --tests 'dev.voidcraft.diagnostics.power.*'
./gradlew :voidcraft-adapter-fake:test --tests 'dev.voidcraft.adapter.fake.PowerAllocationIntegrationTest'
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
```
