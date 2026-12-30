# ADR-0110: Capital hull profiles, and the USS Tempest as the Cosco's smaller sister

- **Status:** **Accepted**
- **Decision date:** 2026-10-03
- **Owning issue:** #337 (the USS Tempest), under #269. D9 is amended by #340 (her rest pose on her drydock), below.
- **Amends:** [ADR-0082](0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md) (the capital cutoff, in its
  own Amendment 1) and [ADR-0074](0074-scenario-ship-picker.md) (the picker offers a third ship).
- **Number:** 0110. This draft began at 0102 when `main` ended at 0099. Main then took 0100 and 0101 (#341), while
  the cluster proposal (#362) claimed 0102 to 0105, so this draft moved to 0106 on 2026-10-03. Those cluster
  records are now on `main`; #407's combat decision landed there as ADR-0106 on 2026-10-05, and #411's crew-in-space
  decision as ADR-0107 on 2026-10-06. #413's shield-contact decision then landed as ADR-0108 on 2026-10-06, and #416's
  space-content framework as ADR-0109 on 2026-10-07, so the Tempest record is 0110. Re-check at merge if another record
  lands first.
- **Verification:**
  - `CapitalFamilyInvariantsTest`, `CoscoOutputPinTest`, `ReservationLedgerTest` and the `cosco` package's static
    tests, run over both hulls (`./gradlew build`).
  - `SandboxCoscoIntegrationTest`, `FleetCoscoIntegrationTest`, `CoscoSteadyStateTest`, `CoscoTickCostTest` over
    both hulls (`./gradlew capitalScenarioTest`).
  - `scripts/capital-hull-server-compare.sh`, `verification/uss-tempest/capture.sh` (50 of 50, all twelve flight
    axes moved) and `verification/fleet-tempest/capture.sh` (21 of 21, twice): the live runs, in
    `docs/uss-tempest.md`. (Those numbers are #337's, on the free release; D9's amendment re-ran both.)
  - D9's amendment (#340): `RestPoseTest`, `DrydockClampTest`, the held/clearance assertions of
    `SandboxCoscoIntegrationTest` and `FleetCoscoIntegrationTest`, and `scripts/capital-rest-pose.sh` over N
    dedicated-server boots of each hull (`verification/capital-rest-pose/`).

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
hull alone asks for. `ScaleTuning.NONE` switches all of them off, leaving the Cosco on the shared generator's current
plan. Everything specific to the Tempest in the generator is gated
by `compactPlan`, and a review found two places that were not (an anchor-cell clause that moved the Cosco's
output at lengths 180 to 230, and a reactor guard that never fired); both are gone. `CoscoOutputPinTest` pins the
Cosco's content digests with a full-width CRC. The original digests matched the pre-Tempest generator at commit
`0b7291f`; main later changed the shared hull's armour in #406 (`9239ac01`), so the current pins are length 200
(124,543 blocks, `25be37e7`), 230 (164,579 blocks, `ad657dcf`) and 520 (1,180,242 blocks, `9ad3c7a4`).
The Tempest's current digest is 243,707 blocks, `e7a5ad13`. The old low-byte CRC the first version of the pin used could
not see two coordinates 256 apart, which is why it was replaced. At a length where the old plan put two features
in one cell (250, for example, put the captain's console in the warp-core shaft) the ledger of D4 now refuses
the plan and names both: the Cosco profile is supported at 180 to 230 and at 520.

**D3. Named omission, never silent.** A request the plan cannot satisfy is *placed*, *relocated* (a named
adaptation: "Escape Pod Bay moved from z2i1c2 to z1i0c0: its anchor lies outside the secondary hull"), or *named*
in `layout.omissions()` with its reason. Exterior sites go through a refusal ledger and room assignments through
`unplacedRooms()`, so a loop or a coordinate that simply places nothing becomes a reported omission by itself.
`HullExpectations` asserts the exact set per hull: the Cosco's is empty (apart from her one long-standing
unplaced Shield Generator Room, her dorsal sensor array, which her plan has never been able to place, and 107 of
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

**D9. She stands on a base wide enough to hold her, is let go, and the run waits for her to rest.** *(For the Tempest,
the part about being let go is superseded by Issue #340's amendment below; what is measured here stands as what #337 knew.)*
The scenarios
raise six drydock pylons under a capital hull (two under the saucer, four down the keel), build her held still, and
let her go (ADR-0069, ADR-0097). The Cosco settled level after 15.9 and 15.0 seconds in the two #337 comparison runs.
The Tempest's centre of mass is as high over her keel as the Cosco's (51 blocks) over a base a fifth as wide,
and on the Cosco's arrangement (saucer pylons at 0.28 of the saucer's radius, keel pylons six cells either side of
the centre line) she did one of three things after the release: rocked by ±3° of pitch at up to a metre a second,
rested pitched by up to 12° and rolled by up to 10°, or (once) rested level. That made her setup wait out the full rest
bound in two runs of four.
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
flight defect: all twelve maneuvers moved her the way they name (measured from a hull that had crept
tilted; see D9's amendment below).

### D9, amended by Issue #340 (2026-10-03): she is not let go, and her pylons stop short of her

D9 above is what #337 knew when it was written: a wider base, a rest watch, and three dedicated-server runs that came to
rest level. Issue #340 measured the release over more runs and found that "she rests level" held for the *call* and not for
what came after, and not at all on a server that fell behind. The measurements are `scripts/capital-rest-pose.sh` on a
real dedicated server (packed-ice pylons, the wide base, the rest watch; `-Xmx4G`), sampling the server's own
`inspect flight` every four seconds for 120 to 300 s after the briefing. Eight runs, kept in
`verification/capital-rest-pose/tempest-free-before.txt`:

- **Seven came to rest** 4.4 to 6.1 s after the release (21 s and 27 s when the server was slow), level to 0.15 to 0.20°,
  and **then slid**: 0.67 to 0.69 m and 0.9° of heading over the next forty seconds, at up to 40 mm/s, then nothing. The same
  slide to the centimetre in all seven. The rest watch's limit is 10 mm/s, so it called her at rest and stopped looking.
- **It is not the pylon**: two runs on stone (friction 0.6, against ice's 0.02) slid her 0.68 m and 0.67 m. **It is not CPU
  load**: two runs with four busy processes beside the server slid her 0.69 m.
- **One did not come to rest at all** (the server fell 646 ticks behind in the minute after the release): not at rest after 60 s,
  pitched −1.43° and rolled −1.59° at the first sample, 4.8 m from where she was built, moving at up to 1.4 m/s. That is the
  client tour's "creep" (−1.4°, −1.7°, 4.9 m): a dedicated server with no client reproduces it, in one run in eight here. A
  hull that is let go on six one-metre columns depends on how the server was doing at the moment she was let go.

**Decision.** A hull whose profile says so (`HullProfile.clampedOnDrydock()`, the Tempest) is not let go after her build.
`DrydockClamp` keeps the hold her streamed build gave her (`ScenarioStage.holdStill`, Valkyrien Skies' public
`ServerShip.setStatic`), so she stays level where she was assembled. A P10 observer lets her go before the first
actuator frame Voidcraft publishes for her with a force of 1 N or a torque of 1 N·m reaches the physics bridge. Helm,
autopilot, ENGAGE ALL and tractor pulls publish such frames. Direct collisions and weapon damage do not pass through
this observer. The Cosco is unchanged (her profile does not ask; her rest and her generator output are pinned by the
tests below). `-Dvoidcraft.scenario.drydockClamp=off` restores the free release, which is how the free rest is measured
and how the claim can be shown wrong again.

**The pylons stop short of her.** A level Tempest resting on pylons that touch her plating does not respond to the Helm
on a dedicated server: the engine was given a force of 1.8 times her weight, reported her neither static nor asleep, and she
rose 0.2 m in 24 s (a clamped hull and a free one alike; the free release again on the final code, three of three). The
earlier statement that every maneuver moves her the way it names was measured from a hull that had crept tilted. The Cosco
on the same kind of pylons rises 223 to 228 m in each of six runs. A clamped hull's pylons now stop
`CLAMP_CLEARANCE_BLOCKS` = 4 blocks short of her plating (`CoscoSandbox`). One dedicated-server run per clearance (two at
4), runs on which the engine's physics thread was so far behind the server that it still read her static after 24 s of
`up` set aside: touching, 0.2 m; 2 blocks, 193 m but rolled −2.18° and kicked 36 m aside by the pylons; 4 blocks,
232 m and 224.5 m with no roll and no sideways motion; 6, 223.7 m clean; no pylons, 226 m clean
(`verification/capital-rest-pose/clearance-experiments.txt`). Four is the smallest clean clearance with two blocks of
margin over the one that was not. It is a measured choice: the root cause (why contact holds a Tempest, and not the
Cosco, against 1.8 g of lift) was not found.

**The tolerance and N.** The Tempest's rest pose is within **1.0°** of level in pitch and in roll, her anchor within 0.1 m
of where the briefing put it and moving no faster than 0.05 m/s (`RestPose.LEVEL_TOLERANCE_DEGREES`;
`scripts/capital-rest-pose.sh` prints every limit it used). The free release's worst tilt seen on the wide base in the dedicated-server runs was 2.2° and every call was
inside 0.4°, so 1.0° separates the two. **N is six runs per hull**, the script's default: it is what a shared four-CPU
machine allows (the Cosco's six took 46 minutes), and these runs guard a mechanism, they do not estimate a rare event. The
free Tempest failed outright in one run of eight, so six runs of a defect that frequent show it only 55% of the time and
bound no failure rate; what makes the held pose trustworthy is that it is a rigid body's static flag, held by
`DrydockClampTest` and the capital integration tests, and the runs show the flag working on a real engine.
For the held Tempest, the current harness records spawn preflight poses and waits up to 90 s for two consecutive
published physics frames to be consumed with the same static pose within 0.1 m. Only then does its full 120 s window
start. This avoids mistaking an older spawn transform for movement during the hold while retaining the early samples in
the log. A failure to synchronize fails the run; Cosco and free-Tempest measurements retain their original start rule.

**Results on Issue #340's code.** The held Tempest, fourteen dedicated-server runs (two batches of six and two under four
busy processes): pitch and roll 0.00° in every sample of every run, static in every sample, speed and spin 0, the same
final pose to the centimetre in all fourteen, setup 42 to 70 s, no rest time because she is not released, `up` raising
her 223 to 228 m. Ten runs are inside every limit on the strict reading. Four are **inconclusive**: runs in which
Valkyrien Skies' physics thread fell behind the server, so the pose reader's first samples were older frames that caught
up (the script as first run read them as drifts of 0.11, 0.11, 28.66 and 9.51 m and exited 1; the strict reading and the
original output are kept). I changed the script to mark them inconclusive (exit 3) after seeing them, for that reason; a
held body that moved would still show a speed, a spin or a cleared static flag in some sample, and fails. The Cosco, six
runs: called at rest after 16.6 to 19.3 s, pitch −0.05° to +0.01°, 3 to 4 cm of slide, `up` 223 to 228 m: unchanged. The
free Tempest on that code, three runs, control: called at rest after 28.5, 4.8 and 5.1 s, then the same 0.69 m
slide, and `up` raised her 0.2 m. Real client, on that code: the tour 57 of 57 checks, the fleet 22 of 22, with no
drift workaround and no rest wait. Tables: `docs/uss-tempest.md` ("Her rest pose").

**Alternatives.** More support geometry: D9 already did that and the evidence is that nothing tried holds a free Tempest
still (fourteen columns left her stuck, stone did not change the slide, the wide base slides after the call). Holding her
after she has rested (release, wait, hold again) was the first design and was dropped on the stalled run, where the rest
pose to hold is itself tilted. Waiting longer, or a tighter rest watch, only moves the call: she is still while the watch
says so and slides afterwards. A pad shaped to her keel was not tried.

**Consequences.** While she is held she is immovable: another ship that collides with her bounces off. Weapon damage
currently applies no physical impulse, so a hit can damage her without releasing the clamp. The rest wait, `RestWatch`
and its 60 s bound are kept for the Cosco and for a clamp-off Tempest. The client tour no longer carries its briefed
positions with a creeping hull (`rebase` is gone): it measures drift, and fails if she moved.

**What the amendment does not do.** It does not make a *free* Tempest rest still, and does not claim the contact solver was
fixed. It does not explain why contact pins a level Tempest against thrust and does not pin the Cosco. An ended run left
standing for inspection has no monitor ticks, but its P10 observer still releases her on the first actuator push.
Without one, she keeps the hold her build gave her until `scenario stop`. A hull handed to a pilot is level only as far
as her build left her: the clamp holds whatever pose her assembly produced, and says so in a beat if that is over the
tolerance.

### D9, amended again (2026-12-30): no pylons where she has no weight

In `voidcraft:space` a hull weighs nothing (`DimensionGravity.SPACE` is 0), so a pylon there carries nothing, and the
warp drive turns a ship in place onto her lane as she charges (ADR-0171 Amendment 7). The Cosco's two saucer pylons stand
108 blocks tall up to her plating (clearance 0, she is not clamped), inside the circle her 523 m hull sweeps. On the
first headless warp run of 2026-12-30 her flight trace showed her, with no force on her, going from 1.3 to 15.7 m/s
under steady small contact residuals, one of 23.17 m/s, to a top speed of 18.0 m/s, ending pitched 14 to 16 degrees and
rolled 20: she was swung through her own pylons. `CoscoSandbox.raisesPylons` now raises none in a dimension with no
gravity, and the run's notes say so ("no drydock pylons raised: she has no weight here ..."). On a world with weight
nothing changes: there the pylons carry her and the drive does not swing her (it swings only in space).
`DrydockClampTest.aHullWithNoWeightIsRaisedNoPylonsToBeTurnedThrough` is the test (red as a compile error before the
method existed). The second headless run raised none and logged the note; the knock that remained came from the
corvettes, which ADR-0171 Amendment 15 deals with.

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

- Whether a *free* Tempest can be made to rest still on a six-column base, and why the contact solver pins a level hull
  against thrust (D9's amendment, above, avoids both for the one case the scenarios need: it does not let her go).
- Persisting a capital hull between scenarios (#269). What a long-lived capital hull did to the heap, the disabled
  drag controller's event queue growing with every block changed, is bounded by #338
  ([ADR-0082](0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md) Amendment 2); keeping her between
  scenarios is still not decided here.
- Hangar bays, missile racks and EWAR for either hull (#303, #304).
- A faster Tempest setup (#297 is the Cosco's).
