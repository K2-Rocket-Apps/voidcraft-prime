# ADR-0095: Standoffs are measured from hull to hull

- **Status:** **Accepted**
- **Decision date:** 2026-09-30
- **Owning issue:** #269 (the owner's combat requests: "a fight, Endeavour vs Cosco, both using everything they
  got while flying")
- **Amends:** [ADR-0093](0093-engage-all-fights-every-hostile-on-the-move.md) D2 (ORBIT) and
  [ADR-0077](0077-helm-throttle-autopilot-and-navigation-target.md) (APPROACH, FOLLOW): the standoff is the
  clear space between two hulls, not the distance between two points.
- **Verification:**
  - `HullBoxTest`: a box's reach along each axis, across it, turned with its ship, placed off-centre, and
    moved with a belief.
  - `AutopilotStandoffTest`: with no boxes the standoff is the old point standoff; off the Cosco's beam it is
    the standoff beyond her side and the Endeavour's own bow; off her bow, beyond her stem; it follows the
    target's heading; her own anchor is put where her box clears.
  - `CoscoDuelIntegrationTest` (`./gradlew capitalScenarioTest`): the owner's duel in process.
  - `CoscoForwardFireIntegrationTest` (`./gradlew capitalScenarioTest`): FIRE ALL BEARING from her bridge
    at a drone 90 m and the Endeavour 250 m dead ahead of her bow.
  - `WeaponBankPlannerTest`: out of reach; laid on the hull a turret bears on; the mounts facing the target
    traced first.
  - Live: `DUEL_SIDE=bow verification/duel/capture.sh` (2026-09-30, 12/12). The Endeavour was 210 m dead ahead of
    the Cosco's bow. The Cosco's ENGAGE ALL fired 22 phasers per press at her, and struck her shields.

## Context

