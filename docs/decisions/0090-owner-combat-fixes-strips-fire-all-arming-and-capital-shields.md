# ADR-0090: Phaser strips, FIRE ALL, torpedo arming, a console's own ship, and capital shield hits

- **Status:** **Accepted**
- **Decision date:** 2026-09-30
- **Owning issue:** #279 (the USS Cosco), under #269
- **Related:**
  - ADR-0063 (D10): the shield bubble.
  - ADR-0067: fire results.
  - ADR-0071: phaser arrays, banks and the own-hull interlock.
  - ADR-0084: the MSD hologram.
  - ADR-0087: ENGAGE ALL.
- **Verification:**
  - Unit tests:
    - `WeaponBankPlannerTest`: three strip cases, plus arcs and fan-out by constant.
    - `PhaserArrayTuningTest`.
    - `SweptContactFuseTest`: arming by distance, the dud, and the own-hull pass.
    - `TacticalButtonIdTest`, `ViewerButtonsTest`, `TacticalBanksPresentationTest`, `TacticalBanksPanelTest`.
  - The Cosco generator's own tests.
  - `FleetCoscoIntegrationTest`: every corvette is watched, and none takes a hit.
  - The live run recorded below.

## Context

The owner fought the USS Cosco in `scenario fleet` and from a spawned Endeavour, and reported eight problems:

1. **With a lock, FIRE ALL did nothing; without one, it fired.** The Tactical page's FIRE ALL sent one fire command
   per mount. On the Cosco that was a hundred commands in one tick, so the per-tick submission limit answered "too
   many commands; wait a moment". With a designation, each phaser was aimed at the target and refused outside its
   arc. The Banks page showed `0 FIRED, 0 HIT · 96 NOT BEARING`. The reason:
   - Her dorsal and ventral arrays face straight up and down.
   - A capital phaser's half-arc was 60°.
   - So a target anywhere near her own plane bore on almost nothing.
2. **Phasers should be strips all round her.** The game should work out which part of a strip can hit, and fire from
   there, so she can hit ships on every side.
3. **One press should fire everything that can hit the target,** torpedoes included, with separate phasers-only and
   torpedoes-only keys.
4. **The Endeavour's Captain console drew the Cosco's hologram** when the Endeavour lay beside her.
5. **Enemy weapons appeared to hit their own shields in fleet.**
6. **The enemy should target the player, not each other.**
7. **The Cosco showed no shield animation.**
8. **Torpedoes did nothing to ships.**

## Decision

**D1. Phaser arcs cover more of the half-space the array's face looks into.** LIGHT, STANDARD and CAPITAL arrays
have 60°, 75° and 90° half-arcs (`WeaponTuning`). Before, they were 30°, 45° and 60°. A capital array bears on
anything in front of its face. The own-hull interlock still decides which lines are clear. Phaser arrays exist
only on the Cosco, so no other hull changes.

**D2. Touching phaser arrays that face the same way form a strip, and a strip fires once per press.** The rules
(`WeaponBankPlanner.strips`, `fireStrip`):
- "Touching" means across a face, an edge or a corner: 26-neighbour cells.
- Under a designation, the strip's segments are tried nearest the target first.
- The first segment that is ready, bears and has a clear line fires along the line to the target. That segment is
  the part of the strip that can hit.
- The other segments keep their charge, so the next press fires the strip again from the next-best segment while
  the first cools.
- A strip in which nothing can fire is refused once. The reason is the one that stopped its best segment, in this
  order of preference:
  1. its own hull in the line;
  2. not ready;
  3. held by the fan-out cap;
  4. not bearing.
- Under boresight, every segment fires along its own facing, as any mount does.
- The fan-out cap rises from 64 to 96 lines.

The Cosco's phaser sites are laid as strips of up to three segments (`LayoutExterior.strip`):
- along her saucer's dorsal and ventral rings (ring tangent);
- round her rim;
- along her spine, flanks and stern;
- along her nacelles.

A segment the skin or another fitting refuses shortens its strip.

**D3. FIRE ALL is one bank-fire command over every mount and tube.**
- **Selector.** `BankSelector.AllBearing` now expands to every energy mount and every tube.
- **Keys.** The main page's key (104) and the Banks page's key (-105) send the same command, with
  `DESIGNATION_OR_BORESIGHT`:
  - With a target, everything that bears fires, and every tube within 45° of it launches.
  - With none, every energy mount fires along its facing.
- **PHASERS** fires every strip the same way. It uses id 109: the byte's negative half is full with the tractor keys,
  and 109 sits between ENGAGE ALL (108) and the viewer's keys (110 and up).
- **TORPEDOES** (-106) still needs a target, because a round steers to one.
- **Banks page layout:** FIRE ALL, PHASERS, TORPEDOES, PD AUTO, PD OFF.
- **ENGAGE ALL is unaffected.** It presses one family at a time (ADR-0087), so FIRE ALL's wider reach cannot make it
  launch.

**D4. A round arms after its delay, or once it has flown 24 m, whichever comes first** (`WarheadSpec.armed`,
`CLEAR_ARM_METRES`).
- **Before:** a torpedo's 20-tick delay was about 150 m of flight. Every nearer target took a dud: a corvette on the
  Cosco's rim, the drone off the Endeavour's bow.
