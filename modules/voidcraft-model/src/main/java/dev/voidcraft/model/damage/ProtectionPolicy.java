package dev.voidcraft.model.damage;

/**
 * The server's grief-protection, ownership, and salvage gate.
 *
 * <p>Issue #23's multiplayer clause requires this to be <em>server configured</em>, so the
 * pipeline holds one policy for its lifetime and asks it about each hit. A caller never hands a
 * per-hit {@link ProtectionVerdict} in, because a caller that can supply the verdict is the thing
 * deciding the policy. The adapter never evaluates it either (ADR-0006 D6): the policy is
 * application-owned and reads only the values on this interface's arguments.
 *
 * <p>Salvage is a reason token on a denial, not a second API. A denial consumes the hit's sequence
 * so that a retry cannot bypass the hook by replaying the same hit.
 */
@FunctionalInterface
public interface ProtectionPolicy {

    /** Allows every hit. A test fixture only; production composition must install a real policy. */
    ProtectionPolicy ALLOW_ALL = hit -> ProtectionVerdict.ALLOW;

    /**
     * Decide whether P7 may resolve this hit at all.
     *
     * @param hit the server-authored hit
     * @return an allow, or a denial carrying a short machine-readable reason token
     */
    ProtectionVerdict evaluate(DamageHit hit);

    /**
     * A policy that denies every hit with one reason. Useful for a protected region fixture.
     *
     * @param reason the machine token, for example {@code SALVAGE} or {@code CLAIMED}
     * @return the policy
     */
    static ProtectionPolicy denyAll(String reason) {
        ProtectionVerdict denial = ProtectionVerdict.deny(reason);
        return hit -> denial;
    }
}
