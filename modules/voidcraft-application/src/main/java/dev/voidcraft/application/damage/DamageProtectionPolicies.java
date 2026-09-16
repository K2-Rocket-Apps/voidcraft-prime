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
        Objects.requireNonNull(claims, "claims");
        return hit -> {
            var snapshot = claims.snapshot();
            if (!snapshot.configured()) {
                return ProtectionVerdict.deny(UNCONFIGURED_REASON);
            }
            if (hit.provenance().isEmpty()) {
                return ProtectionVerdict.deny(UNKNOWN_ATTACKER_REASON);
            }
            var claim = snapshot.claims().get(hit.ship().ship());
            if (claim == null) {
                return ProtectionVerdict.deny(UNKNOWN_CLAIM_REASON);
            }
            return claim.entitles(hit.provenance().orElseThrow().actor())
                    ? ProtectionVerdict.ALLOW
                    : ProtectionVerdict.deny(CLAIM_DENIED_REASON);
        };
    }
}
