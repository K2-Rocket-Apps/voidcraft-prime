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
        WeaponState coolWarm = new WeaponState(0, 2, 0, ThermalAlarmLevel.NOMINAL);
        WeaponTickResult result = WeaponPowerHeatMath.chargeTick(coolWarm, tuning, 0);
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
}
