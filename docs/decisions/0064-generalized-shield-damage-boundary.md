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
