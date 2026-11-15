# The USS Tempest

The USS Tempest (NCC-1803, [Issue #337](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/337), under
[#269](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/269)) is the [USS Cosco](uss-cosco.md)'s smaller
sister: the same saucer, neck, secondary hull and two nacelles on pylons, the same kinds of capital-class systems
and weapons, at about a fifth of the blocks. The Cosco takes about three minutes and 6 GB of heap to set up
(ADR-0069, ADR-0097); the public-alpha roadmap (#311, #335) recommends keeping her off a first public server.
The Tempest is the capital ship that fits there.

She is the same generator at another length. `HullProfile.TEMPEST` is `CoscoHull` drawn at length 256 with a
few human-scale floors ([ADR-0110](decisions/0110-capital-hull-profiles-and-the-uss-tempest.md)); what a smaller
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
| Blocks | **243,709**, in 304 sections | 1,180,244, in 1,334 sections |
| Voxel bound (the extent Valkyrien Skies keeps) | 2,950,010 cells | 21,702,408 cells |
| Mass, as Valkyrien Skies reports it | 2.51 × 10⁸ kg | 1.195 × 10⁹ kg |
| Plan | 15 decks, 401 rooms, 21 pressure zones, 9 stairwells, 8 airlocks, 13 lift banks | 29 decks, 2,310 rooms, 30 zones, 11 stairwells, 8 airlocks, 15 banks |
| Components discovered from her blocks | **16,653** | 41,293 |
| Planning time (off the server thread, dedicated server) | 5.2–5.5 s | 16.3–16.4 s |

She sits inside the owner's 200,000–250,000 window with a 2.5% margin to the top. The length was chosen from
generated counts: the shipped generator builds the Tempest at 252 (240,542 blocks), 254 (241,202), 256 (243,707),
258 (249,765) and 260 (254,410), and refuses anything shorter than 252 (ADR-0110 D5). Those were taken before the Lumen
computer fit-out (ADR-0136) added her two computer cores: at 256 she is now 243,709 blocks.

## Decks

Deck 1 is the top of the bridge module; deck 15 is the keel. Decks are five blocks apart.

| Deck | Floor y | Hull parts | What is there |
|---:|---:|---|---|
| 1 | 72 | bridge module | **Main bridge** (all eight consoles, main viewscreen), ready room, conference room |
| 2 | 67 | saucer, nacelles | science labs, offices, briefing rooms, officers' quarters; life support and systems rooms; nacelle engine rooms and reactor plants; damage-control workshops |
| 3 | 62 | saucer, nacelles | the captain's quarters, crew and officers' quarters, lounges; nacelle engine rooms, plants and life support |
| 4 | 57 | saucer, nacelles | mess hall, sickbay, four transporter rooms, gymnasiums, impulse engineering, escape pod bays; nacelle engine rooms |
| 5 | 52 | saucer | the Computer Core room (two of its three decks) with the ship computer's two cores, stellar cartography, arboretums, observation lounges, a reactor plant, shield generator rooms, the forward torpedo room |
| 6 | 47 | saucer, neck | quarters, offices, briefing rooms, lounges |
| 7–9 | 42–32 | neck | turbolift banks, stairs, crew quarters, offices, lounges and briefing rooms |
| 10 | 27 | secondary hull | quarters, offices, science labs, damage-control workshops |
| 11 | 22 | secondary hull | **Battle bridge** (all eight consoles), the aft torpedo room, life support and systems rooms |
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
  nacelles, and the warp core). 14,144 conduit blocks (13,959 before the computer fit-out's two cores were fed).
  Two buses that never touch, joined by 91 cross-ties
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
- **The ship computer** ([ADR-0136](decisions/0136-lumen-ship-computer.md), [`lumen.md`](lumen.md)). Two
  `voidcraft:computer_core` racks on the floor of her Computer Core room (deck 5), one on each bus, six cells apart,
  as on the Cosco ([`uss-cosco.md`](uss-cosco.md), "Her systems").
- **Bridges.** Two, each with the eight consoles (the seven and, since the Lumen computer fit-out, a Computer
  Station opposite Damage Control) and a main viewscreen.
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

Flown in a real client (`verification/uss-tempest/capture.sh`, on `d15077c`, the merged head with the #390 clamp fixes: 57 of 57 checks),
**all twelve maneuvers moved her the way they name**, measured from the pose the client draws and asserted in their own
sense. She is held level on her drydock until the first of them, so the first, `up`, starts from a level hull (it was
measured from one that had crept to −1.4° and −1.7° and 4.9 m aside in the run before):

| Maneuver | Held | Moved | Rotated |
|---|---:|---|---|
| up | 300 ticks | 111.7 m, 109.1 m of it up | none (yaw −0.2°) |
| back | 200 | 523.6 m astern | none |
| port | 200 | 156.8 m, all of it to port | none (yaw −0.3°) |
| starboard | 200 | 130.0 m, all of it to starboard | none (yaw +0.2°) |
| yaw left | 400 | 57.6 m (a turning arc) | +125.7° |
| yaw right | 400 | 60.4 m | −123.5° |
| pitch up | 100 | 18.0 m | +20.9° |
| pitch down | 100 | 18.3 m | −20.8° |
| roll left | 100 | 11.8 m | −23.5° |
| roll right | 100 | 11.0 m | +23.3° |
| down | 100 | 31.9 m, all of it down | none |
| forward | 120 | 214.0 m along her bow | none |

The holds differ, and she coasts between them (nothing brakes a capital hull but Emergency Stop), so the distances do not
compare between maneuvers or between runs: the same keys moved her 1,924 m astern, and 145.5 m up, in the run on `d25c16f` before
the #390 clamp fixes, and 523.6 m and 111.7 m now. The tour shows each key moves her on its own axis, which is what its checks
assert; it does not measure distances. The server had her level (0.00°) and pinned by the clamps at every one of 24 answers
before the first maneuver, and the first maneuver freed her.

## What she gives up

A 256-long hull cannot keep everything a 520-long one does, and says so. Every request the plan cannot satisfy is
*placed*, *relocated* (a named adaptation), or *named*; `HullExpectations` asserts the exact set, so one cannot
appear or go away unseen. The first version of this claim was not true: a review found a lot that had been lost
without a trace (see ADR-0110 D3), and what it found was placed or named.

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
a shield generator room 1, spare-parts stores 2, storage 1, a transporter room 1. The Cosco has 107 of 2,310 (4.6%).
Rooms are decoration; every system in a bare room is there.

**Not on her, as on the Cosco:** missile racks, EWAR, hangar bays and docking clamps (#303, #304), a capital tractor
emitter (#289), and stocked workshops. Her shuttle bay and her hangar are rooms with great doors, not ADR-0076
hangar bays.

## Her rest pose on her drydock

The scenarios stand a capital hull on six drydock pylons while she is built, held still. The Cosco is then let go and
comes to rest level, and is left alone: in six dedicated-server runs (`-Xmx6G`) she was called at rest 16.6 to 19.3 s
after the release, level to 0.07° at most, and her anchor was 3 to 4 cm from where it was first read two minutes later.
**The Tempest is not let go.** Her drydock clamps keep her
held, level, exactly where her build left her, until the first thrust Voidcraft publishes for her frees her
([ADR-0110](decisions/0110-capital-hull-profiles-and-the-uss-tempest.md) D9, amended by
[#340](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/340)); and her pylons stop four blocks short of her plating,
so she stands over them and not on them. This section says why, what was measured, and what is and is not fixed.

### What happened when she was let go

Her centre of mass is as high over her keel as the Cosco's, over a base a fifth as wide. On the Cosco's arrangement of
pylons (saucer pylons at 0.28 of the saucer's radius, keel pylons six cells either side of the centre line) she rocked
by ±3°, or rested pitched by up to 12°, or rested level, from one run to the next. The wide base ADR-0110 D9 describes
(saucer pylons at 0.45, keel pylons twelve cells out, compact plans only) fixed the worst of that, and #337 reported her
level in each run it made. Issue #340 measured it over more runs with `scripts/capital-rest-pose.sh`, which reads the
server's own `inspect flight` every four seconds after the briefing, on #337's code (`-Xmx4G`, a dedicated server with
no client). Evidence: `verification/capital-rest-pose/tempest-free-before.txt` and `tempest-free-poses.txt`.

| Run (dedicated server, `-Xmx4G`, no client) | Window | Setup | Called at rest | Pose at the first sample | Largest tilt | Anchor moved | Heading turned | Fastest | Heap peak |
|---|---|---|---|---|---|---|---|---|---|
| 1, packed ice | 300 s | 68.3 s | 6.1 s | pitch −0.20°, roll 0.00° | 0.40° | 0.68 m | 0.9° | 17 mm/s | 1,945 MB |
| 2, packed ice | 150 s | 46.5 s | 5.0 s | −0.20°, 0.00° | 0.37° | 0.69 m | 0.9° | 32 mm/s | 1,455 MB |
| 3, packed ice | 150 s | **138.2 s** | **not at rest after 60 s** | **−1.43°, −1.59°** | **2.21°** | 0.84 m | 0.9° | **1.39 m/s** | 1,597 MB |
| 4, packed ice | 150 s | 109.8 s | 27.1 s | −0.20°, 0.00° | 0.36° | 0.69 m | 0.9° | 15 mm/s | 1,367 MB |
| 5, packed ice, four busy processes | 150 s | 62.0 s | 5.5 s | −0.20°, 0.00° | 0.36° | 0.69 m | 0.9° | 40 mm/s | 2,056 MB |
| 6, packed ice, four busy processes | 150 s | 164.5 s | 21.1 s | −0.19°, 0.00° | 0.36° | 0.69 m | 0.9° | 14 mm/s | 1,878 MB |
| 7, **stone** pylons | 120 s | 74.3 s | 6.1 s | −0.15°, 0.00° | 0.35° | 0.68 m | 0.9° | 18 mm/s | 1,767 MB |
| 8, **stone** pylons | 120 s | 56.6 s | 4.4 s | −0.16°, 0.00° | 0.37° | 0.67 m | 0.9° | 20 mm/s | 1,539 MB |

What that says:

- **Level at the call; not still after it.** In the seven runs that came to rest, the rest watch called her at rest after
  4.4 to 6.1 s (21 and 27 s when the server was slow), level to 0.15 to 0.20°. Then she slid, and it was the same slide in
  all seven to the centimetre: 0.67 to 0.69 m and 0.9° of heading over the next forty seconds, at up to 40 mm/s (the rest
  watch's limit is 10 mm/s, which she was over for seconds, after the watch had stopped looking), and then nothing:
  v = 0.000 for the rest of the window, four minutes of it in run 1 (`tempest-free-poses.txt`).
- **The pylon is not the cause.** Two runs on pylons of stone (friction 0.6 in Valkyrien Skies' datapack, against packed
  ice's 0.02) slid her 0.68 m and 0.67 m, 0.9°: the same as ice to the centimetre. ADR-0110 D9 recorded stone as having
  not helped on the narrow base; it does not help on the wide one either.
- **It is not CPU load.** Two runs with four busy processes beside the server (the client harnesses' integrated server
  shares four CPUs with a software renderer) slid her 0.69 m and 0.9° as well, with a setup of 62 s and 164 s.
- **Run 3 is what the client found.** The server fell 646 ticks (32 s) behind in the minute after the release. She was not
  at rest after sixty seconds, stood pitched −1.43° and rolled −1.59° at the first sample, 4.8 m from where she was built,
  and was still moving at up to 1.4 m/s. The client tour's numbers when it first flew her were −1.4°, −1.7° and 4.9 m. So
  what the client tour saw is not an artefact of the client, and not the harness's bookkeeping: a dedicated server with no
  client reproduces it, in one run in eight here. It is Valkyrien Skies' contact solver on six one-metre columns, and a
  server that stalls while she is being let go is when it goes wrong most (the client's integrated server, sharing four
  CPUs with a software renderer, is one that stalls). Four busy processes beside the server did not do it by themselves
  (runs 5 and 6).

So the claim this document made before ("all six dedicated-server runs rested level to under half a degree") was true of
the call and not of what followed it, and not of a server that fell behind.

### What holds her now

**`DrydockClamp`** (`CoscoSandbox.letGo`). A hull whose profile asks for it (`HullProfile.clampedOnDrydock()`, the
Tempest) is not released after her build. The hold her streamed build gave her (`ScenarioStage.holdStill`, Valkyrien
Skies' public `ServerShip.setStatic`) is kept, so she stays at the pose she was assembled in: level, above her pylons, with
the places the briefing names exactly where it says. The P10 frame observer lets her go before the first actuator frame
Voidcraft publishes for her that carries a force or a torque (at least 1 N or 1 N·m; she weighs 2.5 × 10⁹ N). Helm,
autopilot, ENGAGE ALL and tractor pulls use that frame. Weapon damage does not apply a physical impulse, so a fleet shot
can damage her while the clamp still holds her. Nothing else lets her go until `scenario stop`.

**Her pylons stop short of her.** Holding her level was not enough. A level Tempest resting on pylons that touch her
plating does not answer the Helm on a dedicated server: the engine is given a force of 1.8 times her weight, reports her
neither static nor asleep, and she moves 0.2 m in 24 s. (The earlier statement here, that "every maneuver after it moved
her the way it names", was measured from a hull that had crept tilted, which is not the same thing; see the first row of the
clearance table below.) The drydock therefore raises a clamped hull's pylons `CoscoSandbox.CLAMP_CLEARANCE_BLOCKS` = 4 blocks short of her
plating. The clearance was chosen on this, one dedicated-server run per row unless said, `up` held for 24 s after a 30 s
window, with the runs on which the engine's physics thread was behind the server (Valkyrien Skies' "Too many game frames
in the game frame queue" warning) set aside because the pose and the static flag they report lag by the length of the queue:

| Pylons stop … short of her plating | Held for the window, then `up` for 24 s |
|---|---|
| 0 (touching, as before): clamped, and clamps off | **rose 0.2 m** in both, with the force in the engine and the body free; no lift |
| 1 | not counted: the physics thread was 55 warnings behind and never showed her freed |
| 2 | rose 193 m, but rolled −2.18° and was kicked 36 m aside by the pylons as she left them |
| **4** (two runs) | **rose 232 m and 224.5 m, roll 0.00°, 0.4 m and 0.0 m aside** |
| 6 | rose 223.7 m, no roll, no sideways motion (a second run was not counted: 54 warnings) |
| none at all (a temporary hook, not committed) | rose 226 m, clean |

Four is the smallest clearance that was clean, with two blocks of margin over the one that was not. It is a measured
choice, not a derived one; I do not know why a hull in contact with six one-metre columns will not rise against 1.8 g of
lift, and a root cause would replace this number with a reason.

**What Issue #340 measured.** `scripts/capital-rest-pose.sh tempest` on that code: a fresh dedicated server per run
(`-Xmx4G`), the one build command, the pose read every four seconds for 120 s after the briefing, then `up` held for 24 s.
Fourteen runs: two batches of six (A, B), then two with four busy processes beside the server (L). Evidence:
`verification/capital-rest-pose/tempest-held.txt`.

| Run | Setup | Pitch, roll at the first sample | Largest tilt in 120 s | Anchor moved | Static in every sample | `up` raised her in 24 s | Heap peak | Physics-thread warnings | Verdict |
|---|---|---|---|---|---|---|---|---|---|
| A1 | 70.4s | +0.00°, +0.00° | 0.00° | 0.11 m | yes | 224.3 m | 2,773 MB | 61 | inconclusive (stale first sample) |
| A2 | 43.3s | +0.00°, +0.00° | 0.00° | 0.00 m | yes | 226.9 m | 1,868 MB | 0 | inside |
| A3 | 43.4s | +0.00°, +0.00° | 0.00° | 0.00 m | yes | 226.9 m | 1,679 MB | 0 | inside |
| A4 | 42.3s | +0.00°, +0.00° | 0.00° | 0.00 m | yes | 226.1 m | 1,674 MB | 0 | inside |
| A5 | 43.3s | +0.00°, +0.00° | 0.00° | 0.00 m | yes | 226.8 m | 1,577 MB | 0 | inside |
| A6 | 62.1s | +0.00°, +0.00° | 0.00° | 0.11 m | yes | 227.2 m | 1,991 MB | 37 | inconclusive (stale first sample) |
| B1 | 44.3s | +0.00°, +0.00° | 0.00° | 0.00 m | yes | 226.4 m | 1,832 MB | 0 | inside |
| B2 | 42.2s | +0.00°, +0.00° | 0.00° | 0.00 m | yes | 227.1 m | 1,709 MB | 0 | inside |
| B3 | 43.3s | +0.00°, +0.00° | 0.00° | 28.66 m | yes | 227.1 m | 1,271 MB | 95 | inconclusive (stale first sample) |
| B4 | 43.3s | +0.00°, +0.00° | 0.00° | 9.51 m | yes | 226.8 m | 1,458 MB | 39 | inconclusive (stale first sample) |
| B5 | 43.3s | +0.00°, +0.00° | 0.00° | 0.00 m | yes | 226.9 m | 1,461 MB | 0 | inside |
| B6 | 43.3s | +0.00°, +0.00° | 0.00° | 0.00 m | yes | 227.2 m | 1,630 MB | 0 | inside |
| L1 (four busy processes) | 59.9s | +0.00°, +0.00° | 0.00° | 0.00 m | yes | 226.9 m | 2,163 MB | 0 | inside |
| L2 (four busy processes) | 60.0s | +0.00°, +0.00° | 0.00° | 0.00 m | yes | 226.3 m | 1,946 MB | 0 | inside |

- **Level, and held, in every sampled run.** Pitch and roll read 0.00° in every sample of every run (tolerance 1.0°),
  static was true in every sample, and speed and spin were 0 in every sample. That is fourteen of fourteen for the
  sampled static and level state; only ten position series are conclusive on the strict reading below. She has no rest
  time to report, because she is not let go (the scenario's "at rest on her drydock after" beat is never logged for her).
- **She stands in the same place every time.** The last window sample of all fourteen runs is the same pose to the
  centimetre: (−0.10, −7.79, 192.99).
- **`up` frees her and lifts her clear.** Every run's `up` raised her 223 to 228 m in 24 s with no roll, and the engine
  reported her free in the first sample.
- **Setup is 42 to 70 s** (60 s with four busy processes), with no rest wait; the free release's setup on #337's code
  was 46 to 165 s in the table above. Heap peaked at 1.3 to 2.8 GB of the 4 GB.
- **Four runs are marked inconclusive, and I set the marking after seeing them.** A1, A6, B3 and B4 are the runs in which
  Valkyrien Skies' physics thread fell behind the server (37 to 95 "Too many game frames in the game frame queue"
  warnings). Their first samples are older frames, (−0.18, −14.31, 193.07) in A1 and A6 and a different one in each of B3
  (−0.86, −18.73, 164.34) and B4 (−0.54, −15.47, 183.49), which the reader then caught up from to the pose all fourteen
  runs end on. The script as first run compared every sample with the first, so it read these four as **drifted 0.11 m,
  0.11 m, 28.66 m and 9.51 m and exited 1** (the original output is in `tempest-held.txt`). A held body cannot drift: in
  every sample of all four she is static, with speed 0 and spin 0, and her last three samples are one pose. So the
  script now says **INCONCLUSIVE** for a held hull whose pose comparison fails only in a run whose reader lagged, with
  the strict reading in the verdict, and exits 3 rather than 0 or 1. That is a change to the measuring tool made after
  its first results, for a reason I have stated; it does not change what a creeping hull would show (a speed, a spin or a
  cleared static flag in some sample, which is still a failure), and it does not turn the free release into a pass (it
  applies to held hulls only). Ten runs are inside on the strict reading; the other four cannot be read on pose.

The free release, on the same code with `CAPITAL_REST_CLAMP=off` (so her pylons reach her plating and she is let go):

| Run | Setup | Called at rest | Pose at the first sample | Largest tilt | Anchor moved | Fastest | `up` raised her in 24 s | Heap peak | Verdict |
|---|---|---|---|---|---|---|---|---|---|
| F1 | 97.7s | 28.5s | -0.20°, -0.00° | 0.38° | 0.69 m | 23 mm/s | 0.2 m | 1,447 MB | drifted 0.69 m; `up` raised her 0.2 m in 24 s, under 5 m |
| F2 | 46.3s | 4.8s | -0.20°, -0.00° | 0.37° | 0.69 m | 18 mm/s | 0.2 m | 1,486 MB | drifted 0.69 m; `up` raised her 0.2 m in 24 s, under 5 m |
| F3 | 47.3s | 5.1s | -0.20°, -0.00° | 0.38° | 0.69 m | 19 mm/s | 0.2 m | 1,507 MB | drifted 0.69 m; `up` raised her 0.2 m in 24 s, under 5 m |

Three of three outside, as they were before the clamps (the first table): called at rest after 28.5, 4.8 and 5.1 s,
level to 0.38° at the call, then the same slide (0.69 m and 0.9° of heading, at up to 23 mm/s). And in all three the
Helm's `up` raised her **0.2 m in 24 s**: a level Tempest let go on pylons that touch her does not rise, where the
Cosco on the same kind of pylons rose 223 to 228 m in each of six runs. These are the control, expected to exit 1: the
script fails them on the slide and on the lift.

**Why this and not the alternatives.**

- **A different support geometry** is what D9 already did, and the evidence above is that no arrangement tried holds a free
  Tempest still. A base of fourteen columns left her stuck on her pylons with several flight axes dead; stone pylons did
  not change the slide; the wide base is level at the call and slides after it. A pad shaped to her keel was not tried:
  the contact is between a hull block and a one-metre pylon top, and nothing in the measurements says a better-shaped
  pad would stop a slide that a column of stone did not.
- **Holding her after she rests** (release, wait for rest, hold again) was the first design, and it was dropped on the
  server-stall run above: a hull that is released can come to rest tilted by 2° and 4.8 m aside, and then there is no
  level pose to hold. Not releasing her removes the dependence on how the server was doing at the moment of release.
- **The Cosco is untouched.** Her pylons hold her level, her rest is pinned, and she is let go as she was.

**What it costs.** While she is held she is immovable: another ship that collides with her bounces off, and nothing that is
not an actuator frame (Voidcraft applies none for a weapon hit) would have moved her anyway. A hull whose pilots have not
yet pushed her does not drift, sag or settle, which is the point. Once the first thrust has freed her she is the free body
she always was. With `-Dvoidcraft.scenario.drydockClamp=off` the server does not hold her and does not shorten her pylons:
she is let go and left to rest as in the first table (`CAPITAL_REST_CLAMP=off scripts/capital-rest-pose.sh tempest`), and
a Helm `up` then moves her 0.2 m. Anything that lets her go on her pylons by another route gets that.

### The tolerance, and the measurement that holds it

`RestPose.LEVEL_TOLERANCE_DEGREES` is **1.0°** of pitch and of roll (4.5 m end to end over her 259 m). Every free rest
measured above was inside 0.4° at the call, and the worst tilt seen on the wide base in those dedicated-server runs was 2.2°, so a bound between them separates a
hull that rests level from one that does not. `scripts/capital-rest-pose.sh <cosco|tempest> [runs]` (default six) boots
a dedicated server per run, builds the hull with the one command, samples her pose for 120 s, flies her with `up`, and fails
(exit 1) on any conclusive run that is outside: more than 1° of pitch or roll, her anchor more than 0.1 m from its first sample or
faster than 0.05 m/s, a Tempest that is not held (or a Cosco that is), a Tempest that was let go with her clamps on, a Cosco
that does not come to rest in 60 s, or an `up` that does not lift her 5 m. It prints the tolerance it used and, per run,
how many "Too many game frames" warnings the engine's physics thread gave. A held run whose pose comparison is unreadable
because the physics reader lagged is reported as INCONCLUSIVE and exits 3, not as a pass.
For a held Tempest, the current harness first records preflight inspections until two consecutive physics frames have
consumed their published frames and report the same static pose within 0.1 m. It then starts the full 120 s rest window;
preflight poses stay in the log and are excluded from window drift. If physics does not synchronize within 90 s, the run
fails. This guards the brief spawn handoff that Issue #390 found even without a Valkyrien Skies lag warning (published
frame 603 versus consumed frame 27 in one raw run). The historical #340 table above used the earlier immediate window.
The current summary requires the full timed window, its expected pose count, and a successful server task before it can
report a pass.

### Both hulls, over N dedicated-server runs

**N is six per hull** (the script's default, `scripts/capital-rest-pose.sh <hull> 6`). Why six: it is what four-minute
dedicated-server runs of a 244,000-block hull and a 1.18-million-block hull on a shared four-CPU VM allow without
stalling every other job on the machine (the Cosco's six took 46 minutes), and it is enough for what these runs are
for. They are a regression guard on a mechanism, not an estimate of a rare event: the free Tempest failed outright in one
run of eight, so six runs of a defect that frequent would show it only about half the time (1 − (7/8)⁶ = 55%), and I
do not claim they bound a failure rate. What makes the held Tempest's pose trustworthy is that it is a rigid body's
static flag, which `DrydockClampTest` and the capital integration tests hold; the runs show the flag working on a real
engine, in 14 boots (12 plain, 2 under load) here. The Cosco's six are her regression guard: her rest is pinned, and
she must keep coming to rest level in about 18 s.

The Cosco, six runs, `-Xmx6G`, on the same code (her profile does not ask for clamps, so she is let go and waited for
as before; evidence `verification/capital-rest-pose/cosco.txt`):

| Run | Setup | Called at rest | Pose at the first sample | Largest tilt in 120 s | Anchor moved | `up` raised her in 24 s | Heap peak (`-Xmx6G`) | Physics-thread warnings | Verdict |
|---|---|---|---|---|---|---|---|---|---|
| C1 | 222.8s | 16.6s | -0.05°, +0.00° | 0.07° | 0.03 m | 226.8 m | 2,694 MB | 25 | inside |
| C2 | 222.7s | 18.5s | +0.01°, -0.00° | 0.06° | 0.04 m | 224.8 m | 3,737 MB | 0 | inside |
| C3 | 240.5s | 19.3s | +0.01°, -0.00° | 0.05° | 0.04 m | 224.4 m | 3,421 MB | 9 | inside |
| C4 | 224.4s | 17.5s | -0.05°, +0.00° | 0.07° | 0.03 m | 223.2 m | 3,138 MB | 8 | inside |
| C5 | 228.2s | 17.9s | -0.05°, +0.00° | 0.07° | 0.03 m | 225.5 m | 3,858 MB | 0 | inside |
| C6 | 283.4s | 18.5s | -0.04°, -0.00° | 0.07° | 0.03 m | 227.7 m | 2,680 MB | 52 | inside |

| | Tempest (held, 14 runs) | Cosco (let go, 6 runs) |
|---|---|---|
| Rest time after the release | none: not released | 16.6 to 19.3 s (mean 18.1 s) |
| Pitch, roll | 0.00°, 0.00° in every sample | −0.05° to +0.01°, ±0.00°; largest tilt in a window 0.07° |
| Anchor moved in 120 s | 0 (ten runs; four unreadable, see above) | 0.03 to 0.04 m |
| `up` raised her in 24 s | 223 to 228 m | 223 to 228 m |
| Setup | 42 to 70 s | 223 to 283 s |
| Heap peak | 1.3 to 2.8 GB of 4 | 2.7 to 3.9 GB of 6 |

The Cosco's rest pose and rest time are what they were before this issue (15 to 16 s and pitch −0.03° to −0.06° in the
two runs the first version of this section quoted; 16.6 to 19.3 s and −0.05° to +0.01° here), and her generator output
is pinned by `CoscoOutputPinTest` and `DrydockSupportsTest`, both green in the full build. She lifts off her pylons with
`up` as a Tempest on touching pylons does not (223 to 228 m in every run), so the contact trouble is the Tempest's.

### What proves it

- `RestPoseTest`: the two angles, their signs, the 1° bound, against known rotations.
- `DrydockClampTest`: through the sandbox's real let-go step on a fake plate: a clamped hull is never released and no rest
  is waited for; a zero frame does not free her; the first force or the first torque does, once; a tilted build is still
  held and the beat says so; the Cosco and a clamp-off Tempest are let go as they always were, and a tilted release is
  reported to the player; a held hull's pylons stop `CLAMP_CLEARANCE_BLOCKS` short of her plating and a free hull's reach it.
- `SandboxCoscoIntegrationTest` and `FleetCoscoIntegrationTest` (`./gradlew capitalScenarioTest`, both hulls): the
  Tempest is held when the briefing arrives, with her six pylons the clearance short; a Helm `Up` through the production
  pipeline frees her; the Cosco is not held and her pylons reach her plating; and each hull is handed over inside the
  1.0° level tolerance, read from the Ship API's frame, which fails the test when a hull is not. (In process the fake
  world cannot tilt a hull by itself, so the tilted cases are `DrydockClampTest`'s and `RestPoseTest`'s; whether a real
  engine rests a hull level is `scripts/capital-rest-pose.sh`'s, which is not part of `build`.)
- `scripts/capital-rest-pose.sh`: the above on a real engine, N runs per hull.
- The client tour and fleet: see "Live runs".

### Why the rest wait is still there for the Cosco

`RestWatch` makes the Cosco's briefing wait until she has been seen to move and has then been under 1 cm/s and 0.0005
rad/s for three seconds of ticks *and* three seconds of the wall clock. The wall clock matters: the first version counted
ticks only, and a server that has fallen behind (one logged 496 ticks behind) replays ticks back to back while the physics
thread steps once, so sixty ticks in a row read one snapshot of a swinging hull at the top of its swing. The wait is bounded
at 60 s (`REST_LIMIT_TICKS`, 1,200 ticks; it was 90 s until `bed68e9`, and ADR-0097 and the tour's README went on saying
so until Issue #340 corrected them). It is also what
`CAPITAL_REST_CLAMP=off` measures for the Tempest, and the measurements above show where it stops being enough: it called
a sliding hull at rest, because 10 mm/s is not still.

## What she costs to run

Measured, not predicted. The comparison below is a historical #337 baseline from this VM (4 CPUs, 15 GB, no GPU,
JDK 17), with both hulls run one after the other using the same scripts. The later #340 held-pose runs are reported
above; the comparison measurements were not repeated on this pull request's combined head.

### On a dedicated server

`scripts/capital-hull-server-compare.sh <cosco|tempest> sandbox`: a fresh superflat world on a headless dedicated
server, the one build command, then windows of server ticks closed by `say` markers. The probe counts the **whole
server tick**: vanilla, Valkyrien Skies' server-thread work and Voidcraft together. Three runs of the Tempest and two
of the Cosco; the Tempest's heap was `-Xmx4G`, the Cosco's `-Xmx6G`.

**These were measured on #337's code, with the Tempest let go and waited for.** Since Issue #340 she is held on her drydock
clamps and the rest wait does not exist for her, so the "of which she took to rest" row (4.4 to 28.9 s) is gone from her
setup; "Her rest pose" has setup and heap from the earlier #340 held-pose runs. Her idle tick and her flying ticks were not re-measured on it, and the
fleet ticks below are #337's: the fleet runs on the held hull are in "Issue #340's runs" and in
`verification/fleet-tempest/README.md`, which make no timing claim either way.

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
`build/reports/<profile id>/tick-cost.csv`. These timings were measured on #337's code before #338 and #340:

| | Whole Voidcraft tick, idle (p50 / p95) | P5 power solve (p50 / p95) |
|---|---|---|
| USS Tempest | 1.32 / 1.87 ms | 0.40 / 0.86 ms |
| USS Cosco | 2.41 / 3.06 ms | 0.99 / 1.30 ms |

### In the fleet scenario, with a client

`scenario fleet ship <id> 8` from a real development client with its integrated server (one JVM, the software renderer
sharing the four CPUs), render distance 12, eight corvettes, the same harness and VM. **Here the difference, on #337's code, is smaller than on a dedicated server**,
because eight shielded corvettes and the renderer are most of the tick. Setup is the harness's own wall-clock count of
seconds from the fleet command to the fleet being staged.

| | Setup | Staged, p50 / p95 | Firing, p50 / p95 | Staged ticks over 50 ms | Firing ticks over 50 ms |
|---|---:|---|---|---|---|
| **USS Tempest**, #337 free-release baseline | 69 s | 29.6 / 52.9 ms | 27.6 / 46.3 ms | 69 of 1,132 | 73 of 2,406 |
| USS Cosco, earlier the same day | 193 s | 36.7 / 64.6 ms | 35.0 / 60.7 ms | 223 of 1,215 | 358 of 2,580 |
| USS Cosco, #337 code, run 3 | 192 s | 35.4 / 59.7 ms | 35.2 / 60.5 ms | 172 of 1,243 | 358 of 2,581 |
| USS Cosco, #337 code, run 1 (slow) | 280 s | 114.0 / 212.0 ms | 113.7 / 186.5 ms | 436 of 436 | 978 of 978 |
| USS Cosco, #337 code, run 2 (slow) | 229 s | 130.7 / 222.2 ms | 124.0 / 191.3 ms | 389 of 389 | 907 of 907 |

On the fast runs of #337's free-release code the Tempest's staged and firing ticks are 17–19% lower at p50 and 11–24% lower at p95, and far fewer
of them are slow. **The two slow Cosco runs are the same code as the fast one and I do not know why they were three
times slower**: the Cosco's dedicated-server tick did not move across seven runs on three days (17.5 to 19.8 ms idle
p50), the Tempest's fleet run next to the first slow one was unaffected, and the third run came back to 35 ms. I take
them as the machine being slow for a while, and I report them because leaving them out would flatter the comparison
the other way. The Cosco's 2026-10-01 runs in `verification/fleet-cosco/README.md` (31.7–37.2 ms staged p50) agree with
the fast ones. The dedicated-server table is the clean measure of what a hull costs; this one shows what a player with
a software renderer sees. The held-hull fleet runs of Issue #340 are not comparable with this table (a busier VM,
setups of 94 to 114 s): `verification/fleet-tempest/README.md` reports them and makes no claim either way.

### Heap

The Tempest was started at `-Xmx4G`. In the historical free-release comparison, the most it used was 1.2–1.5 GB
(1.5 GB with the aerodynamics on), with a live set of 395–450 MB. The later held-pose runs above peaked at 2.8 GB
of the same 4 GB heap. A free-release sandbox at `-Xmx3G` built, flew and stopped cleanly (peak used 1,368 MB);
I did not try less, and did not run `ship spawn`, the fleet, or the held-pose runs at 3 GB. **4 GB is the measured-safe
setting; 3 GB was demonstrated only for that one historical free-release sandbox run.** The historical #337 Cosco
comparison at `-Xmx6G` peaked at 2.2–3.0 GB; the six later Cosco rest-pose runs above peaked at 2.7–3.9 GB.
The heap of each historical #337 comparison run:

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
was measured on the adapter code of `8a399d6` (nothing in the drain's classes or wiring has changed since; the only later change in `adapter-vs` is main's #411
`touchesShip`, which does not touch it) and the script of the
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
| t-off-1 | off | 47.3 s | 63,928 | **893,368** | 61.3 MB | 505 → 542 MB | 1.595 s |
| t-off-2 | off | 47.3 s | 17,506 | **846,946** | 58.2 MB | 499 → 541 MB | 1.630 s |
| t-on-1 | on | 76.5 s | 0 | **0** | 0 | 483 → 471 MB | 0.305 s |
| t-on-2 | on | 128.7 s | 0 | **0** | 0 | 492 → 516 MB | 0.305 s |

¹ 72 bytes an event: the histogram counts the event object itself at 24 bytes; its queue node and its position are 24
bytes each by object layout (the histogram counted 893,567 nodes for 893,368 events, and does not give their size).
² Difference between jstat's first and last `YGCT` reads, before each sampler collection. Concurrent-cycle time is
counted apart by jstat and is not in it: 0.02 s and 0.00 s
undrained, 0.39 s and 0.02 s drained (42 cycles in the first drained run, 2 in the others).

- **Growth is one entry per block changed, exactly.** In every 40-cycle segment of both undrained runs the queue gained
  138,240 events for 138,240 blocks changed (1.000). With the drain it was empty at all fourteen samples.
- **Young-collection time is 5.2 to 5.3 times lower drained** (about 1.6 s against 0.3 s over the soak). I did not profile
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
drained. They are the same in both arms, and they are not the stall described next (that ends before the idle window
that precedes the soak). Whose controller they are I did not establish: the likely one is the sandbox drone's, a small
hull whose controller is on, which is an inference and not something the recordings show. The server thread's own CPU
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

| What | Command | Result |
|---|---|---|
| The drain's tests | `./gradlew --offline :test --tests 'dev.voidcraft.adapter.vs.*'` (202 tests in the package) | the drag-queue classes are `VsDisabledDragQueueTest` (13), `VsCapitalDragStateTest` (18), `VsCapitalDragRealControllerTest` (7, the real pinned controller) and `VsShipAdapterCapitalDragWiringTest` (3) |
| Mutation check of the drain | `verification/issue-338-drag-queue/mutate.py` (33 one-line changes to the drain, the gate, the property, the shape detector and the wiring, each run against that package's tests, then restored) | Every result is in `verification/issue-338-drag-queue/evidence/mutations.txt`. The five mutations the first review's runs left alive (a 1 ns and an unbounded slice, the off switch ignored, the slice dropped, the adapter never calling the reconcile) are KILLED; one mutation (the shape detector's generic-arity check) was an equivalent mutant and was removed from the code instead; two mutations that need a running server were run live |
| The race the first review found | `verification/issue-338-drag-queue/drain-race.sh` (a real second thread runs the pinned controller's real `physTick`) | Recorded in `evidence/drain-race.txt`: with the drain ungated, 33 of 200, 9 of 100 and 12 of 200 trials throw the `NullPointerException` in `Eh.physTick`; with the gate, **0 of 200, 0 of 100 and 0 of 200**. A race, so the ungated counts show that the harness can see the failure, not a rate; the gated zero is not a proof |
| What re-enabling costs | `verification/issue-338-drag-queue/drain-cost.sh 10`, twice (`-Xmx2G`) | `evidence/drain-cost-run-1.txt` and `-2.txt`; the figures are the table above |
| The live soak | `CAPITAL_GRADLE_OPTS=--offline CAPITAL_HEAP=4G CAPITAL_SOAK_CYCLES=240 CAPITAL_DRAG_QUEUE=<on or off> scripts/capital-hull-server-compare.sh tempest sandbox`, and the Cosco at `-Xmx6G` with 80 cycles | 13 live runs on the final adapter code and 3 of `b4de350` (the code this work was based on), raw outputs under `verification/issue-338-drag-queue/evidence/soak/`; the tables above are read from them |

**Not run for these original measurements.** `scripts/torpedo-cascade-smoke.sh` and
`scripts/gate-failure-experiments.sh`; a soak of hours; a periodic re-enable on a live server. **Review at the time:**
two independent same-family reviewers with different briefs read the first version of this change; they found the race
above and gaps in the tests and documents. The second round fixed those findings and re-ran the harnesses and mutations
above, but had not yet received independent review. Issue #390's independent second-round review later found that the
mutation runner could misclassify a failed Gradle run and that two figures in ADR-0082 did not match the raw samples.
Those findings were fixed. `test_mutate.py` and the combined-head mutation run reverified the runner; the corrected
figures were checked against the raw evidence. For the combined head's verification see "The merged head's runs" below; for the reviewers' disposition, see PR #339.

## Live runs

### The merged head's runs (Issue #390)

Two heads. **`d15077c`** is #339's head `ff05c0e`, `main` at `eca686d` (#411), the ADR renumbered (to 0109 at that head, 0110 since) and the documents
corrected after an independent read; the rest-pose, tour and three-corvette fleet runs below were made on it. **The final head**
is that plus `main`'s #413 (ADR-0108, which changes weapon and projectile resolution that the fleet scenarios exercise): after
it landed the build, the capital tests, both smokes and the eight-corvette fleet were run again. **The tour and the rest-pose
runs were not repeated after #413.** All on the cloud VM (4 CPUs, 15 GB, JDK 17, no GPU, llvmpipe under Xvfb), one Gradle job at a
time, nothing else running beside a live run. Two attempts of the first build stopped at dependency resolution (HTTP 429 from
Maven Central, not a test); the third passed.

| What | Command | Result |
|---|---|---|
| Build and every gate | `./gradlew build --console=plain --max-workers=1` | on `d15077c`: BUILD SUCCESSFUL in 12 m 58 s; root `test` 2,490 tests, 0 failures. **On the final head: BUILD SUCCESSFUL in 11 m 59 s; 7,052 tests, 0 failures, 0 errors, 0 skipped** (root `test` 2,492 in 370 classes, the nine module test tasks 4,560; the 245 of `voidcraft-build-tools` were up to date from the earlier run, their inputs unchanged). `checkFormat`, `checkArchitectureSources`, `checkArchitectureBytecode`, `verifySelectedPins`, `checkLifecycleEvidence` and `checkForceEvidence` ran and passed across the runs on the same inputs |
| Capital scenario tests | `./gradlew capitalScenarioTest --console=plain --max-workers=1` | BUILD SUCCESSFUL, 14 tests in 8 classes, 0 failures: on `d15077c` in 12 m 53 s, **on the final head in 11 m 35 s** |
| Dedicated-server smoke | `scripts/dedicated-server-smoke.sh` | PASS on `d15077c` and on the final head |
| Client smoke | `scripts/client-smoke.sh` | PASS on `d15077c` and on the final head |
| The drain race | `verification/issue-338-drag-queue/drain-race.sh` | gated drain **0 of 200, 0 of 100, 0 of 200** throw; the ungated first design 31, 14 and 47 (a race: zero is evidence, not proof) |
| Tempest rest pose | `CAPITAL_REST_FLY_SECONDS=24 scripts/capital-rest-pose.sh tempest 6` | exit 1: **5 of 6 inside** (held, 0.00° tilt, 0.00 m drift, `up` rose 226.7 to 227.8 m, setup 40 to 45 s, heap 1,450 to 2,054 MB of `-Xmx4G`); **run 6 failed**: the physics frames never synchronized before the readiness deadline, so it took no pose samples, with 82 "Too many game frames" warnings (the physics thread behind the server: the cause the #340 runs gave for their 4 of 14 inconclusive runs, which this script now counts as failures) |
| One more Tempest boot | the same, `tempest 1` | inside: held, 0.00°, 0.00 m, `up` 226.8 m, heap 1,717 MB, no lag warnings. One run says nothing about how often run 6 recurs |
| Cosco rest pose | `CAPITAL_REST_FLY_SECONDS=24 scripts/capital-rest-pose.sh cosco 6` | exit 0: all six inside; rest 13.5 to 15.3 s, level to 0.07°, drift 0.03 to 0.04 m, `up` 226.6 to 227.7 m, setup 151 to 183 s, heap 2,255 to 2,921 MB of `-Xmx6G` |
| Real client, the whole tour | `TEMPEST_TOUR_DISPLAY=:96 verification/uss-tempest/capture.sh` | **57 of 57 checks**, exit 0; briefing 51 s after Launch; held level at 0.00° at all 24 answers before the first maneuver; all twelve maneuvers measured (the table in "Flying her"). Client `-Xmx4G`, heap not sampled |
| Real client, fleet, three corvettes | `verification/fleet-tempest/capture.sh` | **17 of 17 checks**, exit 0 (the check count follows the corvette count): the acceptance case of #337; her box's floor read -59.0 at all 35 samples; setup 69 s |
| Real client, fleet, eight corvettes | `FLEET_TEMPEST_COUNT=8 FLEET_TEMPEST_RENDER=12 FLEET_TEMPEST_DISPLAY=:96 verification/fleet-tempest/capture.sh` | **22 of 22 checks**, exit 0; floor -59.0 at all 35 samples; setup 70 s; staged p50 / p95 35.5 / 64.9 ms, firing 36.1 / 61.9 ms (one run on a shared VM: no claim against the earlier rows) |
| Real client, fleet, eight corvettes, **final head** | the same command | **22 of 22 checks**, exit 0; floor -59.0 at all 35 samples; setup 73 s; staged p50 / p95 37.9 / 78.0 ms (281 of 984 over 50 ms), firing 37.4 / 63.8 ms (449 of 2,412); one more run on a shared VM, no claim against the earlier rows |
| GitHub CI | the repository's workflows | all five jobs succeeded on `d15077c` (Repository integrity, Build / checks / unit tests, headless dedicated-server smoke, client smoke and hull evidence, shield-boundary live TNT); Cursor Bugbot is neutral (its usage limit was reached, so there was no automated review) |

Not run on this head: `scripts/torpedo-cascade-smoke.sh`, `scripts/gate-failure-experiments.sh`, the Cosco's real-client
harnesses, a soak of hours, anything on a GPU. The films are llvmpipe renders and were not committed.

### Issue #340's runs

All on this VM (4 CPUs, 15 GB, no GPU, JDK 17), which is shared with other agents' jobs: the live runs below took a shared
lock so none overlapped another, and quick unit tests and edits did not. Code: `claude/issue-340-tempest-rest-pose`, whose
code commits are `a4b102c` (the clamp), `f894693` (the script and evidence), `d25c16f` (the harnesses) and `9dfbcb4` (one
test assertion). Every run below is on `9dfbcb4`'s code except the first dedicated-server batch (A) and the real-client tour,
which ran on `d25c16f`'s: the difference between them is a javadoc comment and a test assertion, no behaviour. Commits after
`9dfbcb4` change documents and move the script's summary into `scripts/capital-rest-pose-summary.py`, which re-read every
series' logs for the tables here. The branch was then merged with `claude/serene-rubin-axc368` (#339's head, where the
Tempest ADR was then numbered 0106). After #407 took 0106, #411 took 0107, #413 took 0108 and #416 took 0109 on `main`,
this record moved to 0110 before #339's merge.
The build, the capital tests, the dedicated-server batches, the first tour and the first fleet run predate the branch
merge; the clamp-off controls, the second fleet pair and the
two smokes ran on the merged branch (after it, `checkFormat` and the new tests were run again).

| What | Command | Result |
|---|---|---|
| Build and every gate | `./gradlew --offline build` | `BUILD SUCCESSFUL in 14m 18s`; 2,412 tests in the root `test` task, 0 failures, 0 errors, 0 skipped (2,394 at #337's head; +18 are `RestPoseTest` and `DrydockClampTest`). `checkFormat`, `checkArchitectureSources`, `checkArchitectureBytecode`, `checkLifecycleEvidence`, `checkForceEvidence` and `verifySelectedPins` all ran and passed (none `UP-TO-DATE`) |
| Capital scenario tests | `./gradlew --offline capitalScenarioTest` | `BUILD SUCCESSFUL in 13m 33s`; the same 14 tests as before, 0 failures, now including the held, pylon-clearance and level-tolerance assertions |
| The held Tempest, dedicated server, 14 runs | `CAPITAL_GRADLE_OPTS=--offline CAPITAL_REST_FLY_SECONDS=24 scripts/capital-rest-pose.sh tempest 6` twice, and with `CAPITAL_REST_LOAD=4` `... tempest 2` | The table in "Her rest pose": 0.00° in every sample, static in every sample, `up` 223 to 228 m; 10 runs inside every limit and 4 inconclusive (pose reader behind the server). Heap `-Xmx4G`, peak 1.3 to 2.8 GB |
| The Cosco, dedicated server, 6 runs | `CAPITAL_GRADLE_OPTS=--offline CAPITAL_REST_FLY_SECONDS=24 scripts/capital-rest-pose.sh cosco 6` | All six inside: rest 16.6 to 19.3 s, level to 0.07°, 3 to 4 cm, `up` 223 to 228 m. Heap `-Xmx6G`, peak 2.7 to 3.9 GB |
| The free Tempest, the control, 3 runs | `CAPITAL_REST_CLAMP=off CAPITAL_GRADLE_OPTS=--offline CAPITAL_REST_FLY_SECONDS=24 scripts/capital-rest-pose.sh tempest 3` | Exit 1 by design: rest after 28.5, 4.8 and 5.1 s, then 0.69 m of slide each, and `up` 0.2 m. Heap `-Xmx4G`, peak 1.4 to 1.5 GB |
| Real client, the whole tour | `TEMPEST_TOUR_DISPLAY=:96 verification/uss-tempest/capture.sh` | **57 of 57 checks**, exit 0, with no rest wait and no `rebase`: she was pinned static and did not move at 27 server samples over 130 s, and the first maneuver freed her; all twelve maneuvers measured (the table in "Flying her"). Launch to briefing 100 s (the VM was busy; 52 s in the previous run). Client `-Xmx4G`, heap not sampled. Film: `uss-tempest.mp4` (not committed) |
| Real client, fleet | `FLEET_TEMPEST_COUNT=8 FLEET_TEMPEST_RENDER=12 FLEET_TEMPEST_DISPLAY=:96 verification/fleet-tempest/capture.sh` | **22 of 22 checks**, exit 0; her box's floor read -59.0 at all 35 samples; setup 114 s, staged p50 46.3 ms, firing p50 40.9 ms; a second held run also 22 of 22 (setup 94 s, p50 130 ms on a visibly contended VM); the two clamp-off controls below ran at 85 and 88 s and 44.0 and 40.0 ms. Slower than #337's 29.6 and 27.6 ms on a busier VM; four runs, not interleaved, no attribution (`verification/fleet-tempest/README.md`). Client `-Xmx4G`, heap not sampled. Film not committed |
| The same two harnesses with the clamps off | `FLEET_TEMPEST_CLAMP_OFF=1 ...` and `TEMPEST_TOUR_CLAMP=off ...` | Fleet **21 of 22** twice (exit 1): the new floor check fails, her box's floor moving from -59.0 to -65.2 and ending at -63.7, and to -65.4 and -64.1 (#337's run read -65.5 and -63.9). Tour **49 of 57** (exit 1): the first maneuver started with her pitched -1.43° and rolled -1.60° (the numbers #337's tour found), the server's pose had moved 5.89 m and tilted 2.75°, the engine had not pinned her, this client drew her 5.51 m and 2.3° from the briefing, and the Tactical step timed out because the console was not where the briefing said (the failure `rebase` used to mask). Those eight are the checks that fail there by design. Both on the branch merged with #339's head |
| Dedicated server boots; development client starts | `scripts/dedicated-server-smoke.sh`; `scripts/client-smoke.sh` | `PASS: dedicated server booted and shut down cleanly`; `PASS: development client started, rendered, and was stopped without errors` (audio unavailable on this host; Minecraft disabled sound and went on). Both on the branch merged with #339's head |

**Not run for these original measurements.** `scripts/torpedo-cascade-smoke.sh` and
`scripts/gate-failure-experiments.sh` (nothing here touches either);
`verification/uss-cosco/capture.sh` and `verification/fleet-cosco/capture.sh` (the Cosco's behaviour is unchanged and was
measured on a dedicated server instead); the other `verification/` harnesses; a real client with a GPU; GitHub's CI on this
branch at the time (see the pull request). At the time of these runs, the clamp had only its author's review. Issue #390's
independent clamp review later found that a one-tick actuator frame could reach physics before the hull was released and
that an ended scenario could leave a retained hull clamped against its first later push. Both were fixed and reverified by
`DrydockClampTest`, the current-head build and `capitalScenarioTest`. The live rest-pose, tour and fleet runs on the
combined head are in "The merged head's runs" above.

### #337's runs (before Issue #340)

These are #337's own, kept as they were: the tour and fleet rows (50 of 50, 21 of 21) are from before the clamps, and
Issue #340's runs above replace them. All of these ran on this VM, on the code below, not on a newer one.

Every command, the result it gave, and what was **not** run. The build, the capital tests, the smokes, the tour and
the fleet runs were made on `b37d925`'s code; the dedicated-server runs were made at `e8ecbdc` (the first commit with
the wide base). The commits after those change documents, ADR-0110 and the tour harness, and one player-facing string:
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
| Real client, the whole tour | `verification/uss-tempest/capture.sh` | **50 of 50 checks**, exit 0 on the earlier free-release code: picker, build, 44 frames, Tactical Banks, the Master Systems Display, and all twelve maneuvers measured (that README now describes the clamped run and keeps this one in its git history; the flight table above is the later clamped run). Launch to briefing 52 s; at rest after 4.5 s. Film: `uss-tempest.mp4` |
| Real client, fleet | `FLEET_TEMPEST_COUNT=8 FLEET_TEMPEST_RENDER=12 verification/fleet-tempest/capture.sh` | **21 of 21 checks**, exit 0 on the earlier free-release code; setup 69 s; at rest after 4.3 s; ticks in the historical fleet table above. Film: `fleet-tempest.mp4` |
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
scripts/capital-rest-pose.sh tempest                        # six dedicated-server boots: her rest pose, held and lifted (Issue #340)
scripts/capital-rest-pose.sh cosco 6                        # the same for the Cosco (-Xmx6G)
CAPITAL_REST_CLAMP=off scripts/capital-rest-pose.sh tempest 3   # the free release it was measured against; exits 1 by design
```

## What proves it

On every `./gradlew build` (the `cosco` package's static tests run over both hulls and read each hull's expectations
from `HullExpectations`):

| Test | What it holds |
|---|---|
| `CoscoOutputPinTest` | the Cosco's blocks, in section order, with a full-width CRC, at length 200 (124,543 blocks, `4d589fc6`), 230 (164,579, `167d1a0f`) and 520 (1,180,244, `96d9c75b`). These pins were updated after main's deliberate all-around armour change in #406 (`25be37e7`, `ad657dcf`, `9ad3c7a4` and 1,180,242 blocks), and again for the Lumen computer fit-out (ADR-0136: a Computer Station on each bridge, two computer cores where the hull has a Computer Core room); the earlier digests matched the pre-Tempest generator (`0b7291f`). One block moved now fails the pin. The Tempest's current digest (243,709 blocks, `b4ac51c1`; 243,707 and `e7a5ad13` before the computer fit-out) is pinned the same way; a Cosco plan that cannot hold its length is refused by name |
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
| `RestPoseTest`, `DrydockClampTest` | the level tolerance (1.0°) and the pitch and roll behind it, against known rotations; a clamped hull is never released and a tilted one is reported; the first force or torque frees her, once; the Cosco and a clamp-off Tempest are let go as before; a held hull's pylons stop short of her plating (Issue #340) |

In its own task, `./gradlew capitalScenarioTest` (4 GB heap, `@Tag("capital")`): `SandboxCoscoIntegrationTest`,
`FleetCoscoIntegrationTest`, `CoscoSteadyStateTest` and `CoscoTickCostTest` run over both hulls, and
`SpawnTempestCapitalTest` streams a spawned Tempest in and checks her doors, beam mounts and consoles.
