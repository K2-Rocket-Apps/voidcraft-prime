package dev.voidcraft.model.pointdefense;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Locale;
import java.util.Objects;

/**
 * Type-owned state for one point-defense mount, persisted with its component. Placement and
 * health live on {@code ComponentRecord}; this carries the heat/cooldown/mode state Task 11's
 * {@code PointDefenseSystem} advances.
 *
 * @param typeId which registered point-defense type this payload belongs to
 * @param state the mutable heat/cooldown/mode state
 */
public record PointDefenseExtension(ComponentTypeId typeId, PointDefenseState state)
        implements ComponentExtension {

    /** Schema version 1: the fields above, big-endian. */
    public static final int SCHEMA_VERSION = 1;

    public PointDefenseExtension {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(state, "state");
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT,
                "pointdefense:heat=%d cooldown=%d mode=%s",
                state.heat(), state.cooldownRemainingTicks(), state.mode());
    }

    /**
     * This extension with a different heat/cooldown/mode state.
     *
     * @param newState the updated state
     * @return the updated payload
     */
    public PointDefenseExtension withState(PointDefenseState newState) {
        return new PointDefenseExtension(typeId, newState);
    }
}
