# ADR-0106: Capital hull profiles, and the USS Tempest as the Cosco's smaller sister

- **Status:** **Accepted**
- **Decision date:** 2026-10-03
- **Owning issue:** #337 (the USS Tempest), under #269
- **Amends:** [ADR-0082](0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md) (the capital cutoff, in its
  own Amendment 1) and [ADR-0074](0074-scenario-ship-picker.md) (the picker offers a third ship).
- **Number:** 0106. It was first written as 0102 when `main` ended at 0099 and 0100 and 0101 were claimed by open
  issues. Since then `main` took 0100 and 0101 (#341), and the open pull request #362 (the cluster architecture
  proposal) claims 0102 to 0105, so this record moved to the next number no pull request, branch or issue claimed
  when the check was repeated on 2026-10-03 (remote branches scanned for `docs/decisions/01xx`; open pull requests
  and issue titles read). Re-check at merge: if another record lands first, renumber this one.
- **Verification:**
  - `CapitalFamilyInvariantsTest`, `CoscoOutputPinTest`, `ReservationLedgerTest` and the `cosco` package's static
    tests, run over both hulls (`./gradlew build`).
  - `SandboxCoscoIntegrationTest`, `FleetCoscoIntegrationTest`, `CoscoSteadyStateTest`, `CoscoTickCostTest` over
    both hulls (`./gradlew capitalScenarioTest`).
  - `scripts/capital-hull-server-compare.sh`, `verification/uss-tempest/capture.sh` (50 of 50, all twelve flight
    axes moved) and `verification/fleet-tempest/capture.sh` (21 of 21, twice): the live runs, in
    `docs/uss-tempest.md`.

## Context

The USS Cosco (1.18 million blocks, [ADR-0069](0069-streamed-capital-hulls-and-the-cosco-size.md)) takes about three
minutes and 6 GB of heap to set up, and the public-alpha roadmap (#311, #335) recommends keeping her off a first
public server. The owner asked for the same ship, smaller: the same saucer, neck, secondary hull and two nacelles on
pylons, the same capital-class systems and weapon types, at 200,000 to 250,000 blocks.

`CoscoSpec` says her size is one number, but only length 520 had ever been built. A first sweep of lengths (240 to
300) found that the generator's plan is not scale-free: at 266 blocks long, 19 of the 43 static tests failed. The
bridge was unreachable, both nacelles and their airlocks were cut off, engineering, the battle bridge and two
reactor plants shared one pressure zone, and several mounts, a bay door and the stern beams were silently
dropped because their coordinates were absolute.

## Decision

**D1. A capital hull is a `HullProfile`.** `HullProfile` (COSCO, TEMPEST) is the hull's identity (id, ship key,
lettering, registry), her design length and her `ScaleTuning`. `CoscoHull`, `CoscoShape` and `CoscoLayout` take
one; every constructor that took none still builds the Cosco. `CoscoHull` and `CoscoSandbox` keep their names:
renaming them is a later change with nothing to do with this one. `CoscoSandbox`, `SandboxScenario`,
`FleetScenario` and `ShipSpawnService` find the hull by the ship id the picker or the command names
(`HullProfile.byId`).

