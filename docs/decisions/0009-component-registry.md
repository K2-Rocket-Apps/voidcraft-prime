# ADR-0009: Component registry — stable identity, typed capabilities, indexed query, dirty persistence

- **Status:** **Proposed** — the registry, indexes, persistence codec, diagnostics, and
  disclosure filter are proved by execution on every build. See
  [Verification](#verification). There is no live dedicated-server restart for
  components; Issue #8 already proved `ShipKey` survives that path, and this
  issue's required tests name a fake Ship API fixture rather than a live one.
- **Decision date:** 2026-08-13
- **Owner:** [Issue #9](https://github.com/CrazyMan28/voidcraft-prime/issues/9)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md),
  [ADR-0008](0008-ship-identity-persistence-and-migration.md)
- **Verification harness:** unit, golden, fake-integration, and microbenchmark
  tests run by `./gradlew build`

## Context

ADR-0006 said the Ship API answers *where* a ship is and what its cells contain,
and that "Issue #9 owns the component registry and the spatial index this API
deliberately does not provide". ADR-0008 made `ShipKey` durable across a
restart, which is the ownership handle this registry keys per-ship state on.
Nothing in those records minted a component id, a capability, a health value,
or a ship-local index — and Issue #9's own non-goals forbid filling that gap
with thruster, conduit, shield, weapon, console, or atmosphere classes.

The work is therefore a framework with one demonstrated consumer: a
non-gameplay probe/marker fixture that proves extension, indexing, persistence,
and disclosure without pretending to be gameplay.

## Decision D1 — Identity is a `ComponentKey`, minted by Voidcraft, bound to a `ShipKey`

`ComponentKey` is a positive long, refused at zero, never a Valkyrien Skies
block-entity id and never a client-facing token. The registry mints it from a
counter that is persisted in a catalog file so a removed component's key is
never reused. Ownership is the `ShipKey` on the record. A call that names the
wrong ship is `WRONG_SHIP`; a call that names a missing key is
`COMPONENT_UNKNOWN`. Both refuse rather than overwrite.

A restart restores the same keys because they are Voidcraft-owned bytes keyed
by the `ShipKey` Issue #8 already made durable — not because an engine promised
to keep a tile-entity id.

## Decision D2 — Type and capability are namespaced ids, not a closed gameplay enum

`ComponentTypeId` and `CapabilityId` follow `BlockTypeId`: a namespace and a
path, nothing else. A `ComponentTypeCatalog` starts empty. Gameplay types arrive
with the issue that implements them. Issue #9 registers only
`voidcraft:test/probe` (required `ProbeExtension`, capabilities inspectable and
locatable) and `voidcraft:test/marker` (no extension, locatable only), so a
capability query can return one type and not the other.

Capabilities live on the type descriptor, not on the instance, so a live record
cannot desynchronise from the type it was registered as. Querying a capability
no registered type declares returns an empty list, not a fault.

## Decision D3 — Placement is ship-local; world answers go through `ShipFrame`

`ComponentPlacement` is a `BlockCell` plus a non-zero ship-axes `ModelVector`
forward. World position and world forward are named conversions on that record
(`toWorld`, `forwardInWorld`) that take a `ShipFrame`. A transform change
therefore moves the component in the world without rewriting the record. The
fake adapter's `reposition` fixture proves it: local cell unchanged, world
point changed.

## Decision D4 — Health and operating state are distinct, and they constrain each other

`ComponentHealth` is current/maximum integrity, not a ship-wide health number.
`ComponentOperatingState` is `OPERATIONAL`, `DEGRADED`, `INOPERATIVE`, or
`DESTROYED`. `DESTROYED` requires zero remaining health; `OPERATIONAL` and
`DEGRADED` require remaining health. A healthy component may still be
`INOPERATIVE` — a later power or control issue will need that combination, and
deriving operating state from health alone would make it inexpressible.

Every successful mutation advances `ComponentRevision`. An update that presents
a different revision is `STALE_REVISION` and is not applied.

## Decision D5 — Extension state is typed and codec-owned; the registry is not a blob map

`ComponentExtension` is an interface a type implements. The catalog holds the
codec. Persistence asks that codec for bytes; register and update ask it to
encode before the record is admitted, so a class the codec cannot name is
`UNSUPPORTED_EXTENSION` rather than a live record that later blows up on save.
An unknown type or schema is a refusal, not a payload stored for later. That is
the "unsupported capability data fail safely" criterion, and it is why the
registry never sees a `byte[]`.

## Decision D6 — Indexes, not scans

Identity is a map. Capability is a per-ship map of capability to keys.
Spatial lookup is a per-ship hash of 16-cell cubes; a region query visits
occupied cubes that intersect the region (probing those cubes when the region's
cube span is the cheaper walk, otherwise scanning occupied cubes and skipping
non-intersecting ones). It never walks the region's empty volume and never
other ships. Collection stops one match past the registry's bound
(`DEFAULT_REGION_LIMIT` = 8,192) and fails with `REQUEST_TOO_LARGE` rather
than truncating. Negative coordinates use `Math.floorDiv`, so a cell at
`-1` is not silently placed in cube zero.

Idle cost is zero: the registry does no work unless it is called. Dirty
persistence snapshots only ships whose live set changed, and rewrites
`catalog.dat` only when the minting counter changed.

## Decision D7 — Persistence is per-ship, dirty-only, Voidcraft bytes, checksummed

The wire format matches Issue #8's outer frame: 8-byte CRC-32, 4-byte schema
version, then the body. Catalog file `catalog.dat` holds the minting counter
(measured **20 bytes**). Each dirty ship is `ship-<key>.dat`. Measured encoded
size of one probe component is **129 bytes** for the framed ship file;
**150 probes are 15,774 bytes**, well under ADR-0003 D7's 96 KiB patrol
compact-state budget (which is for the whole ship, not components alone).

A newer schema version is refused. A synthetic older version is migrated
forward by a chain of `ComponentSchemaMigration`s — no production predecessor
exists yet, the same shape as ADR-0008. A corrupt file is not deleted.

`ComponentPersister.saveDirty` takes an immutable `ComponentPersistBatch` from
the registry (the P10 snapshot the tick driver will call) and writes it; this
issue does not hook it to `END_SERVER_TICK` because `voidcraft-application` is
still unpopulated. Tests call it directly. Acknowledgement is generation-based:
a mutation that happens after the snapshot was taken keeps the ship dirty. A
failed `loadAll` abandons any ships already restored so the registry is never
left half-full.

## Decision D8 — Events are typed and caused; drop/restore is not a gameplay mutation

Register, update/relocate, and remove each emit a `ComponentEvent` with
revision, tick, and `ComponentCause`. The closed cause set is
`EXPLICIT_MUTATION`, `PERSISTENCE_REHYDRATE`, and `FIXTURE`. Discovery, damage,
and repair each add a cause when they exist. Drop/restore around persistence
does not emit events: those are lifecycle around the same records.
`PERSISTENCE_REHYDRATE` is a reserved ordinal so Issue #10 can emit a
persistence-driven mutation without a schema bump.

A listener that throws rolls back the live set for that mutation. A key minted
by a register that then rolled back is not reused.

Structural mutations (`register`, `relocate`, `remove`) are annotated
`@CalledIn({P2, P8})`. Health, operating state, and extension updates are
`@CalledIn(P8)` only. Restore and drop are `@CalledIn({P0, P2, P8})`. Dirty
snapshots and acknowledgements are `@CalledIn(P10)`. The class is
`@CalledOn(GAME)`. Runtime phase enforcement remains the tick driver's, as with
the Ship API.

## Decision D9 — Diagnostics are bounded; replication omits the unauthorized observer entirely

`ComponentInspector` returns at most N records per ship (default 64) and never
the raw extension payload — only `ComponentExtension.diagnosticSummary()`.

`ComponentProjector` returns core state (type, cell, health, operating state,
capabilities) for `OWNER` and `ALLIED`, and an **empty list** for
`UNAUTHORIZED`. Hidden enemy details are not replicated as redacted rows a
client could still parse. Extension payloads are never projected.

`ComponentCommands` in `voidcraft-domain` refuses every `CLIENT` origin,
including a spoofed `ComponentKey` that happens to exist, and never reaches the
registry. That gate lives in domain so `voidcraft-application` can name it from
P3 without a replication dependency. Possession of a key grants nothing. The
projection token currently equals the `ComponentKey` value for entitled
observers; Issue #34 owns per-observer opaque contacts. Owner and allied
observers receive the same core state; any other relation is an empty list.

## Decision D10 — This issue does not detect split or merge

ADR-0008's inherited work named Issues #9, #27, and #28 as the work that would
eventually call `transitionTo(RECONCILING, IDENTITY_CHANGE_HINT, ...)`. Issue
#9 delivers the spatial index a connectivity check can query. It does not
walk `ShipBlockPort` looking for components whose cells have left the ship —
that is incremental discovery, which is Issue #10's. Nothing in this issue
calls the reconciliation fail-safe. That is stated rather than hidden.

## Measured query cost

On the four-vCPU host that ran the unit tests, a registry of 6,000 components
(the mega-class count):

| Query | Work | Wall |
|---|---|---|
| Identity `get` | 100,000 lookups of one key | 11.7 ms (~117 ns each) |
| Capability `byCapability(INSPECTABLE)` | 1,000 queries returning 3,000 matches | 273 ms (~273 µs each) |
| Spatial `inRegion` of a 17-cell span | 1,000 queries | 31 ms (~31 µs each) |

These are not ADR-0003 reference-hardware claims. They are the microbenchmarks
the issue required: identity lookups at patrol (150), capital (1,500), and mega
(6,000) counts must beat a linear scan of the same set, capability and spatial
queries at mega count must return the expected hit counts, and a 2 s CI ceiling
keeps a slow host from flaking. Absolute tick-budget claims remain blocked on
the missing reference server. Capability cost scales with match count because
the result is copied; a whole-ship inspectable query of a mega ship is the
expensive end of that shape, not a hidden scan of markers.

## Rejected options

| Option | Reason rejected |
|---|---|
| A closed enum of THRUSTER/SHIELD/WEAPON capabilities | Issue #9's non-goal: "Do not implement real thrusters, conduits, shields, weapons, consoles, or atmosphere components" and "Do not design capabilities for speculative systems with no roadmap consumer" |
| Store extension state as `byte[]` on the record | The registry would become the untyped god object the issue forbids |
| Put the component spatial index on the Ship API | ADR-0006 already split this: `ShipLocatorPort` answers which ship a world point is on; a ship-boundary port cannot own an index over gameplay concepts it is forbidden to know about |
| Persist through Minecraft NBT | Same inward-module constraint as ADR-0008 |
| Rewrite every ship file every save | The issue's performance considerations require dirty persistence; identity's one-file format had no per-record offset table, but components are naturally per-ship |
| Wire persistence into `VsShipAdapter` | Components are Voidcraft-owned, not minted from engine ids. Putting them in the VS adapter would scatter gameplay into the boundary Issue #6 exists to keep clean |
| A live dedicated-server component restart | Not in the required tests. `ShipKey` continuity is Issue #8's live proof; this issue's fake-ship suspend/persist/reload uses that key |
| Implement split detection from cells leaving `ShipBlockPort.extentOf` | Issue #10 owns incremental discovery |

## What is still not proven

| Claim | Status |
|---|---|
| Components surviving a live dedicated-server restart | not run — required tests name the fake Ship API; `ShipKey` continuity is Issue #8's |
| `ComponentPersister.saveDirty` being called from P10 on a running server | not wired — `voidcraft-application` has no tick driver yet |
| Split/merge moving components between `ShipKey`s | not run, and not this issue's (Decision D10) |
| Per-observer opaque tokens distinct from `ComponentKey` | deferred to Issue #34 |
| Absolute tick-budget claims on reference hardware | blocked on the same missing reference server ADR-0003 already recorded |

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build
```

| Suite | What it establishes |
|---|---|
| `ComponentValueTest`, `ComponentPlacementAndRecordTest` | keys, health bounds, operating-state agreement, ship-local to world conversion through `ShipFrame`, fault-code completeness, append-only ordinals |
| `ComponentRegistryTest` | minting, caused events including relocate, capability selectivity, spatial bounds, duplicate/wrong-ship/stale/unknown-type/missing-extension/wrong-class-extension refusals, listener rollback, drop/restore key stability with no events, dirty snapshot/ack |
| `ComponentSpatialIndexTest` | inclusive region, negative coordinates, cube boundary at 15/16, seeded brute-force agreement, move/remove |
| `ComponentRegistrySurfaceTest` | `@CalledOn(GAME)`, exact P2/P8 structural mutations, P8-only updates, P0/P2/P8 restore/drop, P10 snapshot/ack |
| `ComponentCommandsTest` | CLIENT origin cannot mutate a live record; SERVER origin can |
| `ComponentRegistryBenchmarkTest` | patrol/capital/mega indexed get vs scan; mega capability and spatial hit counts |
| `ComponentCodecTest` | round-trip including inoperative/destroyed, 129-byte probe file, 15,774-byte patrol set, checksum, newer-schema refusal, synthetic migration, unknown-type refusal, truncated/hostile-count/hostile-extension/zero-key/duplicate-key |
| `FileComponentStoreTest` | missing-is-empty, atomic write, corrupt file preserved, dirty ships only rewritten, catalog idle, failed loadAll rolls back |
| `ComponentInspectorTest` | per-ship bound and no raw extension payload |
| `ComponentReplicationTest` | unauthorized observer sees nothing; allied sees the same core state as owner |
| `ComponentTransformFixtureTest` | fake-ship `reposition` moves world position and world forward and leaves local placement |
| `ComponentFakeShipIntegrationTest` | fake-ship suspend, file persist, reload, same `ComponentKey` and `ShipKey` |

## Inherited work

- Incremental discovery, topology-dirty events, and the causal journal that
  retains these events — Issue #10.
- Thruster capability and placement-aware force — Issues #11 and #12.
- Per-observer opaque contacts — Issue #34.
- Hooking `ComponentPersister` to P10 in the tick driver —
  `voidcraft-application`, when that module is populated.
- Calling `RECONCILING` from a real split/merge signal — Issues #10, #27, #28.

## Primary sources

- [ADR-0002: boundaries, authority, tick phases, thread ownership](0002-boundaries-authority-tick-thread-model.md)
- [ADR-0003: scale tiers, budgets, fixtures, replication, profiling](0003-scale-tiers-budgets-fixtures-replication-profiling.md)
- [ADR-0006: the Voidcraft Ship API](0006-ship-api-coordinate-lifecycle-and-error-model.md)
- [ADR-0008: ship identity persistence](0008-ship-identity-persistence-and-migration.md)
- [Agent working agreement](../../AGENTS.md)
