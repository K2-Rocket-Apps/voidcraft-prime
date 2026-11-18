package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.Test;

class NullstarTuningTest {
    @Test
    void weaponTuningsMatchOwnerLocks() {
        assertEquals(
                20_000, WeaponTuning.forKind(WeaponKind.NULLSTAR, ComponentGrade.LIGHT).shotEnergyCost());
        assertEquals(
                60_000,
                WeaponTuning.forKind(WeaponKind.NULLSTAR, ComponentGrade.STANDARD).shotEnergyCost());
        WeaponTuning cap = WeaponTuning.forKind(WeaponKind.NULLSTAR, ComponentGrade.CAPITAL);
        assertEquals(250_000, cap.shotEnergyCost());
        assertEquals(250_000, cap.capacitorCapacity());
        assertEquals(120, WeaponTuning.lightNullstar().cooldownTicks());
        assertEquals(200, WeaponTuning.nullstarDefaults().cooldownTicks());
        assertEquals(350, cap.cooldownTicks());
        assertTrue(cap.heatPerShot() < cap.warningHeat(), "one shot stays NOMINAL");
        assertEquals(WeaponKind.PHASER_ARRAY.ordinal() + 1, WeaponKind.NULLSTAR.ordinal());
        assertEquals(12_000, WeaponTuning.forKind(WeaponKind.SPINAL, ComponentGrade.CAPITAL).shotEnergyCost());
    }

    @Test
    void nullstarTuningTablesMatchSpec() {
        NullstarTuning l = NullstarTuning.of(ComponentGrade.LIGHT);
        NullstarTuning s = NullstarTuning.of(ComponentGrade.STANDARD);
        NullstarTuning c = NullstarTuning.of(ComponentGrade.CAPITAL);
        assertArrayEquals(new int[] {5, 9, 25}, new int[] {l.punchPulses(), s.punchPulses(), c.punchPulses()});
        assertArrayEquals(
                new int[] {24, 48, 96},
                new int[] {l.punchDepthCells(), s.punchDepthCells(), c.punchDepthCells()});
        assertArrayEquals(
                new int[] {48, 96, 160}, new int[] {l.safetyRadius(), s.safetyRadius(), c.safetyRadius()});
        assertArrayEquals(
                new int[] {512, 1024, 2048},
                new int[] {l.breaksPerTick(), s.breaksPerTick(), c.breaksPerTick()});
        assertEquals(4 * c.breaksPerTick(), c.popsPerTick());
        assertArrayEquals(
                new int[] {60, 100, 160},
                new int[] {l.maxWaveTicks(), s.maxWaveTicks(), c.maxWaveTicks()});
        assertArrayEquals(
                new int[] {3_000, 6_000, 10_000},
                new int[] {l.splashPulseEnergy(), s.splashPulseEnergy(), c.splashPulseEnergy()});
        assertArrayEquals(
                new int[] {l.maxWaveTicks(), s.maxWaveTicks(), c.maxWaveTicks()},
                new int[] {l.maxSplashPulses(), s.maxSplashPulses(), c.maxSplashPulses()},
                "a ship splash lasts no longer than the terrain shockwave of its grade");
        assertArrayEquals(new int[] {8, 12, 16}, c.splashRadii());
        assertArrayEquals(
                new int[] {40, 60, 80},
                new int[] {l.ringVisualTicks(), s.ringVisualTicks(), c.ringVisualTicks()});
        assertEquals(c.budget(), WeaponTuning.capitalNullstar().shotEnergyCost());
    }
}
