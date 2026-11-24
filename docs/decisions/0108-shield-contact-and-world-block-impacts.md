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
