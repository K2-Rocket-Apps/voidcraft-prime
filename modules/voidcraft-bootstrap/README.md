# `voidcraft-bootstrap`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.bootstrap` |
| Owns | Composition root: wires every module and registers storage. |
| May depend on | every Voidcraft module |
| External policy | open, VS-forbidden, transport-forbidden |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

Which ship engine the game plays on is decided in one place, `dev.voidcraft.bootstrap.engine`.
`ShipEngines.selected()` names the binding, `engine.vs` is that binding (Valkyrien Skies, through
`voidcraft-adapter-vs`), and nothing else in this module may name either: the `confine` rules in
`module-rules.txt` refuse it as `SHIP_ENGINE_OUTSIDE_BINDING`, in a type, a string or a resource. The rules name
exact places, so a new package below `engine.vs` or a new class beside `ShipEngines` is refused too. The engine's
registry namespace is refused the same way, as `SHIP_ENGINE_NAMESPACE`, outside the binding and the resources
`module-rules.txt` lists. A hook takes the smallest interface that covers what it does:

| Interface | What it gives |
|---|---|
| `ShipApi` | the domain's own ship ports and the tick |
| `CrewedShips` | which ship a player is aboard, seated on or touching |
| `EngineShipIds` | the engine's own number and name for a ship, which packets to clients still carry |
| `ReplicatedShips` | the two above together, for the hooks that send players what happened aboard |
| `DistantShips` | last known poses and bounds for distant ships, without loading their hulls |
| `ProjectedShips` | block changes that show state and are not structural |
| `CrewCarry` | how the engine carries people with a moving hull |
| `ShipMoves` | planet transfers, warp departures, recovery of saved identities, developer moves and holds |
| `ShipUpkeep` | what the server tick owes the engine |
| `ShipDiagnostics` | readings that exist only because of how this engine works |
| `ShipPlates` | building, naming, turning and removing scenario, match and developer ships |

`ShipWorld` is all of them for one running server, and only `VoidcraftBootstrap` holds it.

Some text outside the binding still assumes Valkyrien Skies. No gate sees it, because it carries neither a package
nor the namespace, and it has to change when another engine is selected:

- `MatchRuntime` finds the first deletion's problem by looking for `@v[id=<number>]` in the message `ScenarioBuild`
  wrote. This one is behaviour: with other wording the match would report a ship it did delete.
- `ScenarioBuild` and `HangarService` tell the operator that a ship is "still present after `/vs delete`", and
  `SpaceRelocationPlanner` tells a player to "`/vs teleport` her".
- `DevShips`, `DevTimescale` and `ScenarioBuild`'s step names here, `BridgeStationDiagnostics` in
  `voidcraft-adapter-fabric` and `SimulationTimescale` in `voidcraft-application` name the engine in what they print.

Issue #10 composes the live Ship API adapter, empty production component and
discovery catalogs, registry, P2/P8 application driver, and asynchronous
component persistence. Real types and physical block rules remain owned by
their gameplay subsystem issues.

Issue #20 registers the `voidcraft:shield/emitter` type, loads per-ship
shield banks from `voidcraft/shields`, listens for lifecycle transitions, and
binds `frameOf` for active ships each tick. The discovery catalog stays empty
because this issue does not author emitter blocks.

Issue #12 registers both actuator types, wires `PropulsionSystem` as a
component and lifecycle listener, solves propulsion after structure and
ownership work each tick, commits materially changed demand throttles before
persistence capture, and publishes one actuator frame per active ship. No
separate propulsion store exists: actuator state persists with its component.

Issue #13 wires `HelmSystem`, `PhysicsResultIngestor`, and `FlightTickDriver`.
P1 drains physics results (and consumes actuator generation) before bind; P6
asks Helm for an `AccelerationRequest` and lets the Issue #12 allocator meet
it; shutdown quiesces ingest. The control token is server-minted here as the
explicit Issue #18 placeholder.

Issue #15 registers the five power node types and their physical discovery
rules — the first non-empty production discovery catalog — wires
`PowerNetworkSystem` as a component and lifecycle listener, pumps P4 through
`PowerTickDriver` before the P6 solve, persists dirty power graphs from
`voidcraft/power`, persists dirty allocation state from `voidcraft/power-alloc`,
and closes the bounded topology worker pool at shutdown. Issue #16 composes
`PowerAllocationSystem` as the P5 consumer so actuator power fractions exist
before the flight solve.

Issue #19 composes the station protocol into the live tick loop for the first
time — `StationRegistry`, `StationProtocol`, all eight command handlers
(Helm intent, two power, five reactor), and `StationTickDriver`'s P2 bind and
P3 ingest — and builds `StationGateway` and `BridgeStatusSourceImpl`, installed
into `voidcraft-adapter-fabric`'s `BridgeStationBridge` static seam at server
start and cleared at stop. `BridgeRegistrations.registerAll()` runs from the
common entrypoint, not from `startRuntime`, because block/item/menu registries
are needed on a dedicated server too. A `ServerPlayConnectionEvents.DISCONNECT`
listener closes a departing actor's station sessions. See
[ADR-0019](../../docs/decisions/0019-bridge-stations-alerts-and-external-view.md).
