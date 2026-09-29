package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #272 (ADR-0071): the phaser array's per-class tuning, on ADR-0070's pattern. */
class PhaserArrayTuningTest {

    @Test
    @DisplayName("a phaser array is built in all three classes, with 30, 45 and 60 degree half-arcs")
    void arcsByClass() {
        assertEquals(30_000, WeaponTuning.forKind(WeaponKind.PHASER_ARRAY, ComponentGrade.LIGHT)
                .arcToleranceMilliDegrees());
        assertEquals(45_000, WeaponTuning.forKind(WeaponKind.PHASER_ARRAY, ComponentGrade.STANDARD)
                .arcToleranceMilliDegrees());
        assertEquals(60_000, WeaponTuning.forKind(WeaponKind.PHASER_ARRAY, ComponentGrade.CAPITAL)
                .arcToleranceMilliDegrees());
        for (ComponentGrade grade : ComponentGrade.values()) {
            assertTrue(WeaponTuning.supports(WeaponKind.PHASER_ARRAY, grade), grade.name());
            assertEquals(WeaponKind.PHASER_ARRAY, WeaponTuning.forKind(WeaponKind.PHASER_ARRAY, grade).kind());
        }
    }

    @Test
    @DisplayName("standard is the kind's own tuning, and a class scales the shot, reach and charge as a turret's does")
    void standardIsTheKindsTuning() {
        WeaponTuning standard = WeaponTuning.forKind(WeaponKind.PHASER_ARRAY, ComponentGrade.STANDARD);
        assertEquals(WeaponTuning.forKind(WeaponKind.PHASER_ARRAY), standard);
        WeaponTuning light = WeaponTuning.forKind(WeaponKind.PHASER_ARRAY, ComponentGrade.LIGHT);
        WeaponTuning capital = WeaponTuning.forKind(WeaponKind.PHASER_ARRAY, ComponentGrade.CAPITAL);
        assertTrue(light.shotEnergyCost() < standard.shotEnergyCost()
                && standard.shotEnergyCost() < capital.shotEnergyCost());
        assertTrue(light.maxRangeCells() < standard.maxRangeCells()
                && standard.maxRangeCells() < capital.maxRangeCells());
        assertTrue(light.chargeRateWattsPerTick() < standard.chargeRateWattsPerTick()
                && standard.chargeRateWattsPerTick() < capital.chargeRateWattsPerTick());
    }

    @Test
    @DisplayName("an array pays for its arc: every class hits for less than the turret of the same class")
    void anArrayHitsForLessThanATurret() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            WeaponTuning phaser = WeaponTuning.forKind(WeaponKind.PHASER_ARRAY, grade);
            WeaponTuning beam = WeaponTuning.forKind(WeaponKind.BEAM, grade);
            assertTrue(phaser.shotEnergyCost() < beam.shotEnergyCost(), grade.name());
            assertTrue(phaser.arcToleranceMilliDegrees() > beam.arcToleranceMilliDegrees(), grade.name());
            // One shot never trips the array on its own heat: the first shot of a fight is NOMINAL.
            assertTrue(phaser.heatPerShot() < phaser.warningHeat(), grade.name());
        }
    }
}
