package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class WeaponTuningTest {

    @Test
    void beamDefaultsAreTaggedBeam() {
        WeaponTuning tuning = WeaponTuning.beamDefaults();
        assertEquals(WeaponKind.BEAM, tuning.kind());
    }

    @Test
    void spinalDefaultsRequireExactAlignment() {
        WeaponTuning tuning = WeaponTuning.spinalDefaults();
        assertEquals(0, tuning.arcToleranceMilliDegrees());
    }

    @Test
    void rejectsNonPositiveCapacitorCapacity() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponTuning(
                WeaponKind.BEAM, 0, 10, 5, 10, 3, 1, 50, 80, 100, 64, 0, 4));
    }

    @Test
    void rejectsShotEnergyCostExceedingCapacitorCapacity() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponTuning(
                WeaponKind.BEAM, 100, 10, 200, 10, 3, 1, 50, 80, 100, 64, 0, 4));
    }

    @Test
    void rejectsOutOfOrderHeatThresholds() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponTuning(
                WeaponKind.BEAM, 100, 10, 50, 10, 3, 1, 80, 50, 100, 64, 0, 4));
    }
}
