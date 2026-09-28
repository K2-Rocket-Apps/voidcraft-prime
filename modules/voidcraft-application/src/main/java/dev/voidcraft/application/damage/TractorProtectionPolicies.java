package dev.voidcraft.application.damage;

import dev.voidcraft.domain.tractor.TractorProtection;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * The tractor beam's protection question, answered by the server's one configured
 * {@link ProtectionPolicy} (ADR-0072 D9).
 *
 * <p><b>One policy, not two.</b> A tractor asks the policy damage asks, with the same attacking
 * principal a station handler minted: a claimed ship's owner decides who may put a beam on it
 * exactly as they decide who may shoot it, and a claim that denies an attacker denies both. The probe
 * is a zero-energy hit, so a policy that weighs energy sees a harmless one.
 *
 * <p><b>Unconfigured protection allows non-damaging interactions</b> (the owner's answer to the plan's
 * open question 6). {@link DamageProtectionPolicies#UNCONFIGURED_REASON} is the verdict of a server
 * with no claim file running {@code -Dvoidcraft.damage.unclaimed=protected}: "nobody has said who may
 * <em>damage</em> this ship". A tractor damages nothing, so that one reason is read as permission.
 * Every other refusal — a claim that denies the attacker ({@code CLAIM_DENIED}), an unknown attacker
 * ({@code ATTACKER_UNKNOWN}), a ship no claim names under a configured file ({@code CLAIM_UNKNOWN}), a
 * claims file that failed to parse ({@code CLAIMS_FILE_INVALID}) — still refuses, as
 * {@code TARGET_PROTECTED}. An operator who wants unconfigured servers to refuse tractors too writes a
 * claims file; see {@code docs/tractor-beams.md} and {@code docs/damage-protection.md}.
 */
public final class TractorProtectionPolicies {

    /** The cause reference every probe carries, so a policy's audit can tell a tractor from a gun. */
    static final String CAUSE = "tractor:engage";

    private TractorProtectionPolicies() {
    }

    /**
     * The production binding.
     *
     * @param policy the server's configured damage protection
     * @return the tractor protection question
     */
    public static TractorProtection nonDamaging(ProtectionPolicy policy) {
        Objects.requireNonNull(policy, "policy");
        return (source, target, principal) -> {
            DamageHit probe = new DamageHit(
                    target, 1L, WorldPoint.ORIGIN, Optional.empty(), 0, 0, 0, DamageKind.RAY, 0, 1, CAUSE, 1L,
                    principal);
            ProtectionVerdict verdict = policy.evaluate(probe);
            if (verdict.allowed()) {
                return Optional.empty();
            }
            String reason = verdict.reason();
            return DamageProtectionPolicies.UNCONFIGURED_REASON.equals(reason)
                    ? Optional.empty()
                    : Optional.of(reason);
        };
    }
}
