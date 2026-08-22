package dev.voidcraft.model.weapon;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/** Pure charge/heat/cooldown/fire math for one weapon mount. No I/O, no component access. */
public final class WeaponPowerHeatMath {

    private WeaponPowerHeatMath() {
    }

    /**
     * Watts this weapon wants to draw this tick: the charge rate while under capacity, zero once full.
     *
     * @param state the weapon's current state
     * @param tuning the weapon's tuning
     * @return non-negative watts
     */
    public static int demand(WeaponState state, WeaponTuning tuning) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tuning, "tuning");
        return state.capacitorCharge() >= tuning.capacitorCapacity() ? 0 : tuning.chargeRateWattsPerTick();
    }

    /**
     * Advances one tick: adds delivered watts to the capacitor (capped), cools passively, and
     * decrements cooldown. Firing itself is {@link #fire}, called separately when a shot commits.
     *
     * @param before the state entering this tick
     * @param tuning the weapon's tuning
     * @param delivered watts actually served this tick, non-negative
     * @return the next state and derived signals
     */
    public static WeaponTickResult chargeTick(WeaponState before, WeaponTuning tuning, int delivered) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(tuning, "tuning");
        if (delivered < 0) {
            throw new IllegalArgumentException("delivered must not be negative, got " + delivered);
        }
        int nextCharge = Math.min(tuning.capacitorCapacity(), before.capacitorCharge() + delivered);
        int nextHeat = Math.max(0, before.heat() - tuning.passiveCoolingPerTick());
        int nextCooldown = Math.max(0, before.cooldownRemainingTicks() - 1);
        ThermalAlarmLevel alarm = alarmFor(nextHeat, tuning);
        WeaponState next = new WeaponState(nextCharge, nextHeat, nextCooldown, alarm);
        boolean damagingTick = nextHeat >= tuning.damagingHeat();
        return new WeaponTickResult(next, demand(before, tuning), delivered, damagingTick);
    }

    /**
     * Commits one shot: drains the capacitor, adds shot heat, and starts cooldown. Refuses without
     * mutating anything when cooldown, charge, or heat does not allow it.
     *
     * @param before the state entering the fire attempt
     * @param tuning the weapon's tuning
     * @return the post-fire state, or a named fault
     */
    public static WeaponResult<WeaponState> fire(WeaponState before, WeaponTuning tuning) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(tuning, "tuning");
        if (before.cooldownRemainingTicks() > 0) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.ON_COOLDOWN, before.cooldownRemainingTicks() + " ticks remaining"));
        }
        if (before.alarmLevel() == ThermalAlarmLevel.CRITICAL || before.alarmLevel() == ThermalAlarmLevel.DAMAGING) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.OVERHEATED, "heat " + before.heat() + " at or above tripping threshold"));
        }
        if (before.capacitorCharge() < tuning.shotEnergyCost()) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.INSUFFICIENT_CHARGE,
                    before.capacitorCharge() + "/" + tuning.shotEnergyCost()));
        }
        int nextHeat = before.heat() + tuning.heatPerShot();
        WeaponState next = new WeaponState(
                before.capacitorCharge() - tuning.shotEnergyCost(),
                nextHeat,
                tuning.cooldownTicks(),
                alarmFor(nextHeat, tuning));
        return WeaponResult.available(next);
    }

    private static ThermalAlarmLevel alarmFor(int heat, WeaponTuning tuning) {
        if (heat >= tuning.damagingHeat()) {
            return ThermalAlarmLevel.DAMAGING;
        }
        if (heat >= tuning.trippingHeat()) {
            return ThermalAlarmLevel.CRITICAL;
        }
        if (heat >= tuning.warningHeat()) {
            return ThermalAlarmLevel.WARNING;
        }
        return ThermalAlarmLevel.NOMINAL;
    }
}
