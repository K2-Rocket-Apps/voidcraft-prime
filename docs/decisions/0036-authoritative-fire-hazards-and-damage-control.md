# ADR-0036: Authoritative fires, bounded secondary hazards, and causal damage-control tasks

- **Status:** **Proposed** — Issue #32's retained fire state, atmosphere-aware decay, bounded
  spread and component consequence path, persistence, task/alert disclosure, and diagnostics are
  implemented. Absolute phase and network percentiles remain blocked until ADR-0003 records a
  `ref-server`.
- **Decision date:** 2026-08-25
- **Owner:** [Issue #32](https://github.com/CrazyMan28/voidcraft-prime/issues/32)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0027](0027-authoritative-production-damage-engine.md),
  [ADR-0034](0034-compartment-atmosphere-pressure-oxygen-and-life-support.md), and
  [ADR-0035](0035-decompression-effects-and-powered-automatic-bulkheads.md)

## Context

Damage needs a localized, explainable secondary-hazard model without letting a client, a random
visual effect, or an all-block tick scan decide gameplay. Fire is the first supported hazard kind.
It consumes only committed damage and retained compartment atmosphere, works in explicit ship-local
cells, and exposes the same causal task surface for player, automation, NPC, and future repair
systems.

## Decision D1 — Committed damage and failed components are the only ignition sources

`HazardSystem` receives a `DamagePlan` only after the authoritative damage path committed in P8.
It accepts a bounded, sorted subset of that plan's dirty cells and records `FIRE`, cell, severity,
cause reference, and changed tick. A component can create a fire only when an ordinary registry
`DAMAGE` update committed it to `INOPERATIVE` or `DESTROYED`; this includes thermal overload and
damage to powered systems, without giving a thermal prediction or client report authority.

The retained state is per active ship and bounded by `HazardTuning`: maximum active fires, ignitions
per commit, spreads per tick, and component-damage commits per tick. When the active set is full,
the system keeps deterministic insertion order, retains an exhaustion indicator for operators, and
never silently performs a whole-hull query.

## Decision D2 — Atmosphere and fuel determine fire evolution in P6

P6 decays each retained fire against a `CombustionConditions` value from the clean published
compartment topology and gas view. Unknown, vacuum, insufficient oxygen, or insufficient pressure
uses the configured oxygen-starved decay; it cannot sustain or spread fire. A `HazardSpreadPort`
asks the Ship API for at most six ship-local neighbours and accepts only the server-owned
`HazardFuelCatalog`. Targets and sources are sorted before the configured spread budget applies,
so outcomes are deterministic.

No visuals, client request, or block scan creates an outcome. Fires cause bounded component
integrity loss at their own cells. P6 only stages the mutation against the observed component
revision; P8 makes the registry update with `ComponentCause.DAMAGE`. A same-tick modification
therefore refuses rather than overwriting a newer outcome. Block mutation effects remain owned by
the production damage path and a later physical-repair/fire-suppression issue rather than bypassing
its admission, rollback, and topology invalidation gates.

## Decision D3 — Tasks, alerts, diagnostics, persistence, and replication derive from retained state

Every retained fire produces a `SUPPRESS_HAZARD` damage-control task with real cell and severity;
closing the hazard through the server suppression surface removes that task. `BridgeAlertSystem`
creates a localized `HAZARD` alert and preserves the existing role/detail gates. The P9 damage
control projection merges retained hazard tasks into its existing role-scoped, change-only path;
unauthorized observers receive no hazard cell, count, version, or causal reference.

`HazardCodec` persists validated per-ship snapshots with schema and checksum. Unreadable files are
reported and left unchanged; loaded state installs only after the matching ship is active. The
permissioned `HazardInspector` reports bounded causal state and has the same principal/rate guard
as other interior diagnostics, so it cannot become an enemy-state oracle. The developer command
`/voidcraftdev inspect hazard <ship>` exposes that server-only inspector under the existing
developer flag and permission requirement.

## Decision D4 — Performance evidence is a bounded-work guard until a reference host exists

The test graph proves deterministic six-neighbour spread, active/ignition/spread/component bounds,
vacuum extinction, suppression, stale P8 refusal, corrupted persistence retention, and disclosure
gates. That is evidence of work shape and correctness, not a claim of absolute tick time,
allocation, or sustained multi-client bandwidth. Those percentiles require ADR-0003's unregistered
`ref-server` and network fixture.

## What this record does not decide

| Deliberately out | Where it belongs |
|---|---|
| Detailed combustion chemistry, smoke, coolant leaks, and non-fire hazard kinds | Follow-up issue consuming `HazardKind` |
| Physical player repair/suppression interaction, tool inventory cost, and cabling | Issue #33 |
| NPC task execution | Later crew issue using the same task record |
| Direct burn-through block mutations outside the damage transaction | Later issue that preserves ADR-0027 admission/rollback/topology rules |
| Absolute timing, allocation, and bandwidth percentiles | ADR-0003 reference-host evidence |
