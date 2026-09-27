# ADR-0013: Six ship-local shield regions, hit classification, and independent base state

> **Amended by [ADR-0062](0062-ship-handedness-port-is-plus-x.md) (2026-09-27):** ship-local `+X` is
> port and `-X` starboard, the right-handed reading of a bow at `+Z`. Where this record names a
> side, face or flank, it uses the earlier convention that called `+X` starboard.

- **Status:** **Proposed** — golden classification, fake-adapter frames, live-style VS
  quaternion frames, persistence, emitter association, two-observer spoof refusal,
  diagnostics, and an instrument-mode 100k-hit microbenchmark run on every build.
- **Decision date:** 2026-08-14
- **Owner:** [Issue #20](https://github.com/CrazyMan28/voidcraft-prime/issues/20)
- **Prerequisites:** [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md),
  [ADR-0007](0007-ship-api-adapters-bridge-and-conformance.md),
  [ADR-0009](0009-component-registry.md)
- **Verification harness:** `ShieldClassificationGoldenTest`,
  `ShieldClassificationBenchmarkTest`, `ShieldSystemTest`,
  `ShieldAdapterClassificationTest`, `VsShieldFrameClassificationTest`,
  `ShieldPersistenceTest`, `ShieldReplicationTest`, and `ShieldInspectorTest`
  on every `./gradlew build`

## Context

Voidcraft shields are directional. A hit that is forward in the world can be
aft on a yawed ship, and a shipwide health number would hide that. Issue #20
needs a deterministic mapping from a world impact into one of six ship-local
regions, independent per-region base state, emitter associations through the
Issue #9 component identity, and an authoritative hit result. Recharge, heat,
overcharge, frequency bypass, weapon damage, and final visuals are explicitly
out of scope.

## Decision D1 — Canonical axes are model +Z forward, +X starboard, +Y dorsal

ADR-0006 already fixed model space as right-handed with `+Y` up. This record
names the remaining convention:

| Region | Outward axis |
|---|---|
| Forward | `+Z` |
| Aft | `-Z` |
| Starboard | `+X` |
| Port | `-X` |
| Dorsal | `+Y` |
| Ventral | `-Y` |

Facing `+Z`, `+X` is to the right. That is the right-handed product `X × Y = Z`.
Minecraft yaw 0 also faces `+Z`, so an identity frame's forward face is south in
the overworld; that is a consequence, not a second convention. Gameplay code
never classifies from world axes.

## Decision D2 — The field is a configurable model-space box

`ShieldFieldGeometry` is an axis-aligned box in model metres: origin, positive
half-extents, a surface epsilon in metres, a far-field bound in normalised
Chebyshev distance, an interior policy, an outside policy, and a permutation of
the six regions used as the tie order. Production default is a 32×16×32 m box
about the model origin, classify interior by incoming direction, classify
near-field misses by offset, refuse beyond eight half-extents, and break ties
in the order Forward, Starboard, Dorsal, Aft, Port, Ventral.

The box is data, not a mesh. Classification never samples a block and never
intersects a collision hull. A later issue that measures a need for mesh
intersection would have to replace this record.

## Decision D3 — Classification is bounded math against a versioned `ShipFrame`

`ShieldClassifier` is a pure function of geometry, frame, world impact, optional
incoming vector, and optional surface normal:

1. Refuse a non-unit scale. ADR-0006 already quarantines those ships; a guessed
   hit mapping is how a shield absorbs a shot it should not have.
2. Transform the point by `ShipFrame.toModel` and free vectors by rotation only.
3. Offset from the field origin, divide by half-extents, take Chebyshev max.
4. Occupancy is metre-true per axis: interior when the point is more than
   `surfaceEpsilonMetres` inside every face, exterior when it is more than that
   past any face, otherwise surface. Far-field (Chebyshev max above the
   configured bound) is `INVALID_IMPACT`.
5. Classification vector: interior with `CLASSIFY_BY_INCOMING` uses `-incoming`
   when present; a non-interior surface normal, when present, wins; otherwise
   the normalised offset.
6. The selected region is the first face in the tie order whose axis is at the
   maximum absolute component and whose sign matches. Zero is treated as
   non-negative, so the origin is Forward.

A zero incoming or normal is absent, not a degenerate axis. Exact ties use
equality, not an epsilon; near-ties go to the larger component.

The live adapter's `frameOf` is a field-for-field copy of Valkyrien Skies'
`BodyTransform` ([ADR-0007](0007-ship-api-adapters-bridge-and-conformance.md)).
`VsShieldFrameClassificationTest` calls `VsConversions.frameOf` with a
`BodyTransform` test double so swapping model/world anchors in that copy fails
the test. Fake-adapter tests call `ShipStatePort.frameOf` and
`ShieldSystem.bindActiveFrames`. A dedicated-server projectile is Issue #25's;
this issue has no weapon.

## Decision D4 — Resolve in P7, commit in P8, against a P1-bound frame version

`ShieldSystem.bindActiveFrames` reads `ShipStatePort.frameOf` after P1 has
fixed the view (legal from P2) and records the incarnation, a per-ship bind
version, and the transform. `resolve` is P7: it classifies and returns a
`ShieldHitPlan` that names the ship. `commit` is P8: it refuses a plan whose
ship does not match the handle, assigns a per-ship sequence, retains the
`ShieldHitResult`, and optionally appends a causal fact. `beginTick` clears
`committedThisTick` even when no hit arrives. A mismatched frame version is
`FRAME_VERSION_MISMATCH`. An unbound or unloaded ship is `SHIP_NOT_LOADED`.
A handle whose epoch is not the bound one is `EPOCH_SUPERSEDED`.

The hit result carries region, local impact, frame version, incoming direction,
occupancy, cause, and sequence. Charge is not reduced: absorption is Issue #21.

## Decision D5 — Each region has independent persisted base state

`ShieldRegionState` holds capacity, charge, enabled, collapsed, a finite
frequency placeholder, and a unique list of `ComponentKey` emitters. There is
no ship-wide shield health. Enabled and collapsed are independent flags so a
later failure issue can collapse a region the crew still has switched on.

Emitters must exist, belong to the ship, and declare `voidcraft:shield/emitter`.
Association lives on the bank, not on the component, so a transform change
moves the emitter in the world without rewriting region state. Discovery rules
for emitter blocks are not this issue's.

Persistence is a checksummed per-ship file (`ship-<key>.dat`) at schema version
1, dirty-only, same outer frame as identity and components. Geometry and the six
states round-trip; debug faces and hit events do not. Load sanitises emitter
keys against the live registry so a missing or probe component cannot come back
as an emitter. Retirement deletes the file.

## Decision D6 — Clients cannot choose a region

`ShieldCommands` refuses every `CLIENT` origin. The impact command has no
region field. `claimRegion` exists so a spoofed quadrant has a named entry
point, and it is refused without reading the claimed value. Two observers
projected as `OWNER` and `ALLIED` see the server-classified region;
`UNAUTHORIZED` receives an empty projection, not a redacted row. Frequency is
omitted from the wire shape; Issue #22 owns its disclosure.

Debug visualisation is derived from geometry plus the bound frame. Each debug
face centre classifies as that face. The view is not stored and is not a source
of assignment.

## Rejected options

| Option | Reason rejected |
|---|---|
| Classify from world axes | Explicit non-goal; fails on any yawed ship |
| Shipwide shield health | Explicit non-goal; hides directional failure |
| Mesh intersection or block scan | Unbounded; no evidence it is required |
| Let the client name the region | Authority leak; spoofed quadrant would stick |
| Reduce charge on hit | Weapon/absorption pipeline is Issue #21 |
| Interpret frequency | Frequency warfare is Issue #22 |
| Expand the Issue #7 live probe | Frozen evidence; classification is a pure function of `ShipFrame` |

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests dev.voidcraft.model.shield.* \
  :voidcraft-domain:test --tests dev.voidcraft.domain.shield.* \
  :voidcraft-persistence:test --tests dev.voidcraft.persistence.shield.* \
  :voidcraft-replication:test --tests dev.voidcraft.replication.shield.* \
  :voidcraft-diagnostics:test --tests dev.voidcraft.diagnostics.shield.* \
  :voidcraft-adapter-fake:test --tests dev.voidcraft.adapter.fake.ShieldAdapterClassificationTest \
  :test --tests dev.voidcraft.adapter.vs.VsShieldFrameClassificationTest \
  checkFormat
./gradlew checkArchitectureSources checkArchitectureBytecode
./gradlew build
```