**D2. Human-scale floors, and nothing else, differ.** A person is the same size on every hull: a stairwell, a
corridor and a crawlway are as wide aboard the Tempest as the Cosco. `ScaleTuning` therefore holds a few absolute
floors (nacelle radius, pylon thickness, bridge-module radius), the number of frames in the secondary hull, how far
the neck is driven into the saucer, and `compactPlan`, which lets the plan take the next site that fits where a
feature's first site does not. The three floors are sizes the Cosco already exceeds
(`CapitalFamilyInvariantsTest` checks it); the neck overlap and `compactPlan` are not floors and are what a smaller
hull alone asks for. `ScaleTuning.NONE` switches all of them off: it reproduces the generator as it was, block for
block, at the lengths the old generator was valid at. Everything specific to the Tempest in the generator is gated
by `compactPlan`, and a review found two places that were not (an anchor-cell clause that moved the Cosco's
output at lengths 180 to 230, and a reactor guard that never fired); both are gone. `CoscoOutputPinTest` pins the
Cosco's content digests with a full-width CRC, equal to the digests of the generator before the Tempest (commit
`0b7291f`, compiled and run for the comparison): length 200 (124,543 blocks, `158f4a7d`), 230 (164,579 blocks,
`c35a6f00`) and 520 (1,180,242 blocks, `ea9173d2`). The old low-byte CRC the first version of the pin used could
not see two coordinates 256 apart, which is why it was replaced. At a length where the old plan put two features
in one cell (250, for example, put the captain's console in the warp-core shaft) the ledger of D4 now refuses
the plan and names both: the Cosco profile is supported at 180 to 230 and at 520.

**D3. Named omission, never silent.** A request the plan cannot satisfy is *placed*, *relocated* (a named
adaptation: "Escape Pod Bay moved from z2i1c2 to z1i0c0: its anchor lies outside the secondary hull"), or *named*
in `layout.omissions()` with its reason. Exterior sites go through a refusal ledger and room assignments through
`unplacedRooms()`, so a loop or a coordinate that simply places nothing becomes a reported omission by itself.
`HullExpectations` asserts the exact set per hull: the Cosco's is empty (apart from her one long-standing
unplaced Shield Generator Room, her dorsal sensor array, which her plan has never been able to place, and 111 of
her 2,310 rooms left without furniture); the Tempest's is five entries (frame 3 has no stairwell because main
engineering fills it, frame 5 has neither a stairwell nor a pressure zone of its own because the battle bridge
fills it, zone 22 has no bus B gravity generator, and the registry is not painted on the stern), ten adaptations,
one door leaf her power pass cannot reach, one exterior site refused (her third stern phaser array) and 42 of
her 401 rooms without furniture. A change that adds, drops or rewords one fails a test, so an omission can neither
appear nor go away unseen.

