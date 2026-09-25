# ADR-0054: Placed sensor arrays — directional, cell-centred hardware on the existing sweep

- **Status:** **Proposed** — Issue #133 registers `voidcraft:search_array` and
  `voidcraft:survey_array`, their items, assets, and block-to-component discovery rules. A placed
  array becomes the existing `voidcraft:sensor/search_array` or `voidcraft:sensor/survey_array`
  component; it is neither a second sensor simulation nor an adapter-side special case.
- **Decision date:** 2026-09-24
- **Owner:** [Issue #133](https://github.com/CrazyMan28/voidcraft-prime/issues/133)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0009](0009-component-registry.md),
  [ADR-0010](0010-incremental-component-discovery-causal-topology.md),
  [ADR-0016](0016-power-generation-storage-allocation.md),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md), and
  [ADR-0039](0039-physical-sensors-scan-progression-and-subsystem-targeting.md)
- **Verification harness:** `SensorDiscoveryRulesTest`, `SensorBlockRegistrationTest`,
  `ClientAssetCompletenessTest`, `SensorArrayPlacementIntegrationTest`, and
  `SensorScaleTest`

## Context

Issue #35 established two physical sensor component types and the authoritative sweep that reads
them, but supplied them only through a fixture. A player could fit neither the short, wide search
instrument nor the long, narrow survey instrument to a ship. This issue closes that physical
placement gap without changing scan progression, per-observer knowledge, the disclosure matrix,
or the power allocator's existing continuous sensor load.

The important placement question is not only which component type an id authors. A sensor's
world-space origin and boresight already decide its range, arc, and occlusion in `SensorSweep`.
Using a default forward vector, or treating its cell as decorative, would quietly author different
hardware than the player selected.

## Decision D1 — A dish's block facing is its ship-local forward axis

`SensorDiscoveryRules` accepts only an oriented `BlockSample`. It converts that facing through
`BlockFacingAxes.shipLocalAxis` and stores it in `ComponentPlacement.forward`; it does not negate
the vector. A sensor dish looks where its face points. This is the same relationship as a weapon
mount, not a thruster nozzle: a nozzle's facing describes exhaust, whereas a dish has no
reaction-direction inversion.

A sample with no facing is refused. Authoring an omnidirectional default would make the player
choice invisible and could report contacts a correctly faced narrow survey dish would never earn.
`SensorDiscoveryRulesTest` covers both registered types, all authored defaults, and this refusal;
`SensorArrayPlacementIntegrationTest` proves that turning a real placed block away suppresses a
real sweep return.

## Decision D2 — The sensor origin is the placed cell centre

Discovery preserves the `BlockCell` in `ComponentPlacement`. When `SensorSweep` evaluates a return,
it converts `cell + (0.5, 0.5, 0.5)` and the stored ship-local forward vector through the
authoritative `ShipFrame`. The former is the world-space origin; the latter is the world-space
boresight. No Fabric or Valkyrien Skies type enters the sensor domain, and no gameplay code repeats
the conversion.

Position therefore **does** affect sensing. Moving a dish moves the point range and aspect are
measured from, while moving or rotating a hull changes only its `ShipFrame`, not saved local
placement. The fake-adapter integration test places a target at the actual acquisition boundary and
proves that moving a dish by two ship-local cells crosses it. This is a simulation contract, not a
visual convention.

## Decision D3 — Placement authors the existing types with explicit defaults

| Block | Component type | Tuned role |
| --- | --- | --- |
| `voidcraft:search_array` | `voidcraft:sensor/search_array` | 1,200 m, 240°, at most `BETTER` |
| `voidcraft:survey_array` | `voidcraft:sensor/survey_array` | 3,200 m, 70°, can earn `DEEP` |

Both records start intact (`100/100`), operational, and `SensorMode.ACTIVE`. Tuning remains in
`SensorTypes`, rather than copied into a block entity or extension, so placed, fixture, and
restored arrays use one data-driven catalog. The mode remains an explicit extension value because a
future authoritative command needs state it can change; no client block state decides sensing.

## Decision D4 — Placement invalidates only sensor and power consumers

The rules name `{SENSOR_TOPOLOGY, POWER_TOPOLOGY}`. The first tells sensor consumers the fitted
hardware set changed; the second tells the existing ADR-0016 graph a continuous load appeared,
moved, or disappeared. A one-cell edit remains a one-cell discovery job; there is no all-ship block
scan and no per-tick component discovery.

`PowerAllocationSystem` already reads the `SENSOR_ARRAY` capability and declares each operational
array's configured continuous draw. `SensorPowerPort.ofAllocation` reads served watts, not demand:
a disconnected or shed dish contributes no capability and the sweep produces no return. The
placement suite proves this through the actual topology publisher and allocator, not a hand-set
power fraction.

## Decision D5 — The existing sweep and disclosure path remain the only contact source

Placed records enter `SensorSuiteIndex` by capability just as fixture records do. The server's
authoritative sweep feeds the existing per-observer `KnowledgeLedger`; no block, client, or item
creates a contact. The integration oracle compares a block-built survey dish with a separately
authored fixture record at the same placement and requires equal contact tier, confidence, and
observed depth. Science and Tactical observers receive the same scan but the pre-existing disclosure
matrix still withholds Science's subsystem inventory from Tactical.

Breaking the block removes the discovered physical component. The next suite resolve has no live
array key and the next sweep returns nothing; reloading an intact ship revalidates the block and
keeps its component identity. Stale arrays would otherwise be both a wrong contact source and an
unbounded runtime entry per rebuilt dish.

## What this does not decide

- No new contact model, scan tiers, thermal model, target-lock policy, spoofing model, or client
  authority. ADR-0031 and ADR-0039 remain the owners.
- No block entity, saved per-block tuning, array inventory, or mode-control UI. A placed dish has
  the existing type and extension only.
- No reuse of a shield emitter, jammer, or point-defense component merely because models are
  visually convenient. The registered component ids, capability, power draw, and sensing semantics
  remain the sensor catalog's own.
- No unbounded performance claim. `SensorScaleTest` remains the scale gate: suite resolution is by
  sensor capability, sweep work remains bounded by `SensorSweepBudget`, and extra non-sensor hull
  components do not create extra array work.

## Consequences

- The Redstone creative tab exposes both arrays with resolvable blockstate, block model, item
  model, language, and registration coverage.
- `/voidcraftdev inspect component <ship>` is the live dedicated-server placement diagnostic: it
  reports the physical component type, cell, forward axis, provenance, dependencies, and queued
  invalidations. The accompanying block-built sensor smoke uses that output; the fake-adapter suite
  is the per-observer sensing oracle because a headless server console is not a seated observer.
- The sweep remains O(installed arrays plus bounded candidates), not O(ship blocks): placing or
  removing a dish creates one incremental discovery obligation and the indexed capability query
  sees the result.
