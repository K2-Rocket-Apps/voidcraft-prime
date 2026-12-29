package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.weapon.FlakTuning;
import dev.voidcraft.model.weapon.NullstarCorridor;
import dev.voidcraft.model.weapon.NullstarTuning;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTuning;
import org.junit.jupiter.api.Test;

/** The scale is read off the game's own tunings, so a rebalance that crowds the weapons together fails here. */
class ShieldHitEnergyScaleTest {

    private static final double EPS = 1e-9;

    private static double of(int energy) {
        return ShieldHitEnergyScale.of(energy);
    }

    private static int shot(WeaponKind kind, ComponentGrade grade) {
        return WeaponTuning.forKind(kind, grade).shotEnergyCost();
    }

    @Test
    void theEndsAreTheFloorAndTheFullHit() {
        assertEquals(0.0, of(0), EPS);
        assertEquals(0.0, of(-5), EPS);
        assertEquals(0.0, of(ShieldHitEnergyScale.FLOOR_ENERGY), EPS);
        assertEquals(1.0, of(ShieldHitEnergyScale.FULL_ENERGY), EPS);
        assertEquals(1.0, of(Integer.MAX_VALUE), EPS);
        assertEquals(0.0, ShieldHitEnergyScale.of(Double.NaN), EPS);
        assertEquals(1.0, ShieldHitEnergyScale.of(Double.POSITIVE_INFINITY), EPS);
    }

    @Test
    void itIsLogarithmicBetweenThem() {
        double geometricMean = Math.sqrt((double) ShieldHitEnergyScale.FLOOR_ENERGY
                * ShieldHitEnergyScale.FULL_ENERGY);
        assertEquals(0.5, ShieldHitEnergyScale.of(geometricMean), 1e-9);
        // Each doubling of energy adds the same step.
        double step = of(2_000) - of(1_000);
        assertEquals(step, of(8_000) - of(4_000), 1e-9);
    }

    @Test
    void itNeverGoesDownAsEnergyGoesUp() {
        double previous = -1.0;
        for (int energy = 0; energy <= 120_000; energy += 37) {
            double scaled = of(energy);
            assertTrue(scaled >= previous, "the scale fell at " + energy);
            assertTrue(scaled >= 0.0 && scaled <= 1.0);
            previous = scaled;
        }
    }

    @Test
    void aHandheldPhaserIsNothingToAShipShield() {
        for (PersonalFireSetting setting : PersonalWeaponTuning.rifle().shots().keySet()) {
            int energy = PersonalWeaponTuning.rifle().shots().get(setting).energyEu();
            assertEquals(0.0, of(energy), EPS, "rifle " + setting);
        }
    }

    @Test
    void theRealWeaponsAreSpreadFromLowToFull() {
        // A class-1 beam pulse is low, a torpedo in the middle, a supercapital spinal near the top.
        double lightBeam = of(shot(WeaponKind.BEAM, ComponentGrade.LIGHT));
        double torpedo = of(ProjectileTuning.torpedoDefaults().warhead().energy());
        double supercapitalSpinal = of(shot(WeaponKind.SPINAL, ComponentGrade.SUPERCAPITAL));
        assertTrue(lightBeam > 0.15 && lightBeam < 0.3, "light beam " + lightBeam);
        assertTrue(torpedo > 0.5 && torpedo < 0.65, "torpedo " + torpedo);
        assertTrue(supercapitalSpinal > 0.95, "supercapital spinal " + supercapitalSpinal);
        assertEquals(1.0, of(shot(WeaponKind.SPINAL, ComponentGrade.STRATEGIC)), EPS);
        // A light flak shell landing whole is no harder than a light beam pulse.
        assertEquals(lightBeam, of(FlakTuning.of(ComponentGrade.LIGHT).shellEnergy()), EPS);
    }

    @Test
    void everyFamilyClimbsWithItsClass() {
        for (WeaponKind kind : new WeaponKind[] {WeaponKind.BEAM, WeaponKind.PHASER_ARRAY, WeaponKind.FLAK}) {
            double previous = -1.0;
            for (ComponentGrade grade : ComponentGrade.values()) {
                double scaled = of(shot(kind, grade));
                assertTrue(scaled > previous, kind + " " + grade + " is no harder than the class below it");
                previous = scaled;
            }
        }
        double previous = -1.0;
        for (ComponentGrade grade : ComponentGrade.values()) {
            double scaled = of(ProjectileTuning.launchedBy(
                    dev.voidcraft.model.projectile.MunitionKind.TORPEDO, grade).warhead().energy());
            assertTrue(scaled >= previous, "torpedo " + grade);
            previous = scaled;
        }
    }

    @Test
    void aNullstarPulseIsAHeavyHitButNotAFullOne() {
        // A Nullstar reaches a shield as pulses, one request each (ADR-0151): the heaviest is a splash pulse.
        for (ComponentGrade grade : ComponentGrade.values()) {
            NullstarTuning tuning = NullstarTuning.of(grade);
            int punch = NullstarCorridor.punchShare(tuning.budget());
            double pulse = of(NullstarCorridor.pulseEnergy(tuning, punch, 1));
            double splash = of(tuning.splashPulseEnergy());
            assertTrue(pulse > 0.5 && pulse < 0.75, grade + " punch pulse " + pulse);
            assertTrue(splash > 0.6 && splash < 0.85, grade + " splash pulse " + splash);
        }
    }
}
