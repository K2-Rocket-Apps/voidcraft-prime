package dev.voidcraft.client.atmosphere;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Pure derivation behind the decompression HUD and Damage Control console: which breach is
 * nearest a viewer, how severe it reads as, which way to point a directional cue, and how a
 * bulkhead's committed state reads as a hazard level.
 *
 * <p>Nothing here touches rendering or Minecraft types, so it is exercised directly rather than
 * through a real screen, mirroring {@code ScienceHudPresentation}'s own split between decoding and
 * presentation. Every input is a value the client already received from {@code
 * DecompressionShipProjection}; this class only formats and compares what it is given.
 *
 * <p>{@code DecompressionSourceProjection} deliberately carries no compartment identity (ADR-0003:
 * that would let an observer reconstruct interior topology from wire traffic), so "the compartment
 * this player is standing in" has no server-committed answer on the client. {@link #nearest} is the
 * documented stand-in: the closest active breach on the ship the player is aboard, in world space.
 * A player near their own ship's only breach is, in practice, exactly the player who needs to see
 * it.
 */
public final class DecompressionHudPresentation {

    /** Severity at and above which a breach reads as {@code CRITICAL} (ordinal 3). */
    public static final double CRITICAL_SEVERITY = 0.7;

    /** Severity at and above which a breach reads as {@code WARNING} (ordinal 2). */
    public static final double WARNING_SEVERITY = 0.35;

    private DecompressionHudPresentation() {
    }

    /**
     * One active breach source's world position and committed severity, already resolved through
     * the struck ship's own transform the same way {@code HullImpactRenderer} resolves a struck
     * cell.
     *
     * @param sourceIndex the source's position in its ship's source list, used only to tell
     *     sources apart for budgeting; never transmitted or derived from anything but list order
     * @param worldX the breach's world-space x
     * @param worldY the breach's world-space y
     * @param worldZ the breach's world-space z
     * @param severity the committed {@code DecompressionSourceProjection#severity()}, in {@code
     *     [0, 1]}
     * @param vacuum whether the far side is vacuum
     */
    public record Breach(
            int sourceIndex, double worldX, double worldY, double worldZ, double severity, boolean vacuum) {

        public Breach {
            if (sourceIndex < 0) {
                throw new IllegalArgumentException("sourceIndex must not be negative");
            }
            if (!Double.isFinite(worldX) || !Double.isFinite(worldY) || !Double.isFinite(worldZ)) {
                throw new IllegalArgumentException("breach position must be finite");
            }
            if (!Double.isFinite(severity) || severity < 0.0 || severity > 1.0) {
                throw new IllegalArgumentException("severity must be in [0, 1]");
            }
        }
    }

    /**
     * The nearest breach to a viewer, and how far away it is.
     *
     * @param breach the nearest breach
     * @param distanceBlocks straight-line world distance, in blocks
     */
    public record NearestBreach(Breach breach, double distanceBlocks) {
    }

    /**
     * The nearest breach to a world-space point, usually the viewing player.
     *
     * @param breaches every currently active breach the viewer is entitled to see, any order
     * @param x the viewer's world x
     * @param y the viewer's world y
     * @param z the viewer's world z
     * @return the nearest breach and its distance, empty when {@code breaches} is empty
     */
    public static Optional<NearestBreach> nearest(List<Breach> breaches, double x, double y, double z) {
        Objects.requireNonNull(breaches, "breaches");
        Breach best = null;
        double bestDistanceSquared = Double.POSITIVE_INFINITY;
        for (Breach breach : breaches) {
            double dx = breach.worldX() - x;
            double dy = breach.worldY() - y;
            double dz = breach.worldZ() - z;
            double distanceSquared = dx * dx + dy * dy + dz * dz;
            if (distanceSquared < bestDistanceSquared) {
                bestDistanceSquared = distanceSquared;
                best = breach;
            }
        }
        return best == null
                ? Optional.empty()
                : Optional.of(new NearestBreach(best, Math.sqrt(bestDistanceSquared)));
    }

