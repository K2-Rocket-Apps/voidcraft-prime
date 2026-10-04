# The USS Tempest

The USS Tempest (NCC-1803, [Issue #337](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/337), under
[#269](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/269)) is the [USS Cosco](uss-cosco.md)'s smaller
sister: the same saucer, neck, secondary hull and two nacelles on pylons, the same kinds of capital-class systems
and weapons, at about a fifth of the blocks. The Cosco takes about three minutes and 6 GB of heap to set up
(ADR-0069, ADR-0097); the public-alpha roadmap (#311, #335) recommends keeping her off a first public server.
The Tempest is the capital ship that fits there.

She is the same generator at another length. `HullProfile.TEMPEST` is `CoscoHull` drawn at length 256 with a
few human-scale floors ([ADR-0106](decisions/0106-capital-hull-profiles-and-the-uss-tempest.md)); what a smaller
hull needs that the Cosco does not is gated, so that `CoscoOutputPinTest` can prove the Cosco's blocks did not
move.

## Her numbers

Counted from the generator's own output and the production discovery catalog, and held by
`CapitalHullCountsTest` (size, blocks, sections, the plan's counts and every component type, for both hulls) and
`CoscoOutputPinTest` (every block's content digest: the Cosco's at lengths 200, 230 and 520, the Tempest's at 256).
The Cosco's numbers are beside them.

| | USS Tempest | USS Cosco |
|---|---|---|
| Length (`HullProfile`) | **256** | 520 |
| Size | **134 × 85 × 259** blocks (x −67..66, y 1..85, z −84..174; bow is +z) | 266 × 156 × 523 |
| Blocks | **243,707**, in 304 sections | 1,180,242, in 1,334 sections |
| Voxel bound (the extent Valkyrien Skies keeps) | 2,950,010 cells | 21,702,408 cells |
| Mass, as Valkyrien Skies reports it | 2.51 × 10⁸ kg | 1.195 × 10⁹ kg |
| Plan | 15 decks, 401 rooms, 21 pressure zones, 9 stairwells, 8 airlocks, 13 lift banks | 29 decks, 2,310 rooms, 30 zones, 11 stairwells, 8 airlocks, 15 banks |
| Components discovered from her blocks | **16,466** | 41,250 |
| Planning time (off the server thread, dedicated server) | 5.2–5.5 s | 16.3–16.4 s |

She sits inside the owner's 200,000–250,000 window with a 2.5% margin to the top. The length was chosen from
generated counts: the shipped generator builds the Tempest at 252 (240,542 blocks), 254 (241,202), 256 (243,707),
258 (249,765) and 260 (254,410), and refuses anything shorter than 252 (ADR-0106 D5).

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

The systems pass is the Cosco's, over the Tempest's plan: a real system block in every cell the plan reserved, and
two power grids, bus A and bus B, grown through her structure to every one of them. The counts are what production
discovery authors from her blocks (`CapitalHullCountsTest`).

- **Power.** 80 capital reactor cores (the Cosco's count too, in plants in the saucer, the secondary hull and both
  nacelles, and the warp core). 13,959 conduit blocks. Two buses that never touch, joined by 91 cross-ties
  (`voidcraft:power_breaker`, one or more in every pressure zone); her engineer opens every one when she is fitted.
  `CapitalSinglePointOfFailureTest` and `TempestSinglePointOfFailureTest` take each zone and each plant out of her in
  turn; the plan lays a run of a load's own bus round every loss it can.
- **Propulsion.** 208 lift engines, 226 main-class engines (main, retro, lateral and dorsal) and 257 manoeuvring
  thrusters.
- **Weapons.** 207 phaser array components, a capital spinal mount, four capital beam mounts, fourteen capital torpedo
  tubes each with its own two magazines (28), and 58 point-defense mounts.
- **Tractor beams.** Four `voidcraft:tractor_emitter`s, the standard class, as on the Cosco.
- **Shields.** 49 emitters.
- **Sensors.** Four search arrays and three survey arrays, and a hull camera on every face (seven in all).
- **Life.** 42 life-support units across her 21 zones and 41 artificial-gravity generators.
- **Bridges.** Two, each with the seven consoles and a main viewscreen.
- **Doors.** 1,081 door components: 1,009 interior blast doors, which her damage controllers put on automatic when
  she is built; the other 72 are her airlocks' pressure doors and the leaves of her great doors.

## Flying her

Computed by the game's own `ControlAllocator` at its production sweep cap, over the actuators the production rules
author from her blocks, with her Valkyrien Skies mass, centre of mass and moment of inertia (`CoscoPropulsionTest`,
which runs over both hulls; the search for each figure runs up to 40 m/s², well above either hull's, so a figure is the
allocator's and not the search's ceiling):

| Axis | USS Tempest | USS Cosco |
|---|---|---|
| Lift, balanced over her centre of mass | 3.2 g | 2.2 g |
| Fore / aft | 14.3 / 12.4 m/s² | 4.3 / 2.8 m/s² |
| Port / starboard | 3.6 / 2.9 m/s² | 1.4 / 1.5 m/s² |
| Down, on thrust alone | 3.8 m/s² | 0.85 m/s² |
| Pitch / yaw / roll | 0.207 / 0.0232 / 0.312 rad/s² | 0.069 / 0.0065 / 0.135 rad/s² |

She is livelier than the Cosco because her thrust is spread over a fifth of the mass, and the same principle holds:
yaw is her weakest axis. She coasts like the Cosco (a capital hull flies without Valkyrien Skies' drag, ADR-0082): ALL
STOP centres the stick and carries her weight but does not brake her; Emergency Stop does.

Flown in a real client (`verification/uss-tempest/capture.sh`, third pass: 50 of 50 checks), **all twelve maneuvers
moved her the way they name**, measured from the pose the client draws and asserted in their own sense:

| Maneuver | Held | Moved | Rotated |
|---|---:|---|---|
| up | 300 ticks | 129.9 m up | pitch and roll −1.4° and −1.7° → 0 (the hover assist levels her) |
| forward | 120 | 201.4 m along her bow | none |
| back | 200 | 508.0 m astern | none |
| port | 200 | 161.6 m to port | none |
| starboard | 200 | 140.7 m to starboard | none |
| yaw left | 400 | 58 m (a turning arc) | +122.1° |
| yaw right | 400 | 61 m | −122.1° |
| pitch up | 100 | 17.3 m | +21.0° |
| pitch down | 100 | 21.8 m | −20.3° |
| roll left | 100 | 11.9 m | −23.2° |
| roll right | 100 | 10.9 m | +23.2° |
| down | 100 | 32.8 m down | none |

The holds differ, so the distances do not compare between maneuvers; they show each key moves her on its own axis.

## What she gives up

A 256-long hull cannot keep everything a 520-long one does, and says so. Every request the plan cannot satisfy is
*placed*, *relocated* (a named adaptation), or *named*; `HullExpectations` asserts the exact set, so one cannot
appear or go away unseen. The first version of this claim was not true: a review found a lot that had been lost
without a trace (see ADR-0106 D3), and what it found was placed or named.

**Omissions (5):**
- Secondary-hull frame 3 has no stairwell: main engineering fills the frame, and the stairs of the frames either side
  serve every deck.
- Frame 5 has no pressure zone of its own: its decks belong to the frames whose stairs reach them.
- Frame 5 has no stairwell: the battle bridge stands in its place.
- Zone 22 (frame 3, main engineering) has no bus B gravity generator: no clear floor cell against a wall within its
  rooms. Its bus A generator is there.
- The registry is not painted on the stern: her nacelles stand behind the rim on either side of the airlock, and the
  rim above it carries her name.

**Adaptations (10):** the shuttle bay is one deck tall (her stern is too low for a taller one under the aft torpedo
room); the computer core has two of its three decks (the saucer's hull is too thin for the lowest); four shield
generator rooms and four escape pod bays move to the nearest site that fits (eight moves, each named with its reason
in `HullExpectations`), and the shield generator rooms that moved hold their emitters.

**One exterior site refused:** the third (and later) stern phaser array found no skin cell. The Cosco's one is her
dorsal sensor array, which her plan has never been able to place.

**One door leaf her power pass cannot reach:** `atmosphere/door` at ship-local (0, 29, −29). It is named in
`HullExpectations`, and `CoscoPowerTest` asserts the unfed set equals it exactly.

**Bare rooms: 42 of 401 (10%).** A room is furnished by the first template that fits it; her rooms are smaller than
the Cosco's, so a template may be turned a quarter when it does not fit facing the door (never over the room's anchor
or the line from it to the door). 42 rooms still have none, by kind: briefing rooms 3, cargo hold 1, crew quarters 13,
damage control 1, engine rooms 4, keel engine rooms 2, lounges 2, the **mess hall** 1, offices 2, officers' quarters 8,
a shield generator room 1, spare-parts stores 2, storage 1, a transporter room 1. The Cosco has 111 of 2,310 (5%).
Rooms are decoration; every system in a bare room is there.

**Not on her, as on the Cosco:** missile racks, EWAR, hangar bays and docking clamps (#303, #304), a capital tractor
emitter (#289), and stocked workshops. Her shuttle bay and her hangar are rooms with great doors, not ADR-0076
hangar bays.

## Her rest pose on her drydock

The scenarios stand a capital hull on drydock pylons while she is built and then let her go. The Cosco comes to rest
level in 15 to 16 seconds, every time (two dedicated-server runs, pitch −0.03° and −0.06°, nothing moving at all).

**The Tempest did not, on the Cosco's arrangement of pylons.** Her centre of mass is as high over her keel as the
Cosco's, over a base a fifth as wide. With the saucer pylons at 0.28 of the saucer's radius and the keel pylons six
cells either side of the centre line, four dedicated-server runs and a client tour ended in four different ways: rocking
by ±3° of pitch at up to a metre a second; resting pitched −5.7° and rolled +9.2°; resting pitched −11.7° ; resting level
(once); and, in two of four, still moving when the rest wait ran out. Her saucer pylons now stand at 0.45 of the radius
and her keel pylons twelve cells out (ADR-0106 D9, `DrydockSupportsTest`), and:

| Run (dedicated server unless said) | Rest after the release | Pose it rested in |
|---|---|---|
| Cosco, sandbox (two runs) | 15.9 s and 15.0 s | pitch −0.03° and −0.06°, roll 0° |
| Tempest, sandbox | 28.9 s | pitch −0.35° to −0.19°, roll ≤ 0.07°, ≤ 2 cm/s |
| Tempest, sandbox | 4.5 s | pitch −0.36° to −0.20°, roll ≤ 0.09° |
| Tempest, sandbox | 4.4 s | pitch −0.36° to −0.20°, roll ≤ 0.09° |
| Tempest, sandbox, `-Xmx3G` | 4.4 s | the same |
| Tempest, `ship spawn` | 33.5 s | pitch −0.20° to −0.17°, roll ≤ 0.08° |
| Tempest, sandbox, aerodynamics left on | 31.3 s | pitch −0.41° to −0.20°, roll ≤ 0.04° |
| Tempest, fleet (client, 8 corvettes) | 4 s | the harness does not log her pitch; her box's floor read 4.9 m lower at the end than the start, which a tilt of about a degree explains |
| Tempest, client tour | 4.5 s | pitch −0.19°, roll 0° at the briefing; a minute and a half later, pitch −1.4° and roll −1.7° and 4.9 m to one side (she creeps on ice) |

All six dedicated-server runs rested level to under half a degree and drifted under a metre in the first minute. In the two client runs she crept further: about a degree and a half off level, and 4.9 m aside, ninety seconds after the briefing. The release
itself still varies: in three of the dedicated-server runs it took 28.9 to 33.5 s to come to rest instead of 4.4 s, and
setup follows it (the table of costs below). What was tried, and what is known:

- It is **not a flight defect.** Every maneuver after it moved her the way it names, and the `up` maneuver levels her
  under the hover assist.
- The briefing and the live harnesses wait for her to be at rest (`RestWatch`) before they read her pose, because a
  briefing read while she was moving named places that had moved: the first client tour failed its Tactical step
  that way. She counts as at rest when she has been seen to move (a body the engine has not yet taken reads zero speed
  exactly as a settled one does, and the release came anywhere from 2 to 60 s late on a server that was behind), and has
  then been under 1 cm/s and 0.0005 rad/s for three seconds of ticks *and* three seconds of the wall clock. The wall
  clock matters: the first version counted ticks only, and a server that has fallen behind (one logged 496 ticks
  behind) replays ticks back to back while the physics thread steps once, so sixty ticks in a row read one snapshot
  of a swinging hull at the top of its swing, and said she was at rest while the server's own pose line, a second
  later, read her moving at 0.36 m/s. The wait is bounded at 60 s, after which the run goes on and its beat says
  "still moving".
- She is not nailed down. On frictionless ice she creeps: the client tour found her 4.6 m to one side and tilted 1.4° a
  minute after the briefing, with a console two cells from where the briefing put it. The tour now moves every briefed
  position with the hull before it uses it.
- **A base of fourteen columns** left her stuck on her pylons with several flight axes dead (client tour, second pass),
  and was taken out. **Stone pylons instead of packed ice** (Valkyrien Skies' own datapack gives packed ice a friction
  of 0.02 and stone 0.6) did not help on the narrow base: all three stone runs left her tilted, one rocking by about 3°
  between samples. It was taken out. Neither was tried on the wide one.
- Eight runs are eight runs, and Valkyrien Skies' contact solver is not deterministic from run to run:
  [#340](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/340) stays open until it is measured over more.

## What she costs to run

Measured, not predicted. All numbers are from this VM (4 CPUs, 15 GB, no GPU, JDK 17); both hulls were run on it,
one after the other, with the same scripts, on the commit this pull request ends at.

### On a dedicated server

`scripts/capital-hull-server-compare.sh <cosco|tempest> sandbox`: a fresh superflat world on a headless dedicated
server, the one build command, then windows of server ticks closed by `say` markers. The probe counts the **whole
server tick**: vanilla, Valkyrien Skies' server-thread work and Voidcraft together. Three runs of the Tempest and two
of the Cosco; the Tempest's heap was `-Xmx4G`, the Cosco's `-Xmx6G`.

| | Tempest 1 | Tempest 2 | Tempest 3 | Cosco 1 | Cosco 2 |
|---|---|---|---|---|---|
| Setup: command to the ship being the player's | 125.5 s | 45.2 s | 43.2 s | 177.8 s | 157.8 s |
| of which she took to rest after the release | 28.9 s | 4.5 s | 4.4 s | 15.9 s | 15.0 s |
| **Idle** ticks p50 / p95 / p99 (ms) | 11.4 / 15.8 / 19.6 | 12.1 / 17.8 / 22.4 | 11.0 / 15.8 / 24.4 | 18.3 / 24.3 / 28.4 | 18.6 / 25.8 / 31.6 |
| Idle, worst tick | 72 ms | 70 ms | 113 ms | 97 ms | 134 ms |
| Fly up, p50 / p95 | 11.5 / 16.6 | 11.5 / 15.5 | 11.2 / 14.9 | 19.1 / 26.5 | 18.3 / 24.9 |
| Fly forward, p50 / p95 | 11.7 / 15.7 | 11.9 / 16.5 | 11.5 / 16.8 | 18.5 / 24.4 | 18.4 / 24.1 |
| Yaw left, p50 / p95 | 12.0 / 16.5 | 11.4 / 17.8 | 10.8 / 15.0 | 19.6 / 28.5 | 19.7 / 25.5 |
| Build window, worst tick | 1.11 s | 0.92 s | 1.02 s | 0.76 s | 0.88 s |
| Heap, peak used / committed (jstat, 5 s samples) | 1,226 / 1,454 MB | 1,347 / 1,646 MB | 1,419 / 1,718 MB | 2,982 / 3,500 MB | 2,156 / 2,648 MB |
| Live set after a full collection, ship idle | 467 MB | 439 MB | 448 MB | 626 MB | 633 MB |
| Server-thread CPU, idle (JFR, % of a core) | 8.2 | 8.7 | 8.1 | 11.2 | 11.4 |
| Valkyrien Skies physics-thread CPU, idle | 9.9 | 9.7 | 9.2 | 9.3 | 9.5 |

What it says:

- **Setup is about 3.5 to 4 times faster when she settles at once, and about 1.3 times when she does not.** 43–45 s in
  the two runs where the release took hold at once (rest in 4.4–4.5 s), 125 s in the one where it did not (the release
  came late, and she rested after 28.9 s), against 158–178 s. Planning alone is three times faster (5.2–6.0 s against
  16.3 s).
- **The idle server tick is about 38% lower**: p50 11.5 ms against 18.5 ms (means of three runs and two), p95 16.5
  against 25.0. The Voidcraft share is the server thread's CPU, which is about 27% lower (8.3% against 11.3%).
- **The heap is about half** (peak used 1.2–1.4 GB against 2.2–3.0 GB; live set 450 MB against 630 MB).
- **The worst tick is not materially lower.** The Tempest's worst idle tick was 70–113 ms against the Cosco's 97–134
  ms, and her build window's worst tick (0.9–1.1 s) is the Cosco's: both are chunk loading and the commit of a plan, not
  her systems.
- **Valkyrien Skies' physics-thread cost is the same.** 9.2–9.9% of a core against 9.3–9.5%. It was lower (5–7%) on
  the Cosco's drydock arrangement and higher (12–15%) on the first runs of all, while she was still settling when the
  idle window opened; it follows how she rests, not her size. I would not claim a saving there.
- Run-to-run spread on the idle p50 is about 5% among the Tempest's runs and 2% between the Cosco's, so the difference
  between hulls is well outside it.

Three more Tempest runs on the same code: `ship spawn tempest` (setup 99.5 s, rest after 33.5 s, idle p50 10.7 ms /
p95 16.1 ms, peak heap 1,608 MB, live set 397 MB, physics thread 9.3%); a sandbox at `-Xmx3G` (setup 44.2 s, rest after
4.4 s, idle p50 11.1 ms / p95 15.3 ms, peak heap 1,606 MB, live set 453 MB, physics thread 9.2%); and a sandbox with
Valkyrien Skies' aerodynamics left on, below.

### What the lower aerodynamics cutoff buys

ADR-0082 Amendment 1 moves the cutoff from 4,000,000 to 2,000,000 cells so the Tempest flies without Valkyrien Skies'
aerodynamics. To measure what that saves, one Tempest run patched the cutoff back to its old value for that run only
(restored after, and the server's log confirms no "aerodynamics off" line in it). Same code, same geometry, same
script:

| | Aerodynamics off (the three runs above) | Aerodynamics **on** |
|---|---|---|
| Setup | 43–125 s | **160.7 s** |
| Idle ticks p50 / p95 | 11.0–12.1 / 15.8–17.8 ms | 11.2 / 17.6 ms |
| Idle, worst tick | 70–113 ms | 193 ms |
| Live set after a full collection | 439–467 MB | **752 MB** |
| Heap, peak used | 1.2–1.4 GB | 1.7 GB |
| Valkyrien Skies physics-thread CPU, idle | 9.2–9.9% | **24.2%** |

The tick is the same; what the aerodynamics cost is memory (about +300 MB, +68%), the physics thread (2.5 times as
much of a core) and the time to stream her in. One run each, so the setup number carries the spread above, but the
physics-thread and live-set differences are several times that spread. The move to 2,000,000 cells earns its place
for a 244,000-block hull. The Cosco's case (1.18 million blocks, a server held at about a tick a second) is ADR-0082's.

### Inside a tick, in process

`CoscoTickCostTest` (`./gradlew capitalScenarioTest`, fake Ship API adapter, no Valkyrien Skies, no world) times every
stage of the harness's `VoidcraftBootstrap`-ordered tick for 400 idle ticks, and writes
`build/reports/<profile id>/tick-cost.csv`. Measured on the commit this pull request ends at:

| | Whole Voidcraft tick, idle (p50 / p95) | P5 power solve (p50 / p95) |
|---|---|---|
| USS Tempest | 1.32 / 1.87 ms | 0.40 / 0.86 ms |
| USS Cosco | 2.41 / 3.06 ms | 0.99 / 1.30 ms |

### In the fleet scenario, with a client

`scenario fleet ship <id> 8` from a real development client with its integrated server (one JVM, the software renderer
sharing the four CPUs), render distance 12, eight corvettes, the same harness and VM. **Here the difference is small**,
because eight shielded corvettes and the renderer are most of the tick. Setup is the harness's own wall-clock count of
seconds from the fleet command to the fleet being staged.

| | Setup | Staged, p50 / p95 | Firing, p50 / p95 | Staged ticks over 50 ms | Firing ticks over 50 ms |
|---|---:|---|---|---|---|
| **USS Tempest**, final code | 69 s | 29.6 / 52.9 ms | 27.6 / 46.3 ms | 69 of 1,132 | 73 of 2,406 |
| USS Cosco, earlier the same day | 193 s | 36.7 / 64.6 ms | 35.0 / 60.7 ms | 223 of 1,215 | 358 of 2,580 |
| USS Cosco, final code, run 3 | 192 s | 35.4 / 59.7 ms | 35.2 / 60.5 ms | 172 of 1,243 | 358 of 2,581 |
| USS Cosco, final code, run 1 (slow) | 280 s | 114.0 / 212.0 ms | 113.7 / 186.5 ms | 436 of 436 | 978 of 978 |
| USS Cosco, final code, run 2 (slow) | 229 s | 130.7 / 222.2 ms | 124.0 / 191.3 ms | 389 of 389 | 907 of 907 |

On the fast runs the Tempest's staged and firing ticks are 17–19% lower at p50 and 11–24% lower at p95, and far fewer
of them are slow. **The two slow Cosco runs are the same code as the fast one and I do not know why they were three
times slower**: the Cosco's dedicated-server tick did not move across seven runs on three days (17.5 to 19.8 ms idle
p50), the Tempest's fleet run next to the first slow one was unaffected, and the third run came back to 35 ms. I take
them as the machine being slow for a while, and I report them because leaving them out would flatter the comparison
the other way. The Cosco's 2026-10-01 runs in `verification/fleet-cosco/README.md` (31.7–37.2 ms staged p50) agree with
the fast ones. The dedicated-server table is the clean measure of what a hull costs; this one shows what a player with
a software renderer sees.

### Heap

The Tempest was started at `-Xmx4G`. Measured on the dedicated server, the most it used was 1.2–1.5 GB (1.5 GB with the
aerodynamics on), with a live set of 395–450 MB, so 4 GB leaves a wide margin; a sandbox at `-Xmx3G` built, flew and
stopped her cleanly (peak used 1,368 MB). I did not try less, and did not run `ship spawn` or the fleet at 3 GB, so
**4 GB is the measured-safe setting and 3 GB is a probable one**. The Cosco's 6 GB is measured at 2.2–3.0 GB peak used.
The heap of each live run:

| Run | `-Xmx` | Measured |
|---|---|---|
| Dedicated server, Tempest (2 sandbox, 1 spawn) | 4G | peak used 1,166 / 1,259 / 1,456 MB |
| Dedicated server, Tempest (1 sandbox) | 3G | peak used 1,368 MB |
| Dedicated server, Tempest, aerodynamics on | 4G | peak used 1,499 MB |
| Dedicated server, Cosco (2) | 6G | peak used 2,982 / 2,156 MB |
| Client fleet, Tempest | 4G | 978 MB most in use at a collection (JFR) |
| Client fleet, Cosco (earlier the same day) | 7G | 963 MB most in use at a collection (JFR) |
| Client tour, Tempest | 4G | not sampled; it finished with no out-of-memory error |

The fleet clients' figure is the heap in use at a collection, which G1 lets climb under load: the Cosco's two slow runs
read 4.1 GB there, which says the collector waited, not that the live set grew (the dedicated server's live set for her
is 626–633 MB in every run). It is not a peak.

### The disabled controller's queue

[Issue #338](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/338), [ADR-0082](decisions/0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md)
Amendment 2. A capital hull's Valkyrien Skies drag controller is switched off, but the engine still adds one queued
event to it for every block changed on the ship and removes events only while the controller is on. A ship that is
damaged and repaired for as long as she is loaded would grow that queue for as long as she is loaded. The VS adapter
now empties it a tick at a time (up to 32,768 events or 2 ms a tick, for each ship) with the controller still off, and
only once the engine's own physics step cannot still be taking it (the adapter's physics callback has fired four
times since the switch-off).

**This section was re-measured after review.** Two reviewers found that the first version's drain, which ran straight
after the switch-off, could take the last queued event from under the engine's own step and end its physics
pipeline (ADR-0082 Amendment 2, "Review"). The gate is the fix, and it removed the measurements that depended on the
race. Four figures of the first version no longer stand and are not repeated here: that on the Cosco "the drain takes
the flood" and the physics thread's 8.9 s against 53.0 s inside the controller; that the Tempest spent 5.9 to 8.9 s there
with or without the drain; that "young-collection time" was five to six times lower (it was jstat's total GC time;
the young-collection figure is `YGCT`, below); and that a drain pass costs 385 ns an event "because the queue's nodes
are old and scattered" (later runs took 129 to 254 ns, and I have no cause for either). The first version's "the heap
difference is the queue" compared first and last samples across runs and is not repeated either. Everything below
was measured on the adapter code of `8a399d6` (nothing under `modules/` has changed since) and the script of the
same commit, with `ba6da90a`'s fix to its midnight handling (one run crossed midnight; its summary was regenerated
from its raw output). Every run's raw output is in
`verification/issue-338-drag-queue/evidence/soak/<run>/`. Nothing here is from a machine that was quiet: see "The
machine" below.

**The method.** `CAPITAL_GRADLE_OPTS=--offline CAPITAL_HEAP=4G CAPITAL_SOAK_CYCLES=240 CAPITAL_SOAK_SEGMENT=40
CAPITAL_DRAG_QUEUE=<off|on> scripts/capital-hull-server-compare.sh tempest sandbox`, one server boot each, `-Xmx4G`,
JFR on, each run holding the shared lock file with `flock` and writing to its own `CAPITAL_OUT`. After the ship has
idled the console places and breaks a 12-cell cube of `voidcraft:capital_hull_plate` in the empty corner of her voxel
bound with `/fill`, 240 times (1,728 blocks placed and 1,728 broken a cycle, 829,440 block changes in all, read back
from the server's own "Successfully filled" replies). The ship is the Tempest at 243,707 blocks; the cube is outside
her hull but inside the chunks she owns, so each changed block is one block change on her, which is what damage and
repair are to Valkyrien Skies. Every 40 cycles the sampler runs `jcmd GC.class_histogram`, which collects the heap
first and then counts the live `Ef` objects, one per queued event, and `jstat` reads the collectors. Each 40-cycle
segment is its own tick window. `CAPITAL_DRAG_QUEUE=off` is `-Dvoidcraft.capitalDragQueue=off`: the same build with the
drain switched off, which is the behaviour before Amendment 2. The script fails a run whose histogram came back
short, whose `Ef` objects do not account for the queue's nodes, whose undrained queue did not grow by the blocks
changed, whose drained queue ever held more than one pass's budget, whose engine physics thread crashed, or in which the
adapter did not switch the capital hull's aerodynamics off (the last because with the controller left on the engine
empties the queue itself, and a drained arm would prove nothing).

| Run | Drain | Setup | Queued after the build | Queued after 829,440 changes | Queue size¹ | Live set after a full GC, first → last sample | Young-GC time during the soak² |
|---|---|---:|---:|---:|---:|---|---:|
| t-off-1 | off | 47.3 s | 63,928 | **893,368** | 61.3 MB | 505 → 542 MB | 1.59 s |
| t-off-2 | off | 47.3 s | 17,506 | **846,946** | 58.2 MB | 499 → 541 MB | 1.62 s |
| t-on-1 | on | 76.5 s | 0 | **0** | 0 | 483 → 471 MB | 0.29 s |
| t-on-2 | on | 128.7 s | 0 | **0** | 0 | 492 → 516 MB | 0.30 s |

¹ 72 bytes an event: the histogram counts the event object itself at 24 bytes; its queue node and its position are 24
bytes each by object layout (the histogram counted 893,567 nodes for 893,368 events, and does not give their size).
² jstat's `YGCT` read before each sampler collection and summed over the six segments, so the sampler's own forced full
collections are not counted. Concurrent-cycle time is counted apart by jstat and is not in it: 0.02 s and 0.00 s
undrained, 0.39 s and 0.02 s drained (42 cycles in the first drained run, 2 in the others).

- **Growth is one entry per block changed, exactly.** In every 40-cycle segment of both undrained runs the queue gained
  138,240 events for 138,240 blocks changed (1.000). With the drain it was empty at all fourteen samples.
- **Young-collection time is 5.3 to 5.6 times lower drained** (1.6 s against 0.3 s over the soak). I did not profile
  the collector to say why.
- **What I cannot claim is a heap difference from the live set.** It rose 37 and 42 MB undrained and moved -12 and
  +24 MB drained, against a queue of 58 to 61 MB, but a 450 to 550 MB live set read once at each sample varies by more
  than that between runs. The queue's own size above (the histogram's count, at the layout's bytes an event) is the
  evidence. It is a leak of about 70 bytes a block changed, so a flagship repaired a million times carries 70 MB,
  and ten million, 700 MB.
- **The peak heap `jstat` saw is not evidence either.** It was 1,342 and 1,472 MB undrained and 2,064 and 1,787 MB
  drained: the collector's pacing (G1 lets floating garbage accumulate between cycles), not live data.

**The server tick.** The whole server tick (vanilla, Valkyrien Skies' server-thread work and Voidcraft), per 40-cycle
window, p50 / p95 / p99 in milliseconds, with the idle window that comes before the soak and is the same in both arms:

| Run | Drain | Idle p50 / p95 | Soak p50 | Soak p95 | Soak p99 | Load average at its start (1, 5, 15 min) |
|---|---|---|---:|---:|---:|---|
| t-off-1 | off | 16.3 / 28.5 | 14.0–22.6 | 25.6–48.6 | 34.1–71.6 | 2.85, 2.24, 2.34 |
| t-off-2 | off | 17.7 / 29.7 | 15.4–16.2 | 26.9–29.3 | 37.1–42.5 | 4.70, 4.99, 3.62 |
| t-on-1 | on | 15.0 / 22.7 | 12.7–14.6 | 23.2–29.7 | 30.3–48.4 | 4.73, 5.79, 4.68 |
| t-on-2 | on | 15.3 / 22.3 | 14.0–14.3 | 25.4–27.0 | 35.6–37.5 | 3.17, 2.66, 3.02 |

The drained arm's ticks are lower in both pairs, and the idle windows, where the arms are identical, differ by as much
between runs (15.0 to 17.7 ms p50). **I claim no tick-time effect of the drain in either direction.** The worst tick of
two or three of the six windows in each run is 0.64 to 1.16 s, drained and undrained alike; I did not find the cause of
the long ones (the sampler's own forced full collection, which falls in the window it ends, and the world's autosave are
the candidates).

**The physics thread.** Over the whole soak its CPU was 12.9 and 12.7 % of a core undrained and 12.4 and 12.4 %
drained; the Java samples inside the pinned controller's `physTick` over the soak were 776 and 724 undrained and 661 and 676
drained, most of which are the stall after the switch-off described next, not the soak. The server thread's own CPU
was 10.7 and 11.1 % undrained, 10.0 and 10.4 % drained. The queue costs the server memory and collector time, not
physics-thread time: the Tempest's controller is off in all four runs, and returns at once (0.035 ms a step in the
in-process harness below).

**The step already running when the controller is switched off.** This is the part of the controller's cost that
this change does not touch and the first version appeared to remove. `physTick` reads the drag flag once, so a step
that began with the controller on goes on applying events after the adapter switches it off, until it finds the queue
empty. While the hull is still streaming in the queue is refilled as fast as the step empties it. The reader
`verification/issue-338-drag-queue/physics-thread-in-phystick.py` finds, in each run's flight recording, the longest
unbroken stretch of the physics thread's Java samples inside the controller's `physTick` around the switch-off (the
switch-off is the log line's second, so offsets are good to a second):

| Run | Drain | Setup | The physics thread stayed inside `physTick` until | "Too many game frames" |
|---|---|---:|---:|---:|
| t-ctl (no soak) | off | 174.9 s | 121.2 s after the switch-off | 84 |
| t-on-1 | on | 76.5 s | 53.7 s after | 18 |
| t-on-2 | on | 128.7 s | 74.7 s after | 38 |
| t-on-4 (40 cycles) | on | 100.6 s | 79.1 s after | 43 |
| t-on-5 (40 cycles) | on | 103.6 s | 81.3 s after | 45 |
| smoke (4 cycles) | on | 110.7 s | 88.4 s after | 52 |
| Cosco, c-off | off | 233.2 s | 118.3 s after | 62 |
| Cosco, c-on | on | 185.0 s | 53.8 s after | 0 |
| t-off-1 | off | 47.3 s | 0.2 s after | 0 |
| t-off-2 | off | 47.3 s | 1.6 s after | 0 |
| t-on-3 (40 cycles) | on | 46.3 s | 0.6 s after | 0 |
| `b4de350`, Tempest, no soak | none | 185.0 s | 162.6 s after | 123 |
| `b4de350`, Tempest, no soak | none | 46.3 s | 2.0 s after | 0 |
| `b4de350`, Cosco, no soak | none | 186.0 s | 52.4 s after | 0 |

Eight of the eleven runs of this branch stalled for 54 to 121 s, drained and undrained, the control with no soak among
them; three did not, and those are the three whose setup took 46 to 47 s. The three runs of `b4de350`, which has none of
this change, did the same (two stalled, 52 and 163 s; one did not). It is not the drain (the adapter touches nothing
until the step has returned), not the soak (the control had none) and not this branch. It lines up with the
Tempest's setup time (46 to 47 s in the three runs without it, 76 to 175 s in the six Tempest runs with it, as the 43 to 45
s and 125 s of "On a dedicated server" above), and it is the part of ADR-0082 D1's invariant ("a capital hull never pays the
aerodynamic walk") that does not hold: it holds from the moment the step in flight returns, not from the moment
the controller is switched off. The follow-up that would remove it is to switch the controller off before the hull
streams in, which needs the builder to say a ship is capital before she exists (a Ship API change); I have not made it
and have not filed it.

**What the drain costs.** Logged by the adapter once a minute while it removes anything:

| | Events | Passes with events | Mean per pass | Longest pass |
|---|---:|---:|---:|---:|
| A minute of the soak (1,728 events a pass), the Tempest's five drained soak runs | 95,040–103,680 | 55–60 | 217–266 µs | 0.31–0.85 ms |
| The post-disable flood, the one run that had one (t-on-3, after the step returned 0.6 s after the switch-off) | 47,707 | 6 | 1.43 ms | **2.03 ms** |
| A minute of the Cosco's soak, c-on | 84,672–98,496 | 49–57 | 233–253 µs | 0.51–0.54 ms |

A steady pass is 126 to 154 ns an event, 48 to 60 passes a minute, about 13 ms of the server thread a minute
(0.02 %). The flood was six passes of the budget and the slice, four of them stopped by the 2 ms slice, the most
removed in one tick 11,776 events (172 ns an event); the budget of 32,768 events would bind only below 61 ns an
event. A pass can overrun its slice by the 256 removals between clock reads and by a collector pause that falls
inside it. In the first version's runs a flood pass was seen at 130 to 385 ns an event; I have no cause for the spread.
The flood is the case the gate waits for: it was seen live once, because in the other runs the step in flight took the
stream (above) and the queue was empty when the gate opened. Its 250,000-event version is
`VsCapitalDragRealControllerTest.aHullSizedFloodDrainsOverBoundedPasses`.

**The Cosco, one run each way** (`CAPITAL_HEAP=6G CAPITAL_SOAK_CYCLES=80 CAPITAL_SOAK_SEGMENT=40 ...
scripts/capital-hull-server-compare.sh cosco sandbox`, 276,480 block changes in two 40-cycle windows):

| Run | Drain | Queued after the build | Queued after the soak | Live set, first → last sample | Young-GC time | Idle p50 / p95 | Soak p50 / p95 | Setup |
|---|---|---:|---:|---|---:|---|---|---:|
| c-off | off | 0 | **276,480** (19.0 MB) | 674 → 684 MB | 0.49 s | 26.1 / 38.6 ms | 24.7–25.7 / 56.7–64.4 ms | 233 s |
| c-on | on | 0 | **0** | 692 → 667 MB | 0.21 s | 25.5 / 38.7 ms | 26.9–27.3 / 60.7–62.6 ms | 185 s |

The queue was empty after the build in both arms, which is not what ADR-0082 first expected (the whole hull, 1.18
million events): the step in flight took the stream, for 118 s and 54 s (above). The soak that follows is the
Tempest's: 1.000 events per change undrained, 0 drained. The Cosco's ticks are the same in both arms.

**The machine.** All of these runs held the shared lock and none ran alone. Other jobs on the VM that did not hold the lock
ran during these hours (other agents' builds and tests), and I did not record which: the load average over the last
minute when the console sent the build command was 2.3 to 5.2 (part of that is the run's own Gradle build and server
boot) and 1.4 to 2.6 when the run ended. The runs are slower than the Tempest and Cosco
tables of "On a dedicated server" above, which were measured earlier on the same VM: idle p50 15.0 to 17.7 ms against
11.0 to 12.1 on the Tempest, 25.5 to 26.1 against 18.3 to 18.6 on the Cosco, the physics thread 11.6 to 12.8 % against
9.2 to 9.9 %, the server thread 10.0 to 11.6 % against 8.1 to 8.7 %. The run with no soak and the drain off shows the same
(idle p50 15.2 ms, physics thread 12.5 %, server thread 10.7 %), and so does the code this branch is based on,
`b4de350`, with none of this change, run the same way (no soak) on the same day, in the runs
`evidence/soak/base-*`: Tempest idle p50 15.4 and 14.8 ms, physics thread 11.9 % both times, server thread 10.8 and
10.3 %; Cosco idle p50 25.8 ms, physics thread 12.1 %, server thread 15.1 %. So today's VM is 30 to 40 % slower than
when the earlier tables were taken, for a reason I cannot establish (other jobs, the host), and neither the adapter
change nor the soak adds anything to the idle tick that these runs can see. The runs of `b4de350` also show the
stall below (one Tempest run, 162.6 s; the Cosco, 52.4 s; the other Tempest run, 2.0 s). The comparisons in this section are between runs of the same day, with the load each saw recorded beside it.

**Why the controller is not turned back on to drain.** The one option that needs no implementation class was
measured against the real pinned controller, in process (`verification/issue-338-drag-queue/`; two runs, 2026-10-03,
on this VM, `-Xmx2G`). The Tempest's 243,707 blocks are fed to it as block-change events in the order the scenario
streams them, and its own `physTick` is called as the physics thread calls it, with a stub physics body, every block a
full cube and one thread, so it is the controller's own work and not the engine's:

| Phase | Run 1 | Run 2 |
|---|---|---|
| Controller on while the hull streams in, a physics step per 5,461 changes, until her bound reaches 2,000,000 cells (69% of the hull): 31 steps | 231.8 s; the worst, 15.9 s | 202.6 s; the worst, 12.7 s |
| Controller off, the other 74,416 events queued: one physics step | 0.035 ms | 0.042 ms |
| **Controller back on, that backlog: one physics step** | **160.5 s** | **167.8 s** |
| Then, nothing queued, the ship moving at 10 m/s: a step | 7.0 ms on average, 28.7 ms at most | 8.5 ms on average, 31.4 ms at most |
| A backlog of 1,000 events on the finished hull | 3.9 s | 4.4 s |
| 3,456 events (a cycle of the soak) | 4.7 s | 5.7 s |
| 10,000 events | 8.4 s | 11.7 s |

The drain applies each event to the controller's maps with a scan of the face sets, so it costs in proportion to the
hull as well as to the backlog, and a periodic re-enable would stall the physics thread for seconds a cycle and pay
the walk the capital rule exists to avoid, three steps a tick. With nothing queued and the ship at rest in still air a
step returns early; the walk is what a moving hull pays. These are not live-server numbers (a live server's
physics thread shares the machine, its blocks are not all cubes, and the harness has no engine), and I did not run a
periodic re-enable on a live server: the harness is an order-of-magnitude argument, and it is a large one. The live
runs agree on the direction: with the controller on, the Tempest's physics thread ran at 24% of a core against 9%
(above), and the stall after the switch-off, in which the controller is on for a step, is the live example of what a
controller applying a backlog does to the physics thread.

**What this does not show.** Two runs an arm on a shared VM. 240 cycles are 829,440 block changes in eleven minutes;
the days a flagship would live are an extrapolation at 70 bytes a block changed, and nothing here ran for hours. The
drain leaves alone the maps the controller built while it was still on (below the capital size, while the hull streamed
in), which show in the soak's `Vector3i` count as the 54,000 to 164,000 the heap holds beyond the queue's, and which are
stale afterwards (ADR-0082 D10); and the queue of wind impulses, which only a weather mod fills. The flood was seen
live once. The client is not involved. The budget is per ship, and a fleet of capital hulls is not measured.

**What was run for Issue #338**, with the result and what was not run:

@@WHATWASRUN@@

## Live runs

All of these ran on this VM, on the code below, not on a newer one.

Every command, the result it gave, and what was **not** run. The build, the capital tests, the smokes, the tour and
the fleet runs were made on `b37d925`'s code; the dedicated-server runs were made at `e8ecbdc` (the first commit with
the wide base). The commits after those change documents, ADR-0106 and the tour harness, and one player-facing string:
`40a4ce7` changes the picker card's "242,000 blocks" to "244,000" (the build is 243,707) and the same figure in
`AGENTS.md`, ADR-0082 and `docs/quick-combat-scenarios.md`. That commit was checked by the picker's tests
(`ScenarioShipChoiceTest`) and `checkFormat` here, and by GitHub's full CI (below), not by a second local run of the
chain.

| What | Command | Result |
|---|---|---|
| Build and every gate under it | `./gradlew --offline build` | `BUILD SUCCESSFUL in 8m 46s`; 2,394 tests in the root `test` task, 0 failures, 0 skipped. `checkFormat`, `checkArchitectureSources`, `checkArchitectureBytecode`, `checkLifecycleEvidence` and `checkForceEvidence` were `UP-TO-DATE` (their inputs were unchanged since they last passed on this branch); `verifySelectedPins` ran and passed |
| Capital scenario tests | `./gradlew --offline capitalScenarioTest` | `BUILD SUCCESSFUL in 8m 49s`; 14 tests in 8 classes, 0 failures: the sandbox, fleet, steady-state, tick-cost, duel and forward-fire tests over both hulls, `SandboxCoscoSlowStreamTest`, and `SpawnTempestCapitalTest` |
| Dedicated server boots | `scripts/dedicated-server-smoke.sh` | `PASS: dedicated server booted and shut down cleanly` |
| Development client starts | `scripts/client-smoke.sh` | `PASS: development client started, rendered, and was stopped without errors` (audio unavailable on this host; Minecraft disabled sound and went on) |
| Her cost on a dedicated server, no client | `CAPITAL_HEAP=4G scripts/capital-hull-server-compare.sh tempest sandbox` (3 runs), `... tempest spawn`, the same at `3G`, the same with aerodynamics on; `CAPITAL_HEAP=6G scripts/capital-hull-server-compare.sh cosco sandbox` (2 runs) | The tables above. Exit 0 means the script's own checks held: the scenario built, settled, flew and stopped cleanly |
| Real client, the whole tour | `verification/uss-tempest/capture.sh` | **50 of 50 checks**, exit 0: picker, build, 44 frames, Tactical Banks, the Master Systems Display, and all twelve maneuvers measured (the flight table above). Launch to briefing 52 s; at rest after 4.5 s. Film: `uss-tempest.mp4` |
| Real client, fleet | `FLEET_TEMPEST_COUNT=8 FLEET_TEMPEST_RENDER=12 verification/fleet-tempest/capture.sh` | **21 of 21 checks**, exit 0; setup 69 s; at rest after 4.3 s; ticks in the fleet table above. Film: `fleet-tempest.mp4` |
| Real client, the Cosco's fleet, for the comparison | `FLEET_COSCO_COUNT=8 FLEET_COSCO_RENDER=12 verification/fleet-cosco/capture.sh` (three runs) | Exit 0 each time; the three rows in the fleet table above, two of them slow for a reason I could not find |

The first `./gradlew --offline build` of the final check exited 1 with "Could not write XML test results": the
session-start hook (`.claude/hooks/session-start.sh`) was running its own `./gradlew build --no-daemon` in the same
tree at the same moment, and the two builds overwrote each other's result files. I stopped the hook's build, ran the
chain again alone, and the numbers above are that run. It was not a test failure.

GitHub's own CI ran all four of its jobs on `b37d925` and again on `40a4ce7`, and all four passed both times: `Repository integrity`,
`Build, checks, and unit tests`, `Headless dedicated-server smoke` and `Issue 134 client smoke and hull evidence`.

**Not run.** `scripts/torpedo-cascade-smoke.sh` and `scripts/gate-failure-experiments.sh` (this change touches neither
script, and I did not run them); the other `verification/` harnesses; a real client with a GPU. The
Tempest's tour and fleet films are llvmpipe renders, so their frame rate is choppy and their interiors dark; they show
what happened, not how it looks on a graphics card.

## Running her

```
# a development world, as an operator (permission level 4), under -Dvoidcraft.devCommands=true:
/voidcraftdev scenario sandbox ship tempest              # builds her beside you, crewless, with a drone off her bow
/voidcraftdev scenario fleet ship tempest 8              # her against 1-8 corvettes
/voidcraftdev ship spawn tempest                         # her alone, beside the player
/voidcraftdev scenario stop

./gradlew runServer -Dvoidcraft.devCommands=true -Dvoidcraft.runHeap=4G
# run/config/valkyrienskies/vs-core-server.toml: shipLoadDistance = 400.0, shipUnloadDistance = 480.0
```

Valkyrien Skies' default load distance (128 m) is shorter than she is (259 m): raise it as the live harnesses do, or
her far end unloads. The mod never edits the configuration.

The live checks:

```
verification/uss-tempest/capture.sh               # the client tour (needs JDK 17, Xvfb, ffmpeg)
FLEET_TEMPEST_COUNT=8 FLEET_TEMPEST_RENDER=12 verification/fleet-tempest/capture.sh
scripts/capital-hull-server-compare.sh tempest sandbox      # dedicated server, with the tick probe and JFR
scripts/capital-hull-server-compare.sh tempest spawn
scripts/capital-hull-server-compare.sh cosco sandbox        # the same for the Cosco, for the table above
```

## What proves it

On every `./gradlew build` (the `cosco` package's static tests run over both hulls and read each hull's expectations
from `HullExpectations`):

| Test | What it holds |
|---|---|
| `CoscoOutputPinTest` | the Cosco's blocks, in section order, with a full-width CRC, at length 200 (124,543 blocks, `158f4a7d`), 230 (164,579, `c35a6f00`) and 520 (1,180,242, `ea9173d2`), equal to the generator before the Tempest (commit `0b7291f`); one block moved fails it. The Tempest's digest (243,707 blocks, `beba71cf`) is pinned the same way, as a tripwire on accident; a Cosco plan that cannot hold its length is refused by name |
| `CapitalHullCountsTest` | each hull's size, blocks, sections, plan counts and components by type, as this document and `docs/uss-cosco.md` quote them |
| `CapitalNamedLossesTest` | what the plan asked for and could not place, the rooms left bare, a camera on every face, a sensor ahead and astern, a pair of emitters in every shield generator room, eleven shoulder retro engines a side, every zone short of a gravity generator named |
| `CapitalFamilyInvariantsTest` | "the same ship" as ratios (saucer, secondary hull, nacelles, neck, aspect), bounded deviations for the human-scale floors, structure (every region present, nacelles apart, bridge on the crown, neck joins), and a plan that refuses a length it cannot hold |
| `CoscoHullDimensionsTest`, `CoscoSilhouetteTest`, `CoscoLetteringTest` | the Tempest's 200,000–250,000 blocks, extents, palette, silhouette and lettering |
| `CoscoZonesTest`, `CoscoWalkabilityTest`, `CoscoSystemsReservationTest`, `CoscoComponentTypesTest` | zones, walkability, every reserved cell holds its system, discovery agrees with the sandbox |
| `CoscoPowerTest`, `CapitalSinglePointOfFailureTest`, `TempestSinglePointOfFailureTest` | one network with the ties closed, two with them open; every zone and plant lost in turn |
| `CoscoPropulsionTest`, `CoscoShieldsTest`, `CoscoMagazineAssociationTest`, `CoscoLineOfFireTest` | the flight table, four capital emitters on every face, each tube fed by its own magazines, a clear line of fire on every bearing |
| `ReservationLedgerTest`, `DrydockSupportsTest` | a cell is reserved for one thing (a conflicting duplicate fails the plan, an idempotent repeat is counted); each hull's six pylons are where they were, and her centre of mass is inside her base with margin |
| `CapitalHullInventoryTest`, `CapitalHullBoundTest`, `VsCapitalAerodynamicsTest` | the aerodynamics cutoff of ADR-0082's Amendment 1, over every generated hull and at its boundary |
| `ShipSpawnServiceTest`, `ScenarioShipChoiceTest`, `RestWatchTest` | every spawn `Kind` is built by its own steps, the picker's three ships, the rest watch (including a frozen body, a late release, and ticks replayed by a server that fell behind) |

In its own task, `./gradlew capitalScenarioTest` (4 GB heap, `@Tag("capital")`): `SandboxCoscoIntegrationTest`,
`FleetCoscoIntegrationTest`, `CoscoSteadyStateTest` and `CoscoTickCostTest` run over both hulls, and
`SpawnTempestCapitalTest` streams a spawned Tempest in and checks her doors, beam mounts and consoles.
