# The USS Tempest

The USS Tempest (NCC-1803, [Issue #337](https://github.com/CrazyMan28/voidcraft-prime/issues/337), under
[#269](https://github.com/CrazyMan28/voidcraft-prime/issues/269)) is the [USS Cosco](uss-cosco.md)'s smaller
sister: the same saucer, neck, secondary hull and two nacelles on pylons, the same capital-class systems and
weapon types, at about a fifth of the blocks. The Cosco takes about three minutes and 6 GB of heap to set up
(ADR-0069, ADR-0097); the public-alpha roadmap (#311, #335) recommends keeping her off a first public server.
The Tempest is the capital ship that fits there.

She is the same generator at another length. `HullProfile.TEMPEST` is `CoscoHull` drawn at length 256 with a
few human-scale floors ([ADR-0102](decisions/0102-capital-hull-profiles-and-the-uss-tempest.md)); nothing in
her plan is a second code path except what a smaller hull needs, and every such branch is gated so that
`CoscoOutputPinTest` can prove the Cosco's blocks did not move.

## Her numbers

Counted from the generator's own output and the production discovery catalog, and held by
`CapitalHullCountsTest` (size, blocks, sections, the plan's counts and every component type, for both hulls) and
`CoscoOutputPinTest` (every block's content digest: the Cosco's at length 200 and 520, the Tempest's at 256). The
Cosco's numbers are beside them.

| | USS Tempest | USS Cosco |
|---|---|---|
| Length chosen (`HullProfile`) | **256** | 520 |
| Size | **134 × 85 × 259** blocks (x −67..66, y 1..85, z −84..174; bow is +z) | 266 × 156 × 523 |
| Blocks | **242,485**, in 304 sections | 1,180,242, in 1,334 sections |
| Voxel bound (the extent Valkyrien Skies keeps) | 2,950,010 cells | 21,702,408 cells |
| Mass, as Valkyrien Skies weighs her | 2.49 × 10⁸ kg | 1.195 × 10⁹ kg |
| Plan | 15 decks, 401 rooms, 21 pressure zones, 9 stairwells, 8 airlocks, 13 lift banks | 29 decks, 2,310 rooms, 30 zones, 11 stairwells, 8 airlocks, 15 banks |
| Components discovered from her blocks | **16,260** | 41,250 |
| Planning time (off the server thread, dedicated server) | 4.1–4.2 s (6.8 s once, with `ship spawn`) | 18.3–20.5 s |

She sits inside the owner's 200,000–250,000 window with a 3% margin to the top. The length was chosen from
generated counts, not predicted: 254 and 252 gave about 240,000 blocks with more omissions, and 258 gave
248,000 (ADR-0102 D5).

## Decks

Deck 1 is the top of the bridge module; deck 15 is the keel. Decks are five blocks apart.

| Deck | Floor y | Hull parts | What is there |
|---:|---:|---|---|
| 1 | 72 | bridge module | **Main bridge** (all seven consoles, main viewscreen), ready room, conference room |
| 2 | 67 | saucer, nacelles | science labs, offices, briefing rooms, officers' quarters; life support and systems rooms; nacelle engine rooms and reactor plants; damage-control workshops |
| 3 | 62 | saucer, nacelles | the captain's quarters, crew and officers' quarters, lounges; nacelle engine rooms, plants and life support |
| 4 | 57 | saucer, nacelles | mess hall, sickbay, four transporter rooms, gymnasiums, impulse engineering, escape pod bays; nacelle engine rooms |
| 5 | 52 | saucer | computer core, stellar cartography, arboretums, observation lounges, a reactor plant, shield generator rooms, the forward torpedo room |
| 6 | 47 | saucer, neck | quarters, offices, briefing rooms, lounges |
| 7–9 | 42–32 | neck | turbolift banks, stairs, crew quarters, offices, lounges and briefing rooms |
| 10 | 27 | secondary hull | quarters, offices, science labs, damage-control workshops |
| 11 | 22 | secondary hull | **Battle bridge** (all seven consoles), the aft torpedo room, life support and systems rooms |
| 12 | 17 | secondary hull | **shuttle bay** (one deck tall), deflector control, a shield generator room, a reactor plant, escape pod bays, cargo holds |
| 13 | 12 | secondary hull | a reactor plant, cargo holds, stores |
| 14 | 7 | secondary hull | **main engineering**: the reactor plant and the warp core; cargo holds |
| 15 | 2 | secondary hull | keel lift-engine rooms |

Stairwells join every deck a stairwell serves, so she is walkable without turbolifts
(`CoscoWalkabilityTest`, run over both hulls); 94 turbolift pads ride between them in 13 banks.

## Her systems

The systems pass is the Cosco's, over the Tempest's plan: a real system block in every cell the plan
reserved, and two power grids, bus A and bus B, grown through her structure to every one of them. The
component counts are what production discovery authors from her blocks.

- **Power.** 80 capital reactor cores (the Cosco's count too, in plants in the saucer, the secondary hull
  and both nacelles, and the warp core). 13,786 conduit blocks. Two buses that never touch, joined by 88
  `voidcraft:power_breaker` cross-ties, one in every pressure zone; her engineer opens every one when she is
  fitted. `CapitalSinglePointOfFailureTest` and `TempestSinglePointOfFailureTest` take each zone and each plant
  out of her in turn; the plan lays a run of a load's own bus round every loss it can.
- **Propulsion.** 208 lift engines, 204 main-class engines (main, retro, lateral, dorsal) and 257
  manoeuvring thrusters.
- **Weapons.** 207 phaser array components, a capital spinal mount, four capital beam mounts, fourteen capital
  torpedo tubes each with its own two magazines (28), and 58 point-defense mounts.
- **Tractor beams.** Four `voidcraft:tractor_emitter`s, the standard class, as on the Cosco.
- **Shields.** 43 capital emitters.
- **Sensors.** Three search arrays and three survey arrays.
- **Life.** 42 life-support units across her 21 zones and 41 artificial-gravity generators.
- **Bridges.** Two, each with the seven consoles and a main viewscreen; six hull cameras.
- **Doors.** 1,081 door components: 1,009 interior blast doors, which her damage controllers put on automatic
  when she is built; the other 72 are her airlocks' pressure doors and the leaves of her great doors.

## Flying her

Computed by the game's own `ControlAllocator` at its production sweep cap, over the actuators the
production rules author from her blocks, with her Valkyrien Skies mass, centre of mass and moment of inertia
(`CoscoPropulsionTest`, which runs over both hulls). Both are in the same column order; the Cosco's are
`docs/uss-cosco.md`'s.

| Axis | USS Tempest | USS Cosco |
|---|---|---|
| Lift, balanced over her centre of mass | 3.2 g | 2.2 g |
| Fore / aft | 10.0 / 8.8 m/s² | 4.3 / 2.8 m/s² |
| Port / starboard | 3.6 / 2.9 m/s² | 1.4 / 1.5 m/s² |
| Down, on thrust alone | 3.6 m/s² | 0.85 m/s² |
| Pitch / yaw / roll | 0.208 / 0.0234 / 0.313 rad/s² | 0.069 / 0.0065 / 0.135 rad/s² |

She is livelier than the Cosco because her thrust is spread over a fifth of the mass, and the same
principle holds: yaw is her weakest axis. She coasts like the Cosco (a capital hull flies without Valkyrien
Skies' drag, ADR-0082): ALL STOP centres the stick and carries her weight but does not brake her; Emergency
Stop does.

## What she gives up

A 256-long hull cannot keep everything a 520-long one does, and says so. Every request the plan cannot
satisfy is *placed*, *relocated* (a named adaptation) or *named* in `layout.omissions()`; `HullExpectations`
asserts the exact set, so one cannot appear or go away unseen.

**Omissions (4):**
- Secondary-hull frame 3 has no stairwell: main engineering fills the frame, and the stairs of the frames
  either side serve every deck.
- Frame 5 has no pressure zone of its own: its decks belong to the frames whose stairs reach them.
- Frame 5 has no stairwell: the battle bridge stands in its place.
- The registry is not painted on the stern: her nacelles stand behind the rim on either side of the airlock,
  and the rim above it carries her name.

**Adaptations (10):** the shuttle bay is one deck tall (her stern is too low for a taller one under the aft
torpedo room); the computer core has two of its three decks (the saucer's hull is too thin for the lowest);
four shield generator rooms and four escape pod bays move to the nearest site that fits (eight moves, each
named with its reason in `HullExpectations`, for example "its anchor cell lies outside the secondary hull").

**One door leaf her power pass cannot reach:** `atmosphere/door` at ship-local (0, 29, −29). It is named in
`HullExpectations`, and `CoscoPowerTest` asserts the unfed set equals it exactly.

**Not on her, as on the Cosco:** missile racks, EWAR, hangar bays and docking clamps (#303, #304), a capital
tractor emitter (#289), and stocked workshops. Her shuttle bay and her hangar are rooms with great doors, not
ADR-0076 hangar bays.

## Her rest pose on her drydock

The scenarios stand a capital hull on drydock pylons while she is built and then let her go. The Cosco comes
to rest level. **The Tempest does not reliably.** After the release she slides on her pylons and, in the live
runs below, comes to rest pitched about 7° and rolled by a few degrees with her heading off by up to 11°, or
creeps for the better part of two minutes first.

| Run | Rest after release | Rest pose |
|---|---|---|
| Fleet, render 24 | 14.7 s | not logged |
| Client tour (third pass) | 27.3 s | pitch −7.18°, roll −7.21° (read at the start of `up`) |
| Dedicated server, `tempest-pose-3` | at rest by about 12 s | pitch −0.25°, roll +0.3°, heading 1.6° (level) |
| Fleet, render 12 | **still moving after 90 s** (the wait's limit) | her box's floor 14 to 18 m below where it began |
| Cosco, same-day fleet | 15 s | her box's floor 3 m *above* where it began (level) |

The −7.18° pitch repeats to the hundredth between independent runs, which points at a geometric rest (a
contact on her hull or pad) and not at noise. What the runs tell, and what was tried:

- It is **not a flight defect.** Every maneuver after it moved her the way it names (12 of 12, below), and the
  `up` maneuver levels her under the hover assist.
- The briefing and the live harnesses wait for her to be at rest (`RestWatch`: three seconds under 1 cm/s
  and 0.0005 rad/s, bounded at 90 s) before they read her pose, because a briefing read while she was
  creeping named places that had moved: the first client tour failed its Tactical step that way. The bound
  can run out, as it did in the render-12 fleet run, and then the run goes on with her pose as it is; that run
  still passed all of its checks.
- **A wider drydock base** (14 columns instead of 6) left her stuck on her pylons with several flight axes
  dead (client tour, second pass), and was taken out.
- **Stone pylons instead of packed ice** (Valkyrien Skies' own datapack gives packed ice a friction of 0.02
  and stone 0.6) did not help: all three stone runs left her tilted, one rocking by about 3° between
  samples. It was taken out.
- Not tried: a different support geometry that holds her level, or keeping her held static until she is
  commanded. The follow-up is [#340](https://github.com/CrazyMan28/voidcraft-prime/issues/340).

## What she costs to run

Measured, not predicted. All numbers are from this VM (4 CPUs, 15 GB, no GPU, JDK 17); both hulls were run on
it, one after the other, with the same scripts.

### On a dedicated server

`scripts/capital-hull-server-compare.sh <cosco|tempest> sandbox`: a fresh superflat world on a headless
dedicated server, the one build command, then windows of server ticks closed by `say` markers. The probe
counts the **whole server tick**: vanilla, Valkyrien Skies' server-thread work and Voidcraft together. Two
runs of each hull; the Tempest's heap was `-Xmx4G`, the Cosco's `-Xmx6G`.

| | Tempest run 1 | Tempest run 2 | Cosco run 1 | Cosco run 2 |
|---|---|---|---|---|
| Setup: command to the ship being the player's | 39.2 s | 38.2 s | 151.7 s | 198.8 s |
| **Idle**, ticks p50 / p95 / p99 (ms) | 11.2 / 17.4 / 24.0 | 10.9 / 16.2 / 28.3 | 19.8 / 27.4 / 38.5 | 19.0 / 25.9 / 33.4 |
| Idle, worst tick | 82.4 ms | 82.0 ms | 93.8 ms | 106.3 ms |
| Fly up, p50 / p95 | 12.2 / 17.3 | 11.7 / 16.7 | 20.2 / 29.3 | 18.8 / 30.9 |
| Fly forward, p50 / p95 | 13.5 / 22.1 | 13.2 / 21.2 | 20.2 / 31.7 | 18.0 / 23.1 |
| Yaw left, p50 / p95 | 13.4 / 20.0 | 12.0 / 16.2 | 19.8 / 28.2 | 19.0 / 25.2 |
| Build window, worst tick | 1,044 ms | 1,241 ms | 1,267 ms | 2,536 ms |
| Heap, peak used / committed (jstat, 5 s samples) | 1,338 / 1,688 MB | 1,234 / 1,472 MB | 2,435 / 2,824 MB | 2,730 / 3,252 MB |
| Live set after a full collection, ship idle | 450 MB | 457 MB | 642 MB | 636 MB |
| Process peak resident set | 2,384 MB | 2,166 MB | 3,815 MB | not read |
| Server-thread CPU, idle (JFR, % of a core) | 7.7 | 7.3 | 12.6 | 12.0 |
| **Valkyrien Skies physics thread CPU, idle** | 12.1 | 14.5 | 9.7 | 9.1 |

What it says:

- **Setup is about four to five times faster** (38–39 s against 152–199 s), planning is about four times
  faster, and the heap is about half (1.2–1.3 GB peak used against 2.4–2.7 GB).
- **The idle server tick is about 40% lower**: p50 11.0 ms against 19.4 ms, p95 16.8 against 26.7 (the means
  of two runs each). The Voidcraft share is the server thread's CPU, which is about 40% lower.
- **The worst tick is not materially lower.** The Tempest's worst idle tick (82 ms) is within a quarter of the
  Cosco's (94–106 ms) and her build window's worst tick (1.0–1.2 s) is the same order as the Cosco's
  (1.3–2.5 s): both are chunk loading and the commit of a plan, not her systems.
- **Valkyrien Skies' physics-thread cost is not lower. It is higher on the Tempest** (12–15% of a core
  against 9–10%). The Voidcraft work scales with the ship's systems, which is why it falls. I did not isolate
  why the physics thread does not follow. This is one idle window of each, with the JIT compiler's threads
  sharing the CPUs, so it is what these runs measured and not a rate to quote.
- Run-to-run spread on the idle p50 is about 3–4% for each hull, so the difference between hulls is well
  outside it; setup varies much more (the Cosco's 152 s to 199 s).
- The same Tempest built with `ship spawn tempest` rather than the sandbox: setup 39.2 s, idle p50
  9.25 ms / p95 12.95 ms, peak heap 1,745 MB, live set 393 MB (one run).

### Inside a tick, in process

`CoscoTickCostTest` (`./gradlew capitalScenarioTest`, fake Ship API adapter, no Valkyrien Skies, no world)
times every stage of the harness's `VoidcraftBootstrap`-ordered tick for 400 idle ticks, and writes
`build/reports/<profile id>/tick-cost.csv`. Measured 2026-10-02:

| | Whole Voidcraft tick, idle (p50 / p95) | P5 power solve (p50 / p95) |
|---|---|---|
| USS Tempest | 1.24 / 1.86 ms | 0.38 / 0.79 ms |
| USS Cosco | 2.41 / 3.47 ms | 1.00 / 1.42 ms |

### In the fleet scenario, with a client

`scenario fleet ship <id> 8` from a real development client with its integrated server (one JVM, the
software renderer sharing the four CPUs), render distance 12, eight corvettes, the same harness and VM, the
same day. **Here the difference is small**, because eight shielded corvettes and the renderer are most of
the tick:

| | USS Tempest | USS Cosco |
|---|---|---|
| Setup | 211 s (90 s of it the rest wait running out, see above) | 269 s |
| Staged, p50 / p95 | 33.2 / 55.6 ms | 36.7 / 64.6 ms |
| Firing, p50 / p95 | 30.6 / 50.4 ms | 35.0 / 60.7 ms |
| Staged ticks over 50 ms | 107 of 1,085 | 223 of 1,215 |
| Firing ticks over 50 ms | 125 of 2,408 | 358 of 2,580 |
| Client JVM heap, `-Xmx` | 4G | 7G |
| Most heap in use at a collection (JFR) | 1.01 GB | 0.96 GB |

The Tempest's staged and firing ticks are 10–17% lower at p50 and p95, and fewer of them are slow. That is
the whole of it: the dedicated-server table is the clean measure of what a hull costs, and this one shows
what a player with a software renderer sees. (The Cosco's 2026-10-01 runs in
`verification/fleet-cosco/README.md`, 31.7–37.2 ms staged p50, agree with today's.) The render-24 Tempest run
(staged p50 95.8 ms) is the client's renderer starving the server, not the ship; it is in
`verification/fleet-tempest/README.md` so the number is not hidden.

### Heap

The Tempest was started at `-Xmx4G`. Measured on the dedicated server, the most it used was 1.2–1.7 GB
(1.75 GB for `ship spawn`), with a live set of about 450 MB, so 4 GB leaves a wide margin. A third run at
`-Xmx3G` built, flew and stopped her cleanly (peak used 1,244 MB, setup 41.2 s, idle p50 10.5 ms / p95 14.8 ms,
no server error); **3 GB is enough on this evidence**, and I did not try less. The Cosco's 6 GB is measured at 2.4–2.7 GB peak
used. The heap of each live run:

| Run | `-Xmx` | Measured |
|---|---|---|
| Dedicated server, Tempest (2 sandbox, 1 spawn) | 4G | peak used 1,338 / 1,234 / 1,745 MB |
| Dedicated server, Tempest (1 sandbox) | 3G | peak used 1,244 MB |
| Dedicated server, Cosco (2) | 6G | peak used 2,435 / 2,730 MB |
| Client tour, Tempest | 4G | **not sampled**; it finished with no out-of-memory error |
| Client fleet, Tempest (2) | 4G | 1.02 / 1.01 GB in use at a collection (JFR) |
| Client fleet, Cosco | 7G | 0.96 GB in use at a collection (JFR) |

## Live runs

All of these ran on this VM, on the commit named in the pull request, with the code of
`CoscoSandbox`, `ShipSpawnService` and the generator as it is now.

- **Picker, sandbox, tour, flight** (`verification/uss-tempest/capture.sh`, real client, `-Xmx4G`): **50 of 50
  checks, third pass.** The bare `/voidcraftdev scenario sandbox` opens the picker with the Cosco still
  preselected and the Tempest and Endeavour offered. Launch to the briefing took 70.9 s. Frames of her bow and
  stern quarters, port side, lettering, underside and each inside place, her Tactical console's Banks page, and
  the server's `inspect power|atmosphere|airlock` answers (88 of 88 ties open, 145 compartments, 8 airlocks).
  **All twelve maneuvers moved her the way they name**, measured from the pose the client draws:

  | Maneuver | Held | Moved | Rotated |
  |---|---:|---|---|
  | up | 300 ticks | 127.7 m up | pitch and roll −7.2° → 0 |
  | forward | 120 | 206.3 m along her bow | none |
  | back | 200 | 365.7 m astern | none |
  | port | 200 | 159.3 m to port | none |
  | starboard | 200 | 147.2 m to starboard | none |
  | yaw left | 400 | 58 m (a turning arc) | +122.8° |
  | yaw right | 400 | 60 m | −121.9° |
  | pitch up | 100 | 18.9 m | +20.7° |
  | pitch down | 100 | 19.4 m | −20.6° |
  | roll left | 100 | 12.6 m | −22.9° |
  | roll right | 100 | 10.7 m | +23.2° |
  | down | 100 | 32.2 m down | none |

  The holds differ, so the distances do not compare between maneuvers; they show each key moves her on its
  own axis. `scenario stop` left no ship. The first pass failed its Tactical step because the briefing was
  read before she was at rest (fixed, above); the second tried the wider base and was reverted.
- **Fleet** (`verification/fleet-tempest/capture.sh`, `FLEET_TEMPEST_COUNT=8`): 21 of 21, twice (render 24
  and 12). She is built, her buses split, eight corvettes take their stations, the player is put at her
  Tactical console, nothing fires until `fleet start`, and then her shields take hits (21 hits, 5,000
  absorbed, no collapse, in the first run).
- **Dedicated server** (`scripts/capital-hull-server-compare.sh`): the sandbox build, flight and stop, twice
  for each hull, and `ship spawn tempest` once; no server error in any log.
- **Not done:** a sampled heap peak for the client tour, a Tempest on a server with other players, and a
  GPU render. Frames and film are from llvmpipe under Xvfb: the film is choppy, and the interiors draw dark.

## Running her

```
# a development world, as an operator (permission level 4), under -Dvoidcraft.devCommands=true:
/voidcraftdev scenario sandbox ship tempest              # builds her beside you, crewless, with a drone off her bow
/voidcraftdev scenario fleet ship tempest 8              # her against 1-8 corvettes
/voidcraftdev ship spawn tempest                         # her alone, beside the player
/voidcraftdev scenario stop

./gradlew runServer -Dvoidcraft.devCommands=true -Dvoidcraft.runHeap=3G
# run/config/valkyrienskies/vs-core-server.toml: shipLoadDistance = 640.0, shipUnloadDistance = 720.0
```

Valkyrien Skies' default load distance (128 m) is shorter than she is (259 m): raise it as the live
harnesses do, or her far end unloads. The mod never edits the configuration.

The live checks:

```
verification/uss-tempest/capture.sh               # the client tour, 50 checks (needs JDK 17, Xvfb, ffmpeg)
FLEET_TEMPEST_COUNT=8 FLEET_TEMPEST_RENDER=12 verification/fleet-tempest/capture.sh
scripts/capital-hull-server-compare.sh tempest sandbox      # dedicated server, with the tick probe and JFR
scripts/capital-hull-server-compare.sh tempest spawn
scripts/capital-hull-server-compare.sh cosco sandbox        # the same for the Cosco, for the table above
```

## What proves it

On every `./gradlew build` (the `cosco` package's static tests run over both hulls and read each hull's
expectations from `HullExpectations`):

| Test | What it holds |
|---|---|
| `CoscoOutputPinTest` | the Cosco's blocks, in section order, at length 200 (124,543 blocks, `cfd2c893`) and at her design length (1,180,242 blocks, `bd941d05`): one block moved fails it. The Tempest's digest at 256 (242,485 blocks, `ff0f2c30`) is pinned the same way, as a tripwire on accident |
| `CapitalHullCountsTest` | each hull's size, blocks, sections, plan counts and components by type, as the two documents quote them |
| `CapitalFamilyInvariantsTest` | "the same ship" as ratios (saucer, secondary hull, nacelles, neck, aspect), bounded deviations for the human-scale floors, and structure (every region present, nacelles apart, bridge on the crown, neck joins) |
| `CoscoHullDimensionsTest`, `CoscoSilhouetteTest`, `CoscoLetteringTest` | the Tempest's 200,000–250,000 blocks, extents, palette, silhouette and lettering |
| `CoscoZonesTest`, `CoscoWalkabilityTest`, `CoscoSystemsReservationTest`, `CoscoComponentTypesTest` | zones, walkability, every reserved cell holds its system, discovery agrees with the sandbox |
| `CoscoPowerTest`, `CapitalSinglePointOfFailureTest`, `TempestSinglePointOfFailureTest` | one network with the ties closed, two with them open; every zone and plant lost in turn |
| `CoscoPropulsionTest`, `CoscoShieldsTest`, `CoscoMagazineAssociationTest`, `CoscoLineOfFireTest` | the flight table, four capital emitters on every face, each tube fed by its own magazines, a clear line of fire on every bearing |
| `ReservationLedgerTest`, `DrydockSupportsTest` | a cell is reserved for one thing (a conflicting duplicate fails the plan, an idempotent repeat is counted); every pylon meets her hull, her centre of mass is inside her base with margin |
| `CapitalHullInventoryTest`, `CapitalHullBoundTest`, `VsCapitalAerodynamicsTest` | the aerodynamics cutoff of ADR-0082's Amendment 1, over every generated hull and at its boundary |
| `ShipSpawnServiceTest`, `ScenarioShipChoiceTest`, `RestWatchTest` | every spawn `Kind` is built by its own steps, the picker's three ships, the rest watch |

In its own task, `./gradlew capitalScenarioTest` (4 GB heap, `@Tag("capital")`):
`SandboxCoscoIntegrationTest`, `FleetCoscoIntegrationTest`, `CoscoSteadyStateTest` and `CoscoTickCostTest`
run over both hulls, `scenario sandbox ship tempest` and `scenario fleet ship tempest` end to end in process.
