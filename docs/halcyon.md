# The Halcyon-class runabout

The Halcyon is a single-seat craft: one pilot flies, fights and runs her from one Conn seat
([ADR-0130](decisions/0130-conn-role-and-seat-command-channel.md)), through the same station pipeline a full bridge
crew uses. She is generated in code (`HalcyonHull`) and built like every other scenario hull, through the Ship API.

The owner's current requirements are preserved in [the Direct Mouselook control contract](halcyon-control-contract.md).
That document governs the ongoing Mode #2 revision; verification status is tracked separately.

## Getting one

| Command | What it does |
|---|---|
| `/voidcraftdev ship spawn halcyon` | Builds a Halcyon on a pad beside you. Her port airlock cycles as you walk up to it. `ship despawn <n>` takes her away |
| `/voidcraftdev scenario halcyon-flight` | Six identical Halcyons with six independent chair control styles; no scripted attacker. Use `scenario halcyon-flight board 1` through `6`, then right-click the chair. See [the comparison controls](halcyon-flight-comparison.md) |
| `/voidcraftdev scenario solo` | Builds a Halcyon with the sandbox's shielded target drone 72 m off her bow. The drone is crewed by one scripted gunner. It holds fire until somebody holds her Conn, then designates and fires every 8 s. VICTORY when the drone's combat status (ADR-0121) leaves the fight. DEFEAT when hers does for 60 s, or she is destroyed. UNDECIDED after 15 minutes |

Board her through the port airlock (the hatch is on her `+x` side, amidships), walk forward to the cockpit, and
right-click the Conn seat. See [`command-experience.md`](command-experience.md) for the seat's keys and what its
holograms show.

Install a mod build containing ADR-0140 on both client and server to use fighter flight. The new input
profile also works at an existing saved Conn chair, but updating the jar does not replace placed engines.
Spawn a fresh Halcyon for the complete thruster refit, or refit the saved craft by hand. These developer
spawn commands require `-Dvoidcraft.devCommands=true` and operator permission level 4.

## Her plan

Coordinates are relative to the plate centre: `+z` is the bow, `+x` port (ADR-0062), `y = 0` the belly. She is 691
blocks: x −7 to 7, y 0 to 4, z −10 to 12.

She is sculpted, not a box. Her roof, stern, belly and nacelle edges are bevelled with `voidcraft:hull_slope` and
`voidcraft:hull_slope_inverted`, 45 degree wedges of plating. Her cockpit is glazed in `voidcraft:canopy_glass`, a clear
pane that seals like any hull cell, with `voidcraft:canopy_slope` raking the windshield's top edge and the canopy's
shoulders. Her chin ends in a faired lip ahead of the magazines, between the launcher's and phasers' muzzles.
Coaming lights glow either side of the dash, running lights line her flanks, and each main engine has a glow under
it. Every bevel or pane replaces one block, so her mass and seal stand as they were. `scripts/render-hull-shapes.py`
writes their models (true slopes, as `voidcraft_mesh_v1` meshes) and the glass texture.

| Zone | Where | What |
|---|---|---|
| Cockpit | z 6–10 | The Conn seat (0, 2, 7) facing the bow, raised a cell on a plinth so the seated eye stands about 1.3 m over the dash; the plinth runs one cell forward as a step (0, 1, 8), so the cell a pilot stands up into has a floor under it. A clear canopy from the dash up: the windshield, both sides from the deck, and the roof, raked at the front and bevelled at the shoulders. The dash rises to a plated coaming (y = 1) in one slope across the cockpit, which hides the deck's machinery from the seat; above it nothing opaque stands between the seated eye and space |
| Cabin | z −3 to 5 | The port airlock: one cell at (3, 1, −1) between an inner hatch (x = 2) and an outer one (x = 4), its controller in the deck under the lock. Light life support and the gravity generator |
| Engineering | z −9 to −5 | Behind a bulkhead with a doorway: four light reactor cores, light storage and the ship computer's core (1, 0, −8) in the deck |
| Chin | z = 11–12 | At deck level, below the pilot's sightline: two light phaser arrays either side of a light torpedo launcher and its two magazines, all facing the bow, with a sloped lip ahead of each magazine (z = 12). Over them two sensor blisters, the search and survey arrays, either side of a sloped ridge and between sloped shoulders that run down to the bow |
| Nacelles | x = ±5, z −10 to −2 | Structure with bevelled tops and a light strip down each flank. Four of her ten lift engines and the aft strafing thrusters are on them. They are hull, not a warp drive: Voidcraft has none, and she claims none |
| Wings | x = ±6 to ±7, z −8 to −2 | One cell thick off each nacelle, a bevelled tip and leading edge, clear of the airlock's outer door |

