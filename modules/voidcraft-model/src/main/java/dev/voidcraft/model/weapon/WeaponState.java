package dev.voidcraft.model.weapon;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * @param capacitorCharge stored shot energy, 0..tuning.capacitorCapacity()
 * @param heat accumulated heat, non-negative
 * @param cooldownRemainingTicks ticks until another shot may be requested
 * @param alarmLevel the thermal severity derived from heat by {@code WeaponPowerHeatMath}
 */
public record WeaponState(
        int capacitorCharge, int heat, int cooldownRemainingTicks, ThermalAlarmLevel alarmLevel) {

    public WeaponState {
        Objects.requireNonNull(alarmLevel, "alarmLevel");
        if (capacitorCharge < 0) {
            throw new IllegalArgumentException("capacitorCharge must not be negative, got " + capacitorCharge);
        }
        if (heat < 0) {
            throw new IllegalArgumentException("heat must not be negative, got " + heat);
        }
        if (cooldownRemainingTicks < 0) {
            throw new IllegalArgumentException(
                    "cooldownRemainingTicks must not be negative, got " + cooldownRemainingTicks);
        }
    }

    /** A freshly registered weapon: empty capacitor, cold, off cooldown. */
    public static WeaponState initial() {
        return new WeaponState(0, 0, 0, ThermalAlarmLevel.NOMINAL);
    }

    /**
     * Whether this state could currently accept a fire request, ignoring arc/range/lifecycle
     * checks the caller owns.
     *
     * @param tuning the weapon's tuning
     * @return true when cooldown is spent, charge suffices, and heat has not tripped
     */
    public boolean ready(WeaponTuning tuning) {
        return cooldownRemainingTicks == 0
                && capacitorCharge >= tuning.shotEnergyCost()
                && alarmLevel != ThermalAlarmLevel.CRITICAL
                && alarmLevel != ThermalAlarmLevel.DAMAGING;
    }
}
