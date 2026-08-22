package dev.voidcraft.model.weapon;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import java.util.Locale;
import java.util.Objects;

/**
 * Type-owned state for one beam or spinal mount, persisted with its component. Placement and
 * health live on {@code ComponentRecord}; this carries the frequency this mount fires at and the
 * capacitor/heat/cooldown state {@link WeaponPowerHeatMath} advances.
 *
 * @param typeId which registered weapon type this payload belongs to
 * @param kind beam or spinal, redundant with typeId but avoids a catalog lookup on every read
 * @param frequencyDeciGhz the frequency this mount fires at, in the shared shield frequency range
 * @param state the mutable capacitor/heat/cooldown state
 */
public record WeaponExtension(
        ComponentTypeId typeId, WeaponKind kind, int frequencyDeciGhz, WeaponState state)
        implements ComponentExtension {

    /** Schema version 1: the fields above, big-endian. */
    public static final int SCHEMA_VERSION = 1;

    public WeaponExtension {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(state, "state");
        if (frequencyDeciGhz < ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                || frequencyDeciGhz > ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) {
            throw new IllegalArgumentException(
                    "weapon frequency must be " + ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ + ".."
                            + ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ + " deci-GHz, got " + frequencyDeciGhz);
        }
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT,
                "weapon:kind=%s freq=%d charge=%d heat=%d cooldown=%d",
                kind, frequencyDeciGhz, state.capacitorCharge(), state.heat(), state.cooldownRemainingTicks());
    }

    /**
     * This extension with a different capacitor/heat/cooldown state.
     *
     * @param newState the updated state
     * @return the updated payload
     */
    public WeaponExtension withState(WeaponState newState) {
        return new WeaponExtension(typeId, kind, frequencyDeciGhz, newState);
    }
}
