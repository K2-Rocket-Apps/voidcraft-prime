# ADR-0081: Tractor classes, the TOW tether and DOCK to a hangar point

- **Status:** **Accepted** (live verification pending; see "What was not verified")
- **Decision date:** 2026-09-29
- **Owning issue:** #289 (Tractor T7: TOW tether, DOCK to a hangar point, LIGHT/CAPITAL emitters, and the
  capture-and-carry scenario), a child of #269. It builds on
  [ADR-0072](0072-tractor-beam-simulation.md) (the simulation), [ADR-0073](0073-tractor-beam-presentation.md)
  (the presentation and the Tactical Tractor page), [ADR-0070](0070-component-classes-and-capital-armour.md)
  (component classes) and [ADR-0076](0076-hangars-shuttles-and-escape-pods.md) (hangars).
- **Player guides:** [`docs/tractor-beams.md`](../tractor-beams.md),
  [`docs/quick-combat-scenarios.md`](../quick-combat-scenarios.md) ("Capture"),
  [`docs/tactical-console.md`](../tactical-console.md) ("Tractor beams"),
  [`docs/hangars-and-shuttles.md`](../hangars-and-shuttles.md) ("Docking her on the bay's beam"),
  [`docs/dev-commands.md`](../dev-commands.md) ("Towing on a tether and docking a craft").
- **Verification (in process, every build):**
  - D1: `TractorDiscoveryRulesTest.eachClassIsDiscoveredWithItsGrade`, `GradedDiscoveryParityTest`,
    `ComponentClassAssetsTest`, `TractorBlockRegistrationTest`, `ClientAssetCompletenessTest`, and
    `TractorEmitterClassesIntegrationTest` on the fake world: a runner is held at exactly 0.5, 1.5 or 12 MN
    by a light, standard or capital beam; 80 m is past a light beam's reach and 130 m past a standard's;
    a light, a standard and a capital beam on one runner add, and the runner is published their sum.
  - D2: `TractorTetherMathTest`, `TractorTowDockStabilityTest` (`towSettlesTwoFreeBodies`,
    `towTakesUpASteadyLoad`, `towDragsAGroundedRunnerWithinFifteenPercent`, at 1×, 0.2× and 0.1× cadence),
    `TractorTowDockIntegrationTest` (`theConeGovernsAcquisitionOnly`, `aTowLengthIsSetAndClamped`,
    `aTowReelsToItsLength`, `aReleaseEndsATowOrADockAtOnce`), `TractorEmitterExtensionCodecTest` (schema 1
    and 2 goldens), `DevStationCommandsTest.aTowLengthIsApplied`.
  - D3: `TractorDockMathTest` (including `thePositionForceDoesNotTurnTheCraft`), `TractorTowDockStabilityTest`
    (`dockLeadsACraftIn`, `dockLeadsAGroundedCraftIn`, `dockAlignsATurnedCraft`),
    `TractorTowDockIntegrationTest.aDockLeadsACraftIn`, `TractorFaultTest` (both new codes),
    `HangarServiceTest.aDockBeamLeadsTheShuttleToHerDockCellAlignedAndSheIsThenRecovered` and
    `aDockIsRefusedWithNoBayAndForAHullTheBayWasNotBuiltFor`.
  - D4: `TacticalTractorKeysAuthorityTest.towDockAndLengthKeys` and `strengthStepsAddUpBeforeADrain` through
    the real station pipeline, `TractorSeatRowsTest`, `TacticalReadinessCodecTest`, `TacticalButtonIdTest`,
    `TacticalTractorButtonsTest`, `TractorPresetsTest`, `TacticalTractorPresentationTest`,
    `TacticalBandwidthBudgetTest`, `TractorBeamGeometryTest.towAndDockMarkersAreShapes`.
  - D6: `TractorEmitterPlacementIntegrationTest.rotatingKeepsTheEmittersState`.
  - D7: `CaptureScenarioIntegrationTest` (1.0×, 0.25× with hull motion in real time, and a restart
    mid-carry), and every scenario suite (`dev.voidcraft.bootstrap.scenario.*`) on the fake world's
    take-off and landing.
  - D8 (ADR-0072 D13's correction): `TractorStabilityTest.loadIntegralLoopIsStableAtEveryRatio` (r from 1.3
    down to 0.01 at κ 0.4 and 0.49), `aBoomPullSettlesInFreeSpace`, `aPullDoesNotOvershootMoreThanTheBareSpring`,
    `aHeavyFreeSourceOnAGroundedTarget`; `TractorSpringMathTest`.
  - The non-goal: `TractorScenarioIntegrationTest` and `TowOnTheGroundTest` pass with their files
    unchanged on this branch.
  - `checkFormat`, `checkArchitectureSources`, `checkArchitectureBytecode` and `./gradlew build`.

