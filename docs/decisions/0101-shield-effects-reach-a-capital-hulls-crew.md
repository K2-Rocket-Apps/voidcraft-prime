# ADR-0101: Shield effects reach the crew of a capital hull, and a dome the client cannot place is drawn on her field

- **Status:** **Accepted**
- **Decision date:** 2026-10-03
- **Owning issue:** #269 (the owner's report of 2026-10-03: "when the enemy or anything fires at it i dont see
  any shield animations", about the USS Cosco)
- **Amends:** [ADR-0023](0023-client-shield-impact-presentation.md) (who a committed shield impact is sent to) and
  [ADR-0090](0090-owner-combat-fixes-strips-fire-all-arming-and-capital-shields.md) D7 (where a capital hull's
  dome stands when the client cannot find her skin)
- **Verification:**
  - `ShieldFieldGeometryFittingTest.distanceFromBoxIsZeroInsideAndTheStraightLineDistanceOutside` and
    `distanceFromBoxIsTheSameOnTheNegativeSideOfEveryAxis`: the measure, on both sides of every axis.
  - `ShieldImpactBroadcastPolicyTest.aCapitalHullsCrewAreInterestedInEveryHitOnHer`: the rule, on a 266 × 156 × 523
    block hull, with the premise that the sphere alone leaves her bridge out of a hit on her stern.
  - `ShieldImpactBroadcastViewerInterestTest`: the world-to-ship conversion, which an identity frame hides: a ship
    turned a quarter turn, a model anchor away from the field's centre, a ship far from the world's origin, a viewer
    inside the box and on its face, the 192 m edge itself, and non-finite viewers. Dropping `Math.abs` in the measure,
    or the frame conversion in the rule, fails them (both checked by seeding the defect); an independent review
    found the first versions of these tests passed under both.
  - A live headless run of `scenario sandbox ship cosco` (2026-10-03, a one-off driver whose script is not
    committed) fired her own drone at her three times: each shot committed a FORWARD-face shield hit at the field box
    (`inspect shield 1`: `field: halfExtents=(134.5, 80.0, 263.0)`, `lastHit` anchored 263 m ahead of her middle).
    The authoritative shield works; what it committed never reached anyone standing more than 192 m from it.
  - Not covered by a test: that `ShieldImpactBroadcastHook.send` passes the rule to `ShieldImpactBroadcast.broadcast`,
    and the player loop itself, which need a `MinecraftServer`. The in-process cascade harness
    (`CascadeClients.ImpactBroadcast`) stands in for the loop with `withinInterest` alone, so it undercounts the
    audience for a long hull.

## Context

The owner flies and fights the USS Cosco and sees no shield animation when anything fires at her. Their second
report was "it just goes straight through her hull", which is what an absorbed shot looks like with no shield
effect drawn: a beam that meets a charged field ends on the field's face (`WeaponSystem`, `FOREIGN_FIELD`), a
metre or two ahead of her nose, and then nothing lights.

The server sends a committed shield impact to the players within 192 m of the impact
(`ShieldImpactBroadcast.INTEREST_RADIUS_METRES`, twelve chunks). That was written for hulls that fit inside it.
The Cosco is 523 m long, with two bridges. From the live run's coordinates, her main bridge (atop the saucer) is
about 127 m from her bow, so a bow hit reaches it. Her battle bridge, in the secondary hull, is about 386 m from
the bow, and a hit on her stern is about 400 m from the main bridge. A crew member there is never told about it,
though they stand inside the field that stopped it, and nobody anywhere aboard is told about a hit more than
192 m from where they stand. The client then has a second gap, in the local dome of ADR-0090 D7: it places the dome
by walking inward from the committed anchor to "the first of her blocks the client holds", and when it holds none
(the chunks along that line may never have been sent to a client this far from them) the walk ended at her middle,
inside her hull, where a 14 m dome shows nothing.

## Decision

### D1. A viewer near the struck ship's field is told, as well as one near the impact

`ShieldImpactBroadcast.broadcast` takes a `ViewerInterest` that adds viewers by where they stand. The hook
(`ShieldImpactBroadcastHook.viewerInterest`) adds everyone within 192 m of the struck ship's field box:

- Anyone aboard her is inside the box, so at distance zero, whatever the distance to the hit.
- A ship standing within 192 m of her field is told about hits on her far side. The sphere had told only the
  ships near the hit.
- Nobody further from her field than the sphere already allowed is told anything new.

`ShieldFieldGeometry.distanceFromBox` is the measure: zero inside the box, otherwise the straight-line distance to
its nearest point. It is constant-time arithmetic on one point.

**What does not change.** The payload, the severity rule that refuses a fully bypassed hit (so the event cannot be
read as a frequency match), and the absence of an occlusion test, which the class's own comment states: a player
behind her hull is told about a hit on her far side, as one behind an asteroid always was. The audience grows to
the neighbourhood of one ship's field, not to the server. The client still draws nothing for a ship it has not
loaded. A hit costs one small packet per player near the ship.

### D2. A dome the client cannot place is drawn at the committed anchor

`ShieldFieldRenderer.hullUnder` returns the event's own anchor when the walk finds none of her blocks, not her
middle. The anchor is on her field's face, hugging the struck surface (`ShieldImpactSurface`), so the dome stands
where the server resolved the crossing. Where the client does hold her blocks the walk is unchanged and the dome
still stands on her skin.

## Not changed

`WeaponFireBroadcast`, `ProjectileBroadcast`, `HullImpactBroadcast`, `ThrusterPlumeBroadcast`,
`TractorBeamBroadcast` and `PointDefenseFireBroadcast` use the same 192 m sphere around their own event (a plume
or tractor beam around any of its sources, the others around one point), so the same distance gap applies to a
beam, a round, a hull impact, a plume, a tether and a point-defense burst on a hull this long: a bridge more than
192 m from the muzzle or the impact is never told. The owner reported the shield; those are the same defect in
other channels and are a follow-up. Widening the server side alone would not draw them: the client renderers cut
off at the same constant (`WeaponBeamRenderer`, `ProjectileRenderer`, `ThrusterPlumeRenderer`,
`PointDefenseRenderer`), where the shield renderer has no distance cut-off, which is why this fix reaches the
screen.

## Consequences

- The Cosco's crew see her shield light wherever she is hit, and a ship standing near her sees it too.
- The audience of a shield impact on any hull grows from "near the hit" to "near the hit or near her field". For
  a hull that fits inside the sphere, nothing changes for anyone within it, and the viewers added are those within
  192 m of her box.
- **Not verified.** The in-process tests prove the rule and the geometry; no real client was run against the
  Cosco for this change, so what the dome looks like when it falls back to the anchor is read from the code, and
  `verification/shield-bubble/` or `verification/duel/` would be the live check.
