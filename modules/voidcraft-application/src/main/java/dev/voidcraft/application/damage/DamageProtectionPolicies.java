package dev.voidcraft.application.damage;

import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import java.util.Objects;

/** Production protection composition while no authoritative claim provider is registered. */
public final class DamageProtectionPolicies {

    public static final String UNCONFIGURED_REASON = "PROTECTION_UNCONFIGURED";
    public static final String UNKNOWN_ATTACKER_REASON = "ATTACKER_UNKNOWN";
    public static final String UNKNOWN_CLAIM_REASON = "CLAIM_UNKNOWN";
    public static final String CLAIM_DENIED_REASON = "CLAIM_DENIED";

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
        Objects.requireNonNull(claims, "claims");
        Objects.requireNonNull(scoped, "scoped");
        Objects.requireNonNull(unclaimed, "unclaimed");
        return hit -> {
            var snapshot = claims.snapshot();
            var claim = snapshot.configured() ? snapshot.claims().get(hit.ship().ship()) : null;
            if (claim == null) {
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
        };
    }
}
