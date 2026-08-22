package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import org.junit.jupiter.api.Test;

class WeaponStateTest {

    @Test
    void initialStateIsEmptyAndCold() {
        WeaponState state = WeaponState.initial();
        assertTrue(state.capacitorCharge() == 0 && state.heat() == 0
                && state.cooldownRemainingTicks() == 0);
        assertTrue(state.alarmLevel() == ThermalAlarmLevel.NOMINAL);
    }

    @Test
    void notReadyWithoutCharge() {
        WeaponTuning tuning = WeaponTuning.beamDefaults();
        assertFalse(WeaponState.initial().ready(tuning));
    }

    @Test
    void readyWhenChargedCooledAndOffCooldown() {
        WeaponTuning tuning = WeaponTuning.beamDefaults();
        WeaponState charged = new WeaponState(
                tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
        assertTrue(charged.ready(tuning));
    }

    @Test
    void notReadyWhileOnCooldown() {
        WeaponTuning tuning = WeaponTuning.beamDefaults();
        WeaponState onCooldown = new WeaponState(
                tuning.capacitorCapacity(), 0, 3, ThermalAlarmLevel.NOMINAL);
        assertFalse(onCooldown.ready(tuning));
    }

    @Test
    void notReadyWhenCriticalOrDamaging() {
        WeaponTuning tuning = WeaponTuning.beamDefaults();
        WeaponState critical = new WeaponState(
                tuning.capacitorCapacity(), tuning.trippingHeat(), 0, ThermalAlarmLevel.CRITICAL);
        assertFalse(critical.ready(tuning));
    }
}