## Context

ADR-0072 shipped one emitter, the standard one, and four modes. HOLD carries its rest point rigidly with
the source, so the target is held in all three directions and its spin is damped to the source's. That
is the wrong behaviour for a tow: a hull towed astern of a ship that turns should trail and swing
behind it, not be swung round with it, and a crew wants to choose how far behind. Nor could a beam
bring a craft home: a HOLD has no idea where a hangar bay is or which way a shuttle should face in it.
The owner asked for two more emitter classes (a light beam for small craft, and a capital beam that
can grab and carry off a whole ship), for a tow and a dock, and for a scenario that shows it: "the
Cosco drops in, grabs a smaller ship, turns around, and flies off with it attached".

Two constraints carried over. The standard emitter's HOLD, PULL and PUSH stay as they were
(`TractorScenarioIntegrationTest` and `TowOnTheGroundTest` unchanged), and the stability envelope ADR-0072
D2 and D13 proved is not reopened by a class, only by a behaviour.

## Decision D1 — Three classes, one component type, told apart by grade

The emitter joins ADR-0070's graded families. It stays one component type,
`voidcraft:tractor/emitter`, whose descriptor admits every grade. Three blocks register through
`GradedBlocks.register` at each grade's fresh health: `tractor_emitter_light`, `tractor_emitter` and
`tractor_emitter_capital`.

`TractorTuning` gains `LIGHT` and `CAPITAL` beside `STANDARD`:

| Class | Force | Range | Power |
|---|---|---|---|
| LIGHT | 0.5 MN | 64 m | ×0.5, 20–120 W |
| STANDARD | 1.5 MN | 96 m | ×1, 40–240 W |
| CAPITAL | 12 MN | 160 m | ×6, 240–1,440 W |

`TractorTuning.forGrade` is the one place a grade becomes a class, and `TractorTypes.tuningOf(record)` is
the one place the simulation reads it. Nothing else in the simulation reads a grade. Every force, reach,
draw and heat step is taken from the emitter's own tuning. Heat is `|F| / F_max` of the emitter's own
class. So several emitters of different classes on one target simply add, through the ledger ADR-0072 D1
already sums.

