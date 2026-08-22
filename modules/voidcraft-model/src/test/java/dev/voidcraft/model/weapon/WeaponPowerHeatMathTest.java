package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import org.junit.jupiter.api.Test;

class WeaponPowerHeatMathTest {

    private final WeaponTuning tuning = WeaponTuning.beamDefaults();

    @Test
    void demandIsChargeRateUntilFull() {
        assertEquals(tuning.chargeRateWattsPerTick(), WeaponPowerHeatMath.demand(WeaponState.initial(), tuning));
        WeaponState full = new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
        assertEquals(0, WeaponPowerHeatMath.demand(full, tuning));
    }

    @Test
    void chargeTickAddsDeliveredWattsAndCapsAtCapacity() {
        WeaponTickResult result = WeaponPowerHeatMath.chargeTick(WeaponState.initial(), tuning, 150);
        assertEquals(150, result.next().capacitorCharge());
        WeaponTickResult overfull = WeaponPowerHeatMath.chargeTick(
                new WeaponState(tuning.capacitorCapacity() - 10, 0, 0, ThermalAlarmLevel.NOMINAL),
                tuning, 200);
        assertEquals(tuning.capacitorCapacity(), overfull.next().capacitorCharge());
    }

    @Test
    void chargeTickCoolsPassivelyAndDecrementsCooldown() {
        WeaponState hot = new WeaponState(0, 30, 5, ThermalAlarmLevel.WARNING);
        WeaponTickResult result = WeaponPowerHeatMath.chargeTick(hot, tuning, 0);
        assertEquals(30 - tuning.passiveCoolingPerTick(), result.next().heat());
        assertEquals(4, result.next().cooldownRemainingTicks());
    }

    @Test
    void heatNeverGoesNegative() {
        // A local tuning with cooling well above the starting heat, decoupled from
        // WeaponTuning.beamDefaults()'s own balance numbers, so this clamp test never silently
        // stops exercising the clamp if the shipped defaults' cooling rate changes.
        WeaponTuning coolsFast = new WeaponTuning(
                WeaponKind.BEAM, 1000, 200, 250, 20, 40, 100, 50, 80, 110, 128, 5000, 4);
        WeaponState coolWarm = new WeaponState(0, 2, 0, ThermalAlarmLevel.NOMINAL);
        WeaponTickResult result = WeaponPowerHeatMath.chargeTick(coolWarm, coolsFast, 0);
        assertEquals(0, result.next().heat());
    }

    @Test
    void alarmLevelIsWarningAtWarningThreshold() {
        WeaponState atWarning = new WeaponState(
                0, tuning.warningHeat() + tuning.passiveCoolingPerTick(), 0, ThermalAlarmLevel.NOMINAL);
        WeaponTickResult result = WeaponPowerHeatMath.chargeTick(atWarning, tuning, 0);
        assertEquals(ThermalAlarmLevel.WARNING, result.next().alarmLevel());
    }

    @Test
    void damagingTickTrueOnlyAtOrAboveDamagingHeat() {
        WeaponState atThreshold = new WeaponState(
                0, tuning.damagingHeat() + tuning.passiveCoolingPerTick(), 0, ThermalAlarmLevel.CRITICAL);
        WeaponTickResult result = WeaponPowerHeatMath.chargeTick(atThreshold, tuning, 0);
        assertTrue(result.damagingTick());
        WeaponTickResult cool = WeaponPowerHeatMath.chargeTick(WeaponState.initial(), tuning, 0);
        assertFalse(cool.damagingTick());
    }

    @Test
    void fireRefusesOnCooldown() {
        WeaponState onCooldown = new WeaponState(tuning.capacitorCapacity(), 0, 3, ThermalAlarmLevel.NOMINAL);
        WeaponResult<WeaponState> result = WeaponPowerHeatMath.fire(onCooldown, tuning);
        assertFalse(result.isAvailable());
        assertEquals(WeaponFaultCode.ON_COOLDOWN, result.fault().orElseThrow().code());
    }

