package dev.voidcraft.model.damage;

import java.util.Objects;

/**
 * Server-owned protection / ownership gate for one hit. The adapter never
 * evaluates this (ADR-0006 D6).
 *
 * @param allowed whether P7 may continue
 * @param reason short machine token
 */
public record ProtectionVerdict(boolean allowed, String reason) {

    public static final ProtectionVerdict ALLOW = new ProtectionVerdict(true, "ALLOW");

    public ProtectionVerdict {
        Objects.requireNonNull(reason, "reason");
        if (reason.isBlank() || reason.length() > 120) {
            throw new IllegalArgumentException("reason must contain 1..120 characters");
        }
    }

    public static ProtectionVerdict deny(String reason) {
        return new ProtectionVerdict(false, reason);
    }
}