    /**
     * A committed breach severity, mapped to the four-level alert vocabulary {@link
     * dev.voidcraft.client.bridge.AlertPalette} already draws.
     *
     * @param severity a {@code DecompressionSourceProjection#severity()} value in {@code [0, 1]}
     * @return the {@code dev.voidcraft.model.bridge.AlertLevel} ordinal: 1 ({@code CAUTION}) for a
     *     minor vent, 2 ({@code WARNING}) at {@link #WARNING_SEVERITY}, 3 ({@code CRITICAL}) at
     *     {@link #CRITICAL_SEVERITY}. A breach source only ever exists while actively venting, so
     *     this never returns 0 ({@code NOMINAL})
     */
    public static int alertLevelOrdinal(double severity) {
        if (!Double.isFinite(severity) || severity < 0.0 || severity > 1.0) {
            throw new IllegalArgumentException("severity must be in [0, 1], got " + severity);
        }
        if (severity >= CRITICAL_SEVERITY) {
            return 3;
        }
        if (severity >= WARNING_SEVERITY) {
            return 2;
        }
        return 1;
    }

    /**
     * A bulkhead's committed open/outcome state, mapped to the same four-level alert vocabulary.
     *
     * @param open the committed {@code BulkheadProjection#open()}
     * @param outcome the committed {@code BulkheadProjection#outcome()}, a {@code
     *     dev.voidcraft.model.atmosphere.BulkheadOutcome} name
     * @return 0 ({@code NOMINAL}) for a normally closed bulkhead or an automatic one working for the
     *     crew, 1 ({@code CAUTION}) for one open by command, 2 ({@code WARNING}) for one unpowered or
     *     held shut by the pressure interlock, 3 ({@code CRITICAL}) for one obstructed, damaged, or
     *     refused by a commit conflict
     */
    public static int bulkheadAlertOrdinal(boolean open, String outcome) {
        Objects.requireNonNull(outcome, "outcome");
        switch (outcome) {
            case "OBSTRUCTED":
            case "DAMAGED":
            case "COMMIT_CONFLICT":
                return 3;
            case "UNPOWERED":
            case "PRESSURE_INTERLOCK":
                // An interlocked door accompanies a door that did not move, so without its own case
                // it would fall through to "closed and fine" — which is exactly what the crew
                // member who just pressed the key is trying to work out it is not.
                return 2;
            case "PRESENCE_OPENED":
            case "PRESENCE_CLOSED":
                // An automatic door working for the crew walking through it (ADR-0049 D8) is the ship
                // doing what it should: not a door left open by command.
                return 0;
            default:
                return open ? 1 : 0;
        }
    }

    /**
     * The on-screen bearing to a target, relative to the viewer's own facing.
     *
     * <p>Uses Minecraft's own yaw convention (0 = south/{@code +Z}, increasing clockwise viewed
     * from above), so a caller can pass a real entity's {@code getYRot()} directly. The result is
     * one internally consistent number: 0 means the target is dead ahead, positive means it is to
     * the viewer's right (clockwise from forward), negative means left, and {@code +-180} means
     * directly behind — exactly what an edge-of-screen or compass-arrow indicator needs to place
     * itself.
     *
     * @param yawDegrees the viewer's own yaw, in degrees, any range
     * @param viewerX the viewer's world x
     * @param viewerZ the viewer's world z
     * @param targetX the target's world x
     * @param targetZ the target's world z
     * @return the signed bearing in degrees, in {@code (-180, 180]}
     */
    public static double bearingDegrees(
            double yawDegrees, double viewerX, double viewerZ, double targetX, double targetZ) {
        if (!Double.isFinite(yawDegrees)) {
            throw new IllegalArgumentException("yawDegrees must be finite");
        }
        double dx = targetX - viewerX;
        double dz = targetZ - viewerZ;
        if (dx == 0.0 && dz == 0.0) {
            // No direction to point when standing exactly on the breach; dead ahead is the least
            // misleading answer, and the caller distinguishes "at the breach" by distance.
            return 0.0;
        }
        double targetYawDegrees = Math.toDegrees(Math.atan2(-dx, dz));
        return normalizeDegrees(targetYawDegrees - yawDegrees);
    }

    private static double normalizeDegrees(double degrees) {
        double wrapped = degrees % 360.0;
        if (wrapped <= -180.0) {
            wrapped += 360.0;
        } else if (wrapped > 180.0) {
            wrapped -= 360.0;
        }
        return wrapped;
    }
}
