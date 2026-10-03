# ADR-0102: Capital hull profiles, and the USS Tempest as the Cosco's smaller sister

- **Status:** **Accepted**
- **Decision date:** 2026-10-03
- **Owning issue:** #337 (the USS Tempest), under #269
- **Amends:** [ADR-0082](0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md) (the capital cutoff, in its
  own Amendment 1) and [ADR-0074](0074-scenario-ship-picker.md) (the picker offers a third ship).
- **Number:** 0100 is reserved by #311 and 0101 by #321; this is the next number no open issue, pull request or branch
  had claimed when it was written (re-checked at pull-request time; see the pull request).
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
feature's first site does not. Each floor is a size the Cosco already exceeds, and `ScaleTuning.NONE` is all of them
switched off: it reproduces the generator as it was, at every length. Everything specific to the Tempest in the
generator is gated by `compactPlan`. `CoscoOutputPinTest` pins the Cosco's content digests (length 200:
124,543 blocks, `cfd2c893`; length 520: 1,180,242 blocks, `bd941d05`), so a change that moves one block of the
Cosco fails there.

**D3. Named omission, never silent.** A request the plan cannot satisfy is *placed*, *relocated* (a named
adaptation: "Escape Pod Bay moved from z2i1c2 to z1i0c0: its anchor lies outside the secondary hull"), or *named*
in `layout.omissions()` with its reason. Exterior sites go through a refusal ledger and room assignments through
`unplacedRooms()`, so a loop or a coordinate that simply places nothing becomes a reported omission by itself.
`HullExpectations` asserts the exact set per hull: the Cosco's is empty (apart from her one long-standing
unplaced Shield Generator Room); the Tempest's is four entries (frame 3 has no stairwell because main engineering
fills it, frame 5 has neither a stairwell nor a pressure zone of its own because the battle bridge fills it, and
the registry is not painted on the stern), ten adaptations, and one door leaf her power pass cannot reach. A
change that adds, drops or rewords one fails a test, so an omission can neither appear nor go away unseen.

**D4. A cell is reserved for one thing.** `ReservationLedger` rejects a second reservation of a cell unless it is
the same reservation (the same kind, label, facing, zone, access cell and group: one owner asserting one purpose
twice, as a lift bank's pads are when two deck passes meet). Anything else fails the plan at once with both
reservations named. The Cosco's repeats are kept in her output, so her plan is unchanged.

**D5. The length is chosen from generated counts.** The Tempest is **256** long: 242,485 blocks, 3% under the
ceiling and 21% of the Cosco's. 254 and 252 gave about 240,000 blocks with more omissions; 258 gave 248,000. The
stop condition (if a clean hull could not be held at 200,000 to 250,000 blocks, report the lengths, counts and
failures instead of moving the target) did not trigger.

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

**D9. She is let go on her drydock and the run waits for her to rest.** The scenarios raise six drydock pylons
under a capital hull, build her held still, and let her go (ADR-0069, ADR-0097). The Cosco settles level. The
Tempest, with a fifth of the mass on the same six columns of packed ice, slides after the release and rests
pitched about 7° in most live runs (level in one dedicated-server run), or creeps past a ninety-second wait.
`RestWatch` makes the sandbox, fleet and spawn briefings (and the live harnesses) wait until she has been under
1 cm/s and 0.0005 rad/s for three seconds, bounded at ninety seconds, because a briefing read while she was
moving named places that had moved. Two fixes were tried and taken out on evidence: a wider base of fourteen
columns left her stuck on her pylons with several flight axes dead, and stone pylons (Valkyrien Skies gives packed
ice a friction of 0.02 and stone 0.6) did not settle her. The rest pose is a recorded property of the Tempest,
not a flight defect: all twelve maneuvers moved her the way they name, and `up` levels her. The follow-up
is Issue #340.

## Consequences

- The Tempest costs less to run than the Cosco, by how much depending on what is measured. On a dedicated
  server her idle tick is about 40% lower, her setup four to five times faster and her heap about half. In
  a fleet with a client attached her ticks are 10-17% lower (the renderer and the eight corvettes are most of
  the tick). Valkyrien Skies' physics-thread CPU is **not** lower. The measurement, with its fixture and limits,
  is in [`docs/uss-tempest.md`](../uss-tempest.md).
- Her plan is more crowded than the Cosco's, and says so: the omissions above are what a 256-long hull gives up
  for being a fifth of the size. A feature added to the Cosco's plan that is not scale-free fails the family
  tests at the Tempest's size, which is the point of testing both.
- The generator carries a `compactPlan` branch the Cosco never takes. That is deliberate: the alternative, one
  plan bent to fit both, had no way to prove the Cosco unchanged.
- A third hull is a new `HullProfile` constant, a `ShipOption`, a case in `ShipSpawnService.Kind` and an entry in
  `HullExpectations`; the compiler finds every `switch` that needs a case.

## Not decided here

- A drydock that holds the Tempest level after the release (a different support geometry, or keeping her held
  static until she is commanded; neither was tried): #340.
- Persisting a capital hull between scenarios (the disabled drag controller's event queue grows with block changes
  on a long-lived ship: #338).
- Hangar bays, missile racks and EWAR for either hull (#303, #304).
- A faster Tempest setup (#297 is the Cosco's).