A class is only its force, its range and its power scale. Everything else is `TractorBehaviour`, which
all three share: spring, cone, standoff, strain, heat thresholds and caps. A class therefore cannot
change the gain the stability envelope was derived for. The shared acceleration limit (the lighter
hull's mass at 20 m/s²) still caps every class.

## Decision D2 — TOW is a one-sided tether at the crew's tow length

`TractorMode.TOW` and `TractorTetherMath`. With `E` the emitter, `A` the latched cell, `ℓ` the tow length
and `û` the beam's *current* direction:

```
a = |A_w − E_w| − ℓ          how far beyond the tow length the target stands
v = (v_T(A) − v_S(E)) · û     how fast it moves away along the beam
T = [a > 0]·(k·a + c·v) + μκr·z,   F_T = −clamp(T, ±cap)·û,   F_S = −F_T
```

The terms are ADR-0072 D2's spring and D13's corrected load observer, applied along the beam only. While
the target stands inside its length the tether applies nothing. Across the beam, and in attitude, it
applies nothing at all. So a towed hull trails and swings behind a turning ship, and nothing holds it
off.

The switch only ever removes force. The energy `½k·(a⁺)² + kinetic` falls at `−c·ȧ²` while the tether
is taut and does not change while it is slack. The tether is therefore passive, and cannot make the loop
less stable than the hold it is built from. `TractorTetherMath`'s javadoc records what a tether cannot do:
a target with momentum and no load of its own can coast inside its length.

**Stiffer than a hold.** The tether solves with `TractorBehaviour.tether()`: the shared behaviour at
`TETHER_FREQUENCY_RATIO` = 1.5 times the hold's ω, with the caps unchanged.

At the hold's ω, a towed hull that fights its tether stretches it by `2·μ_f·g/ω²` when it stops being held
and starts being dragged. Friction reverses at that moment, and the stretch lasts until the load observer
takes it up. For a corvette on its pad that is about 6 m, whatever it weighs, and on the capture's 60 m
tether that broke the issue's ±15 %. At 1.5 ω the step is 2.7 m.

The ratio is bounded by the slowest cadence the developer timescale allows. At 0.1×, one Voidcraft step
is 0.5 s of physics, and `2ζω·T = 1.5` there, so the damping still damps. The observer's validator bound
`κ < ζω³/2` has more room at the higher ω, not less. TOW is the only mode that uses `tether()`. HOLD,
PULL, PUSH and DOCK are unchanged.

**The tow length** is the crew's setting, stored on the emitter.
- `voidcraft:tractor.set_length` is handled by `TractorLengthHandler`. The payload is decimetres, either
  absolute or a relative step.
- The server clamps the setting to the class's standoff (12 m) and its range.
- The emitter extension goes to schema 2 to carry it, and schema 1 still loads.
- A TOW link reels its tether to the setting at the reel rate (2 m/s). A TOW started with no setting
  keeps the length it latched at.
- `inspect tractor` shows `towLength=` on the emitter and `towTo=` on the link.

## Decision D3 — DOCK leads a craft to a dock point the carrier names

`TractorMode.DOCK`, `TractorDockMath`, and a new domain port, `TractorDocks`. It asks one question,
once, when a DOCK begins: where on this carrier would this hull dock?

- The answer is a `DockPoint`:
  - the dock point and its forward and up axes, in the carrier's model space;
  - the craft's reference point and her forward and up axes, in her own model space.
- The tractor system holds that answer for the life of the link and never asks per tick.
- A refusal is named, with codes appended to `TractorFaultCode` so every earlier ordinal holds:
  - `NO_DOCK_POINT`: the carrier has no dock point;
  - `DOCK_UNFIT`: it has one, but this hull does not fit it.
- The server default, `TractorDocks.NONE`, refuses everything.
- `HangarService` implements the port, and the bootstrap wires it (`tractors().useDocks(hangars)`):
  - a bay's dock cell is the dock point, facing out of its mouth;
  - only that bay's own craft fits it, and only while she is `OUT`;
  - the nearest such bay to the emitter wins.

The solver works as follows.
- **Rest point.** The rest point starts where the craft is. It walks toward the dock point at
  `dockApproachMetresPerSecond` (1 m/s) and waits whenever she lags more than `dockLeadMetres` (2 m)
  behind, so the spring only ever has a short error to work on, however far out she started.
- **Position.** The position loop is the hold's spring and load observer. A dock's error has no single
  beam axis, so the observer is the vector form of D13's, on the pair's mobility matrix. Its force is
  applied at the craft's centre of mass, and μ and the mobility are taken there.
- **Why the centre of mass.** Force applied at her reference point, a cell on her belly, pitched a
  dragged craft. The attitude spring has no integral, so it held her 7° off for as long as the drag
  lasted (`thePositionForceDoesNotTurnTheCraft`). Turning her is the attitude loop's job alone.
- **Attitude.** A rotational spring on the pair's effective inertia, at the same ω and ζ, turns her
  forward and up axes onto the dock's. The relative spin it asks for is limited to
  `dockTurnRadiansPerSecond` (0.15 rad/s). Inside that limit it is the translational loop's
  second-order form, so ADR-0072 D2's stability table is its table.
- **DOCKED** is reported within 0.5 m, 3° and 0.2 m/s. That is inside a hangar recovery's 1 m and
  0.5 m/s, and inside the issue's 5°. The Tactical page and `inspect tractor` both show it.
- **Mode changes.**
  - Changing into or out of TOW or DOCK starts the load observer fresh, because the load then lies
    along a new axis.
  - Leaving TOW or DOCK for HOLD re-captures the hold where the target is.
  - A held beam sent to DOCK on a ship with no dock point is refused at the drain as
    `TARGET_UNAVAILABLE`, and keeps `NO_DOCK_POINT` as its last fault. The tow it held is left standing.

**The Tender's bay beam is capital.** A launch sets the shuttle down outside the bay, one cell below the
deck she docks on. A DOCK therefore has to lift her over the bay's lip against her weight, about 1.5 MN
as Valkyrien Skies weighs her. That is a standard beam's whole cap, and in the capture scenario the
standard beam tripped `EMITTER_OVERHEATED` within seconds.

`TenderHull` now places a `tractor_emitter_capital` against the bay's forward wall, looking aft out of
the mouth. It is fed directly by a capital reactor core in the deck beneath it, which is coolable at its
whole 4,096 W and needs no #241 cap. A Tactical console stands beside it. Recovery then happens with the
craft held `DOCKED` in the beam, and the link ends `TARGET_GONE` when her ship is deleted.

## Decision D4 — Keys, readiness version 4, and steps applied at the drain

The Tactical Tractor page gains four keys per emitter, in the ids that were free below the first block,
so no id moved:
- T1: **Tow** −121, **Dock** −122, **−5 m** −123, **+5 m** −124;
- T2: −125 to −128 in the same order.

Tow and Dock send `voidcraft:tractor.set_mode`. The length keys send `voidcraft:tractor.set_length` as a
relative step. The step is taken from the setting when there is one, else from the tether a TOW holds,
else from the standoff, and stays within the class's range.

**Strength and length are ACTION commands.** `voidcraft:tractor.set_strength` was DESIRED_STATE, and the
key sent an absolute value computed at the press. Two presses before one drain then carried the same
value and coalesced, so two presses moved one step (T4 review). Both commands are now ACTIONs with a
relative payload, which the server applies at the drain to the setting it holds then. Settings sent in
one tick still apply in order, so the newest wins.

**Readiness version 4.**
- Each tractor row gains a sixth byte: a TOW's tether, a DOCK's distance to go (rounded up), or else the
  crew's tow length setting.
- The strength byte's high bit is a third mode bit, so TOW and DOCK ride.
- The fault byte's spare bits carry DOCKED, and whether this seat's engage keys aim at its designation.
  That second bit is computed by the same `designatedTarget` the press uses (`TractorSeatRows`), so the
  Aim line and every tooltip read the server's own choice rather than guessing it from the target
  read-out.
- Version 3 is refused.
- The widest report is 817 bytes, 4,085 of the 4,096 B/s `TacticalBandwidthBudgetTest` allows.
- `TractorSeatRows` reads a ship's emitters once per publish, not once per seat.

**Presentation.** A TOW row reads `TOW n m` and a DOCK row reads `DOCK n m` or `DOCKED`. The beam's
travelling marker is told apart by shape: an arrowhead for a reel, a bar across the beam for a tow, and a
diamond for a dock (ADR-0073's chevron, now per mode). The packet already carried the mode, and the new
modes' ordinals were appended.

## Decision D5 — The hold cone governs acquisition only

A latched HOLD, TOW or DOCK now survives its ship turning the emitter away. PULL and PUSH reel along the
emitter's own axis, and still break `OUT_OF_ARC` past the 60° hold cone (`TractorMode.keepsHoldCone`).
The capture needs this: the Endeavour turns round with the corvette in tow. It is also what a player
expects of a beam that already holds something.

**This changes HOLD.** Before, a held target 60° off the emitter's axis broke `OUT_OF_ARC`. The Tow
scenario never turned a holding tug that far, and its tests are unchanged.

## Decision D6 — A turned emitter keeps its state

Rotating a placed emitter re-registers it under a new key, because placement is immutable. Before this
change, discovery authored the new component fresh. A turn therefore reset its heat, cleared an overheat
trip, and dropped the crew's strength and tow length.

`ComponentExtension.reauthoredFrom(predecessor)` now lets a type carry state across a re-registration.
`IncrementalComponentDiscovery` calls it only for a same-class predecessor in the same cell.
`TractorEmitterExtension` keeps the predecessor's strength, heat, trip and tow length. Types whose
state follows the axis keep the fresh payload by default.

## Decision D7 — `scenario capture`, and what the fake world needed for it

`/voidcraftdev scenario capture` (`CaptureScenario`), in the scenario catalog with the hangar service.
Its beats are listed in [`quick-combat-scenarios.md`](../quick-combat-scenarios.md) ("Capture").

The Endeavour is refitted for the run:
- three keel emitters, all looking straight down: light aft at (1,0,−4), capital amidships at (1,0,4),
  and capital forward at (1,0,13);
- a capital core set into her deck at (−1,1,8);
- her assembler plate trimmed from her keel.

The emitters are a metre to port of her centre line, and the core sits inside her deck, because every
first placement put her own blocks on a shallow beam's line (`OWN_HULL_OCCLUDED`). Those blocks were her
ventral shield emitter, a core beside the keel, and her own plate.

The run, in order:
- She flies over a ballasted corvette (about 395 t) on the autopilot. The light beam HOLDs it, and it
  runs and tears the light beam off `OVERSTRAINED`.
- The capital beam TOWs the running corvette. The gunner presses again every tick the boresight finds
  no hull, until the corvette crosses it.
- The second capital beam joins, the two forces are reported adding, and the second lets go.
- She turns round on the autopilot at 30 % throttle while the tether pays out to 60 m against the
  corvette's engine. She then takes up the tow ten percent every ten seconds, to 60 %, and flies at
  least 100 m from where she turned.
- From the tick the tether has paid out, the step fails the run if the corvette strays past 15 % of the
  tow length.
- RELEASE frees the corvette.
- A capital beam on the shielded Bastion, from 17 m above it and so outside its field, is refused
  `TARGET_SHIELDED`.
- The Tender launches, docks and recovers her shuttle on the bay beam (D3).

Two numbers were chosen for the tolerance, not tuned into it:
- **60 m** is the length at which the 2.7 m re-stretch of D2 is a twentieth of the tether.
- **The throttle ramp** exists because the spring meets each step of pull with stretch until the observer
  takes it up. The full throttle at once stretched the tether by the whole difference.

In process at 1.0×, the tether stayed between 60.5 and 66.6 m through a 193° turn and a 100 m carry. The
shuttle docked 0.50 m and 0.0° off at 0.06 m/s, and was recovered.

Three supporting changes:
- **`FakeShipWorld` hulls take off and land.** Before this change, `restOnGround` held every hull on the
  ground forever, braked and unturning, even when lift engines carried it up. There was then no way to
  put a hovering command ship and a grounded corvette in one world.
  - Each hull's ground is now where it stood when first integrated. The ground is recorded as a point of
    the hull, so re-anchoring at a new centre of mass does not move it.
  - A hull more than 5 cm above its ground flies: gravity pulls it, nothing brakes it, and it turns
    freely. It lands when it comes back down.
  - Hulls that never lift behave exactly as before.
- **`CombatSteps.capReactors` caps only standard cores.** A light or capital core is coolable at its
  whole output (#271), so capping it only took power away. No other built-in scenario that caps its
  cores has a non-standard one (the fleet's light-cored corvettes are not capped), so nothing else
  changes.
- **`ScriptedCrew`** gains `tractorLength` and an absolute `throttle`.

## Decision D8 — ADR-0072 D13 was corrected before TOW and DOCK built on it

An independent physics review of the D13 load integral, done for this issue, found two defects:
- it was unstable at a small mobility ratio (r below about 0.1 at κ = 0.2; the boom tug's r is about
  0.05);
- every free-space pull overshot its standoff.

Both are fixed, and κ is retuned from 0.2 to 0.4, in ADR-0072's "D13 correction", which records the
derivation, the numbers and the tests. TOW's tether and DOCK's vector observer are built on the corrected
form. This record adds no further change to the observer.

## Consequences

- A beam now has five shapes, HOLD, PULL, PUSH, TOW and DOCK, over one spring and one observer. Only TOW
  changes the stiffness, and only through `TractorBehaviour.tether()`.
- `TractorDocks` is the smallest contract DOCK needed, and the hangar service is its one implementation.
  A future docking port, such as a ship-to-ship airlock, would be a second implementation, not a change
  to the tractor system.
- HOLD's cone rule changed (D5), and κ changed (D8). Both are recorded where they are decided.
  `TractorScenarioIntegrationTest` and `TowOnTheGroundTest` pass unchanged: reeled in to 13.0 m, towed
  24.8 m, and pushed clear at 94 m, with the corvette tearing free at 35 m.
- The readiness wire moved to version 4, so a client from before this change is refused its tractor rows
  rather than misreading them.

## Independent review

Two independent reviews ran before this work built on what they covered. Both were same-family
reviews in agent contexts separate from the implementer's; cross-model review was not asked for.

- A review of the Tactical Tractor page (issue #276, T4) found four defects:
  - the aim was shown from the target read-out;
  - a ship's emitters were read once per seat;
  - a turn reset an emitter's heat and trip;
  - strength presses coalesced.

  Each is fixed in its own commit, with a test that failed before the fix and was re-run after it.
- A physics review of the load integral found the D13 instability and overshoot (D8). The fix and its
  tests are recorded in ADR-0072.

No review of the TOW, DOCK and capture code itself has been run yet, and none is claimed.

## What was not verified

- **Nothing here has run live.** The owner runs the live checks. For the capture, those checks are a
  real client filming `scenario capture` and keying on the beats listed in
  [`quick-combat-scenarios.md`](../quick-combat-scenarios.md). What a live run risks that the fake does
  not:
  - Valkyrien Skies' contact between the dragged corvette and the lane;
  - whether the lane has room for the 60 m tether through her turn;
  - the 17 m hover clearance over the Bastion's shield field;
  - the shuttle's lift over the bay's lip, as Valkyrien Skies weighs her and grounds her.
- The Tactical page's Tow, Dock and length keys have not been drawn by a client.
- The in-process friction and ground contact are the fake's (ADR-0072 D13 records its assumptions), not
  Valkyrien Skies'.
