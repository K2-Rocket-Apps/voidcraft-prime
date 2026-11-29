package dev.voidcraft.application.damage;

import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.match.SideId;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;
import java.util.Optional;

/** Production protection composition while no authoritative claim provider is registered. */
public final class DamageProtectionPolicies {

    public static final String UNCONFIGURED_REASON = "PROTECTION_UNCONFIGURED";
    public static final String UNKNOWN_ATTACKER_REASON = "ATTACKER_UNKNOWN";
    public static final String UNKNOWN_CLAIM_REASON = "CLAIM_UNKNOWN";
    public static final String CLAIM_DENIED_REASON = "CLAIM_DENIED";
    /** A match ship hit by a ship or crew member of her own side (Issue #314, ADR-0123 D4). */
    public static final String FRIENDLY_FIRE_REASON = "FRIENDLY_FIRE";
    /** A match ship hit by something no match side owns: a ship outside the match, or nobody's crew. */
    public static final String NOT_IN_MATCH_REASON = "NOT_IN_MATCH";

    private DamageProtectionPolicies() {
    }

    /** Fails closed until a server-authoritative claim/protection adapter replaces this policy. */
    public static ProtectionPolicy productionDefault() {
        return ProtectionPolicy.denyAll(UNCONFIGURED_REASON);
    }

    /** Evaluates current server claims, never a verdict nominated by the shot's caller. */
    public static ProtectionPolicy configured(DamageClaimRegistry claims) {
        return configured(claims, new ScopedDamageClaims());
    }

    /**
     * Evaluates the server's claim file and, for a ship the file does not claim, any claim trusted
     * server state scoped to a ship it created.
     *
     * <p>The file always speaks first: a scoped claim can only answer for a ship the operator has
     * said nothing about, so it never widens who may hit an operator's ship. A scoped ship is
     * judged even while the file is missing, because the scope that created the ship is the only
     * authority that has ever existed for it.
     *
     * @param claims the operator's configured claims
     * @param scoped claims server state registered for ships it created
     * @return the policy
     */
    public static ProtectionPolicy configured(DamageClaimRegistry claims, ScopedDamageClaims scoped) {
        return configured(claims, scoped, UnclaimedShips.PROTECTED);
    }

    /**
     * As {@link #configured(DamageClaimRegistry, ScopedDamageClaims)}, with the operator's choice
     * for a ship neither the file nor any scope claims (ADR-0067 D6). A claim, where one exists,
     * always decides; {@link UnclaimedShips#OPEN} changes only the answer for a ship nobody claims,
     * from a refusal to "any attributed attacker may hit it".
     *
     * @param claims the operator's configured claims
     * @param scoped claims server state registered for ships it created
     * @param unclaimed what an unclaimed ship answers
     * @return the policy
     */
    public static ProtectionPolicy configured(
            DamageClaimRegistry claims, ScopedDamageClaims scoped, UnclaimedShips unclaimed) {
        return configured(claims, scoped, unclaimed, MatchSides.NONE);
    }

    /**
     * As {@link #configured(DamageClaimRegistry, ScopedDamageClaims, UnclaimedShips)}, with a match's sides as the
     * claim on every ship a match owns (Issue #314, ADR-0120 D5, ADR-0123 D4).
     *
     * <p>The operator's file still speaks first. For a match ship it does not name, the side decides, before any
     * scoped claim and whatever {@code unclaimed} says: a hit whose source ship is on the other side, or, with no
     * source ship, whose actor crews a ship of the other side, is allowed; one from her own side is refused as
     * {@link #FRIENDLY_FIRE_REASON}; one from a ship no match owns, or from an actor who crews no match ship, is
     * refused as {@link #NOT_IN_MATCH_REASON}. The source ship is the shooter when the hit names one, because a
     * station seat and a server seat both act for the ship they sit on.
     *
     * @param claims the operator's configured claims
     * @param scoped claims server state registered for ships it created
     * @param unclaimed what an unclaimed ship answers
     * @param sides the side of every match ship and the crew of each
     * @return the policy
     */
    public static ProtectionPolicy configured(
            DamageClaimRegistry claims, ScopedDamageClaims scoped, UnclaimedShips unclaimed, MatchSides sides) {
        Objects.requireNonNull(claims, "claims");
        Objects.requireNonNull(scoped, "scoped");
        Objects.requireNonNull(unclaimed, "unclaimed");
        Objects.requireNonNull(sides, "sides");
        return new ProtectionPolicy() {
            @Override
            public ProtectionVerdict evaluate(DamageHit hit) {
                var snapshot = claims.snapshot();
                var claim = snapshot.configured() ? snapshot.claims().get(hit.ship().ship()) : null;
                if (claim == null) {
                    Optional<SideId> victimSide = sides.sideOf(hit.ship().ship());
                    if (victimSide.isPresent()) {
                        return bySide(victimSide.orElseThrow(), hit.provenance(), sides);
                    }
                    claim = scoped.claimOf(hit.ship().ship()).orElse(null);
                    if (claim == null && !snapshot.configured() && unclaimed == UnclaimedShips.PROTECTED) {
                        return ProtectionVerdict.deny(UNCONFIGURED_REASON);
                    }
                }
                if (hit.provenance().isEmpty()) {
                    return ProtectionVerdict.deny(UNKNOWN_ATTACKER_REASON);
                }
                if (claim == null) {
                    return unclaimed == UnclaimedShips.OPEN
                            ? ProtectionVerdict.ALLOW
                            : ProtectionVerdict.deny(UNKNOWN_CLAIM_REASON);
                }
                return claim.entitles(hit.provenance().orElseThrow().actor())
                        ? ProtectionVerdict.ALLOW
                        : ProtectionVerdict.deny(CLAIM_DENIED_REASON);
            }

            @Override
            public ProtectionVerdict evaluateContact(ShipHandle target, DamageProvenance provenance) {
                return claims.evaluateContact(target, provenance);
            }
        };
    }

    /** A match ship's claim: her side decides who may hit her. */
    private static ProtectionVerdict bySide(SideId victim, Optional<DamageProvenance> provenance, MatchSides sides) {
        if (provenance.isEmpty()) {
            return ProtectionVerdict.deny(UNKNOWN_ATTACKER_REASON);
        }
        DamageProvenance shooter = provenance.orElseThrow();
        Optional<SideId> attacker = shooter.sourceShip().isPresent()
                ? sides.sideOf(shooter.sourceShip().orElseThrow())
                : sides.sideOfCrew(shooter.actor());
        if (attacker.isEmpty()) {
            return ProtectionVerdict.deny(NOT_IN_MATCH_REASON);
        }
        return attacker.orElseThrow().equals(victim)
                ? ProtectionVerdict.deny(FRIENDLY_FIRE_REASON)
                : ProtectionVerdict.ALLOW;
    }
}