The owner put the Endeavour against the USS Cosco with both ships on ENGAGE ALL, and saw no shield light up
on the Cosco (the owner's bug N1). The live duel harness (`verification/duel/`) reproduced it: the
Endeavour fired 34 beam volleys and 7 torpedo salvos, the Cosco's shields read `lastHit=none`, and within
16 s the Endeavour lay crippled on the grass under the Cosco's stern. The Cosco never moved: her range to
the Endeavour stayed at 322 m for three minutes.

`CoscoDuelIntegrationTest` runs the same commands in process. What it showed:

- **Every standoff was measured from a point.** ORBIT drew its circle round the target's believed position
  (her centre of mass) at the doctrine's standoff: 77 m for the Endeavour's 128 m beam, 115 m for the
  Cosco's 192 m phasers. The Cosco is 266 × 156 × 523 m. A circle 77 m from her centre lies inside her hull,
  and that is where the Endeavour flew. The Cosco's own circle, 115 m round the Endeavour, would have put the
  Endeavour 150 m inside *her*.
- **A level ship cannot lay a turret on a capital hull's centre.** Hover holds pitch and roll level. The
  Endeavour's beam turret lays within 5° of her bow. ORBIT flew her at the height she had when it engaged,
  on her pad, while the Cosco's centre, which fire control aims at, stood 85 m higher: 12° up. Every press
  was refused NOT BEARING.

## Decision

### D1. A hull is the box it is fitted in

`HullBox` (model) is a box's centre in the world, its half-extents along the ship's own axes, and those
axes. Its `reach(direction)` is how far from the centre a line in that direction leaves the box.

`HullBoxes` (domain navigation) answers a ship's box. Production reads it from the shield field box, placed by
the ship's frame. That box is the modelled volume Issue #20 already fits to a hull at its extent plus 1.5 m,
and `HullExtentSource` measures a contact's size from it for the same reason. A ship with no shield bank has
no box, and every standoff from it is measured from its position, as before.

### D2. The target's box rides on the Helm's fix

`NavFix` gains `Optional<HullBox> hull`. `NavigableContacts.fixOf` carries the target's box to the seat's
believed position, so its position error is the estimate's own.

This is a disclosure: a seat that can navigate by a contact learns its shape and attitude. That is what a
track good enough to fly by gives. The size band a sweep discloses was already derived from the same box.
The position the box sits at is still belief.

`AutopilotTargetFixes.hullOf(ship)` answers her own box, which is hers to know.

### D3. APPROACH, FOLLOW and ORBIT stand off hull to hull

The point she flies to is the target's box centre, plus the unit horizontal direction toward her times:

> standoff + the target box's reach toward her + her own box's reach back toward it

Her anchor is then offset by where her box centre sits relative to it.

Round a long hull the circle becomes a rounded oblong that keeps the standoff clear of her skin. Off the
Cosco's beam the Endeavour flies 77 + 133 + 25 m from the Cosco's centre; off her bow, 77 + 262 + 25 m. The
Cosco flies her port side 115 m clear of the Endeavour, not her centre. With neither box, the arithmetic is
exactly the old point standoff.

### D4. ORBIT is flown level with a measured target

The circle's height is latched once, as before. When the target has a box, it is now the higher of her own
height and the target's believed position, which is what her weapons are laid on.

A target below her leaves her where she was, so the old reason for the latch still holds: a circle at a
guessed height flew her into the ground.

### D5. `inspect combat` answers per bank family

ENGAGE ALL presses every energy family in one tick. The fire-result ledger kept one "last salvo" per seat, so
the acknowledgement of the first press replaced the last press's answer with `REJECTED`. The phaser banks
that carry a capital hull's fire were never visible.

- **Ledger.** It now keeps a seat's last eight salvos by sequence (`salvoOf(seat, sequence)`). An
  acknowledgement for a planned press never replaces a later one.
- **Inspect.** `inspect combat` prints each family's own last answer.

### D6. A mount that cannot reach is refused OUT OF RANGE

The bank planner had no range check. A strip on the Cosco's far side that bore on the Endeavour, 400 m off,
fired its 192 m shot into empty space.

- **The rule.** A mount now fires only when its shot reaches the target's nearest skin. A mount is refused
  `OUT_OF_RANGE` when:

  > its distance to the target's believed position − the target's reach > its own reach

  - **The target's reach** is half the size its sensors disclosed (`TargetSolution.sizeMetres`).
  - **An unmeasured target** reaches everywhere, as before.
- **A strip** is refused once, when its nearest bearing segment is out of range.
- **Under `EVERY_HOSTILE`**, a mount out of range of the designation is free for the next hostile, as one that
  does not bear on it is.
- **Where it shows.** `FireRefusal.OUT_OF_RANGE` and `SalvoCount.OUT_OF_RANGE` are appended, so older ordinals
  keep their places on the wire. Tactical's Banks page and the fire-result channel read "OUT OF RANGE".

### D7. A turret lays on the part of a hull it bears on

`SeatAim` now carries the designated ship's believed hull box into the firing ship's model space
(`WeaponBankPlanner.Box`). A mount is laid on the believed position whenever that bears and reaches, as
every aim was before. When it does not, the mount is laid on the box instead:

1. take the point of its bore level with the box's centre, no deeper than 90% of its reach;
2. bring that point into the box;
3. aim where the line to that point enters the box.

A level Endeavour whose 5° turret cannot reach the Cosco's centre, 12° up, still lays on her stern where
her bore meets it. A loose box round a small hull is never aimed at when the old aim works: that is what
kept `EngageAllIntegrationTest`'s drones being taken apart.

### D8. A capital mount reaches most of her own length

The owner, aboard the Cosco with the Endeavour on the forward viewscreen, reported "my weapons don't fire in
front". `CoscoForwardFireIntegrationTest` presses FIRE ALL BEARING from her bridge at ships dead ahead.

- **Before.** With the Endeavour 250 m off her bow, nothing fired. Every forward phaser strip was OUT OF
  RANGE: a capital array reached 192 m, and she is 523 m long.
- **The change.** Capital turrets and phaser arrays now reach 480 m (`WeaponTuning.CAPITAL_REACH_CELLS`),
  and a capital spinal mount 800 m. Standard and light mounts are unchanged.
- **After.** Her four bow strips fire and hit.
- **What still does not bear.** Her dorsal and ventral rings face up and down, and a ship dead ahead lies on
  the edge of their 90° half-arc. A 100° arc was measured: the ventral and dorsal strips then bear but meet
  her own hull, and their traces used up the press's fan-out, so fewer bow mounts fired at the drone. The
  arc stays 90° until the planner traces the mounts facing the target most squarely first.
- **What the longer reach costs.** Nothing more for the own-hull walk (`WeaponRaycast.trace`), which now ends
  where the ray leaves the firing ship's own extent. None of her blocks lies beyond it, so the answer is
  exact. A capital mount's walk costs her size along the ray, not its reach.

### D9. The mounts facing the target most squarely are traced first

A press traces at most `MAXIMUM_FAN_OUT` (96) lines. It used to trace mounts in slot order, so on a capital
hull the budget could go to strips on her far side whose lines all meet her own hull, before the bow strips
facing the target were tried. The planner now tries every mount, and every whole strip, in order of the angle
between its facing and the line to the target. The answers are then put back in slot order, so readers see
the same layout as before. `WeaponBankPlannerTest` holds 96 arrays facing across the target, all blocked,
ahead of three facing it squarely: the three fire, and the three worst-facing arrays are the ones held.

## Consequences

- **Measured in process.** In `CoscoDuelIntegrationTest`, under gravity and with both ships weighed and turned
  by their own blocks, the Endeavour circled level with the Cosco's centre. Her beam and torpedoes put **53
  hits (15,000 J)** on the Cosco's shields in two and a half minutes, where before the change there were
  none. Both ships circled at 15–25 m/s.
- **The Cosco's fire, answered.** Each press now reads like `PHASER FIRED=3 NOT_BEARING=44 OWN_HULL=4
  OUT_OF_RANGE=43`. Before, 43 of those "fired" and missed.
- **What the in-process duel showed about the harness.** `ScenarioHarness` protects unclaimed ships by
  default, and every hit on the spawned Endeavour was refused `PROTECTED`. A server defaults to
  `-Dvoidcraft.damage.unclaimed=open` (ADR-0067 D6). With that, the duel matched the live run:
  - the Cosco's fire committed 21 hits, collapsed the Endeavour's shields four times and damaged 412 hull cells;
  - her sensors went seven seconds in, and she dropped out of the fight.
- **The fake world's defaults are not flight.** A duel run without gravity climbed both ships forever, since
  hover's weight support has nothing to cancel. With attitude frozen, the Endeavour could never turn her bow
  onto the Cosco. The duel test configures the world as the flight tests do.
- **Collision is not avoided, only not aimed at.** A box is a bound, not a mesh. A standoff smaller than a
  hull's own curvature can still clip a nacelle. The doctrine's standoffs (60% of the shortest weapon's reach)
  keep well clear of the Cosco's.

## Amendment 1 (2026-12-26): a circle round a hull she was shown clears its plating

- **Status:** Accepted, under the owner's 2026-12-26 build order for the targeting plan
  ([`2026-12-26-targeting-scanning-and-sensors.md`](../superpowers/plans/2026-12-26-targeting-scanning-and-sensors.md),
  revision 8).
- **Why.** On ENGAGE ALL against an uncrewed Cosco, an Endeavour cut nothing. D3's circle is drawn round the
  Cosco's box, and most of that box is empty space round her saucer, nacelles and secondary hull. Measured in
  process, the Endeavour circled 85 to 190 m off the nearest plating, beyond her beam's 128 m reach. Carried round
  by hand 60 m off the outermost plating at her height, the same weapons cut 115 blocks and struck 3 components in
  150 s, so the weapons were not what failed. Holding the aim on the first hull hit was measured too (plan 3.3).
  It was no better in any of six runs, and worse in five, so it was set aside.
- **Decision.** When the Helm seat's contact holds `HULL_SILHOUETTE` (ADR-0134: the coarse 16-cell shell at
  `BETTER`, the fine 32-cell one at `DEEP`), its fix carries that silhouette as a `HullOutline` about the target's
  box (`NavFix.outline`, from `SilhouetteOutlines`). ORBIT's radius in a direction is then measured to the farthest
  shell cell near her line, out to that cell's corner, plus the standoff and her own reach back
  (`AutopilotRun.outlineRadius`). A cell counts when it lies above or below her line within her own half-height,
  and across it within her own half-beam plus half the standoff. That half is her look-ahead along the circle, so
  plating she would circle on into is stood off before she is beside it. Each test also allows the cell's corner,
  since a cell turned with its hull reaches that far, and 2 m. A part she would pass well above, below or beside is
  no reason to stand off. An outline with no cells is a failed scan, and the circle is the box's. With no
  silhouette the circle is D3's, round the box.
- **Rules kept.** The outline is what the seat was shown: the same shell Tactical's target glass draws, gated by
  the same knowledge field. A decoy has no hull box on the Helm (`HullBoxes.ofShields` holds none for it), so it gets no outline and is still circled as a point. `SilhouetteOutlines` maps a decoy to its launcher's shell, as the glass does, for any later caller that does give one a box. A shell finished
  after the seat's last return is not used. No truth is read: the Helm still flies on the believed position, and
  the outline only says where the plating lies about it. Asking for an outline demands the hull's scan, which the
  silhouette service builds within its own budget. Outlines are cached per shell and box, at most 64.
- **Switch.** `-Dvoidcraft.helm.silhouetteStandoff=off` (or `false`) draws every circle round the box again. It is
  read once, when the server wires its Helm.
- **Verification.**
  - `HullOutlineTest`: validation and defensive copies.
  - `AutopilotStandoffTest`: the circle clears the plating at her height, not the box; plating beside her line
    counts only when her own beam would meet it; the outline turns with the target.
  - `SilhouetteOutlinesTest`: coarse at `BETTER`, fine at `DEEP`, none below; the cell centres about the box; no
    shell finished after the seat's last return.
  - `SilhouetteStandoffSwitchTest`.
  - `CoscoDuelIntegrationTest.anUncrewedCoscoIsCutWhenTheCircleClearsHerPlatingRatherThanHerBox`
    (`./gradlew capitalScenarioTest`): ENGAGE ALL flown, nothing scripted. With the switch off: 0 blocks, 0
    components. With it on: 27 cells damaged, 27 blocks removed, 1 component struck.
  - How wide the strip is decides how close she comes, measured in the same duel (blocks removed / components
    struck): the cell's half-size and no look-ahead, 108 / 3; the corner, 32 / 1; the corner and half the standoff
    (as built), 27 / 1; the corner and the whole standoff, 0 / 0, since on the Cosco that clears nearly her whole
    box again. The narrower strips came closer to the plating, so half the standoff was kept, trading hits for
    clearance. The first version was the half-size one, and the independent review found it gave no look-ahead.
    `carriedWithinReachTheEndeavoursFireCutsHer` is Phase 0's control.
- **Risk.** Collision is still only not aimed at. Plating more than half the standoff beside her line is not stood
  off until she turns towards it, so she can pass that close to it, and a part narrower than a cell can be missed
  by a coarse shell.
