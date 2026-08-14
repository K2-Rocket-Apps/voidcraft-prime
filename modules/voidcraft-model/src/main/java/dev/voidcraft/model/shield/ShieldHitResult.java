package dev.voidcraft.model.shield;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Authoritative classified hit, committed in P8 from a P7 plan.
 *
 * @param ship the incarnation classified against
 * @param region the selected face
 * @param localImpact model-space impact
 * @param frameVersion the bound physics-frame version used to transform the impact
 * @param sourceTick the server tick that committed this result
 * @param incomingDirection model-space incoming vector, empty when the request had none
 * @param surfaceNormal model-space normal, empty when the request had none
 * @param occupancy interior, surface, or exterior
 * @param cause why the hit was resolved
 * @param causeRef compact provenance token
 * @param sequence per-ship committed hit sequence, positive
 */
public record ShieldHitResult(
        ShipHandle ship,
        ShieldRegion region,
        ModelPoint localImpact,
        long frameVersion,
        TickStamp sourceTick,
        Optional<ModelVector> incomingDirection,
        Optional<ModelVector> surfaceNormal,
        ShieldOccupancy occupancy,
        ShieldHitCause cause,
        String causeRef,
        long sequence) {

    public ShieldHitResult {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(localImpact, "localImpact");
        Objects.requireNonNull(sourceTick, "sourceTick");
        Objects.requireNonNull(incomingDirection, "incomingDirection");
        Objects.requireNonNull(surfaceNormal, "surfaceNormal");
        Objects.requireNonNull(occupancy, "occupancy");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(causeRef, "causeRef");
        if (frameVersion <= 0L) {
            throw new IllegalArgumentException("frame version must be positive, got " + frameVersion);
        }
        if (sequence <= 0L) {
            throw new IllegalArgumentException("hit sequence must be positive, got " + sequence);
        }
        if (causeRef.isBlank() || causeRef.length() > 256) {
            throw new IllegalArgumentException("cause reference must contain 1..256 characters");
        }
    }
}
