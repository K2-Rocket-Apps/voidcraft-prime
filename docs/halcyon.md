# The Halcyon-class runabout

The Halcyon is a single-seat craft: one pilot flies, fights and runs her from one Conn seat
([ADR-0130](decisions/0130-conn-role-and-seat-command-channel.md)), through the same station pipeline a full bridge
crew uses. She is generated in code (`HalcyonHull`) and built like every other scenario hull, through the Ship API.

## Getting one

| Command | What it does |
|---|---|
| `/voidcraftdev ship spawn halcyon` | Builds a Halcyon on a pad beside you. Her port airlock cycles as you walk up to it. `ship despawn <n>` takes her away |
| `/voidcraftdev scenario solo` | Builds a Halcyon with the sandbox's shielded target drone 72 m off her bow. The drone is crewed by one scripted gunner. It holds fire until somebody holds her Conn, then designates and fires every 8 s. VICTORY when the drone's combat status (ADR-0121) leaves the fight. DEFEAT when hers does for 60 s, or she is destroyed. UNDECIDED after 15 minutes |

Board her through the port airlock (the hatch is on her `+x` side, amidships), walk forward to the cockpit, and
right-click the Conn seat. See [`command-experience.md`](command-experience.md) for the seat's keys and what its
holograms show.

## Her plan

Coordinates are relative to the plate centre: `+z` is the bow, `+x` port (ADR-0062), `y = 0` the belly. She is 686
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
| Engineering | z −9 to −5 | Behind a bulkhead with a doorway: three light reactor cores, light storage and the ship computer's core (1, 0, −8) in the deck |
| Chin | z = 11–12 | At deck level, below the pilot's sightline: two light phaser arrays either side of a light torpedo launcher and its two magazines, all facing the bow, with a sloped lip ahead of each magazine (z = 12). Over them two sensor blisters, the search and survey arrays, either side of a sloped ridge and between sloped shoulders that run down to the bow |
| Nacelles | x = ±5, z −10 to −2 | Structure with bevelled tops and a light strip down each flank. Four of her ten lift engines and the aft strafing thrusters are on them. They are hull, not a warp drive: Voidcraft has none, and she claims none |
| Wings | x = ±6 to ±7, z −8 to −2 | One cell thick off each nacelle, a bevelled tip and leading edge, clear of the airlock's outer door |

### Systems

Everything is light class (ADR-0070).

- **Power:** 3 reactor cores and 1 storage block.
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
- **Propulsion:**
  - 2 main engines astern;
  - 10 lift engines;
  - 10 manoeuvring thrusters: four strafing (the forward pair just aft of the canopy, so they block no glass), two
    reversing at the bow, and four pushing her down from the roof, two pairs either side of the dorsal emitter and
    centred on her centre of mass (`HalcyonHullTest`). The down pair was 6 m aft until a live run in
    `voidcraft:space`: there Down and the hover's hold asked it for far more than its 200 kN, and from aft that was a
    pitch couple only an aft lift engine, pushing up, could cancel, so she pitched to 40 degrees and kept climbing
    (`SoloScenarioIntegrationTest`'s weightless Down). On 2026-10-16 the owner found one pair (200 kN on her 686 t,
    0.29 m/s^2) too slow a descent, and a second pair a metre astern of the first doubled it: 400 kN, about
    0.58 m/s^2.
- **Life support and the airlock:**
  - life support;
  - the gravity generator;
  - the airlock controller with its four door cells.
- **The ship computer** ([ADR-0136](decisions/0136-lumen-ship-computer.md), [`lumen.md`](lumen.md)): one
  `voidcraft:computer_core` set into engineering's deck beside the spine, like her reactors and battery. It took a
  belly cell the conduit router had run through (the run now goes round it), so she is still 686 blocks of the same
  mass. She carries **no Computer Station**, on purpose. Her one seat is the Conn, whose role holds every domain
  (ADR-0130), so a pilot talking to Lumen from the Conn already has everything a Computer Station would add and more;
  the station's yielding console claims (ADR-0137) have nothing to claim on a craft whose only console is the Conn;
  and the shipboard link, a remote session at a Computer Station for somebody aboard who holds no seat, has nobody
  to serve on a single-seat craft. A player who wants one can place a `voidcraft:computer_station` in her cabin.

Every load touches conduit that her reactors feed. The hull routes a spine down her belly and the shortest run of
conduit through plating to each load, and `HalcyonHullTest` checks every one.

### Power

Her three light cores (384 W each, 1,152 W) carry her whole fit at once, point defence's 400 W included. They run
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
| Each engine or thruster | 4 W |
| Each emitter (while charging) | 2 W |

With one core, point defence, the sensors, the phasers and the emitters were shed by priority. With three, nothing
is shed.

### Flight

Every Helm manoeuvre from the Conn seat carries her whole weight under gravity: `SoloScenarioIntegrationTest`
asserts it for all eleven console manoeuvres. With six lift engines she managed 81% of her weight, which is why she
has ten. Her handling targets (0 to 100 m/s in 6 s or less, 90° of yaw in 3 s or less) have not been measured on a
live server yet.

## What she is not

- **Not in Fleet Battle.** A solo craft in a match needs the ADR-0120 amendment (Proposed, not Accepted). Its
  recommendation is a separate Solo Skirmish mode, gated on measurement.
- **Not dockable.** She is longer than the Tender's 7 × 4 × 9 bay.
- **Not repairable from the seat.** The pilot stands up and uses the Conduit Splicer, as any crew does.
- **Not a fixed model.** Her machinery uses today's interim models. #445's future-ship kit may re-skin her.
