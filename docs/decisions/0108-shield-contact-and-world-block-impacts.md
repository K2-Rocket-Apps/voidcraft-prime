# ADR-0108: TNT shield contact and world-block weapon impacts

- **Status:** Accepted
- **Decision date:** 2026-10-05
- **Owner:** [Issue #410](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/410)
- **Related regression:** [Issue #267](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/267)
- **Shell-blast amendment:** [Issue #423](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/423)
- **Amends:** [ADR-0064](0064-generalized-shield-damage-boundary.md) for primed TNT,
  [ADR-0028](0028-beam-spinal-weapon-power-heat-and-fire-resolution.md) for ray endpoints,
  and [ADR-0036](0036-guided-weapons-lock-contract-and-point-defense.md) for round endpoints.

## Context

Vanilla primed TNT moved through a charged visible shield and detonated only when its fuse expired.
An explosion selected no resistant hull blocks, so the old affected-block list could also miss a
nearby hull. The shield search used a fixed 48 m margin around hull bounds, which missed the tips
of capital-ship bubbles. Offensive shots and rounds ignored ordinary Minecraft world blocks.

## Decision

1. A primed TNT's movement is swept from its previous to current position on the server. The first
   holding face of a visible bubble is a collision. The TNT detonates once at that shell point and
   submits one 64-energy shield request. The synchronous vanilla explosion suppresses a second
   request to that ship by matching the source TNT's identity; other ships and ordinary world
   blocks remain eligible.
2. A down face offers no TNT collision. A TNT spawned anywhere inside a target's *visible bubble*
   has an interior blast for that target, including the gap outside its fitted field box. This is
   a primed-TNT exception to ADR-0064's field-box rule for weapon origins. Blast sampling through
   the Ship API admits nearby resistant hull cells omitted by vanilla. The detonation centre is
   separate from the shield strike point and is persisted, so residual hull damage stays inside
   the TNT's normal radius even after a face collapses or a queued request survives restart.
   A queued shell contact retains its original ship-local crossing when physics moves the ship
   before resolution. Its blast centre remains fixed at the original world detonation point.
   TNT and world-warhead blasts also query indexed shield bubbles. If a blast sphere reaches a
   holding shell from outside but no hull block lies within its radius, one shield request uses
   the nearest shell point as its crossing. It drains the face and emits the committed impact
   without inventing hull damage. An inside-bubble blast, a down face, and an already charged
   contact retain their existing bypass and duplicate rules.
3. Active bubble bounds, transformed through each live ship frame, are indexed by dimension when
   shield frames bind. A segment queries that index for candidate bubbles before exact swept
   intersection, so a shot or TNT tick does not enumerate every active ship. A small local blast
   scan samples TNT damage. On vanilla ticks skipped by the simulation clock, shield and damage
   admission frames refresh without advancing the simulation. No fixed hull-size margin defines
   whether a bubble can be found.
4. Beams, phasers, spinal shots, missiles, and torpedoes resolve the earliest world block, shield,
   or hull along their server-owned path. A world block stops an energy shot whether or not it
   breaks. One shot breaks a breakable block only if its energy defeats that block's full material
   integrity; partial world-block damage is not retained. Unbreakable, protected, and unreadable
   cells stop shots without block mutation. A protected world cell is checked again at mutation.
5. A round's fuse state is checked at its contact distance, including when it crosses the clear-arm
   distance during a long tick. An armed round detonates at its first world-block contact with its
   own blast radius and energy; its attacker provenance reaches authoritative ship damage. An
   unarmed or unreadable-cell round ends as a
   dud. Authoritative
   projectile events, Tactical outcomes, and client tracers use the actual contact point.

## Consequences and verification

The world-block adapter uses Minecraft's collision shapes and never loads a chunk to find a hit.
Built-in world protection covers the border, spawn, and an online firing player's interaction
permission; claim integrations may add a policy at the adapter seam. Ship hull and shields remain
behind the Ship API and the damage pipeline.

Focused tests cover moving and interior TNT, large bubbles, face collapse, duplicate impacts,
radius-limited hull damage, world first-hit ordering, resistant and unbreakable blocks, and armed
versus unarmed rounds. Live acceptance is exercised by
`scripts/shield-boundary-tnt-smoke.sh` and `scripts/world-block-weapons-smoke.sh` on a dedicated
server with a real client. Issue #423 adds a shell-only blast regression and
`scripts/shield-capital-tnt-smoke.sh` for actual Tempest and Endeavour shields, dense TNT waves,
recovery, and client frame capture.

## Amendment: known empty height and exact unreadable entry (#794)

Minecraft 1.20.1 `Level.isLoaded` returns false outside the dimension's build interval as well as for an
unavailable chunk. Those cases have different collision meaning. `WorldTerrainRaycast`, used by the live
`FabricWorldBlockImpact.firstHit`, skips out-of-height ordinary terrain before querying availability. It still
stops conservatively at genuinely unavailable in-height cells and never loads chunks. Ship hulls and shield
fields remain independently swept through the Ship API at every altitude.

Unreadable cell entry is the actual inclusive segment parameter: zero for a start inside and one for a first
contact at the endpoint. Minecraft's `AABB.clip(...).orElse(start)` cannot supply that contract: its endpoint
exclusion could turn a distant endpoint into a muzzle obstruction. A cell touched only while leaving its face
at the segment start is behind the shot. Readable blocks retain Minecraft's collision shapes and mutation policy.

`WorldTerrainRaycastTest` executes the production traversal with actual Minecraft height and shape code for
Overworld [-64, 320) and space [-384, 640), crossings in both directions, missing columns, exact entries, slabs
and bedrock. Domain flight tests independently cover the existing munition tunings and ship contact above the
terrain ceiling. Verification and the distinction from the owner's unrecorded live incident are recorded in
[`verification/issue-794-weapon-flight/README.md`](../../verification/issue-794-weapon-flight/README.md).

## Amendment 2: a torpedo or missile carries through a face it collapses (rule change, 2026-12-31)

**This is a change to a game rule**, asked for by the owner on 2026-12-31. The question put to them was: "Torpedoes:
if one breaks a shield with power left over, should the rest hit the hull?" Their answer was yes.

**Before.** Decisions 4 and 5 stop a torpedo or a missile at the first holding face on its path, and the round goes off
there, on the bubble's skin. What the face did not absorb stayed a blast of the round's own radius around that skin
point (a torpedo: 2,000 energy, radius 4). A bubble stands 1.5 to 6 m off a small hull and a few hundred metres off the
Cosco's at its tips, so when a torpedo broke a face, what was left over mostly reached nothing.

**Now.** When a torpedo or a missile makes the face it struck collapse and energy is left over, the remainder strikes
the hull where the round's own path would have met it, as one blast with only that energy:

1. **Once.** It is the same damage request, with one shield plan and one hull plan in one commit. The energy ledger
   still reads `incoming == shield absorbed + field absorbed + residual` (what a matched frequency lets past the face
   is counted as `bypassed` and is part of `residual`), and the fire result, match ledger, alerts and
   damage claim each see one hit. Hull polarization and breach fields take their share at the hull point. Armour costs
   cells as for any blast. A blast draws on no crew's body, as before.
2. **Only through a face this round collapses.** A face that holds still stops the round, as before. A face already down
   was never met (Decision 4 meets only holding faces), so a round goes straight on to the hull, as before. A round that
   met a holding face which another hit collapsed before this one resolved finds the face down at resolve and is not
   carried: what it carries past the face goes off at the skin, as before. That includes a later round of a salvo
   resolved in the same tick as the round that broke the face; whether it should carry is the owner's to decide, and
   `DamageEngineIntegrationTest.aSecondRoundThroughAFaceTheFirstBrokeInTheSameTickIsNotCarriedYet` pins it (turning it
   round is two lines in `DamageEngine.resolveOne`).
3. **Only where the path meets her hull.** When the round goes off on the face, `ProjectileSystem` walks the struck
   ship's own cells along its path, from the strike point to where the path leaves the bubble, and never more than
   1,024 m (`MAX_CARRY_METRES`). Only the part of that path inside her block extent is walked, and the walk's cap is
   that part's length in her own cells, so the empty space between a capital bubble and her plating costs nothing. It
   names the centre of the first solid cell (`DamageRequest.carryCentre`). It walks nothing on a tick without such a
   hit, and nothing for a round that meets a hull with no face in the way. A path that leaves the bubble without meeting
   her (a near miss through the bubble, a sparse hull) carries nothing, and what is left is spent at the skin, as
   before. **Not past another ship:** when a cell of another ship's hull, or a face of another ship that holds, stands
   between the strike and that cell, the round does not carry and what is left is spent at the skin; it is never moved
   onto the other ship (`carryBlockedByAnotherShip`). **Bounded a tick:** the searches of one server tick read at most
   8,192 cells (`CARRY_CELLS_PER_TICK`); a round whose walk is cut short by that budget before it meets her hull, or
   comes after it is spent, does not carry, and what is left is spent at the skin
   (`carryBudgetRefusals`). `DamageEngine.submit` keeps the point
   in her own cells (`QueuedDamage.localCarryCentre`), so a hull that moves or turns before the resolve is struck in the
   same cell of hers. A queued carry survives a restart: damage schema 9 writes it, and only a queue holding one is
   written at 9. An older build refuses a damage file saved while a carry was still queued; an ordinary world, whose
   queue holds none, is written at 8 or lower as before.
4. **Only torpedoes and missiles.** Beams, phasers and spinal shots are rays and are not changed. Flak bursts and
   Nullstars leave `tryDetonate` before the request is made. Vanilla explosions and rams build their own requests. None
   of them carries a point, and a damage request refuses a carry on anything but a primary blast without a shell or
   centre of its own (`DamageRequestCarryCentreTest`).
5. **Not a frequency-matched round that leaves the face up.** A matched round still meets a holding face on the bubble,
   because contact asks only whether the face is up and holds charge. Its matched frequency lets about half of it slip
   past, but if the face stays up, the slipped energy still goes off at the skin, as before: against the cascade hull's
   heavy, full starboard face it opens the outer armour cell and not the plating behind it (`CascadeVariantsTest`).
   Whether such a round should carry too is left for the owner to decide.

**Presentation.** The shield flash is drawn from the committed shield impact's anchor, at the bubble; the round's own
impact event (`ProjectileImpactEvent`, the client's explosion) is at the strike point on the bubble. Both are unchanged.
The hull-hit sparks are drawn from the committed plan's first destroyed or damaged cell (`HullImpactProjector`), so they
appear at the hull with no new field. When this amendment first landed, no packet, shader or renderer changed.

**The punch-through picture.** Each committed carried hit is now told to the client so it can draw the leftover going
through the bubble and striking the hull. A committed damage outcome names the hull cell the round was carried to
(`DamageOutcome.carriedTo`, empty for every hit that was not carried). `PunchThroughPresentation` observes those outcomes
and, for a torpedo or missile with energy left, sends one `voidcraft:punch_through` packet (`PunchThroughPacket`,
exactly 69 bytes, any other length refused) on the next P10 flush, just before the hull impacts. The packet carries:

- the struck ship's id;
- the strike point on the bubble (the round's queued impact) and the hull point, both in her own space;
- the share of the round's energy left at the hull, `residual / incoming`, which is after the shield, polarization and
  breach field;
- the source (`ShieldHitSource` TORPEDO or MISSILE);
- the queued damage id, which sets the hit apart.

At most 16 are sent a tick; the rest are counted and dropped. A player is sent one only under all four of these
conditions:

- they are in the same dimension;
- they are within 192 m of either point;
- `canSend` allows it;
- the ship is not hidden from them (`ExteriorVisibility`), as for a hull impact.

Nothing is sent when nothing carried, when the commit was refused or rolled back, or for another source. The client
decides nothing. `PunchThroughClientNetworking` drops non-finite points, shares outside 0 to 1 and other sources. It
hands the rest to `PunchThroughRenderer` and plays the round's own `EXPLOSION` at the hull point, 0.35 to 1.0 of its
weight by the share, once, when the jet reaches the hull (one to four ticks at normal speed), counted on the
picture's own clock from the picture's own start, so the two agree under `/voidcraftdev timescale` as well
(`PunchThroughSoundClockTest`). The hull impact's own at-impact sound
beside it gives way to it only if that explosion really plays: it is held on the waiting explosion and played in its
place when the cue's budget (one a tick, three voices of 48 ticks) refuses it, or it is out of earshot, silenced or
has no ship to sound from, so a carried hit is never silent at her hull (`PunchThroughSounds`; a six-torpedo salvo as
the ambush fires it, in `PunchThroughSoundsTest`). The round's explosion and shield flash on the bubble are
unchanged.
`PunchThroughChainTest` fires the cascade torpedo through the real engine and reads back exactly one packet (share
0.952, strike and hull points in her space); a face that holds yields none, and a carry with no hull behind the skin
yields an empty `carriedTo` (`DamageEngineIntegrationTest`) and so no packet (`PunchThroughPresentationTest`).

**Verification.** `TorpedoCarryThroughTest` (the round's search and its bounds, including a 260 m bubble, a path that
misses her extent and walks nothing, and another ship's hull or holding face on the way stopping the carry),
`TorpedoCarryCostBenchmarkTest` (40 missiles on a Cosco-sized bubble in one tick through the fake Ship API, on the
owner's PC on 2026-12-31: a mixed salvo of 20 hits and 20 misses read 5,251 cells, 0.69 ms median for the searches;
before the clip it read 14,686, and the worst case, 40 paths inside her extent that miss her hull, 31,019, now held to
8,192; a live Valkyrien Skies sample costs more than the fake's, which is what the budget is for),
`DamageEngineIntegrationTest` (collapse carries; a holding face stops; no hull on the path stays at the skin; a hull that
moved is struck in her own cell; a matched round that leaves the face up is not carried),
`HullDefenseIntegrationTest.aTorpedoThatCollapsesHerFaceIsTakenByHerPolarizationAtTheHull` (a Strake's polarized
section takes the carried remainder at her plating, and took nothing of it at the skin), `DamagePersistenceTest`
(schema 9), and `CascadeHarness`, which now builds its `ProjectileSystem` with the game's own field lookup. With that
lookup and without the carry, 33 cascade tests were red on 2026-12-29. With the carry, every cascade class passes, and
the canonical torpedo collapses the starboard face and still breaches the flank, cuts the conduit and vents Deck 6.
`TorpedoesAgainstAFullFaceTest` measures the scenarios' raider (`DogfightScenario.raider`) under the ambush Warden's
torpedoes alone: seven at the tube's rate before, four (bearing 0 degrees) or five (28 degrees) after. A full face (3,000)
still stops a lone torpedo (2,000). The ambush's eight in-process fights end in three salvos each; before, five ended in
three and three in four, against a cap of six. Two live fights on a windowless dedicated server (2026-12-31) were won
on salvo 5 and on salvo 4 of 6; before this amendment two were won on salvo 4 (PR #1093). Live, the Warden's own
torpedoes reach Raider B after her beam has put the face down, so they gain nothing; the raiders' torpedoes do break
the Warden's starboard face and now carry on into her, and in those two runs they destroyed conduits, main engines and
manoeuvring thrusters, after which one of her beams missed. So the rule cuts both ways in that fight, and one of the two
live wins left one salvo to spare, not two.
