package dev.voidcraft.domain.targeting;

import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * What the server hands a weapon when a crew designates a target.
 *
 * <p>This is the issue's "server-owned target-solution contract, not raw hidden state" in one
 * type, and the distinction it draws is the whole point. A weapon does not get the target's
 * position; it gets the position the crew's sensors believe, with the uncertainty that belief
 * carries, at the quality their knowledge justifies. A contact nobody has classified produces a
 * vague solution; one nobody has looked at for ten seconds produces a stale one. Aiming at a ship
 * the crew has not earned knowledge of is not a worse solution — it is no solution.
 *
 * <p>It lives in {@code voidcraft-domain} deliberately. It names the target's {@link ShipKey} and,
 * through {@link SubsystemAimPoint}, the target's component identities, so ADR-0002's module graph
 * is what keeps it away from {@code voidcraft-contract} and therefore off the wire: the codec that
 * writes bytes cannot name this type. What Tactical is shown is a separate projection built from
 * it.
 *
 * @param target the designated ship, server-side only
 * @param contact the observer's own opaque handle on it
 * @param tier the depth the crew's knowledge has reached
 * @param confidence how far that knowledge may have drifted
 * @param ageTicks how old the observation behind it is, non-negative
 * @param aimPoint the believed position, not the actual one
 * @param aimVelocity the believed velocity, not the actual one
 * @param positionSigmaMetres how wide the believed position's uncertainty is, non-negative
 * @param sizeMetres the believed largest dimension of its hull, positive: what the sweep disclosed as its size
 * @param quality what guidance can do with this, in the terms Issue #26 already consumes
 * @param subsystem the designated subsystem, empty for a whole-hull solution
 * @param asOf the tick this solution was produced for
 */
public record TargetSolution(
        ShipKey target,
        ContactToken contact,
        ScanTier tier,
        Confidence confidence,
        int ageTicks,
        WorldPoint aimPoint,
        WorldVector aimVelocity,
        double positionSigmaMetres,
        double sizeMetres,
        LockQuality quality,
        Optional<SubsystemAimPoint> subsystem,
        TickStamp asOf) {

    public TargetSolution {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(confidence, "confidence");
        Objects.requireNonNull(aimPoint, "aimPoint");
        Objects.requireNonNull(aimVelocity, "aimVelocity");
        Objects.requireNonNull(quality, "quality");
        Objects.requireNonNull(subsystem, "subsystem");
        Objects.requireNonNull(asOf, "asOf");
        if (tier == ScanTier.NONE) {
            throw new IllegalArgumentException("a contact with no depth is not a solution");
        }
        if (ageTicks < 0) {
            throw new IllegalArgumentException("age must not be negative, got " + ageTicks);
        }
        if (!Double.isFinite(sizeMetres) || !(sizeMetres > 0.0)) {
            throw new IllegalArgumentException("size must be finite and positive, got " + sizeMetres);
        }
        if (!Double.isFinite(positionSigmaMetres) || positionSigmaMetres < 0.0) {
            throw new IllegalArgumentException(
                    "position sigma must be finite and non-negative, got " + positionSigmaMetres);
        }
    }
}
