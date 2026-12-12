# USS Bastion

- **Status:** **Proposed**, 2026-11-04, for the owner's review in the pull request that implements it.
- **Plan:** USS Bastion plan Rev 4 (hard minimums unchanged).

## Decision

USS Bastion is generated in code (`BastionHull`) from the plan's mount tables (`voidcraft/bastion/*.csv`), powered by
one conduit tree (`BastionPower`), streamed in 16-cell sections through `ScenarioBuild.streamedShip`, and offered in
the sandbox picker and `ShipSpawnService` as `bastion`.

Fitted (all verified live by `SpawnBastionCapitalTest`): 196 weapon mounts (4 spinal, 24 beam, 96 phaser, 24 heavy
tubes, 48 PD); 48 capital magazines (2 per tube, 288 rounds); 48 shield emitters F12/A8/P8/S8/D6/V6; 24 hull-field
emitters; 8 cloaks; 6 tractors; 32 reactors; 192 mains, 136 lift engines, 256 manoeuvring thrusters; 2 escape-pod
bays; a walled transporter room with a four-pad CAPITAL transporter (ADR-0157); 51 consoles and its Transporter Operations console.

The completed hull has 203,415 blocks, including the 48 magazines loaded after the tubes come online. The aft
maintenance hall serves six Capital repair drones. Its overhead life-support unit draws power from the existing
conduit at (0, 34, -91) and supplies the hall while the six upper shafts cycle independently.

## Blockers resolved from the code

- **B1 lift:** lift engines are six-way thruster blocks; discovery accepts any facing and the allocator classes them
  as main engines with no cone, so they also give torque. The plan's 80 LAT-/VERT- mains became `lift_engine_capital`.
- **B2 power:** `OverloadMath` rates a network at conduits×32 + breakers×64: 5,272 conduits + 20 breakers =
  169,984 W against a ~132.7 kW peak. It is **one ship-wide network**, not the plan's four buses (deviation).
- **B3 magazines:** a capital magazine holds 6 rounds, reloads in 160 ticks; a tube cools 100 ticks. Association
  (ADR-0049) is nearest live tube and sticky, and stream discovery is not ordered tube-before-magazine, so the stream
  lays no magazines and one commit loads all 48 after every tube is discovered. **Open conflict:**
  `LauncherSystem.magazineFeeding` uses the *first* magazine feeding a tube and faults `MAGAZINE_EMPTY` when it is
  empty instead of falling through, so a tube's second magazine is reached only once the first is destroyed. All 288
  rounds are stored; sustained access needs an engine change (prefer a loaded magazine), not made here.
- **B4 shields:** `ShieldFieldGeometry.fittedTo` fits centre (0,20,0), half-extents (41.5,21.5,96.5); the plan's
  side/dorsal/ventral emitter cells misclassified (e.g. (35,6,-84) read AFT), so they were relocated.

## Deviations

Single power network; airlocks on deck 4 with no ground ramp; pod bays are placed but not registered with
`HangarService`; no command chair or canopy; 6 tractors (the tables list 6, an earlier draft said 7).

## Transporter room (ADR-0157)

The D4 transporter room (`TRANSPORTER_ROOM`, `x = -5..5, y = 15..18, z = -30..-20`) carries her transporter: four pads
in the floor at `(3|5, 14, -28|-26)`, an emitter four cells over each at `y = 18`, the Transporter Operations console at
`(4, 15, -21)` facing aft with its operator at `(4, 15, -20)`, a CAPITAL core at `(-5, 15, -28)` and two CAPITAL pattern
buffers at `(-5, 15, -26)` and `(-5, 15, -24)` against the starboard wall, and twelve accent light strips along the
walls. `transporterRoom()` now keeps only the through-corridor's lane (`x = -2..1, y = 15..17`) and both doorways
clear for people; `transporterFitOut()` places the transporter and then marks every air cell left in the room, and its
floor and deckhead lights, as walkway, so `BastionPower` routes the core's, buffers' and console's feeds under the floor
and never through the room. The holographic projector table of the plan (B13) arrives with the hologram in T6.
