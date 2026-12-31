# The USS Cosco

The USS Cosco (NCC-1797, [Issue #279](https://github.com/CrazyMan28/voidcraft-prime/issues/279)) is
the capital flagship: an original ship in the Enterprise's idiom — a saucer, a neck, a secondary hull
and two nacelles on pylons — at about a million blocks. The owner's brief was "absurdly large" and "do
not downscale because it is difficult"; her size is the measured result of
[ADR-0069](decisions/0069-streamed-capital-hulls-and-the-cosco-size.md) D6, not a guess.

Her smaller sister, the [USS Tempest](uss-tempest.md) (NCC-1803, 243,709 blocks, Issue #337), is the same
generator at length 256 and is offered beside her in the ship picker; `docs/uss-tempest.md` sets the two side
by side, including what each costs to run.

She is generated, not saved: `dev.voidcraft.bootstrap.scenario.cosco.CoscoHull` is a `HullSource` that
paints any 16-cube section of her on demand from a plan (`CoscoLayout`) of a few numbers per feature,
then lays the systems pass (`CoscoSystems`) over it. The same section always yields the same blocks.

## Her numbers

Everything here is counted from the generator's own output at `CoscoSpec.LENGTH = 520`; the tests
named at the end hold her to it.

| | |
|---|---|
| Size | **266 × 156 × 523** blocks (hull-relative x −133..132, y 1..156, z −172..350; her bow is +z) |
| Blocks | **1,180,244**, in 1,334 occupied sections (1,180,242 before the Lumen computer fit-out added her two computer cores) |
| Mass | 1.195 × 10⁹ kg, weighed as Valkyrien Skies 2.4.11 weighs each block (1,000 kg a Voidcraft block) |
| Centre of mass | (−0.1, 101.4, 120.8), hull-relative: under the saucer, far forward of and above the keel |
| Plan | 29 decks, 2,310 rooms, 30 pressure zones, 11 stairwells, 8 airlocks, 15 turbolift banks |
| Components | **41,293** discovered from her blocks, 35,795 of them conduit and 144 cross-ties (`CapitalHullCountsTest`) |
| Planning time | about 15–18 s on the development host (4 CPUs), off the server thread (see below) |

## Decks

Deck 1 is the top of the saucer; deck 29 is the keel. Decks are five blocks apart (four of air over a
floor).

| Deck | Floor y | Hull parts | What is there |
|---:|---:|---|---|
| 1 | 142 | bridge module, nacelles | **Main bridge** (all eight consoles, main viewscreen), captain's ready room, observation and conference room; nacelle engine rooms and their life support |
| 2–3 | 137, 132 | saucer, nacelles | science labs, offices, briefing rooms, officers' and captain's quarters; saucer life-support and environmental rooms; nacelle warp-coil rooms and the nacelle airlocks (deck 3) |
| 4–5 | 127, 122 | saucer, nacelles | crew quarters, gymnasiums, stores, damage-control workshops and spare-parts stores; impulse engineering (deck 4); sickbay, mess hall, transporter rooms, escape pods (deck 5) |
| 6 | 117 | saucer | saucer reactor plants, shield generator rooms, forward torpedo rooms, stellar cartography, arboretums, observation lounges; the **four rim airlocks** (bow, port, starboard, aft) |
| 7 | 112 | saucer | the Computer Core room and the ship computer's two cores (ADR-0136), offices, labs, quarters |
| 8 | 107 | saucer, neck | the saucer's lowest deck, where the neck meets it |
| 9–16 | 102–67 | neck | turbolift banks, stairs, conduit cross-ties, quarters, lounges and briefing rooms |
| 17 | 62 | secondary hull, neck | secondary-hull frame life support, workshops |
| 18 | 57 | secondary hull | **Battle bridge** (all eight consoles), aft torpedo room |
| 19–20 | 52, 47 | secondary hull | quarters, labs, stores, workshops |
| 21 | 42 | secondary hull | **main shuttle bay** (great door aft), quarters |
| 22 | 37 | secondary hull | quarters, stores |
| 23 | 32 | secondary hull | reactor plant, deflector control, shield generator room, escape pods; the **two secondary-hull airlocks** |
| 24 | 27 | secondary hull | **main engineering**: the reactor plant and the warp core |
| 25–28 | 22–7 | secondary hull | quarters, stores, cargo holds |
| 29 | 2 | secondary hull | keel lift-engine rooms |

Stairwells join every deck, so she is walkable without turbolifts (`CoscoWalkabilityTest`); 208
turbolift pads in 15 banks ride between them.

## Her systems

The systems pass puts a real system block in every cell the plan reserved and grows two power grids,
bus A and bus B, through her structure to every one of them.

- **Power.** 80 capital reactor cores (4,096 W each, 327,680 W in all), in six plants and the warp
  core. Reactor Plants 2 and 3 in the saucer have eight cores each. Plants 4 and 5, port and starboard,
  have four each. Plants 6 and 7 in the nacelles have eight each, a bank at each end. The warp core has
  forty, four levels of ten round a lit column in main engineering, split by a seam. Every plant has a
  bank on each bus.
  - **Two buses.** Her conduit grows outward from the plants a batch of terminals at a time, along her
    walls, decks and ribs (never her outer skin). It forms two grids that never touch. Her life
    support, engines, shield emitters, sensors and mounts are split between them, each thing touching
    its own bus only. A door leaf is fed by whichever bus reaches it.
  - **Cross-ties.** In every pressure zone a `voidcraft:power_breaker` stands between the buses: 144
    in all. Discovery places them closed, and her engineer opens every one once she is fitted, so in
    service the buses run apart. Closing a tie carries one bus's loads on the other's plants.
  - **No single point of failure.** The plan takes each pressure zone and each plant out of her in
    turn, with every surviving tie closed. For every critical load left on a dead piece of grid it
    lays one more run of that load's own bus round the loss. Only two of her 718 lift engines cannot
    be kept fed this way, each through one neighbouring zone's loss, and the plan names them
    (`CoscoSinglePointOfFailureTest`, below).
  - Capital cores are coolable flat out (ADR-0070), so nothing caps them.
- **Propulsion.** 718 capital lift engines in a grid under her decks (#268 weight support), 309 capital
  main-class engines — main, retro, lateral and dorsal, with main engines on her transom and both
  nacelles' tails and retro engines round the saucer's forward shoulders so that no one zone holds half
  her thrust along any axis — and 373 capital manoeuvring thrusters at her bow shoulders and nacelle
  tails for yaw.
- **Weapons.** 95 capital phaser arrays (ADR-0071: 60° of arc each, aimed by the server at the seat's
  designation) on the saucer's dorsal and ventral rings and rim, the secondary hull's spine and flanks,
  the nacelles, and — for her arcs astern — the nacelles' tails and the transom's shoulders; a capital
  spinal mount on the plated bow under the deflector dish, looking straight ahead; four capital beam
  mounts, two at the saucer's bow and two on the transom; fourteen capital torpedo tubes (four ahead,
  two astern, two on each flank, two above and two below, ADR-0090 D8), each with its own two capital
  magazines; 105 point-defense mounts, 13 of them capital. Every bearing more than 10° off
  her keel can be fired along by at least three mounts clear of her own hull (`CoscoLineOfFireTest`;
  the median bearing has fourteen).
- **Tractor beams.** Four `voidcraft:tractor_emitter`s, two at the saucer's bow and two either side of
  the shuttle bay door, looking astern (ADR-0072). They are the **standard** class for now: the
  capital emitter is Issue #289's, and `CoscoBlocks.Block.TRACTOR_EMITTER` is the one line to switch
  when it lands.
- **Shields.** 42 capital emitters, at least four on every face of her field, across at least three
  pressure zones each.
- **Sensors.** Three capital search arrays and three capital survey arrays, the deflector's below its
  dish.
- **Life.** 60 capital life-support units across her 30 zones, and 60 capital artificial-gravity
  generators (ADR-0079; the capital class reaches twice as far for four times the watts).
- **The ship computer** ([ADR-0136](decisions/0136-lumen-ship-computer.md), [`lumen.md`](lumen.md)). Two
  `voidcraft:computer_core` racks (8 W each; the core is built in the standard class only) stand on the floor of
  the saucer's three-deck Computer Core room, deck 7, clear of its columns and facing its door: the first on bus A,
  the second on bus B, six cells apart, so either bus keeps the computer running without the other
  (`LayoutFit.planComputerCores`). They are planned after every other reservation, so the order her buses grow in
  is what it was before them. A hull too short to hold that room (the 200- and 230-long test hulls) carries no core,
  and its plan names the omission.
- **Bridges.** Two, each with all eight consoles — Helm, Tactical, Captain, Science, Damage Control,
  Engineering, the viewscreen console and the Computer Station (ADR-0136 D3, opposite Damage Control, added by the
  Lumen computer fit-out) — and a main viewscreen; seven hull cameras. With two Helm and two
  Tactical consoles, she is the ship the console rules for ENGAGE ALL and a kept course are written for
  ([ADR-0100](decisions/0100-engage-all-and-kept-courses-hold-the-ships-role.md)): the automation holds her Helm and
  Tactical *roles*, so either bridge's console watches it, takes it back and presses DISENGAGE, and the Helm's one
  flight token goes to whichever Helm console a pilot takes.
- **Doors.** 3,069 doors: 3,037 blast doors — 2,749 wherever a corridor crosses a pressure-zone
  bulkhead, and the leaves of the shuttle bay's and hangars' great doors — and the 32 pressure doors of
  her eight airlocks. A blast door is placed only where the corridor carries on through it inside the
  same zone: where a corridor runs into her curving skin, the bulkhead stays solid.

## Flying her

Computed by the game's own `ControlAllocator` at its production sweep cap, over the actuators the
production rules author from her blocks, with her Valkyrien Skies mass, centre of mass and moment of
inertia (`CoscoPropulsionTest`):

| Axis | Delivered, with her weight held up |
|---|---|
| Lift, balanced over her centre of mass | 2.2 g |
| Fore / aft | 4.3 / 2.9 m/s² |
| Port / starboard | about 1.5 m/s² |
| Down, on thrust alone | 0.85 m/s² |
| Pitch / yaw / roll | 0.069 / 0.0065 / 0.135 rad/s² |

Yaw is her weakest axis by an order of magnitude: a ship 523 m long and 266 m wide turns slowly.
`CoscoTickCostTest` flies the built ship in-process through the production Helm, allocator and power
solve. It lifts her, stops her and holds Yaw Left for 200 ticks. The allocator saturates at
1.55 × 10¹¹ N·m against her 2.32 × 10¹³ kg·m² about the vertical axis: 0.0067 rad/s², as in the
table.

**She coasts.** A capital hull flies without Valkyrien Skies' drag (ADR-0082), so nothing slows her but
her own thrusters. ALL STOP centres the stick and keeps her weight carried, but it does not brake her.
Emergency Stop does: it arms damping, or station-keeping when hover was armed. So does the autopilot.

## Commanding her: `scenario sandbox ship cosco`

`/voidcraftdev scenario sandbox ship cosco` builds her beside you, crewless, with a target drone off
her bow ([`quick-combat-scenarios.md`](quick-combat-scenarios.md), "Sandbox — the USS Cosco"). The
picker offers her **first, as the default**, with the Endeavour second: `SandboxCoscoIntegrationTest`
builds, fits and boards her end to end in-process, which was the condition for making her the default.
The server console's bare `scenario sandbox` gets her too. She takes minutes to build on a live server
and needs a server with room for her (below); `scenario sandbox ship endeavour` is the ship that starts
in seconds.

What the run does, in order:

1. **Plans her off the server thread.** The first step starts `new CoscoHull(520)` on a daemon thread
   (`voidcraft-cosco-plan`) while the survey looks for room; the server thread only polls the future.
   The plan is a pure function of her length, touches no world state and is immutable once made; it
   reaches the server thread through the future's completion, and every block is then committed on
   the server thread. It is kept, so a second run on the same server starts streaming at once; a
   failed plan is forgotten and made again. The wait is watched in wall-clock time (ten minutes),
   because the planner does not run on the server's clock.
2. **Finds room**: an arena of 311 × 686 blocks and 175 high (her silhouette with a 24-block margin, and
   the drone's line off her bow).
3. **Lays a keel pad and raises drydock pylons**: packed-ice columns under her saucer and keel
   (`CoscoHull.supportColumns`), because her centre of mass is far forward of her keel. In
   `voidcraft:space`, where she has no weight, no pylons are raised: a warp's turn swings her in place
   there, and two of them stand 108 blocks tall under her saucer (`CoscoSandbox.raisesPylons`).
4. **Streams her in** through `ScenarioBuild.streamedShip`: her whole shipyard footprint is
   force-loaded in slices, and her 1,334 sections are committed keel-up as plans of up to 4,096
   blocks, at most 16,384 blocks and 15 ms a tick (`-Dvoidcraft.scenario.buildMutationsPerTick`,
   `scenario.buildMillisPerTick`; at least one plan a tick). Her air is held
   back until she has arrived (ADR-0034 D6's Issue #279 amendment), so however far behind the stream
   the server runs, every room she has is given air at once rather than only the rooms enclosed when her
   compartment topology first came clean.
5. **Waits for discovery** to author every one of her 41,293 components and to bind a console of every
   role, the Computer Station's included.
6. **Waits for the atmosphere mirror** to classify her and for her compartment and power topologies to
   publish.
7. **Puts her interior doors on automatic.** Eight damage controllers sit at her Damage Control console
   and, through its own door key (the command `/voidcraftdev door` sends), put every interior blast door
   on its automatic policy; then they stand down. An automatic door rests shut, opens for whoever walks
   up to it and shuts behind them, and shuts itself on a pressure hazard (ADR-0049 D8, "Doors" below).
   Her airlocks' pressure doors and her great hangar doors stay shut on their manual policy. They press
   only while her compartment topology is current and her atmosphere solved, and a refusal (Automatic
   against a topology still publishing) is "not yet" while the topology is republishing or her gas is
   still moving; they report the doors left on manual after 30 s with nothing moving, or after five
   minutes in all. The beat says how many ticks they spent waiting for her compartments.
8. **Runs her buses apart.** Her engineer sits at her Engineering console and, through its breaker key
   (the throw `/voidcraftdev power breaker` makes), opens every cross-tie. He then stands down, and the
   step waits for her split power topology to publish and for no engine of hers to be starved. Its
   beat says how long that took: a plant that idled on the shared grid ramps its reactors up to its
   own bus's load.
9. **Places the drone** 90 m ahead of her foremost bow beam mount, level with it, on a floating pad.
10. **Grants you, and only you, damage claims** on her and the drone for this run.
11. **Finds her eight airlock controllers** and briefs you: every airlock's boarding pad, both bridges,
    the turbolifts, and the command that makes the drone shoot back.

In-process (`SandboxCoscoIntegrationTest`, the fake Ship API adapter, one JVM with a 4 GB heap on the
4-CPU development host) the whole run reaches RUNNING after **1,702 ticks, 81–93 s of wall time** over
the runs made before her two buses: streaming 22 s (344 plans over 64 ticks; commit p50 2.6 ms, p95
9.6 ms, max 35 ms a plan), discovery 37 s, the mirror and both topologies 30 s (compartments 7,327
regions of tier S's 8,192; power graph 49,508 of tier L's 65,536), and the doors 4 s — all 2,749
opened and put on automatic in 5,562 presses. With the buses (on a VM with other builds running), it
took 2,257 ticks and 138.5 s. Her power graph is 71,912 now, past tier L, so it is scheduled at the
next tier's 262,144. Her engineer's 143 ties took 1,567 throws: a throw is retried every 40 ticks until
the tie reads open. Her power settled 5 ticks after the last one. Her plan took 11–20 s of one core.
These are in-process times: they say nothing about a live server's tick, which is what ADR-0069 D6
still has to measure.

**Her tick, in-process.** `CoscoTickCostTest` (capital) builds her to RUNNING and warms up for 200 idle
ticks. It then times every stage of the harness's `VoidcraftBootstrap`-ordered tick for 400 idle ticks,
with a stack sampler running, and writes `build/reports/cosco/tick-cost.csv`. Measured on the 4-CPU VM
with other builds running:

| | Whole Voidcraft tick, idle | P5 power solve | P5 reactor thermal |
|---|---|---|---|
| c64e33f (before) | p50 27.8 ms, p95 71.7 ms | 15.3 ms p50 | 15.9 ms p50 |
| bf6ff21 | p50 6.5 ms, p95 14.2 ms | 2.6 ms p50 | 0.17 ms p50 |

Flying (a held yaw), the whole tick is 8.7 ms p50 and 13.4 ms p95. The power solve reads an index built
once per published topology (`PowerAllocator.Index`). Reactor thermal reads the same index instead of
walking her grid three times a tick. Weapons and point defense no longer rewrite every mount every
tick. And the transient loads — shields, weapons, doors, pumps — are found from the tick's own
reservations rather than by walking all 2,749 doors.

Then she is yours until `/voidcraftdev scenario stop`, which removes both ships, the pads, the pylons,
the force-loads and the claims. The keeper minds all eight airlocks: walk onto any boarding pad and
that lock cycles you in; step into the lock and it cycles you through.

### Doors

Every interior door on her rests shut on its automatic policy ([ADR-0049 D8](decisions/0049-pressure-interlock-airlock-cycle-and-exterior-access.md#decision-d8--doors-for-people-issue-279-amendment-2026-09-29)).
Walk to within 2 m of one and its whole doorway opens. It shuts a second after you have gone more than
2.5 m from it. It will not open onto a room that has lost its air, and your action bar tells you why:
`Door sealed: vacuum beyond (0 kPa)`. Keep standing there and it opens as soon as the room beyond is
repressurised. Right-click a door to hold it open, and again to hold it shut. Sneak and right-click
with an empty hand to put it back on automatic. A door that opens onto space refuses a hand
(`That door opens the hull: cycle an airlock`); that is the airlocks' work. All of it goes through the
same door intake as Damage Control's key, so the interlock, the motor's watts and a closing leaf with
somebody in it decide exactly as they do for a console. The same holds on every ship: an automatic
door anywhere opens for the people who walk up to it.

### Running her live

Her real-client runs are recorded in [`verification/uss-cosco/`](../verification/uss-cosco/README.md) (the last,
on 2026-09-29, passed 38 of 47 checks). These are the commands to run her by hand. The server
needs heap for a million-block ship (ADR-0069 measured 2.6 GB for the 1M probe; give it 6 GB), and
Valkyrien Skies' `shipLoadDistance` (128 m by default) is shorter than she is — raise it in the server's
Valkyrien Skies config, as `scripts/combat-scenario-smoke.sh` does, or her far end unloads. The mod
never edits Valkyrien Skies' configuration. It does ticket every chunk Valkyrien Skies' physics counts
for her: each of her shipyard chunks, and the world chunks under her and those she will cross in the
next three seconds, whether she is moving or at rest. Without them she froze 1.1 km out, still under
thrust, when the players were farther from her centre of mass than that distance. With the world
chunks ticketed only while she moved, she froze again (live run 6) once she braked to rest outside the
arena. See both Issue #279 amendments to ADR-0030; `-Dvoidcraft.vs.worldResidency=false` turns the
world half off for a comparison.

```
# run/config/valkyrienskies/vs-core-server.toml: shipLoadDistance = 640.0, shipUnloadDistance = 720.0
./gradlew runServer -Dvoidcraft.devCommands=true -Dvoidcraft.runHeap=6G
# in game, as an operator (permission level 4), standing somewhere with open sky:
/voidcraftdev scenario sandbox ship cosco
/voidcraftdev scenario status                                    # the step, and what it waits on
/voidcraftdev inspect component <ship> voidcraft:atmosphere/door # every door, open or shut
/voidcraftdev inspect power <ship>                               # bus A, bus B, 144 open ties
/voidcraftdev inspect atmosphere <ship>                          # her rooms, zones and gas
/voidcraftdev inspect airlock <ship>                             # her eight locks
/voidcraftdev helm <ship> up                                     # lift, with the hover assist armed
/voidcraftdev inspect flight <ship>                              # the whole flight chain
/voidcraftdev helm <ship> stop
/voidcraftdev scenario stop
```

`verification/uss-cosco/capture.sh` is her real-client tour: it opens the picker with the bare
command, times her build to the briefing, photographs her outside and in, opens her Tactical console's
Banks page, flies her on every axis under a chase camera and stops the scenario, asserting each step
from the client's own log ([its README](../verification/uss-cosco/README.md)). It sets the load
distances above for the run and puts the config back. `scripts/cosco-scale-probe.sh` is the tick-time
and heap measurement for a hull of her silhouette on a dedicated server.

## What proves it

On every `./gradlew build` (the `cosco` package's static tests run the production discovery catalog,
registry, power network and allocation, magazine association and control allocator over her emitted
blocks):

| Test | What it holds her to |
|---|---|
| `CoscoHullDimensionsTest` | 900k–1.2M blocks, her extents, deck count, palette, and her shell: skin over capital armour everywhere, with a liner inside a belt |
| `CoscoSilhouetteTest` | her silhouette: saucer, neck, secondary hull, nacelles, pylons |
| `CoscoLetteringTest` | her name and registry on the hull |
| `CoscoZonesTest` | every pressure zone has life support standing in its air |
| `CoscoWalkabilityTest` | a player walks from every airlock to every room, console and lift pad without turbolifts |
| `CoscoSystemsReservationTest` | every reserved cell holds its system block, the computer cores' among them; two bridges of eight consoles; the warp core |
| `CoscoBlockEntityBudgetTest` | no vanilla block of hers ticks on either side or has a block-entity renderer, except the bridges' ready-room lecterns; her Voidcraft block entities within their caps; prints the total (9,439: 8,894 barrels, 208 lift pads, 176 viewscreen panels, 144 cross-ties, 16 consoles with the two Computer Stations, 1 lectern; her computer cores are plain blocks) |
| `CoscoComponentTypesTest` | what the sandbox waits for is exactly what production discovery authors from her |
| `CoscoPowerTest` | with her cross-ties closed as discovery places them, one network; every powered block and door leaf touches it; every load at once, nothing shed |
| `CoscoSinglePointOfFailureTest` | her buses apart: two networks with generation, no load touching both, each zone's life support, every shield face, her sensors and her thrust split across both, each bus carrying its own loads with nothing shed; then every pressure zone and every plant lost in turn, surviving ties closed: a whole bridge in a breathing zone, at least half her thrust along every axis, life support in every other zone, a sensor, an emitter on every face, and no critical load cut off but the two lift engines her plan names (`build/reports/cosco/spof.csv`) |
| `CoscoPropulsionTest` | the table under "Flying her" |
| `CoscoShieldsTest` | at least four capital emitters on every face, across at least three zones |
| `CoscoMagazineAssociationTest` | each tube fed by exactly its own two magazines, unambiguously |
| `CoscoLineOfFireTest` | every mount clear along its facing to full reach, and ≥ 2 clear mounts on every bearing but the keel's, by the production own-hull interlock (`build/reports/cosco/coverage.csv`) |
| `CoscoBuildScenarioTest` | a 200-long Cosco streamed, discovered and settled in-process |

In its own task, `./gradlew capitalScenarioTest` (4 GB heap, `@Tag("capital")`):
`SandboxCoscoIntegrationTest` runs `scenario sandbox ship cosco` end to end in-process, at her full
size. `SandboxCoscoSlowStreamTest` builds her one plan a tick, with the compartment worker 30 ticks
behind. Half way through, the server keeps ticking without the scenario until her half-built
topology is clean, and every interior door must still go on automatic and every room hold air. `CoscoTickCostTest`
is the tick measurement above. `CoscoSteadyStateTest` leaves her RUNNING for 2,000 idle ticks and then
walks a player to three airlocks' boarding pads and away. Her condition must not change once, and
POWER_SUPPLY_LOW must never toggle (ADR-0068 D8). While idle she must write no block state either: no
console light, breaker lever or door leaf changes (ADR-0068 D9).

## What she does not have yet

- **Two lift engines with one feed.** Each sits in a pocket of the saucer's underside skin that the
  other bus's trunk fences in, so its only run of its own bus crosses the neighbouring pressure zone.
  Losing that zone costs her that one engine. Her plan names both (`CoscoSystems#unrepaired`), and her
  thrust along every axis still holds at least half with either one gone.
- **Missile racks, EWAR, hangar tractor emitters and docking clamps**: none are placed, and her
  tractor emitters are the standard class until Issue #289's capital emitter lands. Her shuttle bay
  and hangars are rooms with great doors; they are not ADR-0076 hangar bays (`HangarSite`) with craft.
- **Stocked workshops.** Her damage-control workshops and spare-parts stores are rooms; nothing stocks
  them with the Issue #33 repair items.
- **A live run.** Everything above is measured in-process or statically; the binding check of
  ADR-0069 D6 — a live build, tour and flight of the fitted Cosco — has not been made.
