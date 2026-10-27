# ADR-0123: Match sides, crew-gated consoles, and side claims

- **Status:** **Accepted**, 2026-10-26, by the owner (proposed 2026-10-13 with PR #477).
- **Amended by:** [ADR-0142](0142-lumen-off-in-fleet-battle.md): Lumen takes no part in a match at all, which replaces
  D3's "a match ship's computer serves only her crew" reading of `ServerLumenCallers`.
- **Decision date:** 2026-10-13
- **Owner's choices (2026-10-13):** an alternating crew deal (D1), friendly fire refused and reported (D4), tractors
  on allies refused (D4), and enemy-side ships `HOSTILE` from the start (D2).
- **Owning issue:** [#314](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/314), on the M1 critical path of
  roadmap #335.
- **Implements:** [ADR-0120](0120-fleet-battle-alpha-match-model.md) D5 (sides belong to ships) and D8's "players
  cannot break or place ship blocks".
- **Amends:** [ADR-0053](0053-iff-relation-from-observed-conduct-and-fire-control-lead.md) D2 (allegiance inside a
  match), [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md) D5 (stage 7 also asks for
  membership), ADR-0002 D5's fault taxonomy (one added code, `NOT_CREW`), and
  [ADR-0122](0122-production-match-runtime.md) D5 (the match's claims).
- **Builds on:** [ADR-0067](0067-fire-result-channel.md) D6 (unclaimed ships), [ADR-0087](0087-engage-all-ship-automation.md)
  and [ADR-0106](0106-fire-at-everything-pursue-and-destroy-and-return-fire.md) (ENGAGE ALL, return fire).

## Context

The 2026-10-01 audit found four gaps that each break a multiplayer match:

1. **IFF had no ship-level side.** `IffAssessor` read only the scoreboard teams of *seated* actors, so a bot-crewed
   or empty allied ship had no allegiance. Under ENGAGE ALL's WEAPONS_FREE, two allies with nobody seated could fight
   each other.
2. **Claims named one owner.** A scenario's claim named the player who started it, so a second human's shots were
   refused. The match runtime (ADR-0122 D5) granted no claims at all, so its ships fell to the unclaimed default.
3. **Console access had no membership check.** `StationProtocol` checked the descriptor, residency, 4 m proximity
   and the session cap. Anyone who reached a console got its role, and a Captain's takeover could pre-empt the Helm.
4. **Ship blocks were unprotected.** Adventure (ADR-0122 D5) stopped participants only, and nothing stopped anyone
   else.

## Decision

### D1. One assignment: `MatchSides`

`MatchSides` (domain port, `dev.voidcraft.domain.match`) answers two questions: which side a ship is on, and which
ship an actor crews. `MatchSideRegistry` is the server's one instance. It is composed once in `VoidcraftBootstrap`,
written only by `MatchRuntime`, and read by IFF, damage protection, station access, ENGAGE ALL and the block guard.

- **A side belongs to a ship.** An actor is on a side only because they crew one of its ships. Crew membership is
  per ship, not per side (ADR-0120 D5).
- **A server seat inherits the ship it sits on.** `StationAccessMode.SERVER` has no actor of its own, so it is not
  listed. It acts for its ship, so it is on her side. This is how bot crews (ENGAGE ALL, `CourseKeeper`, scenario and
  crew-framework seats) and #336's NPCs inherit their ship's side.
- **Outside a match nothing answers.** A ship no match owns has no side. Every reader then does exactly what it did
  before.
- **Server state only.** No client input names a side or a crew. Each write publishes an immutable snapshot, so a
  damage hit resolved off the game thread sees one whole assignment. The registry is bounded at 16 ships and 256
  crew, and a write past either bound is refused.

**The match's writes.** `MatchRuntime` puts each ship on her slot's side on the first tick she stands, during
staging, so she is a match ship from the moment she exists. It makes each participant the crew of their slot's ship
and tells them so. The reset clears the registry first, before it deletes any ship.

**Interim crew assignment.** Until #316 assigns crew and #322 queues players, participants are dealt in the order
`/vcmatch start` lists them: side A, then side B, alternately, and within a side to each ship in turn. The sides
then differ by at most one player, and so do a side's ships.

### D2. IFF reads the side

When a match owns either ship of a pair, `IffAssessor` does not read the scoreboard for that pair:

- **Same side.** The two ships are `FRIENDLY` whoever is seated, including nobody.
- **Opposite sides.** The two ships are `HOSTILE` from the start, before either fires or locks. Every participant is
  told the sides, so a crew's console knows it too. With this, ENGAGE ALL's HOSTILE rules engage the enemy at once
  (the owner's choice).
- **A match ship and a ship no match owns.** The pair is never friendly by scoreboard team, and conduct decides as
  before.

As ever, `TruthReduction` decides whether an observer's scan tier may hold the relation.

A hit one ship lands on another ship of her own side is not remembered as an attack. Protection refuses it (D4), and
it must not turn an ally `HOSTILE` for return fire (ADR-0106). The vanilla scoreboard is not written: ADR-0120 D5
makes the mirror optional, and nothing here needs it.

### D3. Station access: only her crew, and the named `NOT_CREW`

`StationProtocol.requireContext` refuses a non-`SERVER` actor at a match ship's station unless they crew her. The
refusal is the new `StationFaultCode.NOT_CREW`. Because it is checked in `requireContext`, it holds at every point
that method guards:

- opening a session;
- every acquisition, including a Captain's takeover;
- a handover's successor;
- every command's stage 7.

So a crew member reassigned to another ship loses this ship's consoles on their next press.

A seat's renewal (`touch`, which a physical console calls every tick) also asks. A session whose actor is no longer
her crew is closed there, and its leases end as `LeaseEndReason.NOT_CREW`. Otherwise a crew member taken off a ship
while seated would keep renewing her Helm lease. `StationSwitchAuthority`, the un-migrated power-switch path, asks
`StationProtocol.admitted` too.

The physical console
shows "Station refused: you are not this ship's crew (NOT_CREW)" on the action bar, and a fire press it refuses
reads as `NOT_PERMITTED`.

Humans and automation pass the same check: a person or #336's NPC by being crew, and a server seat by sitting on
the ship.

*Why a named code, against ADR-0002 D5's "no superset".* The refused player must be told why a console they are
standing at will not seat them. The code discloses nothing they could not already see, because every participant is
told which ship is on which side. `StationValueTest` pins the taxonomy with this one addition.

### D4. Damage: the side is the claim; friendly fire is refused and reported

`DamageProtectionPolicies.configured(..., MatchSides)` keeps the operator's file first: a ship the file names
answers to the file, as before. For a match ship the file does not name, the side decides, before any scoped claim
and whatever `-Dvoidcraft.damage.unclaimed` says:

| Shooter | Verdict |
|---|---|
| Source ship on the other side; or no source ship and the actor crews a ship of the other side | allowed |
| Source ship, or the actor's crew ship, on her own side, her own hull included | refused, `FRIENDLY_FIRE` |
| Source ship no match owns, or an actor who crews no match ship (the environment's TNT included) | refused, `NOT_IN_MATCH` |
| No provenance | refused, `ATTACKER_UNKNOWN` |

The source ship counts as the shooter whenever the hit names one, because a station seat and a server seat both act
for the ship they sit on.

**Friendly fire is refused and reported**, the issue's default, because ADR-0120 records no other. "Reported" is
the existing fire-result channel: the seat is answered `NOT AUTHORISED` (ADR-0067), and the reason is in the server's
damage verdict. A tractor asks the same policy (ADR-0072 D9), so a tractor beam on an ally is refused too.

The match grants nothing through `ScopedDamageClaims`. Its sides are its claims, and clearing them at the reset is
revoking them.

A claims file that never parsed still refuses every other ship (`CLAIMS_FILE_INVALID`), but not a match ship. A
file that names nothing cannot speak for her, and an operator's typo must not turn every match into one nobody can
damage.

`/voidcraftdev damage inject` names the victim as its own source ship, so it is refused on a match ship as
`FRIENDLY_FIRE`. A harness that needs to put a match ship out of the fight destroys components in committed state,
as `MatchRuntimeIntegrationTest` does, or fires from the other side.

### D5. Blocks: nobody breaks or places on a match ship or in its arena

`MatchBlockGuard` (Fabric adapter) refuses, wherever its rule says:

| What | Where it is caught |
|---|---|
| Breaking a block | `PlayerBlockBreakEvents.BEFORE`, `AttackBlockCallback` |
| Placing a block from any block item | `BlockItemPlaceMixin`, at `BlockItem.place`, judged where the block really goes after `updatePlacementContext`. It covers scaffolding and a door's upper half, and treats a bed's four neighbours as part of its placement. |
| Pouring a fluid from a bucket, by a player or a dispenser | `BucketItemEmptyMixin`, at `BucketItem.emptyContents` |
| Lighting a fire with flint and steel or a fire charge | `UseBlockCallback` |
| An explosion breaking the arena's world blocks | `ExplosionFinalizeMixin` takes them out of its list (`MatchBlockGuard.spare`) |

A match ship's own blocks are also judged by damage protection, which refuses anything from outside the match.

`MatchBlockRule` (bootstrap) is the rule: while a match holds the server, every block in its surveyed arena and
every block a match ship owns (`ShipLocatorPort.shipOwningPlacedBlock`).

- **It covers every player.** That includes a bystander in Survival and an operator in Creative, not only
  participants in Adventure.
- **It refuses only these changes.** Placement runs only after the clicked block's own use has declined the click,
  so a player holding plating can still open a console, a door or a turbolift. Repair tools are not block items, so
  the station pipeline and the repair gate still decide those (ADR-0120 D8).
- **Not guarded:**
  - a piston outside the arena pushing into it;
  - fire or fluid spreading in from outside;
  - an empty bucket picking up a fluid.
- **It costs nothing outside a match.** `Rule.holding()` is one field read, and no block is looked up while it is
  false.

### D6. ENGAGE ALL never targets its own side

`EngageAllAutomation` skips a contact whose ship is on her own side before it reads any disclosure, and ceases
fire if its target turns out to be one. Its pursuit target is filtered the same way. IFF already reads such a ship
`FRIENDLY` once classified (D2). This guard also covers an ally not yet classified, and a PURSUE & DESTROY order
naming one. The side is server state about the match, not a sensor fact, so this discloses nothing.

## Consequences

- A match's IFF, claims, consoles and blocks all derive from one server assignment, and a reset gives all of it
  back at once.
- #316 replaces the interim deal (D1) with real crew assignment, through `MatchSideRegistry.assignCrew` and
  `dismissCrew`. #336's NPCs are crew like players, so they pass the station check as any crew member does. A
  `SERVER` seat on a match ship is still admitted: #336 owns the rule that none opens there (ADR-0120 D10).
- #318 (respawn aboard a sister ship) moves a player's crew assignment with `assignCrew`.

## Verification

- `./gradlew build`, with:
  - `MatchSideRegistryTest` (3): sides and crew, a side never changes, the bounds, the reset.
  - `IffMatchSidesTest` (3): allies with nobody seated are `FRIENDLY` both ways, and the other side `HOSTILE`; an ally's lock and round never
    read hostile and are not remembered; the scoreboard is not read for match ships, and is read again after the
    reset.
  - `StationMembershipTest` (8), with a dismissed crew member's renewal closing her seat and freeing the Helm, and
    the power-switch path refusing her: `NOT_CREW` on open (Helm and Captain's chair) for an enemy and for a bystander; crew
    and server seats are admitted; a Captain taken off her crew is refused the takeover and fails stage 7; a handover
    to a non-crew successor is refused; a cleared match admits anyone.
  - `MatchSideClaimsTest` (7), with an invalid claims file leaving match ships to their sides: two allies hit the enemy from their own ships under both unclaimed settings;
    `FRIENDLY_FIRE`, own hull included; the source ship decides; outsiders and the environment get `NOT_IN_MATCH`;
    the file speaks first; a cleared match answers as before.
  - `EngageAllIntegrationTest.alliesOfOneMatchSideNeverEngageEachOtherUnderWeaponsFree`: under WEAPONS_FREE, with no
    seat aboard either ship, a nearer ally that "fires" on her reads `FRIENDLY` both ways, is never targeted, and
    loses no block, while the enemy is engaged.
  - `MatchSidesIntegrationTest` (1): on the production match runtime, with three participants (two on side A),
    sides and crew are assigned and announced. Both side-A players' blasts take blocks off side B through the damage
    engine, and their friendly fire takes none. Side B's player is refused side A's Helm and Captain's chair as
    `NOT_CREW`, and side A's own player is seated. Both hulls and the arena are guarded and the world beyond is not.
    The reset empties the registry and releases every block.
  - `MatchBlockGuardTest` (2); `MatchRuntimeFaultTest.assertNothingLeft` now also checks the registry is empty.
  - Unchanged and passing: `IffAssessorTest`, `IffBootstrapWiringTest`, `StationProtocolTest`,
    `StationAuthorityIntegrationTest`, `DamageProtectionPoliciesTest`, `ScopedDamageClaimsTest`,
    `TractorProtectionPoliciesTest` and the match runtime tests.
- `scripts/match-block-guard-smoke.sh` (added 2026-10-26, the follow-up PR to #477): on a real dedicated server, a
  server-side Fabric `FakePlayer` in Survival breaks (`ServerPlayerGameMode.destroyBlock`), places stone
  (`useItemOn`, so `UseBlockCallback` and `BlockItemPlaceMixin`), pours water (`BucketItem.emptyContents`, so
  `BucketItemEmptyMixin`) and lights fire (`useItemOn` with flint and steel) through `/voidcraftdev match
  guardprobe`. With no match, a cell in the arena and a control cell 16 blocks outside it take all four; while a
  match is LIVE all four are refused in the arena and on both match ships while the control still takes them; after
  the reset the arena takes them again. This is the issue's "Fabric-side test" for a participant not breaking a match
  ship block. With `MatchBlockRule.holding()` seeded to `false` the same run fails (9 of 12: the arena and both
  ships answer `CHANGED` to all four), so it decides the guard and not the probe.
- **Not run:** any live client. A real client's dig and click packets, the console's action-bar line and the
  explosion filter are left to the M1 multi-client harness (#320).

- **Review:** one independent review by a separate agent context of the same model family (not cross-model; the
  owner did not ask for one), with a security and authority brief. It found no blocker, one major and five minors,
  and it judged console authority, damage verdicts, IFF, the registry's lifecycle and the off-thread reads sound.
  - **Major:** the block guard covered only block items in the clicked cell and its neighbour, so buckets, fire,
    scaffolding, a door's upper half and explosions from outside got past it. Fixed by D5's mixins and explosion
    filter.
  - **Minor, fixed:**
    - holding a block item stopped a player opening a console (placement is now judged after the block's own use);
    - a dismissed crew member kept renewing her lease (D3);
    - an invalid claims file disabled every match (D4).
  - **Minor, documented:**
    - `damage inject` on match ships (D4);
    - the snapshot wording (`MatchSides`).
  - Every fix was re-run: `StationMembershipTest`, `MatchSideClaimsTest`, `MatchBlockGuardTest`,
    `MatchSidesIntegrationTest` and `./gradlew build`. The mixins themselves run only in a live game, so they are
    proved by the build's mixin application and not by a test that places a block.

## Alternatives considered

- **Granting actor claims per side through `ScopedDamageClaims`.** Every crew change (#316, #318, NPC respawns)
  would have had to re-grant every enemy ship's claim, and a server seat's actor would have had to be listed. The
  side is already the fact the claim would restate.
- **Folding the refusal into `WRONG_CONTEXT`.** It would hide the one reason a player at a console can act on. The
  side it reveals is public within the match.
- **Leaving enemy-side ships to conduct.** Offered with the issue's narrower wording ("same-side ships are
  FRIENDLY"); the owner chose `HOSTILE` from the start, because the sides are known to everyone.
- **Mirroring sides into scoreboard teams now.** ADR-0120 D5 makes it optional, and only nameplate colour needs it.
  It is left to whichever issue wants nameplates.
