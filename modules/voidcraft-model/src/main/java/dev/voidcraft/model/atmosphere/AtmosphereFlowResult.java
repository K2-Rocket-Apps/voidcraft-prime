package dev.voidcraft.model.atmosphere;

import java.util.Map;
import java.util.Objects;

/**
 * What one bounded flow step did.
 *
 * <p>{@link #next()} carries only compartments whose contents actually changed, so an equilibrated
 * ship produces an empty map rather than a full copy of itself — the shape ADR-0034 D5's sleeping
 * rule needs, and what lets a caller treat "nothing to publish" as free.
 *
 * @param next changed compartments and their new contents; unlisted compartments are untouched
 * @param vacuumLoss gas that left the ship entirely this step, in its own composition
 * @param maxPressureChangePascals the largest single-compartment pressure change, for convergence
 *     and drift measurement
 * @param activeConnections connections that were awake and moved gas
 */
public record AtmosphereFlowResult(
        Map<CompartmentId, CompartmentAtmosphere> next,
        CompartmentAtmosphere vacuumLoss,
        double maxPressureChangePascals,
        int activeConnections) {

    public AtmosphereFlowResult {
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(vacuumLoss, "vacuumLoss");
        if (!Double.isFinite(maxPressureChangePascals) || maxPressureChangePascals < 0.0) {
            throw new IllegalArgumentException(
                    "pressure change must be finite and not negative, got "
                            + maxPressureChangePascals);
        }
        if (activeConnections < 0) {
            throw new IllegalArgumentException(
                    "active connections must not be negative, got " + activeConnections);
        }
        next = Map.copyOf(next);
    }

    /** A step in which every connection was asleep. */
    public static AtmosphereFlowResult idle() {
        return new AtmosphereFlowResult(Map.of(), CompartmentAtmosphere.VACUUM, 0.0, 0);
    }

    /** Whether anything at all moved. */
    public boolean changed() {
        return !next.isEmpty() || !vacuumLoss.isEmpty();
    }
}
