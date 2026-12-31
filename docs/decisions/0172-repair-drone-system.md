# ADR-0172: Repair drones: graded, bay-launched, ship-local actors of the one repair system

- Status: Proposed (Stage 1 of the repair drone epic); accepted when the epic's first implementation PR merges.
- Date: 2026-11-23.
- Owning issue: #777 (epic; children #778–#784).
- Spec: [`docs/superpowers/specs/2026-11-23-repair-drone-system-design.md`](../superpowers/specs/2026-11-23-repair-drone-system-design.md).
- Evidence: [`verification/repair-drone-census/`](../../verification/repair-drone-census/README.md).
- Lifts: `VISION.md`'s deferral "Full repair-drone autonomy before the physical repair and shared task APIs exist"
  — both now exist (Issue #33 / ADR-0038 physical repair; `RepairTaskSource` and the Damage Control projection,
  ADR-0068), and `VISION.md`'s open box "Repair drones can later execute the same task/action interfaces rather than
  receive magical repairs" is the requirement this record meets.
- Builds on: ADR-0002 (boundaries, authority, tick), ADR-0038 (repair), ADR-0061 / ADR-0084 (MSD), ADR-0068 (Damage
  Control), ADR-0070 (component classes, capital armour), ADR-0120 / ADR-0143 (Fleet Battle, crew repair),
  ADR-0164 (hull surface index). Runtime animation: [ADR-0173](0173-geckolib-4-runtime-animation-dependency.md).

## Context

The owner asked (2026-11-23) for a fully automated but manually controllable repair drone system on five preset
ships — USS Bastion (6 Capital), USS Strake (2 Standard), Endeavour (1 Standard), Endeavour 2 (1 Capital),
Endeavour 3 (1 Standard) — with physically functional animated bays, real materials from real cargo, real power,
real health / servicing / fabrication, Light / Standard / Capital grades consistent with `ComponentGrade`, exact
first-spawn supplies, and drones switched off in Fleet Battle. The Stage 1 audit (spec section 4) found:

- `RepairSystem` already has the seams a drone needs (`RepairAccessPort`, `RepairInventoryPort`, bounded tasks,
  escrow, persistence) and a precedent for a body-less actor (`ScenarioCrewRoster`).
- Its recipes are one per `RepairKind`, grade-blind: a destroyed `capital_armor` cell is rebuilt as capital armour for
  one `hull_plating`, and every destroyed block outside four kinds is a `HULL_SEAL` costing one `hull_plating`.
- The Damage Control console is read-only by design; the MSD has no drone layer; there is no cargo discovery API.
- All nine starting-supply ids are registered items.

## Decision

### D1. A drone is a repair actor, never a repair shortcut

Each drone has an `ActorKey` and acts only through `RepairSystem` with the same validation, escrow, revision and
commit rules a player has. Its access link (`DroneActorRoster`) sits **behind** the match rule and the survival
ownership rule in the existing access chain; it can refuse, never admit what they refuse. Its inventory is a
`RepairInventoryPort` over its own hold (`DroneRepairInventory`). No drone path writes a block or a component's health
directly.

### D2. Three grades, enforced on the server

`ComponentGrade` is the drone grade. A task's grade is its replacement's grade (`GradedBlocks`; capital armour and
capital hull plate are CAPITAL; plain hull is basic). LIGHT repairs LIGHT and basic hull; STANDARD adds STANDARD;
CAPITAL repairs all. Capacity, battery and recharge per spec section 6 (owner numbers). A refused above-grade task
carries `DRONE_GRADE_TOO_LOW`.

### D3. Grade-correct repair materials, for players and drones

`RepairTuning`'s one-recipe-per-kind becomes a `RepairMaterialCatalog` keyed by the replacement block (or the
component's grade): grade, tool, and a material list (spec section 9). Capital armour is restored as capital armour
from `capital_armor`; capital hull plate from `capital_hull_plate`; every console role is a `CONSOLE` repair. Old
saved single-material tasks read through a versioned codec path. This changes the player economy too and is
called out in its PR.

### D4. Drones are domain objects in ship-local space, rendered in the ship's frame

