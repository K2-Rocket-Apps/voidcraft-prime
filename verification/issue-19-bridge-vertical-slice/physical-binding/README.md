# Physical Helm/Engineering console binding on real Valkyrien Skies ships

Follow-up evidence for [Issue #19](https://github.com/CrazyMan28/voidcraft-prime/issues/19).
The governing decision record is
[ADR-0026](../../../docs/decisions/0026-placed-block-ship-ownership.md), which
extends ADR-0006's Ship API and ADR-0019's bridge slice rather than replacing
either.

## The defect

Reproduced on `main` with the documented developer flow: `/voidcraftdev ship
spawnfixture`, `fixture install here`, then place a `voidcraft:helm_console`
directly on the assembled ship. The block rendered correctly and right-clicking
it opened nothing at all — no menu, no chat message, no log line.

`BridgeStationBlockEntity.bind` built a `WorldPoint` out of the block entity's
own `worldPosition`:

```java
private static WorldPoint worldPointOf(Level level, BlockPos pos) {
    return new WorldPoint(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
}
```

and handed it to `StationGateway.shipAt`, i.e. `ShipLocatorPort
.shipManagingChunkAt`, whose contract takes a **world** position and whose live
implementation narrows candidates by `getShipsIntersecting(level, worldAabb)`.

**A block that belongs to a Valkyrien Skies ship is not stored at the world
position the ship is rendered at.** The level keeps it in the ship's own
shipyard region, and this run's own log shows how far away that is: the
fixture's assembly reported shipyard chunk `[-1791872, 768127]` — block
`x = -28,669,952`, `z = 12,290,032` — for a plate built at world `(8, -60, 8)`.
A probe box around a shipyard position intersects no ship's world volume, so:

1. `shipAt` returned empty for every console, on every ship, on every tick;
2. `bind` returned early with no station, and logged nothing;
3. `onUse` tripped its `station.isEmpty()` guard and returned `false`;
4. `BridgeStationBlock.use` turned that into `InteractionResult.FAIL`, which
   Minecraft renders as nothing happening.

Four distinct causes — no ship, no readable frame, an occupied cell, a refused
lease — were the same silent non-event.

## The fix

**A new named lookup, on the port that already owns engine knowledge.**
`ShipLocatorPort.shipOwningPlacedBlock(DimensionKey, BlockCell)` answers "which
ship owns the block the level stores here, and what is its ship-local cell". The
Valkyrien Skies adapter implements it with `getShipManagingBlock`, which is the
engine's own shipyard-position lookup and is exactly the call
`shipManagingChunkAt` cannot use. Nothing in `voidcraft-adapter-fabric` names a
coordinate conversion, and no gameplay module assumes the shipyard/model
identity: the adapter states the ship-local cell as part of its answer.

**Binding, seating, and leaving moved out of the block entity.**
`PhysicalStationHost` (`voidcraft-application`) holds the decisions;
`BridgeStationBlockEntity` supplies its stored position and the acting player
and applies the result. That is what makes the behaviour testable without a
Minecraft runtime, and it is why the regression suite can assert that a Helm
right-click reaches `SEATED` and holds a real `ControlLease`.

**Binding is re-derived every tick instead of latched.** A cached `StationId`
does not survive a ship being retired out of the registry, or a restart that
starts from an empty one — and a console holding a stale id is dead until its
block is broken and replaced. Re-deriving costs three map reads on an
already-bound console. A ship-local cell does not move when the ship does, so
translation and rotation need no work at all.

**Every failure is named.** `StationBindingDiagnosis` distinguishes
`NO_OWNING_SHIP`, `SHIP_FRAME_UNAVAILABLE`, and `STATION_CELL_CONFLICT`;
`StationSeatDisposition` adds `SESSION_REFUSED` and `LEASE_REFUSED`, each
carrying the station protocol's own `StationFaultCode`.
`BridgeStationDiagnostics` reports each cause once per console per change, at
`DEBUG`, or at `INFO` under `-Dvoidcraft.bridgeDiagnostics=true`.

`BridgeViewportBlockEntity` had the same defect for the same reason and is fixed
the same way.

## What runs, and when

Every suite below runs on **every** `./gradlew build`.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-application:test --tests 'dev.voidcraft.application.station.*'
./gradlew :voidcraft-adapter-fake:test :voidcraft-domain:test
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
```

The live runtime smoke is not part of `build` — it boots a dedicated server for
several minutes — and is run explicitly:

```bash
scripts/station-binding-smoke.sh
```

## Evidence

| Claim | Evidence |
|---|---|
| A console on a translated/rotated ship whose shipyard coordinates are far from its world coordinates binds its station | `PhysicalStationBindingTest.helmConsoleBindsSeatsAndLeases` and `.engineeringConsoleBindsSeatsAndLeases`, against the measured fixture anchor `(-28669955, 128, 12290044)` and a ship floating at world `x = 1997` rotated a quarter turn about +Y |
| Right-clicking Helm opens its menu and acquires the real lease | `helmConsoleBindsSeatsAndLeases` asserts `StationSeatDisposition.SEATED` — the exact condition `BridgeStationBlockEntity.onUse` opens the menu on — and then asserts the lease `StationProtocol.leasesAt` really issued, its holder session, and its actor. Engineering is asserted the same way |
| The old implementation fails this suite | `worldSpaceLookupOfAStoredPositionFindsNothing` asserts the old reading directly, and the seeded-defect run below shows 8 of 10 tests failing when `bindPlacedStation` is reverted to it |
| Movement does not disturb a binding | `bindingSurvivesMovement` moves the ship 6 km and re-rotates it, then asserts the same station id and a successful seat |
| Reload/restart recovers | `bindingRecoversAfterTheRegistryIsCleared` empties the registry the way a retirement or a restart does, then asserts a fresh binding and a working seat with no block replacement |
| Each failure cause is distinguishable | `offShipIsDiagnosed`, `unreadableFrameIsDiagnosedSeparately`, `conflictingCellIsDiagnosed`, `leaseRefusalIsDiagnosed` |
| Breaking the block unbinds and ends leases | `breakingTheBlockUnbinds` |
| The engine really stores ship blocks at shipyard coordinates millions of blocks from the world ones, and a real console block placed there binds | `scripts/station-binding-smoke.sh` — see the live run below |

### Seeded-defect run

`bindPlacedStation` was temporarily reverted to the shipped world-point reading
and the suite re-run, in the same style as `scripts/gate-failure-experiments.sh`:

```
PhysicalStationBindingTest > a Helm console on a translated, rotated ship binds and opens its menu FAILED
    org.opentest4j.AssertionFailedError: expected: <BOUND> but was: <NO_OWNING_SHIP>
PhysicalStationBindingTest > an Engineering console on the same ship binds and leases independently FAILED
    org.opentest4j.AssertionFailedError: expected: <BOUND> but was: <NO_OWNING_SHIP>
PhysicalStationBindingTest > a ship whose frame cannot be read reports SHIP_FRAME_UNAVAILABLE, not absence FAILED
    org.opentest4j.AssertionFailedError: expected: <SHIP_FRAME_UNAVAILABLE> but was: <NO_OWNING_SHIP>
PhysicalStationBindingTest > a cell already carrying another role's station reports STATION_CELL_CONFLICT FAILED
    org.opentest4j.AssertionFailedError: expected: <STATION_CELL_CONFLICT> but was: <NO_OWNING_SHIP>
PhysicalStationBindingTest > a lease another operator holds is reported as LEASE_REFUSED, with the code FAILED
    org.opentest4j.AssertionFailedError: expected: <true> but was: <false>
PhysicalStationBindingTest > a ship that translates and rotates does not disturb its consoles FAILED
PhysicalStationBindingTest > breaking a console unbinds its station and frees the cell FAILED
PhysicalStationBindingTest > a console re-derives its binding after the registry loses it, as a restart does FAILED
10 tests completed, 8 failed
```

The two that still pass are the two that should:
`worldSpaceLookupOfAStoredPositionFindsNothing`, which asserts the old path's
failure, and `offShipIsDiagnosed`, whose expected answer is `NO_OWNING_SHIP`
either way.

### Live run

`scripts/station-binding-smoke.sh`, on a fresh superflat world on a real
dedicated server with the pinned Valkyrien Skies jar. Full excerpt in
[`evidence/station-binding-smoke-excerpt.log`](evidence/station-binding-smoke-excerpt.log),
assertions in
[`evidence/station-binding-smoke.txt`](evidence/station-binding-smoke.txt).

A 7x7 plate built at world `(8, -60, 8)` assembled into shipyard chunk
`[-1791872, 768127]`, and the ship reported a model anchor 28 million blocks
from its world anchor:

```
Voidcraft developer test ship assembled: Valkyrien Skies ship 3 from a 7x7 minecraft:stone plate at 8 -60 8
All chunks involved in assembly: [[0, 0], [-1791872, 768127]]
frame: ShipFrame[dimension=minecraft:overworld,
    modelAnchor=ModelPoint[x=-2.8669951499999974E7, y=128.5000000000002, z=1.2290047499999987E7],
    worldAnchor=WorldPoint[x=8.500000026077032, y=-59.4999999999998, z=8.499999986961484], ...]
```

Two console blocks placed at shipyard coordinates each bound a station of their
own role, and said so:

```
Changed the block at -28669952, 129, 12290047
voidcraft:helm console at BlockPos{x=-28669952, y=129, z=12290047} in minecraft:overworld
    is bound: BOUND on ship#1 at cell(-28669952, 129, 12290047)
Changed the block at -28669950, 129, 12290047
voidcraft:engineering console at BlockPos{x=-28669950, y=129, z=12290047} in minecraft:overworld
    is bound: BOUND on ship#1 at cell(-28669950, 129, 12290047)

stations: bound=2 seats=0 openSeats=0
StationLine[stationId=1, role=voidcraft:helm, cell=-28669952,129,12290047, sharing=EXCLUSIVE, ...]
StationLine[stationId=2, role=voidcraft:engineering, cell=-28669950,129,12290047, sharing=SHARED, ...]
```

Each console logged exactly two lines across roughly 140 ticks — `BOUND`, then
`ALREADY_BOUND` on the next tick — and nothing after, which is the
report-on-change suppression working rather than the console stopping.

Two incidental findings from this run, both recorded because they cost the first
attempt:

- **A shipyard chunk with nobody in it is not loaded for `/setblock`.** The first
  run got `That position is not loaded`, and Valkyrien Skies' own assembly log
  warned that the shipyard chunk never started ticking. The script now
  `forceload`s the column first. This is a property of a headless world with no
  player, not of the fix: a player standing at a console loads and ticks its
  chunk by being there.
- **Anything the console driver prints on stdout is typed at the server
  console.** The first run's progress note became `Unknown or incomplete
  command`. Progress notes now go to stderr.

## Honest gaps

- **No conformance check was added for the new port method.** The shared suite's
  check ids are pinned in `ConformanceEvidenceCheck.EXPECTED_CHECK_IDS`, and the
  committed Issue #7 live evidence is a recording of a run that needs a real
  Minecraft client and a display to reproduce. Adding an id would fail
  `checkAdapterConformanceEvidence` against evidence this environment cannot
  regenerate. The new method is instead covered by `PhysicalStationBindingTest`
  on the application side, by `FakeShipWorld`'s implementation, and by the live
  smoke on the Valkyrien Skies side. This is a real gap: a future issue that can
  run the live conformance scenario should add
  `locator.placed-block-resolves-to-the-owning-ship` and re-record.
- **The live smoke proves binding, not seating.** Opening a menu and taking a
  control lease needs a real player, which needs a real client, which this
  container has no display for. The seat and lease path is proved against the
  real `StationProtocol` in `PhysicalStationBindingTest` instead, up to the
  single `serverPlayer.openMenu(this)` call the disposition gates.
- **Station binding is still not persisted.** ADR-0019 Decision D4 stands: a
  restart re-binds a placed console from its own next server tick. What changed
  is that re-binding now works, and that a console recovers from a mid-session
  registry loss for the same reason.
- **No two-client test.** Unchanged from Issue #19's own documented absence.
