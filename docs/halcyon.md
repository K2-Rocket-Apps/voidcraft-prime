# The Halcyon-class runabout

The Halcyon is a single-seat craft: one pilot flies, fights and runs her from one Conn seat
([ADR-0126](decisions/0126-conn-role-and-seat-command-channel.md)), through the same station pipeline a full bridge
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

Coordinates are relative to the plate centre: `+z` is the bow, `+x` port (ADR-0062), `y = 0` the belly. She is 643
blocks: x −5 to 5, y 0 to 4, z −10 to 11.

| Zone | Where | What |
|---|---|---|
| Cockpit | z 6–10 | The Conn seat (0, 1, 7) facing the bow, with a clear deck in front of it to stand up into; a canopy of viewport glass ahead, overhead and either side |
| Cabin | z −3 to 5 | The port airlock: one cell at (3, 1, −1) between an inner hatch (x = 2) and an outer one (x = 4), its controller in the deck under the lock. Light life support and the gravity generator |
| Engineering | z −9 to −5 | Behind a bulkhead with a doorway: three light reactor cores and light storage in the deck |
| Chin | z = 11 | Two light phaser arrays either side of a light torpedo launcher and its two magazines, all facing the bow |
| Nacelles | x = ±5, z −10 to −2 | Structure. Four of her ten lift engines and the aft strafing thrusters are on them. They are hull, not a warp drive: Voidcraft has none, and she claims none |

### Systems

Everything is light class (ADR-0070).

- **Power:** 3 reactor cores and 1 storage block.
- **Weapons:**
  - 2 phaser arrays;
  - 1 launcher with 2 magazines;
  - 1 point-defence mount, aft on the roof.
- **Sensors:** 1 search array, looking forward from under the chin, and 1 survey array under the belly.
- **Shields:** 6 emitters, one toward each face.
- **Propulsion:**
  - 2 main engines astern;
  - 10 lift engines;
  - 8 manoeuvring thrusters: four strafing, two reversing at the bow, and two pushing her down from the roof.
- **Life support and the airlock:**
  - life support;
  - the gravity generator;
  - the airlock controller with its four door cells.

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