A drone's pose is a ship-local `ModelPoint` + orientation owned by `RepairDroneSystem`; it is not a Minecraft entity.
Conversions go through `ShipFrame` only. The client draws it inside the ship's render transform (GeckoLib
`GeoObjectRenderer`), so moving, rotating and gravity carriers carry it without drift. Launch and recovery are
continuous motion through an open door; there is no teleport.

### D5. Bays are real ship machinery

A bay is a `DroneBaySite` (bootstrap record: compartment, door leaves, outward face, cradle, corridor, power
tie-in) plus authoritative domain state (`DroneBaySystem`). Door leaves author `DoorExtension`: closed is sealed hull
to `CompartmentTopologySystem`, open joins the bay to space and removes the aperture's collision. Launch is refused
when the corridor is obstructed, the bay is unpowered, a leaf is damaged or destroyed, or an interlock holds. Bastion
shafts are airlocks (inner hatch y = 34, outer door y = 39). Exact cells: spec section 7 (census).

### D6. Materials come from real ship cargo, power from the ship network

`ShipCargoIndex` (adapter) tracks container block entities **on the ship**, from block events, not scans;
`ShipCargoPort` withdraws only from containers the ship's ownership rule allows, never from players or other ships.
Flow: cargo → bay locker → docked drone hold → reservation → consume / refund. Bays are power consumers; drones charge
only docked on a powered bay.

### D7. Real health, servicing and fabrication

Hull points equal `ComponentGrade.maxHealth()` (60 / 100 / 250). Servicing costs materials, power and time;
destruction is permanent until a fabricator consumes the grade's recipe and produces exactly one drone. Docking never
restores a destroyed drone.

### D8. Shared scheduling and bounded navigation

One scheduler per ship assigns `RepairSystem` tasks by the six owner priority tiers, grade and reachability, one drone
per task, and does not launch every drone for a minor task. Issue #803 supersedes the original navigation binding:
resumable fine/coarse search reads a navigation-specific collision map through `ShipBlockPort`, with full airframe
and tool approaches checked against actual shapes. `HullSurfaceIndex` keeps its shared exterior-exposure semantics.
Per-request admission and per-ship/server budgets bound search, validation and retention. Temporary missing geometry,
scheduling deferral, changed geometry, search limits and proved obstruction remain distinct. See
[the navigation contract and qualification matrix](../drone-navigation.md); the Bastion live measurement remains
part of spec section 12.

### D9. Damage Control gains commands; the MSD gains a drone layer

The Damage Control console stops being read-only for drones only: a `DRONES` tab sends station commands through the
station command bus, permission-checked on the server. Physical repair stays physical. The MSD draws drone markers in
DAMAGE and OVERVIEW and offers emergency recall. Both read one replicated drone projection.

### D10. Fleet Battle: off

`DroneFleetBattleLock` reads `MatchSideRegistry.sideOf(ship)`. While a ship is sided: no launch (automatic or
manual), active work interrupted the same tick with reservations refunded, no servicing or fabrication, controls show
`DISABLED — FLEET BATTLE`. Restored when the side is cleared. Match kits and crew repair are unchanged.

### D11. First-spawn fit-out is recorded, not re-derived

Preset drones and supplies (spec section 8) are placed once, when the preset is first built, and the ship's persisted
fit-out record says so; reload, chunk load, dock, recall, repair, ship copy and rebuilds never refill.

## Consequences

