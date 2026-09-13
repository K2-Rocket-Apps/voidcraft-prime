package dev.voidcraft.domain.targeting;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * The subsystem half of a target solution: which physical component, and how much to trust it.
 *
 * <p>The component identity is here because this object never leaves the server. Weapons resolve a
 * subsystem against the target's own registry; a client holds only the opaque index it was
 * disclosed, and the server does the join.
 *
 * <p>{@link #stale} is the honest half of the contract. A component that has been repaired, moved,
 * or replaced since the scan is a different thing at the same key, and the scan that found it is
 * out of date without being wrong. Rather than silently re-aiming at whatever is there now, or
 * refusing outright, the solution says so and pays for it in quality — which is what "estimates
 * carry uncertainty and freshness and can become stale" has to mean if it is to mean anything.
 *
 * @param index the index the observer was disclosed, non-negative
 * @param component the target's component, never disclosed
 * @param discoveredRevision the revision the scan found it at
 * @param currentRevision the revision it is at now
 * @param subsystemClass what the scan called it
 * @param cell the ship-local cell the scan found it in
 * @param stale whether the component has changed since the scan that found it
 */
public record SubsystemAimPoint(
        int index,
        ComponentKey component,
        ComponentRevision discoveredRevision,
        ComponentRevision currentRevision,
        SubsystemClass subsystemClass,
        BlockCell cell,
        boolean stale) {

    public SubsystemAimPoint {
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(discoveredRevision, "discoveredRevision");
        Objects.requireNonNull(currentRevision, "currentRevision");
        Objects.requireNonNull(subsystemClass, "subsystemClass");
        Objects.requireNonNull(cell, "cell");
        if (index < 0) {
            throw new IllegalArgumentException("subsystem index must not be negative, got " + index);
        }
        if (stale != (discoveredRevision.value() != currentRevision.value())) {
            throw new IllegalArgumentException(
                    "staleness must agree with the revisions: discovered " + discoveredRevision
                            + ", current " + currentRevision + ", stale " + stale);
        }
    }
}
