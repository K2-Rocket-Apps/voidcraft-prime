package dev.voidcraft.model.launcher;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.projectile.MunitionKind;
import java.util.Locale;
import java.util.Objects;

/**
 * Type-owned state for one launcher mount, persisted with its component. Placement and health
 * live on {@code ComponentRecord}; this carries which munition family is chambered and the
 * heat/cooldown state {@link LauncherPowerHeatMath} advances.
 *
 * @param typeId which registered launcher type this payload belongs to
 * @param chamberedKind the munition family this mount is chambered to fire
 * @param state the mutable heat/cooldown state
 */
public record LauncherExtension(ComponentTypeId typeId, MunitionKind chamberedKind, LauncherState state)
        implements ComponentExtension {

    /**
     * Schema version 2: the fields above, big-endian, with the state's {@code powered} flag (Issue
     * #239). Version 1 had no flag; its tubes are read back unpowered.
     */
    public static final int SCHEMA_VERSION = 2;

    public LauncherExtension {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(chamberedKind, "chamberedKind");
        Objects.requireNonNull(state, "state");
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT,
                "launcher:kind=%s heat=%d cooldown=%d powered=%s",
                chamberedKind, state.heat(), state.cooldownRemainingTicks(), state.powered());
    }

    /**
     * This extension with a different heat/cooldown state.
     *
     * @param newState the updated state
     * @return the updated payload
     */
    public LauncherExtension withState(LauncherState newState) {
        return new LauncherExtension(typeId, chamberedKind, newState);
    }
}
