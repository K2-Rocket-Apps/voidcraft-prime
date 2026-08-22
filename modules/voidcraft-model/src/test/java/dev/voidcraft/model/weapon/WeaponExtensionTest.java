package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import org.junit.jupiter.api.Test;

class WeaponExtensionTest {

    private static final ComponentTypeId TYPE = new ComponentTypeId("voidcraft", "weapon/beam_test");

    @Test
    void schemaVersionIsOne() {
        WeaponExtension extension = new WeaponExtension(
                TYPE, WeaponKind.BEAM, ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ, WeaponState.initial());
        assertEquals(1, extension.schemaVersion());
        assertEquals(TYPE, extension.typeId());
    }

    @Test
    void rejectsFrequencyOutsideShieldRange() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponExtension(
                TYPE, WeaponKind.BEAM, ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ - 1, WeaponState.initial()));
        assertThrows(IllegalArgumentException.class, () -> new WeaponExtension(
                TYPE, WeaponKind.BEAM, ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ + 1, WeaponState.initial()));
    }

    @Test
    void withStateReplacesOnlyState() {
        WeaponExtension extension = new WeaponExtension(TYPE, WeaponKind.SPINAL, 500, WeaponState.initial());
        WeaponState fired = new WeaponState(10, 5, 3, dev.voidcraft.model.power.ThermalAlarmLevel.NOMINAL);
        WeaponExtension updated = extension.withState(fired);
        assertEquals(fired, updated.state());
        assertEquals(WeaponKind.SPINAL, updated.kind());
        assertEquals(500, updated.frequencyDeciGhz());
    }
}
