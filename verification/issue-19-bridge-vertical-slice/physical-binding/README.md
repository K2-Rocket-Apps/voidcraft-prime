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
block is broken and replaced. A ship-local cell does not move when the ship does,
so translation and rotation need no work at all. One re-derivation costs a
`getShipManagingBlock` chunk-claim lookup, a `frameOf` (which builds a
`ShipFrame` only to test its availability), and two registry map reads, per
console per tick — read off the live adapter, and corrected here because an
earlier revision claimed "three map reads" and both reviewers showed it was not.

**Unbinding re-resolves rather than trusting the last tick.** Since `bind`
forgets the station on any refused tick, a console broken on such a tick would
have unbound nothing and left a station at a cell whose block no longer exists —
permanently, since nothing else clears one, so every replacement console of
another role would report `STATION_CELL_CONFLICT` for the rest of the server run.
The trigger is the ordinary player response to a console that is not working.

**Every failure is named.** `StationBindingDiagnosis` distinguishes
`NO_OWNING_SHIP`, `SHIP_FRAME_UNAVAILABLE`, and `STATION_CELL_CONFLICT`;
`StationSeatDisposition` adds `SESSION_REFUSED` and `LEASE_REFUSED`, each
carrying the station protocol's own `StationFaultCode`.
`BridgeStationDiagnostics` reports each cause once per console per change, at
`DEBUG`, or at `INFO` under `-Dvoidcraft.bridgeDiagnostics=true`.

**An `ActorKey` is resolved by lookup, not read as an engine id.**
`VsShipAdapter`'s proximity port treated an `ActorKey`'s `long` as a Minecraft
entity id and refused anything beyond `int` range. `ActorKeys.fromUuid` — the
only way production mints a player's key — returns values around 2^62, so every
physical station session on a live server was refused with `WRONG_CONTEXT` and a
correctly bound console still opened nothing. The adapter now matches the full
key against `ActorKeys.fromUuid(player.getUUID())` over the level's players.

**A refused operator is told why.** A developer flag is not enough on its own:
`AGENTS.md` requires provenance for players as well, and a console that refuses
in silence is indistinguishable from one that is broken.

`BridgeViewportBlockEntity` had the same coordinate defect for the same reason
and is fixed the same way.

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
| Helm seating reaches the disposition the menu opens on, and holds the real lease | `helmConsoleBindsSeatsAndLeases` asserts `StationSeatDisposition.SEATED` — the exact condition `BridgeStationBlockEntity.onUse` gates `serverPlayer.openMenu` on — and then asserts the lease `StationProtocol.leasesAt` really issued, its holder session, and its actor. Engineering is asserted the same way. The `openMenu` call itself needs a Minecraft runtime and is **not** covered; see Honest gaps |
| The binding path never touches the world-space lookup | `bindingNeverUsesTheWorldSpaceLookup` counts calls into the fixture's `shipManagingChunkAt` across bind, seat, leave, and unbind and asserts zero. This is the structural guard: it fails the moment anyone routes a placed block through world space again, even if the answer happened to be right |
| No world-point lookup remains for a block-entity author to reach for | `StationGatewayTest.noWorldPointLookupIsReachable` reflects over `StationGateway`'s public methods and asserts none takes a `WorldPoint` |
| The old implementation fails this suite | The seeded-defect run below shows **16 of 17** tests failing when `bindPlacedStation` is reverted to the world-point reading |
| Movement does not disturb a binding | `bindingSurvivesMovement` asserts the console's rendered world position really moved by more than a kilometre, then asserts the same station id, a successful seat, and zero world-space lookups |
| Reload recovers | `aFreshHostAdoptsTheExistingBinding` builds a brand-new host against a registry that still holds the binding — what a chunk reload does — and asserts `ALREADY_BOUND`, the same station id, and exactly one station on the ship |
| Restart recovers | `bindingRecoversAfterTheRegistryIsCleared` empties the registry the way a retirement or a restart does, then asserts a fresh binding and a working seat with no block replacement |
| Nothing accumulates | `repeatedTicksDoNotAccumulateStations` ticks a console a hundred times with the ship's frame alternating between readable and withheld, and asserts one station |
| Each failure cause is distinguishable | `offShipIsDiagnosed`, `unreadableFrameIsDiagnosedSeparately`, `conflictingCellIsDiagnosed`, `leaseRefusalIsDiagnosed`, `outOfRangeOperatorIsRefused` |
| An actor the proximity port cannot resolve is reported, not guessed | `actorTheProximityPortCannotResolveIsReportedNotGuessed` drives the exact refusal the shipped VS adapter produced for every real player; `aUuidDerivedActorSeats` and `VsActorKeyResolutionTest` pin the arithmetic that made it inevitable |
| Breaking the block unbinds and ends leases | `breakingTheBlockUnbinds`, and `breakingWhileUnboundStillUnbinds` for the case that used to orphan the cell permanently |
| One operator moving between consoles keeps the lease they moved to | `leavingOneConsoleDoesNotReleaseAnother` |
| The engine really stores ship blocks at shipyard coordinates millions of blocks from the world ones, and a real console block placed there binds | `scripts/station-binding-smoke.sh` — see the live run below |

### Seeded-defect run

`bindPlacedStation` was temporarily reverted to the shipped world-point reading
and the suite re-run, in the same style as `scripts/gate-failure-experiments.sh`.
Sixteen of seventeen fail; the full transcript is in
[`evidence/seeded-defect-run.txt`](evidence/seeded-defect-run.txt).