- **Its own ship:** it is still never tested while the round is unarmed, so a round leaves its tube cleanly.
- **Amended 2026-11-21 (owner):** the arming delay now guards the round's own hull and nothing else. An unarmed round
  that meets another ship's hull or field, or a world block, detonates there instead of ending as a dud. Before, a
  torpedo, flak shell or Nullstar fired at anything nearer than 24 m (a block 10 m ahead, a ship spawned beside you)
  vanished with no blast. The launcher keeps the protection the delay gave her: an unarmed torpedo or flak shell
  whose world blast would reach her (within twice its radius plus a cell of her block extent, the reach of a vanilla
  explosion on bodies, or of her own bubble's skin, which its shield ingress would charge) is still a dud, an unarmed flak burst
  never splashes her, and an unarmed Nullstar's wave spares her (`NullstarContactHook.Context.sparedLauncher`). A
  proximity fuse still waits to arm, since it triggers without contact. An unarmed Nullstar's wave still sweeps
  living bodies in its radius, her own crew included: sparing them is an open question for the owner. ENGAGE ALL's 34 m torpedo gate below is
  unchanged: it is a launch margin, not a fuse.
- **The planner's tube arc:** after 24 m straight out of a tube, a round is clear of the hull round the tube. The
  planner fires a tube only at a target within 45° of its facing.
- **ENGAGE ALL's torpedo gate:** the arming run plus 10 m, now 34 m instead of about 165 m.
- **Beam overlap (Issue #240):** the default beam turret reaches 128 cells, approximately 128 m,
  and the torpedo arms by 24 m of travel (or sooner if its 20-tick delay elapses first). Their
  ranges therefore overlap; line of sight, mount position, trajectory and target movement still
  decide whether a particular shot reaches an armed impact. The 34 m automation gate adds margin
  and is not the fuse threshold. `WeaponTuningTest` pins the default range relationship.

**D5. "Aboard" means the smallest ship whose own voxel bound holds the player.**
- **The rule.** The client's `VsClientShipTransforms.shipCarrying` and the server's `VsShipAdapter.shipCarrying`:
  1. carry the player into each candidate ship's frame;
  2. require the player inside that ship's voxel bound grown by 3 m;
  3. answer the smallest ship that passes.
- **Why.** An Endeavour beside the Cosco stands inside the Cosco's world box.
- **The Captain's console** draws the ship its seat's systems display is sent for. The server sends that display only
  to the Captain seat. The console falls back to the aboard rule only until the first display arrives.
- **Hovering.** The hologram's hover tooltips already name each component. They now describe the console's own ship.

**D6. Fleet torpedo boats designate the flagship before they launch.**
- **Before:** the scripted gunner pressed Next Target until any designation held, and the other corvettes are
  contacts to its array too.
- **Now:** it steps through Next Target until the designation names the flagship, and only then presses Launch.
- **Gunships** fire along a turret laid on her, as before.

**D7. Large capital fields light each hit as a local dome on the hull.**
- **The problem.** The bubble encloses a hull's bounding box. For the Cosco it stands hundreds of metres off her
  skin, so a hit lit a patch of it out beyond the corvette that fired. That read as the corvette hitting its own
  shield, and nothing lit on her.
- **The dome.** `ShieldFieldRenderer` now draws each live event on such a hull as its own 14 m sphere, sunk 40% of its
  radius into her hull where the shot met it.
- **Placing it.** The renderer walks from the event's committed anchor straight in, along its face's normal, to the
  first block the client holds. This is the line the anchor was moved out along.
- **Cost.** The walk is bounded (640 blocks) and is made once per anchor, not once per frame.
- **Other hulls.** Smaller hulls keep the whole bubble.

**Superseded 2026-11-21 (ADR-0064 Amendment 3):** every hull now draws her whole bubble, the Cosco included. The
domes were needed only because a shot fired from inside her bubble was stopped at her field box and lit the bubble
beyond its shooter; such a shot now reaches her hull, so a lit patch is always where the shield really met it.

**Tempest follow-up (2026-10-07).** The 96 m cutoff also caught the later 259 m USS Tempest,
whose fitted shield bubble has a longest radius of about 220 m. Her shield therefore appeared as
individual impact domes even though server collision used the full bubble. The renderer cutoff is
now 300 m: Tempest draws the same full shape used for collision, while the 523 m Cosco (longest
radius about 450 m) retains the local domes required above. The server's shield geometry is unchanged.

**D8. The Cosco carries tubes on every face.**
- **The problem.** A tube bears only within 45° of its facing, and her six tubes looked only ahead (four) and
  astern (two). The live run of 2026-09-30 locked a corvette off her port side. Her Banks page then offered no
  torpedo salvo, and TORPEDOES launched nothing: `LAUNCHER/BOW: NOT_BEARING=4, LAUNCHER/AFT: NOT_BEARING=2`.
- **Not a wider arc.** A tube that bore further off its facing would send its round round a turn of up to
  150 m, and an armed round detonates on any hull it meets, its own included. From a bow tube, that turn
  crosses her own saucer.
- **Now.** `LayoutExterior.broadsideTubes` adds two tubes on each flank of the secondary hull, two on the
  saucer's top and two under it. That makes fourteen, and a tube looks out of every face.
  - Each lane is clear to the same range as her other mounts.
  - Each tube's two magazines stand in her shell behind it, never in a room or corridor.
  - `CoscoSystemsReservationTest` holds her to a tube on every face. `CoscoMagazineAssociationTest` checks
    that each of the 14 tubes is fed by exactly its own two magazines.

## Consequences

- **The Cosco can engage ships on every side.** Her strips bear across their faces, so a locked target anywhere
  round her has strips with a clear line, and each fires once per press. A target straight below her keel is still
  covered only by her ventral strips.
- **Strip segments in the mount list.** A strip's segments still appear there one by one. A strip that fired from one
  segment reports the rest as neither fired nor refused.
- **Torpedoes now work at close range.** A round that must cross its own hull more than 24 m out would detonate on it.
  No tube is sited that way: the planner fires a tube only within 45° of its facing.
- **Server authority is unchanged.** Every fire, aim and refusal is still decided on the server. The client's aboard
  rule only chooses what a console draws.
