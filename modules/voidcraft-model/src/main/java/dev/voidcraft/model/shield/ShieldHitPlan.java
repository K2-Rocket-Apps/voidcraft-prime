package dev.voidcraft.model.shield;

import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;

/**
 * A P7 classification that has not been committed. P8 turns it into a {@link ShieldHitResult}.
 *
 * @param ship the incarnation this plan was classified against
 * @param classification the geometric outcome
 * @param frameVersion the bound frame version
 * @param cause why the hit was resolved
 * @param causeRef compact provenance token
 */
public record ShieldHitPlan(
        ShipHandle ship,
        ShieldClassification classification,
        long frameVersion,
        ShieldHitCause cause,
        String causeRef) {

    public ShieldHitPlan {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(classification, "classification");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(causeRef, "causeRef");
        if (frameVersion <= 0L) {
            throw new IllegalArgumentException("frame version must be positive, got " + frameVersion);
        }
        if (causeRef.isBlank() || causeRef.length() > 256) {
            throw new IllegalArgumentException("cause reference must contain 1..256 characters");
        }
    }
}