    @Test
    void fireRefusesWithoutEnoughCharge() {
        WeaponState empty = WeaponState.initial();
        WeaponResult<WeaponState> result = WeaponPowerHeatMath.fire(empty, tuning);
        assertFalse(result.isAvailable());
        assertEquals(WeaponFaultCode.INSUFFICIENT_CHARGE, result.fault().orElseThrow().code());
    }

    @Test
    void fireRefusesWhenOverheated() {
        WeaponState overheated = new WeaponState(
                tuning.capacitorCapacity(), tuning.trippingHeat(), 0, ThermalAlarmLevel.CRITICAL);
        WeaponResult<WeaponState> result = WeaponPowerHeatMath.fire(overheated, tuning);
        assertFalse(result.isAvailable());
        assertEquals(WeaponFaultCode.OVERHEATED, result.fault().orElseThrow().code());
    }

    @Test
    void fireDrainsChargeAddsHeatAndSetsCooldown() {
        WeaponState ready = new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
        WeaponState fired = WeaponPowerHeatMath.fire(ready, tuning).orElseThrow();
        assertEquals(tuning.capacitorCapacity() - tuning.shotEnergyCost(), fired.capacitorCharge());
        assertEquals(tuning.heatPerShot(), fired.heat());
        assertEquals(tuning.cooldownTicks(), fired.cooldownRemainingTicks());
    }

    @Test
    void sustainedLegalBeamFireEscalatesToWarningThenSelfLimitsAtCritical() {
        // Reachability regression: firing at the maximum legal cadence (once every cooldownTicks,
        // capacitor always full) must actually escalate the alarm level through real heat math,
        // not just via a hand-constructed WeaponState — otherwise "heat" is dead weight the tuning
        // can never expose.
        SustainedFireOutcome outcome = fireAtMaxLegalCadenceUntilRefused(WeaponTuning.beamDefaults(), 50);
        assertTrue(outcome.reachedWarning(), "sustained legal fire must reach WARNING at some point");
        assertTrue(outcome.eventuallyRefused(), "sustained legal fire must eventually self-limit on heat");
        assertEquals(WeaponFaultCode.OVERHEATED, outcome.refusalCode());
    }

    @Test
    void sustainedLegalSpinalFireEventuallyDamagesTheWeaponItself() {
        SustainedFireOutcome outcome = fireAtMaxLegalCadenceUntilRefused(WeaponTuning.spinalDefaults(), 50);
        assertTrue(outcome.reachedDamaging(),
                "sustained legal spinal fire must reach DAMAGING through real heat math at some point, "
                        + "proving overheat self-damage is reachable through legitimate cadence, not just a "
                        + "hand-constructed WeaponState");
    }

    /**
     * Simulates firing a weapon exactly as often as legally allowed — one shot the instant
     * cooldown clears, capacitor always assumed full — for up to {@code maxCycles} shots,
     * cooling for the full {@code cooldownTicks} between each. Mirrors the cadence a player at
     * the trigger the whole time would produce.
     */
    private static SustainedFireOutcome fireAtMaxLegalCadenceUntilRefused(WeaponTuning tuning, int maxCycles) {
        WeaponState state = new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
        boolean reachedWarning = false;
        boolean reachedDamaging = false;
        for (int cycle = 0; cycle < maxCycles; cycle++) {
            WeaponResult<WeaponState> fired = WeaponPowerHeatMath.fire(state, tuning);
            if (!fired.isAvailable()) {
                return new SustainedFireOutcome(
                        reachedWarning, reachedDamaging, true, fired.fault().orElseThrow().code());
            }
            state = fired.orElseThrow();
            reachedWarning |= state.alarmLevel() != ThermalAlarmLevel.NOMINAL;
            reachedDamaging |= state.alarmLevel() == ThermalAlarmLevel.DAMAGING;
            state = new WeaponState(tuning.capacitorCapacity(), state.heat(), 0, state.alarmLevel());
            for (int tick = 0; tick < tuning.cooldownTicks(); tick++) {
                state = WeaponPowerHeatMath.chargeTick(state, tuning, 0).next();
            }
        }
        return new SustainedFireOutcome(reachedWarning, reachedDamaging, false, null);
    }

    private record SustainedFireOutcome(
            boolean reachedWarning, boolean reachedDamaging, boolean eventuallyRefused, WeaponFaultCode refusalCode) {
    }
}
