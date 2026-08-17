# ADR-0026: A placed block's owning ship, and where a physical station binds

- **Status:** Accepted
- **Decision date:** 2026-08-17
- **Owner:** the pull request that fixed physical Helm/Engineering console binding
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md),
  [ADR-0019](0019-bridge-stations-alerts-and-external-view.md)
- **Verification:** `PhysicalStationBindingTest`, `StationGatewayTest`,
  [`scripts/station-binding-smoke.sh`](../../scripts/station-binding-smoke.sh),
  [`verification/issue-19-bridge-vertical-slice/physical-binding`](../../verification/issue-19-bridge-vertical-slice/physical-binding/README.md)

## Context

ADR-0019 shipped physical Helm and Engineering consoles. On a real Valkyrien
Skies ship they did nothing: the block rendered, ticked, and opened no menu when
right-clicked.

`BridgeStationBlockEntity` built a `WorldPoint` from its own `worldPosition` and
asked `ShipLocatorPort.shipManagingChunkAt`, whose contract takes a **world**
position and whose live implementation narrows candidates by
`getShipsIntersecting(level, worldAabb)`. But a block that belongs to a ship is
not stored at the world position the ship is rendered at. Valkyrien Skies
allocates each ship a chunk claim elsewhere in the same level and keeps the
ship's blocks there. This repository already recorded both halves of that fact
and still got it wrong in one place:

- `CoordinateSpace.MODEL` says outright that this is "the space a ship's blocks
  are authored in — Valkyrien Skies calls it the shipyard";
- `VsShipAdapter.Locator.shipManagingChunkAt` carries a comment saying
  `getShipManagingBlock` "takes a SHIPYARD one" and that "this fixture's shipyard
  sits at x = -28,669,955 while its world position is x = 1997";
- `VsShipAdapter.BlockAccess` reads a `BlockCell` straight out of the level and
  returns `ship.getShipAABB()` as a `BlockRegion`, which is only correct because
  shipyard block coordinates *are* the ship's `BLOCK`-space cells.

The live smoke for this record reproduces the same numbers from a fresh world: a
7×7 plate built at world `(8, -60, 8)` assembled into shipyard chunk
`[-1791872, 768127]`, i.e. block `x = -28,669,952`, `z = 12,290,032`.

So the console's query landed 28 million blocks from its own ship, matched
nothing, and bound nothing — silently, because every failure path in the block
entity was a bare early `return`.

## Scope

In: how a block that already sits in a level learns which ship owns it and where
on that ship it is; where physical station binding decisions live; how binding
failures are reported.

Out: persisting station bindings across a restart (ADR-0019 D4 stands); the
world-space locator's own semantics; any change to session, lease, or command
handling.

## Decision

### D1 — A second, separately named locator lookup, not an overload

`ShipLocatorPort` gains:

```java
Optional<ShipBlockSite> shipOwningPlacedBlock(DimensionKey dimension, BlockCell placement);
```

It is deliberately not an overload of `shipManagingChunkAt` and deliberately not
a `WorldPoint`-to-`BlockCell` convenience. The two lookups answer different
questions from different coordinate spaces, and the defect was precisely that
they looked like the same question. Naming the argument `placement` — "the
position the level stores the block at" — and returning a type that carries the
ship-local cell makes the distinction visible at every call site.

The rejected alternative was to let the block entity convert: read the ship's
frame, transform its own position, and call the existing lookup. That is
backwards. There is nothing to transform, because the stored position is already
ship-local; a conversion there would be arithmetic invented to satisfy a
signature.

### D2 — The adapter states the ship-local cell; no gameplay module assumes it

`ShipBlockSite` carries both the ship and the cell. The Valkyrien Skies adapter
answers with `getShipManagingBlock` — the engine's own shipyard-position lookup,
already on ADR-0001's approved surface and already used by
`VsShipAdapter.queueAuthoredCell` — and returns the placement unchanged as the
cell, with the reason written down beside it.

That the two coincide is an engine fact. Keeping it on the engine's side of the
port is what stops it becoming an assumption scattered across gameplay code, and
it is what makes `voidcraft-adapter-fabric` free of any coordinate conversion:
`BridgeStationBlockEntity` reads `BlockPos` into `BlockCell` field for field and
nothing else. ADR-0002's containment rules are unchanged and both boundary gates
still pass.

`FakeShipWorld` mirrors the live semantics: claim membership alone, with no
occupancy narrowing, because `getShipManagingBlock` does not narrow either.
Adding an occupancy test would make the fake *stricter* than the live contract,
which is as wrong as the permissiveness Issue #7's non-goal forbids.

### D3 — The console's server-side state machine lives in the application layer

`PhysicalStationHost` (`voidcraft-application`) owns bind, seat, leave, and
unbind. `BridgeStationBlockEntity` supplies its stored position and the acting
player, and applies the result.

The motivation is not tidiness. The behaviour could not be tested at all while it
lived inside a `BlockEntity`, and an untestable decision is where this defect
survived review. It is also what lets the regression suite assert that a Helm
right-click reaches `SEATED` and holds a real `ControlLease` from the real
`StationProtocol`, rather than asserting that a lookup returned something.

### D4 — Binding is re-derived every tick, not latched

A console calls `bindPlacedStation` on every server tick. A cell that already
carries a station of the console's own role is reported `ALREADY_BOUND` and
adopted.

Latching a `StationId` on first success is what the shipped code did, and it is
wrong in three ways beyond the coordinate bug: `StationRegistry` drops every
station of a `RETIRED` ship, a restart begins with an empty registry, and a
console that replaced another in the same cell inherits nothing. In all three
the latched id resolves to nothing and the console is dead until its block is
broken and replaced.

The cost is three map reads per console per tick, against a status refresh that
already recomputes the whole projection every tick. The benefit is that
translation, rotation, unload, reload, retirement, and restart all recover with
no lifecycle listener and no persistence: a ship-local cell does not move when
the ship does.

### D5 — Every failure is named, and reported once per change

`StationBindingDiagnosis` distinguishes `BOUND`, `ALREADY_BOUND`,
`NO_OWNING_SHIP`, `SHIP_FRAME_UNAVAILABLE`, and `STATION_CELL_CONFLICT`.
`StationSeatDisposition` adds `SESSION_REFUSED` and `LEASE_REFUSED`, each
carrying the station protocol's own `StationFaultCode` rather than a re-invented
one.

`BridgeStationDiagnostics` reports a console's cause when it *changes*, so a
per-tick re-derivation does not produce twenty identical lines a second. It logs
at `DEBUG`, or at `INFO` under `-Dvoidcraft.bridgeDiagnostics=true`, and never
above: a console block placed in the ordinary world legitimately owns no ship,
and a decorative console is not a fault.

`SHIP_FRAME_UNAVAILABLE` is why `bindPlacedStation` still reads the frame it does
not need for arithmetic. A ship the locator answered for but whose placement
cannot be read this tick is a distinct, transient condition, and telling it apart
from "there is no ship here" is the difference between waiting and debugging.

## Consequences

- Every `ShipLocatorPort` implementation must answer the new lookup. Three do:
  the Valkyrien Skies adapter, `FakeShipWorld`, and the domain scenario fixture.
- `BridgeViewportBlockEntity` had the same defect for the same reason and is
  fixed the same way.
- The shared conformance suite gained no new check, and that is a gap rather
  than a decision: its check ids are pinned against committed live evidence that
  needs a real client and a display to re-record. The verification README names
  the id a future issue should add.
- ADR-0019 Decision D4 stands: station bindings are still not persisted. What
  changed is that re-binding works.
