package dev.voidcraft.application.damage;

import dev.voidcraft.model.damage.ProtectionPolicy;

/** Production protection composition while no authoritative claim provider is registered. */
public final class DamageProtectionPolicies {

    public static final String UNCONFIGURED_REASON = "PROTECTION_UNCONFIGURED";

    private DamageProtectionPolicies() {
    }

    /** Fails closed until a server-authoritative claim/protection adapter replaces this policy. */
    public static ProtectionPolicy productionDefault() {
        return ProtectionPolicy.denyAll(UNCONFIGURED_REASON);
    }
}