**The review found that this was not yet true, and it was made true.** The ledger had been write-only (no
caller read it, it recorded probe misses that a later candidate satisfied, and loops that numbered their sites as
they placed them recorded misses for sites that existed), and several things had gone without a trace: the aft
camera and the aft sensor array (the compact stern lettering took their cells, so the viewscreen's AFT view had no
camera), 22 shoulder retro engines, the emitters of the three shield generator rooms that had been moved, and the
furniture of 37% of her rooms. The first three are placed now, the furniture is down to 10% (it may turn a
quarter when it does not fit facing the door, but never over a room's anchor or the line from it to the door), and
`refusals` is derived from the labels that no attempt placed. `CapitalNamedLossesTest` holds each golden, and
holds the sites a ship cannot do without: a camera on every face, a sensor ahead and astern, a pair of emitters in
every shield generator room, eleven shoulder retro engines on each side, and every zone with fewer than two
gravity generators named.

**D4. A cell is reserved for one thing.** `ReservationLedger` rejects a second reservation of a cell unless it is
the same reservation (the same kind, label, facing, zone, access cell and group: one owner asserting one purpose
twice, as a lift bank's pads are when two deck passes meet). Anything else fails the plan at once with both
reservations named. The Cosco's repeats are kept in her output, so her plan is unchanged.

**D5. The length is chosen from generated counts.** The Tempest is **256** long: 243,707 blocks, 2.5% under the
ceiling and 21% of the Cosco's (`CapitalHullCountsTest`). The sweep that found the layout failures (lengths 240 to
300, before the fixes) could not be reproduced afterwards, because the diagnostics that ran it were deleted with the
generator it measured. What can be said, measured with the shipped generator by building `new CoscoHull(length,
HullProfile.TEMPEST)`: 252 gives 240,542 blocks, 254 gives 241,202, 256 gives 243,707, 258 gives 249,765 (0.1%
under the ceiling) and 260 gives 254,410 (over it), all with the same five omissions and ten adaptations; 250 and
below failed inside an array index, and now fail with a message (`ScaleTuning.COMPACT_MIN_LENGTH`, 252). 256 is
the round length with a margin to the window. The Tempest tuning is supported at 256. The stop condition (if a clean hull could not be held at 200,000 to 250,000 blocks, report
the lengths, counts and failures instead of moving the target) did not trigger.

**D6. "The same ship" is a property of the generator, tested.** `CapitalFamilyInvariantsTest` states it as ratios
(saucer radius, secondary hull length and beam, nacelle length and offset, neck, bounding-box aspect, each within a
stated tolerance of the Cosco's), as *bounded* deviations (the floors make the Tempest's nacelles x1.35, pylons
x1.83 and bridge module x1.65 fatter than the family ratio; the test fails past x1.5, x2 and x1.75), and as
structure (every region has blocks; the nacelles stand apart from each other and the hull; the bridge stands on the
saucer's crown on the centre line; the neck joins saucer and secondary hull without a gap; the Tempest has every
kind of room the Cosco has).

**D7. One build, every capital hull.** The sandbox's steps are a function of the profile; the Tempest is built,
fitted, settled, automated and boarded by the same steps as the Cosco. `ShipSpawnService.steps` is an exhaustive
`switch` over `Kind`, and `ShipSpawnServiceTest.everyKindIsBuiltByItsOwnSteps` fails if a kind is built by another
kind's steps or has no entry.

**D8. The aerodynamics cutoff moves to 2,000,000 cells, for every hull.** See Amendment 1 of ADR-0082: a global
performance cutoff, taken from an inventory of every generated hull, in one shared constant
(`CapitalHullBound.CELLS`). Only the Tempest and the scale probe's 150k-block hull change class.

**D9. She stands on a base wide enough to hold her, is let go, and the run waits for her to rest.** The scenarios
raise six drydock pylons under a capital hull (two under the saucer, four down the keel), build her held still, and
let her go (ADR-0069, ADR-0097). The Cosco settles level in 15 to 16 seconds, every time. The Tempest's centre of
mass is as high over her keel as the Cosco's (51 blocks) over a base a fifth as wide, and on the Cosco's arrangement
(saucer pylons at 0.28 of the saucer's radius, keel pylons six cells either side of the centre line) she did one of
three things after the release: rocked by ±3° of pitch at up to a metre a second, rested pitched by up to 12° and
rolled by up to 10°, or (once) rested level. That made her setup wait out the full rest bound in two runs of four.
Her saucer pylons now stand at 0.45 of the radius and her keel pylons twelve cells out (compact plans only), and she
rested level, to a third of a degree and 2 cm/s, in each of three dedicated-server runs (after 4.5, 4.4 and 28.9 s).
Two other fixes were tried and taken out on evidence: a base of fourteen columns left her stuck on her pylons with
several flight axes dead, and stone pylons (Valkyrien Skies gives packed ice a friction of 0.02 and stone 0.6) did
not settle her. `DrydockSupportsTest` pins both hulls' columns and checks the weight stands inside the base.

`RestWatch` makes the sandbox, fleet and spawn briefings (and the live harnesses) wait until she has been seen to
move and has then been under 1 cm/s and 0.0005 rad/s for three seconds of ticks and three seconds of the wall
clock, bounded at sixty seconds, because a briefing read while she was moving named places that had moved. Two
things the first version missed, found by reading the dedicated-server logs against its own verdicts: a body the
engine has not taken yet reads zero speed exactly as a settled one does (the release came 2 to 60 seconds late on a
server that was behind), and a server that has fallen behind replays ticks back to back while the physics thread
steps once, so sixty ticks in a row can read one snapshot of a swinging hull at the top of its swing. Neither is a
flight defect: all twelve maneuvers moved her the way they name.

## Consequences

- The Tempest costs less to run than the Cosco, by how much depending on what is measured: on a dedicated server
  her idle tick, her heap and her setup are lower, and with a client attached and eight corvettes the difference
  is small, because the renderer and the corvettes are most of the tick. What was measured, on which runs, and
  where she is not cheaper are in [`docs/uss-tempest.md`](../uss-tempest.md), which is the only place the numbers
  live.
- Her plan is more crowded than the Cosco's, and says so: the omissions above are what a 256-long hull gives up
  for being a fifth of the size. A feature added to the Cosco's plan that is not scale-free fails the family
  tests at the Tempest's size, which is the point of testing both.
- The generator carries a `compactPlan` branch the Cosco never takes. That is deliberate: the alternative, one
  plan bent to fit both, had no way to prove the Cosco unchanged.
- A third hull is a new `HullProfile` constant, a `ShipOption`, a case in `ShipSpawnService.Kind` and an entry in
  `HullExpectations`; the compiler finds every `switch` that needs a case.

## Not decided here

- Whether the wider base holds her level in every run, not three: the run count behind it is small, and
  Valkyrien Skies' contact solver is not deterministic from run to run (#340 stays open until it is measured over
  more).
- Persisting a capital hull between scenarios (#269). What a long-lived capital hull did to the heap, the disabled
  drag controller's event queue growing with every block changed, is bounded by #338
  ([ADR-0082](0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md) Amendment 2); keeping her between
  scenarios is still not decided here.
- Hangar bays, missile racks and EWAR for either hull (#303, #304).
- A faster Tempest setup (#297 is the Cosco's).
