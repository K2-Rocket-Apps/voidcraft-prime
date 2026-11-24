# Repair Drone System — design spec

- Date: 2026-11-23. Owner-approved master plan: 8 stages (owner messages of 2026-11-23, plan kept outside the repo
  at the agent's workspace and reproduced here in full where it binds the design).
- Decisions: [ADR-0172](../../decisions/0172-repair-drone-system.md) (the system, lifting `VISION.md`'s deferral) and
  [ADR-0173](../../decisions/0173-geckolib-4-runtime-animation-dependency.md) (GeckoLib 4 as an external mod).
- Evidence: [`verification/repair-drone-census/`](../../../verification/repair-drone-census/README.md) (bay census).
- Baseline: `develop` at `5eede4082577dd4cbacf569b31314e9ab3e115bb` (2026-11-22 21:46 CST).

## 1. Goal

A beautiful, physically integrated, fully automated but manually controllable repair drone system: drones that live
in real, animated, atmosphere-sealing bays aboard five preset ships, launch through real doors, fly in ship-local space
on moving and rotating Valkyrien Skies ships, repair real damage through the existing `RepairSystem` with real
materials drawn from real ship cargo, consume real ship power, get damaged, get serviced, get destroyed and get
legitimately rebuilt — with Light / Standard / Capital grades consistent with `ComponentGrade` — and are switched off
entirely in Fleet Battle.

## 2. Non-goals

- No new Blender or Python modelling for drones; Blockbench (through the Blockbench MCP server) is the authoring tool.
  The existing Blender and `.vmesh` pipelines elsewhere are untouched.
- No custom skeletal animation runtime: bones, keyframes, blending and controllers are GeckoLib's.
- No Jar-in-Jar: GeckoLib is **not** bundled inside Voidcraft's jar (owner, 2026-11-23). It is a normal external Fabric
  mod dependency, exactly like Valkyrien Skies (ADR-0173).
- No drones in Fleet Battle, in any form (owner, mandatory).
- No player-inventory raids, cross-ship material pulls, free supplies, free charging or free replacement.
- No interior crew NPC behaviour; Issue #45 (NPC Damage Control) stays its own issue. Drones service **reachable**
  exterior hull and systems reachable from their bay; they never repair through solid walls.
- Light drones are built and usable, but no preset ship carries one.

## 3. Owner decisions in force

| Topic | Decision |
|---|---|
| Classes | LIGHT, STANDARD, CAPITAL; three distinct models, rigs, textures and animation sets, never one model scaled |
| Capacity | LIGHT 12 units, 3 min battery, 45 s recharge; STANDARD 24 / 4 min / 60 s; CAPITAL 48 / 5 min / 90 s |
| Grade rule | LIGHT repairs LIGHT equipment and basic hull; STANDARD repairs LIGHT + STANDARD; CAPITAL repairs all three |
| Ships | Bastion 6 CAPITAL; Strake 2 STANDARD; Endeavour 1 STANDARD; Endeavour 2 1 CAPITAL; Endeavour 3 1 STANDARD |
| Supplies | Exact first-spawn supplies per ship (section 8); never refilled by reload, chunk load, dock, recall, repair, copy |
| Control | Automatic deployment ON by default on the five presets, plus full manual control |
| Fleet Battle | Server-enforced OFF; `DISABLED — FLEET BATTLE` |
| Bays | Physically functional: closed doors seal atmosphere, open doors give a real clear path, interlocks refuse launch |
| Repairs | Capital armour is restored as capital armour from capital materials, never silently replaced with plating |
| Bastion | Shared scheduling, bounded navigation, measured server tick cost with all six deployed |
| Lifecycle | Real health, servicing for materials + power + time, destruction until real fabrication of exactly one drone |
| Workflow | PRs to `develop`; CI and required tests run during live verification; **no merge until live tests pass and defects are fixed; do not skip required CI** (owner, 2026-11-23, supersedes the earlier merge-immediately note) |
| Visuals | Early and frequent previews (screenshots front / side / three-quarter, clips/GIFs), labelled Blockbench or real Minecraft; GeckoLib PoC screenshots + video before full-scale implementation |
| GeckoLib | External Fabric mod dependency declared in `fabric.mod.json`, pinned, clear missing-dependency error |

## 4. What exists today (audited on `develop` 5eede40)

### 4.1 Repair

- `RepairSystem` (`voidcraft-domain/.../repair/RepairSystem.java`, 1,152 lines) owns bounded tasks per ship
  (`RepairTuning.defaults()`: 128 tasks/ship, 64 active actions, 16 commits/tick), escrow
  (`RepairInventoryPort.reserve/consume/refund`), access (`RepairAccessPort.validate`), hazards, coolant and cable
  ports, persistence (`RepairTaskCodec`) and a task feed for Damage Control (`RepairTaskSource`).
- The only inventory is `FabricRepairInventory`: the **player's** main-hand tool plus their own inventory, with match
  kit items kept as match items on refund. Drones need a second implementation behind the same port.
- Access is composed in `VoidcraftBootstrap` (line ~1416): `ScenarioCrewRoster.accessBefore(MatchRepairAccess.of(
  matchSides, crew, survivalOwnership...))`. `ScenarioCrewRoster` is the precedent for a body-less actor whose repairs
  are admitted by a roster; drones get a `DroneActorRoster` in the same chain, **behind** the match and ownership
  rules, never around them.

### 4.2 Item and recipe audit (the nine starting-supply items)

All nine ids are registered items with a model and a lang key:

| Id | Registered by | Kind | Used by today's recipes |
|---|---|---|---|
| `voidcraft:hull_plating` | `RepairRegistrations` (block + BlockItem) | block | `HULL_SEAL` material and replacement |
| `voidcraft:capital_hull_plate` | `HullRegistrations` (block + BlockItem) | block | **none** |
| `voidcraft:capital_armor` | `HullRegistrations` (block + BlockItem) | block | **none** |
| `voidcraft:power_conduit` | `RepairRegistrations` | block | `CONDUIT` |
| `voidcraft:component_parts` | `RepairRegistrations` | item | `COMPONENT` |
| `voidcraft:console_parts` | `RepairRegistrations` | item | `CONSOLE` |
| `voidcraft:coolant_conduit` | `RepairRegistrations` | block | `COOLANT_PATH` |
| `voidcraft:fire_suppressant` | `RepairRegistrations` | item | `SUPPRESS_HAZARD` |
| `voidcraft:emergency_cable` | `RepairRegistrations` | block | `EMERGENCY_CABLE`, `MAINTAIN_EMERGENCY_CABLE` |

No id is missing or misspelled. **The gap is the recipes**, and it affects players today, not only drones:

1. `RepairTuning` holds **one recipe per `RepairKind`**, with one material, count 1, grade-blind.
2. `RepairSystem.kindFor` maps a destroyed block to `CONDUIT`, `EMERGENCY_CABLE`, `COOLANT_PATH`, `CONSOLE` (only
   helm, engineering and tactical consoles) and **everything else to `HULL_SEAL`**.
3. The task keeps the exact destroyed type as its replacement, so the right block comes back — but the cost is the
   kind's single material. Destroyed `capital_armor` (destroy cost 2,368, ADR-0070 D6) is rebuilt as capital armour
   for **one `hull_plating`**; `capital_hull_plate` (all of Endeavour 2's skin and 30,233 Bastion cells) likewise;
   a destroyed capital reactor, shield emitter or turret, or a captain / science / damage control / operations
   console, is rebuilt for one `hull_plating`. `ablative_plate`, `belt_armor`, `spall_liner`, `reactive_plate`
   (the Bastion's 4-layer stack) all cost one `hull_plating`.
4. `COMPONENT` repairs (in-place health) cost one `component_parts` whatever the component's grade.

Stage 4's first slice fixes this for players and drones alike (section 9).

### 4.3 Doors, atmosphere and hangars

- `domain/atmosphere` has `DoorExtension` (the one authoritative "is this door open"), `DoorInterlock`,
  `AirlockSystem`, `CrewDoorSystem`, `CompartmentTopologySystem` and `DecompressionSystem`. Bay doors author the same
  `DoorExtension`, so a closed bay door is sealed hull to compartment topology and an open one joins the bay to space,
  with no second atmosphere model.
- `HangarSite` (bootstrap) is the precedent for a bay record (bay region, mouth, outward facing, door leaves, dock); it
  forbids UP/DOWN mouths, so drone bays get their own record type (`DroneBaySite`) that allows dorsal mouths.
- The Bastion already carries two escape-pod bays (`PORT_POD_BAY`, `STBD_POD_BAY`, deck 4, z = -6).

### 4.4 Fleet Battle

- Match control attaches in `MatchRuntime` (line ~1967, STAGING): `systems.sides().assignShip(ship, side)` when each
  ship stands; it detaches in RESETTING (line ~1029): `systems.sides().clear()`; match ships are then deleted.
- The authoritative query is `MatchSideRegistry.sideOf(ShipKey)` (domain), already used by `MatchRepairAccess`.
  The drone lockout reads the same registry every dispatch and every action; no new match hook is needed beyond a
  side-assigned / sides-cleared event so in-flight work is interrupted on the tick control is taken.
- Match kits (`MatchKit`) and crew repair (ADR-0143) are untouched.

### 4.5 Consoles

- `DamageControlConsoleScreen` is **read-only by design** (its javadoc: repair happens by physical tools, so no command
  buttons); it renders `DamageControlStationProjection` from `voidcraft:bridge_readout`. The `DRONES` tab therefore
  adds the first Damage Control commands, through the station command bus (`StationCommandBus`,
  `StationCommandKinds`), exactly as the Automation console's commands travel. ADR-0172 D9 records this change.
- The Captain's Master Systems Display (ADR-0061 / ADR-0084 / ADR-0158) has eight modes (`SystemsDisplayMode`:
  OVERVIEW, SHIELDS, POWER, WEAPONS, DAMAGE, ATMOSPHERE, SENSORS, DEFENSE) over a GPU hull hologram
  (`client/schematic/hologram`). Drone markers are an overlay family drawn in DAMAGE (primary) and OVERVIEW.

### 4.6 Cargo

There is no ship-cargo discovery API. Survival ownership already gates who may open a ship's chests, barrels and
shulkers (`docs/survival-ownership.md`). A new adapter-side `ShipCargoIndex` keeps, per ship, the cells of container
block entities **on that ship**, maintained from block place / break / ship assembly events (never a hull scan per
tick), and a domain port `ShipCargoPort` exposes bounded withdraw / deposit with the same ownership rule.

### 4.7 Navigation primitives

- `ShipFrame` (model) is the only ship-local ↔ world conversion; drones live in ship-local `ModelPoint`s.
- `HullSurfaceIndex` (ADR-0164) answers "which cells near this ship-local box are occupied and exterior" exactly,
  with `CURRENT` / `STALE` / `UNKNOWN`. Drone navigation queries it in bounded boxes; it never scans the hull.

### 4.8 GeckoLib 4

`software.bernie.geckolib:geckolib-fabric-1.20.1:4.8.4` (Cloudsmith `geckolib3/geckolib` Maven) was published
against **exactly** Voidcraft's pins: its POM's runtime dependencies are `fabric-loader 0.17.2` and
`fabric-api 0.92.6+1.20.1`; its `fabric.mod.json` requires `fabricloader >=0.15`, `fabric-api >=0.92.0+1.20.1`,
`minecraft >=1.20.1`, `java >=17`, and breaks only `geckoanimfix`. It ships `GeoBlockEntity`, `GeoEntity`,
`GeoObjectRenderer` and `GeoBlockRenderer`. 4.8.5 (2026-11-21) is two days old; 4.8.4 (2026-06-20, ~1.7 M Fabric
downloads) is pinned (ADR-0173).

## 5. Architecture

```
voidcraft-model      DroneId, DroneGrade(=ComponentGrade), DroneState, DroneSnapshot, DroneBayId, BayState,
                     RepairMaterialCatalog records, DroneFabricationRecipe
voidcraft-domain     RepairDroneSystem (state machines, scheduler, budgets), DroneNavigator (bounded voxel A*
                     in ship-local cells over HullSurfaceIndex), DroneBaySystem (authoritative bay machinery),
                     DroneRepairInventory (RepairInventoryPort over a drone's hold), DroneActorRoster
                     (RepairAccessPort link), DronePowerPort, ShipCargoPort, DroneFleetBattleLock
voidcraft-persistence DroneCodec, BayCodec (versioned, golden-tested)
voidcraft-replication DroneDelta / BayDelta (bounded, per-observer, interpolation-friendly)
voidcraft-adapter-fabric  bay blocks + GeoBlockEntity (authoritative state lives in the domain), ShipCargoIndex,
                     DroneActor key, station commands, packets
voidcraft-adapter-fabric-client  GeckoLib renderers: GeoBlockRenderer for bays; GeoObjectRenderer for drones,
                     placed each frame from ship-local pose through the ship's render transform; VFX/audio;
                     DRONES tab; MSD drone overlay
voidcraft-bootstrap  DroneBaySite records per hull, first-spawn fitment and supplies, composition
```

Rules carried from `AGENTS.md`: Valkyrien Skies stays behind the Ship API (bay blocks are ordinary ship blocks; drone
poses are ship-local and converted only at the `ShipFrame` / render-transform boundary); server owns every outcome;
work scales with active drones and dirty state; humans, automation and drones share `RepairSystem` actions.

### 5.1 Why drones are domain objects, not vanilla entities

A drone is a server domain object with a ship-local pose, not a Minecraft `Entity`: a vanilla entity near a moving VS
ship is dragged, collided and tracked by world physics, and its interpolation is world-space — the exact source of
clipping and drift the plan forbids. The domain keeps pose in ship-local space; the client renders it through
GeckoLib's `GeoObjectRenderer` inside the ship's render transform, so it moves and rotates with the carrier for free.
Damage to a drone (weapon fire, hull impacts) is admitted through the same server damage path as a block hit, by a
bounded ray / sphere test against the few active drones in that ship's frame. A drone outside every ship frame
(carrier destroyed or deleted) is a world-space wreck record handled in Stage 4 (lost, never duplicated).

### 5.2 Drone state machine (server)

```
DOCKED_IDLE ─power on─▶ POWERING_UP ─▶ PREFLIGHT (arms unfold, thrusters deploy, clamps release)
   ▲                                        │ bay cycle: inner hatch / outer door per bay type
   │                                        ▼
DOCKED_CHARGING ◀─ CLAMPED ◀─ DOCKING ◀─ RETURN_APPROACH ◀─ RETRACT_TOOLS ◀─ REPAIRING ◀─ SCANNING ◀─ TRANSIT
   │        ▲                                                       ▲            │
   │        └─ SERVICING (materials + power + time) ◀───────────────┘            └─ RESUPPLY_RETURN
   └─ EMERGENCY_RECALL (any state) ─▶ RETURN_APPROACH          DAMAGED ─▶ (limp home | DISABLED_ADRIFT)
                                                               DESTROYED (terminal until fabrication)
```

Every transition is a server event with provenance; the client's GeckoLib controllers select animations from the
replicated state + progress, so animation follows gameplay, never the other way. Launch and recovery are continuous
motion through the open door; there is no teleport.

### 5.3 Bay state machine (server)

`SEALED → CYCLING_IN → OPEN_CLEAR → CYCLING_OUT → SEALED`, plus `FAULT_OBSTRUCTED`, `FAULT_UNPOWERED`,
`FAULT_DAMAGED`, `FAULT_INTERLOCK`. A door leaf is an authored block with `DoorExtension`; **closed is sealed hull**
to `CompartmentTopologySystem`; open removes the collision of exactly the aperture cells and joins the bay to space.
Before opening: the launch corridor (census, section 7) is probed through `HullSurfaceIndex` and the world for
obstruction; the bay needs power; destroyed or damaged leaves fault the bay. Bastion shafts are airlocks (inner iris
hatch at y = 34, outer segmented door at y = 39) so the maintenance hall never vents.

## 6. Drone classes

| | LIGHT | STANDARD | CAPITAL |
|---|---|---|---|
| Envelope (blocks, w × h × l, arms deployed) | 1.0 × 0.8 × 1.0 | 1.8 × 1.4 × 1.8 | 3.0 × 2.4 × 3.0 (stowed ≤ 2.8 × 2.6 × 2.8, section 7.1) |
| Hull points (ComponentGrade.maxHealth) | 60 | 100 | 250 |
| Material hold | 12 | 24 | 48 |
| Active battery | 180 s | 240 s | 300 s |
| Recharge (docked, powered) | 45 s | 60 s | 90 s |
| Arms | 1–2 compact | 2 articulated (3 segments) | 3–4 heavy (3 segments) + manipulator |
| Thrusters | 4 light vectored pods | 4 independent gimballed assemblies | 6 heavy gimballed + RCS clusters |
| Tools | micro welder, gripper | retractable welder, cutter, diagnostic probe, gripper | heavy welder, plasma cutter, plate press, sensor mast |
| Repairs | LIGHT equipment, basic hull | LIGHT + STANDARD | LIGHT + STANDARD + CAPITAL |
| Cruise speed (blocks/s, ship-local) | 6 | 5 | 4 |

Grade of a task = grade of its replacement block (`GradedBlocks` suffix; `capital_armor` and
`capital_hull_plate` are CAPITAL; plain hull is LIGHT-eligible "basic hull"; everything else STANDARD).

## 7. Bay census and fitment (exact cells, `verification/repair-drone-census/census-results.json`)

Ship-local blueprint cells, `+Y` up, `+Z` bow. All corridors measured 100% exterior air; no bay touches a protected
block except conduits, which stay and become the power tie-ins.

### 7.1 Endeavour, Endeavour 2, Endeavour 3 — bay `E-DB1` (one per ship)

| Item | Cells |
|---|---|
| Compartment (cradle volume) | x 4..6, y 2..4, z -14..-12 (27 cells: 23 interior air, 3 hull corner cells + 1 light strip to remove) |
| Cradle deck | y = 1 under the compartment; the existing deck conduit run (4..6, 1, -12) feeds the cradle |
| Outer door (dorsal, 3 × 3) | x 4..6, y = 5, z -14..-12 (today `hull_plating`; E2 `capital_hull_plate`) |
| Launch corridor | x 4..6, y 6..15, z -14..-12: 90/90 exterior air |
| Existing walls kept | x = 7 hull (riser conduit (7, 2..4, -12)), z = -15 aft wall (conduits (6, 2..4, -15)), y = 1 deck |
| New bulkheads | x = 3 (y 2..4, z -14..-12) with a 1 × 2 crew hatch at (3, 2..3, -13); z = -11 (x 4..6, y 2..4) |
| Grade | E1 STANDARD, E3 STANDARD (her STANDARD refit table), E2 CAPITAL (capital refit table); E2's bay is the same cells, its door leaves and cradle are the capital variants |

E2's Capital drone (3.0 × 2.4 × 3.0) in a 3 × 3 × 3 compartment with a 3 × 3 door has 0 cells of lateral slack: the
Stage 3 Capital model must keep its stowed envelope ≤ 2.8 × 2.6 × 2.8 with arms folded (Stage 3 acceptance); deployed
arms unfold only outside the hull.

### 7.2 USS Strake — bays `S-DB1` (port) and `S-DB2` (starboard)

The blade wings (x 8..13, y 2..6, z -36..9) are solid `hull_plating`; both bays are sunk into them, so the main hall,
its circulation and every system are untouched.

| Item | Port `S-DB1` | Starboard `S-DB2` |
|---|---|---|
| Compartment | x 10..12, y 3..5, z -28..-26 (27 × hull_plating carved) | x -12..-10, y 3..5, z -28..-26 (27 carved) |
| Outer door (dorsal, 3 × 3) | x 10..12, y = 6, z -28..-26 (wing skin markings) | x -12..-10, y = 6, z -28..-26 |
| Launch corridor | y 7..16: 90/90 exterior air | y 7..16: 90/90 exterior air |
| Crew passage | (7..9, 3..4, -27), hatch at x = 7 from the hall (hall cell (6, 3, -27) is deck level) | (-9..-7, 3..4, -27) |
| Power tie-in | wing cross-run (10, 4, -24), 1-cell spur through z = -25 | wing run (-12..-10, 4, -29) in the aft wall |
| Walls | all `hull_plating` (45 cells) | 42 plating + the 3 conduit cells |

### 7.3 USS Bastion — Capital Drone Maintenance Facility (deck 6 aft) + six shafts

Deck 6 (floor y = 29, deckhead y = 34) aft of z = -73 is empty open deck. The facility hall is
x -9..11, y 30..33, z -91..-74. The two cargo barrels and overhead capital life-support unit leave 1,509
enclosed air cells. The unit at (0, 33, -91) draws from the existing overhead conduit and supplies the
maintenance hall when its crew door and six inner gates are shut.

| Item | Cells |
|---|---|
| Hall boundaries | new bulkheads x = -10 and x = 12 (y 30..33, z -91..-74); forward wall z = -73 with a 3-wide pressure door at x -1..1, y 30..32; existing aft armour z = -92, deck y = 29, dorsal stack y = 34..39 |
| Crew access | stairwells (6, ·, -62) and (-12, ·, -62) land on deck 6 forward of the hall |
| Power | centreline deckhead conduit (0, 34, -92..-73) and aft riser (0, 30..33, -92), between the two lanes |
| Shaft layers (every shaft) | y 34 `hull_plating` (light strip on S2/S3), 35 `structural_rib`, 36 `spall_liner`, 37 `belt_armor`, 38 `capital_hull_plate`, 39 `ablative_plate`, then y 40..51 exterior air |
| Door ring | 1-cell ring y 34..39 around each shaft: plain armour only (no conduit, thruster, mount) |

| Bay | Cradle (y 30..33) | Shaft (carved y 34..38) | Inner iris hatch | Outer segmented door |
|---|---|---|---|---|
| B-DB1 (port 1) | x 5..8, z -89..-86 | x 5..8, z -89..-86 | y 34 | y 39 |
| B-DB2 (port 2) | x 5..8, z -84..-81 | same | y 34 | y 39 |
| B-DB3 (port 3) | x 5..8, z -79..-76 | same | y 34 | y 39 |
| B-DB4 (stbd 1) | x -6..-3, z -89..-86 | same | y 34 | y 39 |
| B-DB5 (stbd 2) | x -6..-3, z -84..-81 | same | y 34 | y 39 |
| B-DB6 (stbd 3) | x -6..-3, z -79..-76 | same | y 34 | y 39 |

The lanes are 4 cells either side of the centreline conduit (x = 0), clear of the dorsal conduit runs at x = -8 and
x = 13 and of the dorsal thrusters and lift engines. Each 4 × 4 aperture gives the Capital drone 0.5 block of
clearance a side. The hall holds the six cradles, the material locker (aft wall), the fabricator and the servicing
gantry; the shafts make the cinematic "rise through the armour" launch physically true.

## 8. First-spawn starting supplies (exact)

Placed once in each ship's bay material locker(s) on first spawn of the preset; recorded in the ship's persisted
fit-out record (the saved fleet for its ship key), so reload, chunk load, dock, recall, repair, ship copy and re-spawn of the
*same* ship never refill. Ordinary Survival ships get none.

| Ship | hull_plating | capital_hull_plate | capital_armor | power_conduit | component_parts | console_parts | coolant_conduit | fire_suppressant | emergency_cable |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Bastion | 512 | 384 | 128 | 192 | 256 | 96 | 128 | 128 | 64 |
| Strake | 192 | — | — | 64 | 64 | 32 | 48 | 48 | 24 |
| Endeavour | 96 | — | — | 32 | 32 | 16 | 24 | 24 | 12 |
| Endeavour 2 | 32 | 128 | 32 | 64 | 64 | 24 | 40 | 32 | 16 |
| Endeavour 3 | 96 | — | — | 32 | 32 | 16 | 24 | 24 | 12 |

Each material occupies its own stacks. Bastion requires 30 slots for 1,888 items, Strake 9 for 472,
Endeavour and Endeavour 3 each 8 for 236, and Endeavour 2 requires 10 for 432. The installation uses two
27-slot barrel lockers on Bastion and one on each other ship. The first-spawn step stocks these lockers at
their surveyed cells. Drones transfer the materials on demand through the same-ship cargo port.

### Player-built repair bays

Craft a repair bay controller, a power feed and nine bay leaves. Put the controller in the centre of a solid
3 × 3 floor and the feed immediately east of it, wired to ship power. Leave three empty blocks above the floor,
enclose the four sides and install two closed pressure-door cells one above the other in the west wall.
The nine leaves form the roof four blocks above the floor. Keep the next three layers clear for takeoff.

On a player-owned ship, use the controller with an empty hand and permission to modify the hull. A normal deck
supports Light and Standard drones. Seven capital hull plates around the controller and feed support Capital.
The bay starts empty. Put its fabrication materials into ship cargo and use Damage Control to order a drone.
Fabrication follows the existing grade, time and power costs. Only the five named preset builds supply free stock.

## 9. Grade-correct repair materials (Stage 4, slice 1 — players and drones)

`RepairTuning`'s one-recipe-per-kind is replaced by a `RepairMaterialCatalog`: replacement `BlockTypeId` (or
component grade) → required grade, tool, material list. Proposed defaults (tuning is configuration-owned; the owner
confirms the table at Stage 4 start):

| Restores | Grade | Materials |
|---|---|---|
| `hull_plating`, `hull_plate`, `wall_panel`, `structural_rib`, `light_strip`, `bulkhead_plating`, `spall_liner`, `ablative_plate`, markings | basic hull (LIGHT) | 1 `hull_plating` |
| `belt_armor`, `reactive_plate` | STANDARD | 2 `hull_plating` |
| `capital_hull_plate` | CAPITAL | 1 `capital_hull_plate` |
| `capital_armor` | CAPITAL | 1 `capital_armor` |
| `power_conduit` / `coolant_conduit` / `emergency_cable` | as today | 1 of itself |
| any console (all `StationRoles`, not only helm/engineering/tactical) | STANDARD | 1 `console_parts` |
| destroyed graded component block (LIGHT / STANDARD / CAPITAL) | its grade | 1 / 2 / 4 `component_parts` + 1 / 1 / 2 `power_conduit` |
| component health repair (in place) | its grade | 1 / 1 / 2 `component_parts` per action |
| hazard suppression | any | 1 `fire_suppressant` |

`RepairRecipe` gains a material list; `RepairTaskCodec` gets a versioned read of old single-material tasks (golden
test with a pre-change save). `kindFor` covers every console role. Player repairs follow the same table, so a
player with only plating can no longer rebuild capital armour (a real economy change, called out in the PR).

## 10. Materials, cargo and power

- **Flow:** authorised same-ship cargo (`ShipCargoIndex` / `ShipCargoPort`) → bay locker → docked drone hold →
  `RepairInventoryPort` reservation → consume on commit / refund on interruption.
- **Resupply** runs only for docked drones, at most N items a tick per ship, from containers the ship's owner/crew
  rule allows; never player inventories, never another ship, never a container outside the ship's blocks.
- **Escrow** is persisted with the drone; interruption (recall, Fleet Battle, power loss, destruction, unload)
  refunds a held reservation to the drone's hold, a destroyed drone's hold drops as a bounded salvage record
  (Stage 4 decides: spill into the bay locker if docked, otherwise lost) — never duplicated.
- **Power:** bays are power consumers on the ship network (`PowerTypes` consumer component): standby 2 W, charging
  6 / 10 / 20 W (L / S / C), servicing 15 W, fabricator 30 W (proposed, tunable). Charging stops when the network
  cannot supply; drones never charge in flight.

## 11. Health, servicing, destruction and fabrication

- Hull points 60 / 100 / 250. Damage from weapon fire, explosions, collisions with hull or debris (server-tested in
  the ship frame). Below 50%: return for servicing when able; below 15%: DAMAGED (limp home at half speed); 0:
  DESTROYED (wreck VFX, hold lost per section 10).
- **Servicing** in a powered bay: 1 `component_parts` per 25 HP + 1 `hull_plating` per 50 HP, 2 s per 10 HP,
  15 W. Out of materials or power: servicing pauses with a reason.
- **Fabrication** (bay fabricator; the Bastion hall has one, small bays fabricate in the cradle): exactly one drone per
  order, materials reserved up front, refunded on cancel, consumed on completion; time 60 / 120 / 240 s.

| Grade | component_parts | console_parts | power_conduit | hull_plating | capital_hull_plate | capital_armor | coolant_conduit |
|---|---:|---:|---:|---:|---:|---:|---:|
| LIGHT | 8 | 4 | 4 | 6 | — | — | — |
| STANDARD | 16 | 8 | 8 | 12 | — | — | 4 |
| CAPITAL | 32 | 16 | 16 | — | 16 | 8 | 8 |

Docking never restores a destroyed drone; a bay with a destroyed drone shows `DESTROYED — FABRICATE`.

## 12. Scheduling, navigation and performance

- **One scheduler per ship** owns the task board: it ranks `RepairSystem` tasks by the six priority tiers (hull breach
  / atmosphere, critical power, life support / cooling, propulsion, other structural, weapons / sensors /
  nonessential), filters by grade, reachability and threat policy, and assigns at most one drone per task. It does
  **not** launch every drone for one minor task: a launch needs task weight ≥ policy threshold or a backlog.
- **Navigation:** bounded A* over ship-local cells with a per-ship node budget per tick (default 2,000 nodes/ship,
  8,000 server-wide), results cached per (bay, target cell) and invalidated by `HullSurfaceIndex` revisions in the
  path's boxes; flight is a smoothed path in ship-local space. No full-hull scans; no per-drone per-tick searches.
- **Budgets (Stage 7 measurement, Bastion, 6 Capital drones deployed, moving and rotating, 2 players):**
  drone system p50 ≤ 0.25 ms / tick, p99 ≤ 1.0 ms; network ≤ 2 KB/s per observer at 10 Hz pose updates with
  interpolation; zero allocations in the steady-state flight loop (JFR).

## 13. Policies, threat and Fleet Battle

- `SAFE` launches only without hostile evidence (no contact with HOSTILE IFF within sensor range, shields not
  under fire in the last 20 s); `NORMAL` also launches under fire for tiers 1–3; `EMERGENCY` for every tier and
  ignores battery reserve down to 10%. Evidence is the server's sensor knowledge and combat records.
- **Fleet Battle:** `DroneFleetBattleLock` answers from `MatchSideRegistry.sideOf(ship)`. While present: no launch
  (auto or manual: `DRONE_FLEET_BATTLE_DISABLED`), active work interrupted the same tick (reservations refunded, drone
  recalled under its own power; if it cannot reach the bay it is held inert, never repairs), bay fabrication and
  servicing refused, controls show `DISABLED — FLEET BATTLE`. Restored only when `sideOf` is empty again. Match kits
  and crew repair are unchanged.

## 14. UI

- **Damage Control `DRONES` tab** (tabs added to the existing console; no new console): fleet summary (capacity,
  active, docked, damaged, destroyed, open tasks, auto state, policy, supplies, maintenance and fabrication), per-drone
  telemetry (designation, class, position / assignment, battery, health, hold, progress, dock, fault reason), commands
  `AUTO ON/OFF`, `LAUNCH`, `RECALL`, `RECALL ALL`, `ASSIGN TASK`, `PAUSE/RESUME`, `PRIORITY SETTINGS`,
  `BEHAVIOR SETTINGS`, `FABRICATE`, `SERVICE`. Commands are station commands, permission-checked on the server.
- **Captain's MSD:** compact drone chip, drone markers on the hologram (state colour, task line) in DAMAGE and
  OVERVIEW, and `EMERGENCY RECALL`.

## 15. GeckoLib integration (ADR-0173)

- `modImplementation("software.bernie.geckolib:geckolib-fabric-1.20.1:4.8.4")` behind an `exclusiveContent` Cloudsmith
  repository (groups `software.bernie.geckolib`, `com.eliotlash.mclib`), lockfile and `verification-metadata.xml`
  updated, `verifySelectedPins` asserts it; **not** `include(...)` (no Jar-in-Jar).
- `fabric.mod.json` `depends`: `"geckolib": ">=4.8.4"`. A missing or older GeckoLib makes Fabric Loader refuse to
  start with its own dependency screen / log line naming `geckolib`; Stage 2 records that screen and the dedicated
  server log line as evidence, and adds the same check to the server packaging script and `runProductionClient`.
- Assets: `assets/voidcraft/geo/*.geo.json`, `animations/*.animation.json`, textures + `_glowmask` emissives, all
  exported from Blockbench by the MCP server; `ClientAssetCompletenessTest` extended to every drone / bay asset.

## 16. Animation list (per class; bays have their own set)

Docked idle; power activation; arm unfolding; thruster deployment; bay door opening; launch cradle release; physical
emergence from the hull; free-flight manoeuvring (banking, corrections, stabilisation); dynamic thruster orientation
(procedural bone yaw/pitch from the server velocity); sensor scanning + work lights; tool deployment; welding and hull
repair (sparks, audio); component repair and material handling; tool retraction; return approach; precision docking;
clamp engagement; bay door closure; emergency recall; damage, low battery, failed docking, destruction and shutdown.

## 17. Visual preview milestones

1. First recognisable drone model (Blockbench, WIP) — front / side / three-quarter screenshots.
2. GeckoLib PoC in real Minecraft — screenshots + video (Stage 2 gate).
3. Finished LIGHT / STANDARD / CAPITAL models (Blockbench).
4. First articulated arm animation; 5. first thruster / flight animation; 6. first bay door + cradle animation
   (Blockbench clips, then Minecraft).
7. First complete launch; 8. first repair / weld; 9. first launch → torpedo damage → auto repair → supply drain →
   redock (real Minecraft clips).
10. Finished `DRONES` tab; 11. finished MSD drone tracking (real Minecraft screenshots).

Every preview is labelled **Blockbench** or **Real Minecraft**; when delivery is unavailable the saved artifact path
is reported instead.

## 18. Tests

| Layer | Tests |
|---|---|
| Unit | grade rule matrix; material catalog (capital armour ⇒ capital armour); scheduler ranking, single-assignment, minor-task no-mass-launch; battery / recharge math; servicing and fabrication costs; navigator budget and cache invalidation; state machine transitions incl. every interruption |
| Contract | `DroneRepairInventory` against `RepairInventoryPort` semantics (reserve / consume / refund idempotent); `DroneActorRoster` never bypasses match / ownership denial; `ShipCargoPort` ownership and same-ship rule |
| Persistence | golden codecs for drones, bays, fit-out flag and old single-material repair tasks; save/reload at every state never duplicates drones, materials or repair results |
| Dedicated server | Fleet Battle refusal (auto + manual) and interruption with refunds; atmosphere sealed by closed doors, vented bay only when open; obstruction / power / damage interlocks |
| Integration | torpedo damage → task → auto launch → repair commit → locker and cargo counts → redock; manual order of the same; drained cargo stops work; destruction → fabricate exactly one |
| Moving ships | navigation and docking on a moving, rotating and gravity-carrier ship (`ShipFrame` boundary tests) |
| Performance | Bastion 6-drone benchmark (section 12), multiplayer 2 clients |
| Assets | `ClientAssetCompletenessTest` for geo / animation / texture / glowmask / sounds / lang |
| Live | Stage 8 checklist: all five ships spawned and exercised; screenshots and video |

## 19. Stages and issues

| Stage | Issue | Scope | ETA |
|---|---|---|---|
| 1 | Epic #777 | Sync, census, audit, issues, ADRs, this spec | done |
| 2 | #778 GeckoLib 4 + PoC gate | dependency, missing-mod error, one Blockbench drone animated in real Minecraft | 4–6 h |
| 3 | #779 Models & animations | three drone classes, bay mechanisms, every animation, previews | 10–14 h |
| 4 | #780 materials, #781 domain | section 9 catalog; drone system, cargo, power, lifecycle, scheduler, Fleet Battle lock | 8–10 h |
| 5 | #782 Bays & fitment | authoritative bays, five ships per section 7, first-spawn drones and supplies | 8–10 h |
| 6 | #783 Client, UI, sync | GeckoLib on moving ships, VFX/audio, DRONES tab, MSD, packets | 8–10 h |
| 7 | #784 Suite, perf, PRs | format, full suite, benchmarks, PRs to `develop` with CI running (no merge) | 4–6 h |
| 8 | #784 Live verification | every live check on all five ships, demo clips, fixes, re-verify; merge only after | 10–14 h |

## 20. Open questions for the owner (do not block Stage 2)

1. Section 9 and 11 tables are proposed tuning; confirm or adjust before Stage 4 lands them.
2. E2's Capital drone must stow inside a 3 × 3 × 3 bay (section 7.1). Acceptable, or enlarge E2's bay to 4 × 4 by
   taking the aft-port corner x 3..6, z -14..-11 (census shows it is free; costs 4 more deck cells)?
3. A destroyed drone's carried materials: spill into the locker when docked and lost in flight (proposed)?
