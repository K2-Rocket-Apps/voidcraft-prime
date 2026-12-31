# ADR-0064: Generalized shield damage boundary

- **Status:** Accepted
- **Decision date:** 2026-09-27
- **Owner:** [Issue #267](https://github.com/CrazyMan28/voidcraft-prime/issues/267)
- **Related work:** [Issue #262](https://github.com/CrazyMan28/voidcraft-prime/issues/262) remains
  limited to beam/guided-round presentation. It does not own this ingress rule.
- **Amends:** [ADR-0027](0027-authoritative-production-damage-engine.md) and
  [ADR-0063](0063-shield-balance-impact-localization-and-combat-presentation.md) where they
  describe external shield interception.

## Context

The old production path knew that a beam or guided round was external only because its weapon
system chose a shield-specific route. That left vanilla TNT and any future external damage source
able to reach Minecraft's direct block mutation path without a shield decision. It also made the
rule easy to forget when adding a weapon.

## Decision

1. A primary damage request names both its world-space origin and its intended world-space impact.
   `DamageEngine` asks the one `ShieldSystem.resolveBoundary` seam whether that segment enters the
   target's active fitted field. It does not switch on weapon type.
2. A source strictly outside the envelope whose segment crosses inward resolves at the exact field
   entry. The classifier, absorption, frequency bypass, collapse, residual hull energy, and shield
   impact presentation all use that one result. A source inside the envelope, and a segment which
   does not enter it, do not consume shield charge. `INTERNAL_SECONDARY` remains an explicit
   inside-only path for reactor failures, damage cascades, fire, decompression, and other interior
   hazards.
3. Beams, torpedoes, projectiles, explosions, and future primary damage sources use
   `DamageIngress.PRIMARY`; they differ only in their physical origin, impact, energy, and damage
   shape. `LEGACY_EXTERNAL` is retained only to replay persisted pre-boundary requests safely.
   (Since [ADR-0108](0108-shield-contact-and-world-block-impacts.md) Amendment 2, a torpedo or missile that
   collapses the face it struck spends its residual at the hull cell its path meets, not at the field entry.)
4. Minecraft explosion integration occurs before `Explosion.finalizeExplosion` mutates blocks. It
   removes ship-owned entries from the engine's mutable affected-block list, groups the list by
   ship, and submits at most one bounded `BLAST` request per affected ship through the shared
   ingress. Ordinary world blocks remain on Minecraft's list. Refusal remains fail-closed: falling
   back to Minecraft mutation would be an unobservable shield bypass.
5. Vanilla/environmental damage has the explicit server-world actor
   `actor:9223372036854775807`, no fabricated source ship, and no IFF attacker relationship. It
   still requires a normal claim grant; protection is not bypassed to make TNT work. Damage codec
   v4 persists the optional source ship and migrates v1-v3 ship-backed provenance.

The generic explosion admission works only over the source engine's already-bounded affected-cell
list. It performs no hull scan, emits at most one request per ship, and all state mutation returns
to the authoritative server tick.

## Consequences

An exterior TNT blast beside an active face drains that face and produces a ripple at the field
entry, not at the hull cell that Minecraft selected. Repeated blasts can collapse the face; later
blasts reach hull blocks. A TNT block that detonates within the envelope still damages the hull
directly and leaves shield charge unchanged.

Tests cover the shared rule for beam, torpedo, projectile, and blast requests; external TNT hold,
collapse, and interior bypass; exact explosion presentation location; codec migration; claims; and
the absence of an environmental IFF attacker. `scripts/shield-boundary-tnt-smoke.sh` is the live
two-ship, block-built-hull/TNT acceptance run.

## Amendment (2026-10-01, PR #310): "inside the envelope" means inside the hull's field box too

The envelope in Decision 2 is the bubble: the field box scaled until it encloses the box's corners
(ADR-0063 D10). Along each axis that reaches up to `sqrt(3) - 1` of the half-extent past the box's
face. On a small hull that band is a few metres. On the USS Cosco (Issue #279, 266 × 156 × 523 m) it
reaches about 190 m past her bow and 95 m past her sides. Corvettes standing 70 m off her skin
(ADR-0095) were inside it, so every shot they fired was treated as an interior hazard and skipped
her shields. `FleetCoscoIntegrationTest` (`./gradlew capitalScenarioTest`) caught it once #287 was
merged with the Cosco program.

A source outside the field box is outside the hull, and nothing interior can start there. So an
origin counts as inside the field, and bypasses it, only when it is inside both the bubble and the
field box. An origin inside the bubble but outside the box is intercepted where its segment enters
the field box. That is the face `ShieldClassifier` charges, and on a long hull it is where ADR-0063
already weighed such shots. Interior TNT, reactor failures, cascades and every `INTERNAL_SECONDARY`
hazard start inside the hull's box and still bypass. `ShieldBoundaryTest` pins the three cases:
- a close ship inside a long hull's bubble tip is stopped at the box face;
- an origin inside her box still bypasses;
- a close path that passes beside her box claims no face.

The test is still bounded constant-time arithmetic: one slab test against the box.

## Amendment 3 (2026-11-21, owner request): the visible bubble is the shield, and the only one

**Supersedes the 2026-10-01 amendment above.** That amendment gave every shield two surfaces: the bubble players
see, and the field box inside it. A ship inside the bubble but outside the box (the band, up to about 190 m off the
Cosco's bow) was stopped at the box face. In play that read as two defects the owner reported:
- the Endeavour flew inside the Cosco's bubble, fired, and her shots were still absorbed by a shield she was inside;
- the shield's animation was not where the shield was, because a shot stopped at the box face was drawn on the bubble.

**Decision.** An origin is inside the field exactly when it is inside the bubble (`ShieldBubbleShape.around`, the
shape clients draw and `ShipSegmentSweep.firstField` already collides beams and rounds with). From there, beams,
torpedoes, flak, Nullstars and explosions all reach the hull without touching the shield. From outside it, the
interaction is charged where its segment enters the bubble. `ShieldBoundary` lost its box branch and the TNT-only
`visibleBubbleInteriorBypasses` flag, since every source now follows the TNT rule. A Nullstar that met a hull with no
holding face crossed first carries `fromInsideField` to `NullstarDetonationSystem`, which then leaves its pulse
origins on the round's own path instead of moving them outside the bubble. `ShieldFieldRenderer` now draws every hull's
whole bubble, the Cosco's included: ADR-0090 D7's skin domes existed only because a shot from inside the bubble lit it
beyond the ship that fired, which can no longer happen.

**Consequence the owner accepted.** A capital hull's shield no longer protects her from a ship that closes inside her
bubble: the corvettes `scenario fleet ship cosco` lays 70 m off her skin (ADR-0095) now strike her hull directly.
Standing off outside the bubble is now the way to be stopped by it. Transporters follow the same rule
(`TransportPath.entry` and `exit`): a passenger standing in the band is inside her shield, so a transport between the
band and her pad crosses no face, and one from the band outward leaves through her bubble. `ShieldBoundaryTest` and
`TransportPathTest` pin the inside and outside cases.

A Nullstar that runs out of range already inside her bubble and detonates on her hull through the expiry fuse is
treated the same way. Known gaps: a corridor line offset sideways near the bubble's skin can start outside it and
be charged; an origin within the surface epsilon of the skin now counts as inside.

## Amendment (2026-10-03): an explosion's energy is its own, and it scales with its volume

Decision 4 left one number to the ingress: what an explosion is worth. It was `4 × min(16, ⌈radius⌉)`:
sixteen for a vanilla TNT, and 64 at the ball's ceiling, whatever the radius. The damage catalog prices a
capital hull plate at 212 and capital armour at 2,368 a cell (`CapitalArmourMaterialTest`), so a TNT could not
dent a capital hull and a custom creeper of radius 50 was the same 64 as one of radius 16. The same catalog
already says what a TNT is worth: `minecraft:tnt` proposes a radius-four, energy-64 secondary blast when it is
destroyed in a hull, and the ingress gave a primed TNT a quarter of that.

**D6. Energy is the explosion's own and it is not capped.** `ExternalExplosionIngress.energy` is
`REFERENCE_ENERGY (64) × (radius / REFERENCE_RADIUS (4))³`: a ball's reach grows with its volume. A TNT is
exactly the catalog's TNT blast (`aTntSizedBlastIsTheCatalogsOwnTntBlast` holds the two together). Against the
weapon table, a charged creeper (radius 6) is 216, about one beam shot (250); radius 16 is 4,096, one spinal
shot (4,000); radius 32 is 32,768. The only ceiling is the largest energy one hit may carry
(`MaterialProfile.MAX_ENERGY`, 2²⁴, reached at radius 256). No armour, weapon or shield number changed.

**What the energy does is the pipeline's, unchanged.** The shield boundary of Decision 2 decides it. An origin
outside the field crosses it and the face absorbs up to its charge, so a TNT drains 64 from the face it
crosses and a face holding less than that collapses and passes the remainder on. An origin inside the field is
not a shield event. A collapsed or switched-off face absorbs nothing. What reaches the hull is spent
nearest-first against the cells' own costs, so a TNT (64) bounces off capital armour (armour class 64) and a
radius-16 blast opens one cell of it. `ExternalExplosionIngressTest` pins each of these on a real fake-adapter
ship.

**What still bounds one explosion.** The ball is only how the plan samples the hull: the pipeline reads the
nearest `maxScanCellsPerHit` cells of it (1,024 by default) and refuses a ball past
`DamageConfig.RADIUS_CEILING`, so the ingress still asks for at most radius 16 and what grows with the
explosion is its energy. One explosion is still one request per ship (Decision 4) and so one plan, which
changes at most the tier's single-plan unit budget (96 on tier S). The energy that fills that budget is 96
cells' worth of the block: about radius 11 against stone (12 a cell), 19 against hull plate (72) and 61 against
capital armour (2,368). Up to there a bigger explosion cuts more, and past it the plan is marked `truncated`
instead of being quietly smaller. Spending more of a very large
explosion's energy is a larger plan, and that is a budget decision (ADR-0003), not this ingress's.

**D7. The source engine's list is walked once.** A large explosion lists every ship cell it reached, and the
list is Minecraft's own `ArrayList`. Removing those entries one at a time from the middle of it is a shift of
the tail for each, so the cost of the very case this ingress scales for grew with the square of the list: a
million listed cells did not finish in the ten seconds the test allows. The ingress now partitions it with one
`removeIf` (which also leaves the list untouched if the ship locator throws), selects the nearest cell in one
pass instead of sorting the list, and the Fabric bridge (`VanillaExplosionIngressBridge`) keeps Minecraft's
entries with one merge walk, not a hash set of every cell.
`aHugeAffectedListIsPartitionedInOnePassAndKeepsTheWorldEntriesInOrder` fails by timeout on the old loop.

**D8. The bridge says what it did.** An explosion that reached a ship logs one line on
`voidcraft/explosion-ingress` (`DEBUG`, or `INFO` with `-Dvoidcraft.bridgeDiagnostics=true`): its origin and
radius, the hull cells taken from the engine, the ships submitted and refused, and the energy each carried.
`scripts/explosion-ingress-smoke.sh` reads it. The line also says how long the ingress took: 16 ms for a
103,627-cell list at radius 64, where the vanilla engine's own work on the same blast held the server 8 s behind.

**D9. The impact is the nearest listed cell that holds a block.** The source engine's list is not a list of
blocks: it is every cell a ray crossed with strength left, and the air a ray crosses is in it, so a ship's list
is mostly the empty cells of her claim. The ingress took the nearest *listed* cell as the impact, and whenever
the explosion's origin lay inside the ship's claim that was the origin's own empty cell. The segment the
shield boundary tests (Decision 2) was then a few centimetres long and never reached the field, so an
explosion just outside a shielded hull bypassed the shield. A live run found it: a TNT 2.5 m over a shielded
cascade hull listed 991 cells for the ship, and `inspect shield` still read DORSAL 1000/1000 with
`lastHit=none`. `ExternalExplosionIngress` now reads the Ship API's block port and takes the nearest listed
cell that holds a block, probing a cell only when it is nearer than the best occupied cell so far (a handful of
reads in a list of any order, at most one per listed cell, the order of the engine's own pass). Three tests pin
it (`anEmptyCellNearerThanTheHullDoesNotHideAnExteriorBlastFromTheShield`,
`anEmptyCellNearerThanTheBlockDoesNotMoveAnInteriorBlastOffIt`,
`aShipWhoseListedCellsAreAllEmptyIsReachedButUntouched`); they fail when the occupancy read is removed.

**A ship none of whose listed cells holds a block is untouched**, and the result says so
(`unoccupiedShipCount`). That is vanilla's own rule, kept: the engine lists a block only where its blast
resistance leaves a ray strength to destroy it, so a TNT cannot list hull plating (resistance 12) and there
is nothing for it to intercept or to damage. A blast aimed at a block the engine *can* destroy (a TNT over
stone, a radius-16 creeper over capital armour) lists it, and then the shield decides. Every ship-owned
entry, empty ones included, still leaves the engine's list, because the engine also puts fire into empty
cells and none of it may reach a hull except through the damage pipeline.

`scripts/shield-boundary-tnt-smoke.sh` was written for sixteen energy a TNT (a 96-unit face drained by six
blasts and collapsed by the seventh). At sixty-four the first blast is held (96 to 32) and the second
collapses the face; and its blasts are aimed at the hull's plating, which a TNT cannot list (D9), so the
script's legs were re-cut around both: stone set into the roof under each blast, one held blast, one that collapses the
face, one that breaches through it, and the interior control. `scripts/explosion-ingress-smoke.sh` is the
same boundary headless, at the production balance, plus the radius scale.

**`shield-boundary-tnt-smoke.sh` passes after its re-cut, which took five repairs.** It had never been run when it was
re-cut. Its first live run (2026-10-03) failed, and the failures were all in the script and its harness: a relative
`--gameDir` that kept the real client from starting (on `main` too), a camera entity that rendered at a yaw other
than the one asked for, a camera aimed 11 m over the hull, a capture taken after the ripple's 1.5 s life, and breach
assertions a TNT cannot satisfy (it cannot breach plating), now stone counts. It passes with the real client: the
framebuffer around the DORSAL impact changed (11,794 pixels in the annulus, 5,411 of them brighter), the client decoded
the ripple, and the shield renderer made 30 impact-disc draws. That shows the renderer is reached and drawn for an
external TNT in a real client. It is not proof of how the ripple reads to a player (the frame shows the explosion's
smoke and a cyan streak), and it was not run against the Cosco.

**Live verification (2026-10-03, `scripts/explosion-ingress-smoke.sh`, one dedicated server on the development VM,
real Valkyrien Skies ships, production shield balance).** It passed:
- A TNT 2 m over a stone patch in a shielded cascade hull's roof drained DORSAL from 1000 to 936, exactly its 64
  energy, with no durable breach cell and the patch whole.
- A radius-16 creeper then collapsed the face (charge 0, `collapsed=true`), the remainder opened 55 durable breach
  cells, and the patch was gone.
- A TNT through the spent face destroyed stone in a second patch.
- A TNT inside a powered hull left its charged face at 1000/1000 and destroyed five of nine floor stones. That hull
  is powered, so a 64-energy drain would be refilled within about sixteen ticks and the charge alone would not show
  it: the script also requires that `inspect shield` records no hit on it (`lastHit=none`), and the 2026-10-03
  re-run, with that check, passed. Both smokes' earlier checks of this leg could not fail; see below.
- Creepers of radius 4, 16, 32 and 64 over four 9x9x3 slabs of capital armour cut 0, 1, 13 and 89 of 243 cells
  (again on the re-run). The in-process test's 0, 1, 13 and 96 agree up to radius 32; the live 89 at radius 64
  against 96 is not explained (the live script waits a fixed time after each blast, and tier S commits at most 64
  mutation units a tick against the plan's 96, so a count taken early is one candidate; that is a suspicion, not a
  measurement).
- The radius-4 zero is *not* a TNT-sized blast failing to cut capital armour: vanilla lists no armour cell for it
  (`1 with no block to damage`, no request made), so the live run does not witness the energy side of "its energy
  is the armour class". The in-process test does, with an explicitly listed cell.

**What the smoke's oracles could not do, found by independent review.** The inside-envelope leg compared the powered
control hull's face to 1000/1000 ten seconds after the blast, which a recharged face also satisfies; its "before"
readings took the last `DORSAL` line of a section that holds both hulls' readings, so they read the control's for
the target; and `shield-boundary-tnt-smoke.sh` has the same first blindness (its profile recharges 8 W a tick,
read five seconds later). Seeding either defect into the committed log made the old checks pass. They now read each
hull's own half and require `lastHit=none` on the control; the same seeds fail them.

**What bounds a very large blast.** Energy scales with the cube of the radius to 2^24 (radius 256), but one request
becomes one plan of at most 96 mutation units on tier S, from at most 1,024 scanned cells. An independent probe
(unshielded 16x16x3 slab, cells destroyed by radius 4, 11, 16, 19, 24, 32, 48, 64+) measured stone 5, 96, 96, 96, ...,
hull_plate 0, 18, 56, 95, 96, ..., belt_armor 0, 2, 7, 13, 26, 63, 96, 96 and capital_armor 0, 0, 1, 2, 5, 13, 46, 96.
So the radius keeps mattering only while the plan has budget left: for capital armour to radius 64, for the warship's
own plating to about 19, for stone to about 11. A radius-256 creeper is therefore *less* destructive to soft hull than
vanilla, which destroys every listed cell, and the bound is deliberate (ADR-0064 D7's per-ship, per-explosion cost
cap). Raising it is a damage-budget decision for the owner, not something this change makes quietly.
Before the D9 fix the same TNT 2.5 m over the hull left DORSAL at 1000/1000 with `lastHit=none`.
