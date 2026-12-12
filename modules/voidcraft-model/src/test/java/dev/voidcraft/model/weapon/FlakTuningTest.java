package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Issue #716: the three flak classes, their energy split and the Capital Barrage's arithmetic. */
class FlakTuningTest {

    @Test
    void gradesStepUpInPunchAndDownInRateOfFire() {
        FlakTuning light = FlakTuning.of(ComponentGrade.LIGHT);
        FlakTuning standard = FlakTuning.of(ComponentGrade.STANDARD);
        FlakTuning capital = FlakTuning.of(ComponentGrade.CAPITAL);
        assertEquals(List.of(150, 300, 600), List.of(light.shellEnergy(), standard.shellEnergy(),
                capital.shellEnergy()));
        assertEquals(List.of(2, 3, 5), List.of(light.burstRadiusCells(), standard.burstRadiusCells(),
                capital.burstRadiusCells()));
        assertTrue(light.muzzleSpeedMetresPerTick() > capital.muzzleSpeedMetresPerTick(), "light is fastest");
        assertTrue(light.maxRangeMetres() < capital.maxRangeMetres());
        WeaponTuning l = WeaponTuning.forKind(WeaponKind.FLAK, ComponentGrade.LIGHT);
        WeaponTuning s = WeaponTuning.forKind(WeaponKind.FLAK, ComponentGrade.STANDARD);
        WeaponTuning c = WeaponTuning.forKind(WeaponKind.FLAK, ComponentGrade.CAPITAL);
        assertTrue(l.cooldownTicks() < s.cooldownTicks() && s.cooldownTicks() < c.cooldownTicks());
        assertTrue(l.shotEnergyCost() < s.shotEnergyCost() && s.shotEnergyCost() < c.shotEnergyCost());
        assertEquals(WeaponKind.FLAK, c.kind());
        assertEquals(1_800, c.capacitorCapacity(), "the capital capacitor holds exactly one Barrage");
        assertTrue(l.arcToleranceMilliDegrees() > c.arcToleranceMilliDegrees(), "light turrets traverse widest");
    }

    @Test
    void sharesNeverExceedTheShellAndDoNotMultiplyDamage() {
        Random random = new Random(716L);
        for (int trial = 0; trial < 2_000; trial++) {
            int count = 1 + random.nextInt(5);
            double[] weights = new double[count];
            for (int i = 0; i < count; i++) {
                weights[i] = 0.4 + 0.6 * random.nextDouble();
            }
            int energy = 1 + random.nextInt(1_000);
            int[] shares = FlakTuning.shares(energy, weights);
            int sum = 0;
            for (int share : shares) {
                assertTrue(share >= 0);
                sum += share;
            }
            assertTrue(sum <= energy, "sum " + sum + " > " + energy);
        }
        assertEquals(600, FlakTuning.shares(600, new double[] {1.0})[0], "a lone direct hit takes it all");
        assertEquals(300, FlakTuning.shares(600, new double[] {0.5})[0], "a lone near miss takes its weight");
        int[] two = FlakTuning.shares(600, new double[] {1.0, 1.0});
        assertEquals(600, two[0] + two[1], "two equal targets split the shell");
        assertThrows(IllegalArgumentException.class, () -> FlakTuning.shares(600, new double[] {1.5}));
    }

    @Test
    void weightFallsLinearlyToTheRimAndIsZeroBeyond() {
        FlakTuning capital = FlakTuning.of(ComponentGrade.CAPITAL);
        assertEquals(1.0, capital.weight(0.0), 1e-12);
        assertEquals(FlakTuning.RIM_WEIGHT, capital.weight(5.0), 1e-12);
        assertEquals(0.7, capital.weight(2.5), 1e-12);
        assertEquals(0.0, capital.weight(5.01), 1e-12);
    }

    @Test
    void fuseIsClampedToArmingDistanceAndClassRange() {
        FlakTuning standard = FlakTuning.of(ComponentGrade.STANDARD);
        assertEquals(200, standard.fuseMetres(Double.NaN));
        assertEquals(24, standard.fuseMetres(2.0));
        assertEquals(88, standard.fuseMetres(87.6));
        assertEquals(200, standard.fuseMetres(1e9));
    }

    @Test
    void barrageCostsThreeShellsOfEnergyFourOfHeatAndLongerCooldown() {
        WeaponTuning single = WeaponTuning.capitalFlak();
        WeaponTuning volley = FlakTuning.barrage(single);
        assertEquals(3 * single.shotEnergyCost(), volley.shotEnergyCost());
        assertEquals(4 * single.heatPerShot(), volley.heatPerShot());
        assertEquals(single.cooldownTicks() * 5 / 2, volley.cooldownTicks());
        assertTrue(FlakTuning.barrageAllowed(ComponentGrade.CAPITAL));
        assertFalse(FlakTuning.barrageAllowed(ComponentGrade.STANDARD));
        assertFalse(FlakTuning.barrageAllowed(ComponentGrade.LIGHT));
        assertThrows(IllegalArgumentException.class,
                () -> FlakTuning.barrage(WeaponTuning.forKind(WeaponKind.NULLSTAR, ComponentGrade.CAPITAL)));
    }

    @Test
    void barrageShellsAreThreeDeterministicStaggeredOffsetShells() {
        FlakTuning capital = FlakTuning.of(ComponentGrade.CAPITAL);
        ModelVector forward = new ModelVector(0, 0, 1);
        List<FlakTuning.BarrageShell> shells = capital.barrageShells(forward, 150);
        assertEquals(FlakTuning.BARRAGE_SHELLS, shells.size());
        assertEquals(List.of(0, 4, 8), shells.stream().map(FlakTuning.BarrageShell::delayTicks).toList());
        assertEquals(List.of(150, 156, 144), shells.stream().map(FlakTuning.BarrageShell::fuseMetres).toList());
        assertEquals(forward, shells.get(0).heading());
        for (FlakTuning.BarrageShell shell : shells) {
            assertEquals(1.0, shell.heading().length(), 1e-12);
            double off = Math.toDegrees(Math.acos(shell.heading().z()));
            assertTrue(off <= FlakTuning.BARRAGE_SPREAD_DEGREES * 1.2, "inside the spread: " + off);
        }
        assertTrue(shells.get(1).heading().y() > 0 && shells.get(2).heading().y() < 0, "one up, one down");
        assertEquals(shells, capital.barrageShells(forward, 150), "deterministic");
        assertEquals(List.of(300, 300, 294), capital.barrageShells(forward, 300).stream()
                .map(FlakTuning.BarrageShell::fuseMetres).toList(), "outer fuses stay inside the class range");
    }
}
