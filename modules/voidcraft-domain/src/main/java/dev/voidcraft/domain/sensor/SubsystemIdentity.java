package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * One physical component a deep scan resolved, as the server knows it.
 *
 * <p>This is the server-side half of a discovered subsystem. The observer receives the class, the
 * health, and the cell; the {@link ComponentKey} and the {@link ComponentRevision} stay here,
 * because the key is the target ship's own identifier and a client that held one could ask the
 * component registry about a hull it has never seen.
 *
 * <p>The revision is what makes a target reference versioned rather than merely stable. A
 * component that was repaired, moved, or replaced since the scan is a different thing at the same
 * key, and a Tactical officer aiming at a three-second-old analysis should be told their solution
 * is stale rather than quietly aimed at whatever is there now.
 *
 * @param index the position of this subsystem in the disclosed lists, non-negative
 * @param component the target's component identity, never disclosed
 * @param revision the revision the component was at when it was discovered
 * @param subsystemClass what the observer was told this component is
 * @param cell the ship-local cell the observer was told it sits in
 */
public record SubsystemIdentity(
        int index,
        ComponentKey component,
        ComponentRevision revision,
        SubsystemClass subsystemClass,
        BlockCell cell) {

    public SubsystemIdentity {
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(revision, "revision");
        Objects.requireNonNull(subsystemClass, "subsystemClass");
        Objects.requireNonNull(cell, "cell");
        if (index < 0) {
            throw new IllegalArgumentException("subsystem index must not be negative, got " + index);
        }
    }
}