### Systems

Her systems are light class (ADR-0070), except her 22 standard directional engines (ADR-0140).

- **Power:** 4 reactor cores and 1 storage block.
- **Weapons:**
  - 2 phaser arrays;
  - 1 launcher with 2 magazines;
  - 1 point-defence mount, aft on the roof.
- **Sensors:** a search array and a survey array in blisters on the chin, either side of its ridge, both looking
  forward. A light search array resolves no more than a bearing and a range band, so the survey array is what
  classifies the contact she is pointed at, and a lock needs a classified contact (`SoloScenarioIntegrationTest`
  locks the drone from the Conn).
- **Shields:** 6 emitters, one serving each face. A face is decided by where its emitter stands against the
  field box fitted to her extent (ADR-0048), not by a facing. Her wings widen that box to 9 m either side, so on
  2026-10-16 the flank pair, which stood in the belly 4 m out, read as ventral: live, port and starboard showed no
  emitter and she raised SHIELD FAULT x2. They now stand in the cabin walls at the box's mid-height
  (`(±4, 2, 4)`), and `HalcyonHullTest` and `SoloScenarioIntegrationTest` check every face has its one emitter.
- **Propulsion:** 22 standard fixed directional engines. Two lift-family engines astern
  provide forward drive (5 MN total); ten underneath provide lift; four strafe (5 MN each way),
  two reverse at the bow, and four push down from the roof. Every engine exhausts into open space and uses its
  real position and moment arm. The lift family permits mixed demands without the main engine's 15-degree
  admission cone excluding forward drive during a diagonal strafe. These engines do not gimbal.
  Fore and aft roof engines at `(±3, 4, 5)` and `(±3, 4, −6)` supply pitch couples. Forward lateral
  engines at `(±4, 1, 9)` extend the yaw arms; the aft pair remains at `(±5, 1, −9)`.
  Five starboard belly plating wedges balance the port airlock's mass, bringing the hull to 691 cells.
  Engine ratings remain the existing 2.5 MN each; power comes through connected real conduit.
  New spawns receive this fit; existing saved
  ships retain their placed blocks and can be refitted by hand.
- **Life support and the airlock:**
  - life support;
  - the gravity generator;
  - the airlock controller with its four door cells.
- **The ship computer** ([ADR-0136](decisions/0136-lumen-ship-computer.md), [`lumen.md`](lumen.md)): one
  `voidcraft:computer_core` set into engineering's deck beside the spine, like her reactors and battery. It took a
  belly cell the conduit router had run through (the run now goes round it). She carries **no Computer Station**,
  on purpose. Her one seat is the Conn, whose role holds every domain
  (ADR-0130), so a pilot talking to Lumen from the Conn already has everything a Computer Station would add and more;
  and the station's yielding console claims (ADR-0137) have nothing to claim on a craft whose only console is the
  Conn. Without a station her computer has no seat of its own (ADR-0141), and acts through the Conn seat its pilot sits in. A player who wants one can place a `voidcraft:computer_station` in her cabin.

Every load touches conduit that her reactors feed. The hull routes a spine down her belly and the shortest run of
conduit through plating to each load, and `HalcyonHullTest` checks every one.

### Power

Her four light cores (384 W each, 1,536 W) carry her whole fit at once, point defence's 400 W included. They run
with no cap. The cap the sandbox puts on Endeavour and Strake cores is for #241, the standard core's overheat. These
are light cores, and the in-process tests assert they stay RUNNING.

Measured in process (`SoloScenarioIntegrationTest` and a debug dump):

| Load | Demand |
|---|---|
| Point defence | 400 W |
| Survey array | 180 W |
| Launcher | 120 W |
| Each phaser array (while charging) | 96 W |
| Search array | 60 W |
| Gravity generator | 10 W |
| Computer core | 8 W (its rating; `ComputerCorePowerIntegrationTest` holds the allocator to it, and `SoloScenarioIntegrationTest` that hers is served) |
| Each standard directional engine (22) | 8 W (176 W total) |
| Each emitter (while charging) | 2 W |

With one core, point defence, the sensors, the phasers and the emitters were shed by priority. With four, the 1,158 W peak fit leaves 378 W of generation headroom. The fourth core replaces a
belly plating cell at `(1, 0, −5)`; it adds no hull cells or mass. The peak includes both 96 W phaser
chargers and all six 2 W shield chargers alongside the 954 W steady load.

