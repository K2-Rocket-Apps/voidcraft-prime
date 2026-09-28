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