- `VISION.md` loses the drone deferral; its repair-drone box is checked only when the epic's live verification passes.
- Repairs cost more for capital ships (players included) — intended, consistent with ADR-0070's destroy costs.
- The Damage Control console has its first commands; its "read-only" javadoc is amended in the same change.
- New persistence (drones, bays, fit-out, repair tasks v2) with golden tests; new replication channel with budgets.
- Alternatives rejected: vanilla entities for drones (world-space physics on moving ships — clipping and drift);
  a parallel "drone repair" path (violates AGENTS.md's one-capability rule); scaling one model across grades (owner).

## Implementation notes (Stage 4, #780–#781)

- **Materials (D3).** `RepairMaterialCatalog` costs every rebuild and component repair by grade; recipes escrow a
  list of materials all-or-nothing (`RepairTaskCodec` schema 3, schema 2 re-costed on load). Capital armour is
  restored from capital armour and capital plate from capital plate — never basic plating — for players, scripted
  crew and drones alike. The Fleet Battle `MatchKit` now issues capital materials for capital hulls, so a match
  crew can still repair a capital ship by hand; capital repairs cost players more, as intended.
- **Actors (D1).** A drone is a `RepairActionKey` actor in its own id range (`DroneId.ACTOR_BASE`). `DroneActorRoster`
  sits first in the repair access chain: a drone must be known, on its own ship's task, at work on that task in
  range and of sufficient grade, and then still answers to a ship rule built on `MatchRepairAccess`; players never
  reach drone rules and drones never reach the player port. `DroneRepairInventory` reserves from the drone's hold
  into a per-drone escrow and consumes or refunds it exactly once.
- **Supply (D6).** Each item lives in exactly one place: ship cargo, bay locker, drone hold, escrow, a servicing bill
  or a fabrication order. Lockers draw from same-ship cargo only on demand, at most 16 items a ship a tick
  (`FabricShipCargo`: vanilla containers inside the ship's own shipyard extent, cached 10 s). Charging and fabrication
  draw from the bay's own power consumer and stop below half supply.
- **Life (D7).** Spec section 6/11 numbers are pinned by tests (`DroneTablesTest`): batteries are integer charge
  units so endurance and recharge are exact. Below 50% a drone finishes its job then services; below 15% it drops
  work and limps home at half speed; at 0 it is destroyed — its hold goes to the locker if it was docked and is lost
  if it was flying. A bay fabricates exactly one replacement at a time, the whole bill reserved up front.
- **Scheduling (D8).** One scheduler per ship re-ranks only on a task-board version change, a freed drone, an order
  or every 20 ticks. Navigation is resumable A* over 8-cell airspace boxes from the hull surface index, at most
  2,000 nodes a ship and 8,000 server-wide per tick (hard caps, worst-case expansion included); unread airspace is
  never flown through.
- **Commands (D9).** Twelve `drone.*` Damage Control kinds go through `StationCommandBus`; the drone system judges
  each against authoritative fleet state.
- **Fleet Battle (D10).** `MatchSideRegistry` notifies listeners from MatchRuntime's own STAGING assignment and
  RESETTING clear. The same call locks the fleet: drones recall at once, running repairs are interrupted with
  `DRONE_FLEET_BATTLE_DISABLED` and refunded, fabrication and servicing bills refund, cargo demand clears, and every
  order and every drone repair action is refused until the reset.
- **Persistence.** `DroneFleetCodec` schema 1 (golden bytes pinned) under `<world>/voidcraft/drone-fleets/`. In-flight
  work saves as HOLDING with its escrow; loading returns escrow to the hold, so a save never duplicates an item.
- **Open for Stage 5/6.** Bays are fitted and preset drones commissioned by Stage 5 (until then no ship has a fleet
  and the drone tick does nothing); a DISABLED_ADRIFT drone has no recovery yet; the threat signal is shield impacts
  and hull hits (not yet sensor contacts).

## Amendment 1: automatic dispatch must recover from a failed launch (2026-11-25)

The 2026-11-25 playtest reported a drone-console crash during a Bastion launch and a separate failure to deploy
under Nullstar fire. The crash is the decompression projection's wire-budget defect, documented with its packet
regressions. The uploaded log does not contain enough task or combat telemetry to identify which scheduler gate
blocked the separate automatic deployment; the following defects were reproduced against its exact build source.

A drone in `PREFLIGHT` previously kept its task indefinitely when the physical bay returned a durable fault. That
assignment prevented every healthy bay from attempting the repair. A confirmed `BAY_DAMAGED` now releases the
assignment immediately. Other physical refusals retain the job for up to 600 simulation ticks without mechanism
progress, then release it and impose the existing 200-tick retry interval on that drone. Normal door movement,
measured lift motion or gas actually transferred toward the pressure target renews the wait. A partly raised drone
reverses through the physical controller; it is never
teleported to the cradle and keeps its materials until it has actually docked. Pressure, obstruction, power and
Fleet Battle gates continue to decide movement.

Pressure equalisation is physical progress even while the drone stays on its lift. The rated pump moves only
2 moles per tick, so an intact 64-cell Bastion chamber takes more than 600 ticks to reach the exterior-door
threshold in vacuum. `DroneBayDoorPort.Step.progressed` carries actual successful work across the domain boundary;
the production bay sets it from the positive amount returned by `CompartmentAtmosphereSystem.transfer`, after the
pressure direction, reserve, topology and power checks. A pump request, supplied power alone or a zero transfer
does not renew the deadline. The existing three-argument step constructor defaults this evidence to false.

Automatic orders also used to label a stocked carrier `MATERIAL_MISSING` on its first bounded cargo transfer and
discard its planned route. They now retain the pending order as manual dispatch does while physical material moves
from cargo to locker. A positive cargo observation never counts as a successful withdrawal: after 100 simulation
ticks without additional required items reaching the locker, the order yields with `MATERIAL_MISSING` and its
material cooldown. Other available work can then proceed. Missing supplies still prevent launch, and only the
shared repair system consumes the successful mission's escrow.

`DroneAutomaticDeploymentTest` covers automatic failover from a damaged or persistently interlocked bay, a
temporary interlock, physical reversal of a raised lift, immediate continuation after real cargo transfer, absent
cargo and a stale positive cargo observation whose withdrawals fail. A long successful pressure transfer retains
the original mission beyond 1,500 ticks, while repeated pump requests with zero transfer still yield to another
bay. `DroneBayPumpTest` checks the actual rated pump's duration and conservation for a 64-cell vacuum cycle.
These are in-process tests through the real
repair system and its inventory/access chain, with a controlled physical-bay boundary. They do not replace the
dedicated-server and real-client qualification in `verification/repair-drone-live/bastion/` or establish the cause
of the older space Strake equalisation investigation (#800).

## Amendment 2: flight traffic must clear the whole moving bay (2026-11-25)

The first real-server run of the follow-up launched all six Bastion drones and restored five of
the six damaged panels with material receipts, but the fleet did not recover. One drone exhausted
its battery. A deterministic six-drone reproduction identified a mismatch between the domain's
airframe-only traffic checks and the physical bay's wider shaft and hatch-pocket clearance.
A lower-ID returning drone could wait beside a higher-ID docking drone, obstruct the bay's
required volume, and refuse to yield under the ordinary return/ID priority rule. Neither could move.

`DroneBayTravel.clearanceRegions` is the shared model-space definition of those shaft and pocket
volumes. The physical adapter uses the same regions for its existing world-entity and neighbouring
hull checks; their dimensions and safety requirements are not reduced. A drone mechanically
constrained in `PREFLIGHT` or `DOCKING` owns its bay reservation regardless of its drone ID.

A drone in transit or returning that obstructs that reservation must yield through checked airspace to a pose
whose complete airframe clears every active bay region. The escape sweep cannot enter another
bay region that it did not already occupy. The reservation remains associated with the yielding
drone until the mechanism leaves its constrained state, so an immediate route retry cannot put
the blocker back into the same corridor. Ordinary drone-body separation still applies at every
step. When no checked escape exists, movement remains refused; the system does not teleport a
drone, disable collision checks, manufacture battery charge or bypass a door interlock.

A flyer already at its checked holding pose can wait longer than the ordinary navigation deadline
while its constrained bay owner makes measured mechanical or gas-transfer progress. Only progress
in the current or immediately preceding fleet tick renews that dependent wait; the one-tick allowance
handles rotating fleet tick order. An idle owner, a requested pump or available power does not renew
it, and the waiting flyer's battery still drains. A controlled 1,265-tick launch/recovery hold
reproduces the former false navigation timeout and verifies the corrected coordination. This port
fixture does not simulate gas; actual flow remains the responsibility of the pump and live tests.

`DroneBayTrafficTest` exercises six capital bays with production travel and clearance geometry,
repair and return missions, and pairwise airframe separation. This deterministic regression is
additional evidence, not a replacement for the real Overworld and vacuum cycles. The live witness
retains per-drone navigation and actual obstruction identity so a future failure can distinguish
another drone from debris, an item or another world entity.

## Amendment 3: returning through a pressure cycle costs flight energy (2026-11-25)

The traffic regression also runs with 512 items behind a bounded `ShipCargoPort` fixture and an
empty drone locker. That forces repeated material-loading sorties, as observed in the
first live run. Adding controlled 1,265-tick launch and recovery pressure holds exposed a separate
energy defect: dispatch and recall priced the mechanical return stroke but omitted pressure
conditioning. A partly charged drone could finish its work and run out of battery inside recovery.
This was reproduced in the controlled fixture; the first live Overworld failure does not establish
that a vacuum pressure cycle caused its battery exhaustion.

`DroneBayDoorPort.recoveryDelayTicks` supplies a read-only forecast of the additional powered-flight
ticks required on return. The physical adapter derives it from current pressures, chamber volume,
the rated pump flow, molar pressure conversion and the real door interlock threshold. A shaft bay
must budget for refilling after returning from exterior pressure; the currently pressurised chamber
before departure is not the return condition. A small bay's parked chamber can refill from its
cabin while the drone is away, so its next exterior conditioning is included instead. The default
aperture port adds no pressure work. Reading a forecast moves no gas and draws no power.

The same forecast is charged to automatic and manual dispatch, the final departure check and
airborne return margins. A docked sortie needs a fresh valid estimate. During a mission the
validated cost can survive at most 600 consecutive ticks of unavailable atmosphere data, retaining
the greatest valid cost observed while away. Fresh observations during preflight prevent a long
healthy pump from making the estimate stale before flight begins. An empty or dirty reading never
refreshes this evidence, and console reads do not mutate its age. With no valid mission estimate
or prolonged unavailability, the return calculation is conservative. Finite calculations saturate
before they can overflow the energy budget.

Known equal-pressure, zero-conditioning conditions do not acquire a new unconditional breach
ban. Actual gas transfer still requires the existing sealed, distinct compartments and usable
pressure reserve, and the driven controller still decides every movement. Battery capacity,
charging, cargo transfer limits and physical safety checks are unchanged.

## Amendment 4: one fixed right of way between drones (2026-12-26)

The live Bastion run usually ended after 10,540 to 16,760 ticks and once, in CI, not within 18,040. All twelve plates
were repaired, but the first trip of all six drones had been lost: they took off, flew for 1,600 to 2,400 ticks without
repairing anything and came home on low batteries. One drone had gone up and down on one spot for 2,000 ticks.

Three faults in the free-flight rules made that possible:

- A drone that gave way moved two radii and a half block aside, waited 20 ticks and planned the same shortest route
  again, back into the drone it had given way to. Its hold could still lie in the other one's next step, so that one
  stood too, and nothing ended it but the 600-tick limit. This happened with returning drones, with one on its way out
  and with one at work beside its plate.
- Two drones that stopped exactly the gap apart could block each other for ever, because the same distance summed from
  either side differs in the last place of a double. Every move of either one then counted as a collision.
- A drone on its way out that had stepped aside for a bay waited there for the whole pump cycle, 1,265 ticks, while a
  returning one was already allowed to plan round it (Amendment 2).

D8 now has one right of way, written out in
[the navigation contract](../drone-navigation.md#right-of-way). A fixed order decides every meeting: a drone with proof
that it has no way out, then the homebound, then the lower slot. The higher drone claims the next eight blocks of its
route. The lower one leaves for a checked place clear of the whole route, or plans round a drone that stands for another
reason. The planner takes these bodies and claims as exact reserved spaces beside the bay regions, within the same limit
of 16. A route may start through a cell across a corner, because a hold flush with two reservations clears no nearer
one. The overlap test allows a millionth of a block for rounding; the gap stays a tenth of a block.

Planner budgets, the 600-tick limit, the 20-tick yield time, speeds, batteries, the return reserve and the pump rules
are unchanged, and so are the bay rules of Amendment 2 apart from the outbound drone above.

Rejected:

- **A longer deadline, a larger battery or a random wait.** They hide the loss and end none of these cases.
- **Planning round every drone at once.** A moving drone is somewhere else when the route is flown, and each of six
  drones would search again for every step of the other five.
- **Reserving whole routes instead of eight blocks.** One long route across the bay mouths would keep every other drone
  waiting although there is time to cross.

`DroneRightOfWayTest` flies the Bastion's six drones without Minecraft from 140 seeded starts taken from the failed run
and from 60 starts at the bays, 405 meetings of two to six drones at random places, and small scenes for a pair, a ring
of three, a crossing of four, paused, dead, damaged and walled-in drones, a passage one body wide, a dead end, a turning
carrier and a search that uses up its budget. No drone may come back to the same blocker more than twice.