### Flight

The Conn chair defaults to Direct Mouselook: mouse yaw/pitch, held WASD translation, Space/C vertical
strafe, Q/E roll, X inertial dampeners and held Ctrl braking. Hold Backslash to exit; Shift is reserved
for a future boost option, which is not implemented. F10 switches to the existing capital profile. V selects the chase view;
F4 selects an exterior FPV view with the holograms retained. In FLIGHT, F12 cycles the chair's exterior
camera hologram through chase, bow, port, starboard and overhead. Alt temporarily looks around.
All fighter bindings appear in Minecraft Controls. See
[`command-experience.md`](command-experience.md) for sensitivity, assists and lifecycle behavior.

Angular stabilization stops rotation without leveling the ship. Velocity damping uses counterthrust;
turn it off with X to coast, and hold Ctrl to brake. Acceleration and stopping remain bounded by available
thrust, power, damage and inertia. The lift-family engines retain the existing engine-pip floor for weight
support, including those mounted horizontally. The throttle still scales pilot demand through #283.
Stabilized fighter input requests up to 90°/s, with angular acceleration capped at 2 rad/s² before
physical allocation. Capital gains remain unchanged. This is a target, not a guaranteed turn rate
with missing engines, simultaneous demands or insufficient power. Neutral does not auto-level.

Every Helm manoeuvre from the Conn seat carries her whole weight under gravity: `SoloScenarioIntegrationTest`
asserts it for all eleven console manoeuvres. With six lift engines she managed 81% of her weight, which is why she
has ten. Her handling targets (0 to 100 m/s in 6 s or less, 90° of yaw in 3 s or less) have not been measured on a
live server yet.

Measured in process on the 691 tonne block-built fit, using real discovered actuators, the production allocator,
block-derived inertia and three physics steps per tick (`SoloScenarioIntegrationTest`):

| Demand | Achieved |
|---|---|
| Forward / reverse, 20 m/s² requested | About 7.24 m/s² each |
| Port / starboard, 20 m/s² requested | About 7.24 m/s² each |
| Up / down, 20 m/s² requested | 20.00 / 14.47 m/s² |
| Pitch / yaw / roll, each sign, 2 rad/s² requested | About 2.00 / 1.60 / 2.00 rad/s² |
| Translation during the signed rotation fixtures | Less than 0.15 m/s² |
| Reversers at half integrity | Half reverse force |
| Reactors and storage destroyed | Zero force; no feasible powered actuator |

Pure translation stays below 0.03 rad/s² of parasitic angular acceleration in these fixtures;
the allocator is approximate, and stabilization must counter that residual. The legacy Down preset
reaches its −10 m/s hover descent target while remaining within one degree of level. These results
are fake-adapter physical integration evidence; they do not establish live VS handling targets.

The real client/server harness is
[`verification/halcyon-fighter-flight/README.md`](../verification/halcyon-fighter-flight/README.md).
Automatic gimbal allocation remains in #439–#441 with their existing prerequisites.

## What she is not

- **Not in Fleet Battle.** A solo craft in a match needs the ADR-0120 amendment (Proposed, not Accepted). Its
  recommendation is a separate Solo Skirmish mode, gated on measurement.
- **Not dockable.** She is longer than the Tender's 7 × 4 × 9 bay.
- **Not repairable from the seat.** The pilot stands up and uses the Conduit Splicer, as any crew does.
- **Not a fixed model.** Her machinery uses today's interim models. #445's future-ship kit may re-skin her.

## As a fighter

`/voidcraftdev scenario halcyon-fighter` flies her by a separate fighter model, with boost, three styles and drones to
fight: [the Halcyon as a fighter](halcyon-fighter.md). Every other Halcyon is unchanged.

## Second flight comparison

The original `halcyon-flight` remains available. `/voidcraftdev scenario halcyon-flight-2` adds six
more equal Halcyons: Spring Stick, Mouse Yoke, Banked Turns, Mouse Strafe, Flick Steps and Course Cast.
Use `/voidcraftdev scenario halcyon-flight-2 board 1` through `board 6`, then right-click the chair.
Hold Backslash to stand before switching; `... halcyon-flight-2 stop` cleans up the set. The scenario
manager runs one comparison at a time. [Exact behaviors and research](halcyon-flight-comparison-2.md).
These are experiments for the owner's playtest, not a replacement for normal Method #2.