```
PhysicalStationBindingTest > a console re-derives its binding after the registry loses it, as a restart does FAILED
PhysicalStationBindingTest > a real UUID-derived operator key seats, and is nowhere near an entity id FAILED
    org.opentest4j.AssertionFailedError: expected: <true> but was: <false>
PhysicalStationBindingTest > a Helm console on a translated, rotated ship binds, seats, and takes the lease FAILED
    org.opentest4j.AssertionFailedError: expected: <BOUND> but was: <NO_OWNING_SHIP>
PhysicalStationBindingTest > breaking a console on a tick that refused still unbinds its station FAILED
PhysicalStationBindingTest > a ship whose frame cannot be read reports SHIP_FRAME_UNAVAILABLE, not absence FAILED
    org.opentest4j.AssertionFailedError: expected: <SHIP_FRAME_UNAVAILABLE> but was: <NO_OWNING_SHIP>
PhysicalStationBindingTest > an operator standing too far away is refused, and told which refusal it was FAILED
    org.opentest4j.AssertionFailedError: expected: <SESSION_REFUSED> but was: <NOT_BOUND>
PhysicalStationBindingTest > leaving one console does not release the session the operator moved to FAILED
PhysicalStationBindingTest > a cell already carrying another role's station reports STATION_CELL_CONFLICT FAILED
    org.opentest4j.AssertionFailedError: expected: <STATION_CELL_CONFLICT> but was: <NO_OWNING_SHIP>
PhysicalStationBindingTest > a lease another operator holds is reported as LEASE_REFUSED, with the code FAILED
    org.opentest4j.AssertionFailedError: expected: <true> but was: <false>
PhysicalStationBindingTest > an Engineering console on the same ship binds and leases independently FAILED
    org.opentest4j.AssertionFailedError: expected: <BOUND> but was: <NO_OWNING_SHIP>
PhysicalStationBindingTest > ticking a bound console for a hundred ticks binds exactly one station FAILED
    org.opentest4j.AssertionFailedError: expected: <1> but was: <0>
PhysicalStationBindingTest > breaking a console unbinds its station and frees the cell FAILED
PhysicalStationBindingTest > a chunk reload adopts the existing binding instead of minting a second station FAILED
PhysicalStationBindingTest > a ship that translates and rotates does not disturb its consoles FAILED
PhysicalStationBindingTest > an actor the proximity port cannot resolve is reported, not guessed FAILED
    org.opentest4j.AssertionFailedError: expected: <SESSION_REFUSED> but was: <NOT_BOUND>
PhysicalStationBindingTest > binding and seating never consult the world-space lookup FAILED
    org.opentest4j.AssertionFailedError: a block the level already stores is resolved from its own cell, never from a world point built out of it ==> expected: <0> but was: <1>
17 tests completed, 16 failed
```

The one that still passes is the one that should:
`offShipIsDiagnosed`, whose expected answer is `NO_OWNING_SHIP` either way.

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

## Independent review

Two same-family reviewers, deliberately different briefs, run concurrently
against the first commit. They found **disjoint** blockers, which is the whole
argument for giving them different briefs:

| Brief | Blocker found |
|---|---|
| Coordinate spaces and the Ship API boundary | `VsShipAdapter`'s proximity port read an `ActorKey` as a Minecraft entity id, so every physical session on a live server was refused with `WRONG_CONTEXT` — the same "right-click does nothing" symptom, one layer below the coordinate fix. Demonstrated by executing the real `StationProtocol` against a proximity port replicating the adapter's guard |
| Lifecycle, state, and test honesty | Breaking a console on a tick whose bind had refused unbound nothing, orphaning the station in the registry permanently. Demonstrated by executing the real registry and protocol: the replacement console reported `STATION_CELL_CONFLICT` on every subsequent tick |

Both also found, independently of each other, that the "three map reads per tick"
cost claim was wrong — the one thing their briefs overlapped on. Between them
they further found: the diagnostics suppression key omitted the dimension; change
detection alone did not bound log volume for an alternating cause; one operator
moving between consoles had their new lease released by the old console's
menu-close; `BridgeStationBridge.uninstall()` was not reached if a save threw;
`onMenuClosed` stopped forgetting a seat when no gateway was installed;
`ALREADY_BOUND` ignored the sharing mode; two tests asserted the fixture rather
than the code; and the removed `shipAt`/`cellOf` pair was left on the gateway
with no caller. Every one is fixed above and re-verified by execution.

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
- **`BridgeStationBlockEntity` itself has no tests.** Every decision it makes is
  in `PhysicalStationHost`, which is covered; what remains uncovered is the
  Minecraft-facing wiring — `serverPlayer.openMenu`, `displayClientMessage`, the
  `BlockPos`-to-`BlockCell` read, and `BridgeStationDiagnostics`' log volume.
  Testing those needs a registry-bootstrapped Minecraft runtime that the
  platform test source set does not currently provide for
  `voidcraft-adapter-fabric`.
- **The fake is not a complete mirror of the live placed-block lookup.**
  Valkyrien Skies partitions the level's coordinate space so no ordinary-world
  coordinate falls inside any claim; `FakeShipWorld`'s ships are authored at
  origin-adjacent claims, so one can. Stated at the call site and in ADR-0026 D2
  rather than fixed, because reproducing the partition would move every fake
  ship's cells and rewrite a dozen suites' hand-indexed fixtures. A test that
  needs the "no owning ship" case must pick a cell outside every claim.
