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
        // ADR-0174 D6, the owner's rebalance: capital is reduced to 100,000, supercapital sits between, and
        // strategic inherits the 250,000 round (and its 350-tick cycle) capital fired before.
        WeaponTuning cap = WeaponTuning.forKind(WeaponKind.NULLSTAR, ComponentGrade.CAPITAL);
        assertEquals(100_000, cap.shotEnergyCost());
        assertEquals(100_000, cap.capacitorCapacity());
        WeaponTuning superCap = WeaponTuning.forKind(WeaponKind.NULLSTAR, ComponentGrade.SUPERCAPITAL);
        assertEquals(175_000, superCap.shotEnergyCost());
        assertEquals(175_000, superCap.capacitorCapacity());
        WeaponTuning strategic = WeaponTuning.forKind(WeaponKind.NULLSTAR, ComponentGrade.STRATEGIC);
        assertEquals(250_000, strategic.shotEnergyCost());
        assertEquals(250_000, strategic.capacitorCapacity());
        assertEquals(120, WeaponTuning.lightNullstar().cooldownTicks());
        assertEquals(200, WeaponTuning.nullstarDefaults().cooldownTicks());
        assertEquals(280, cap.cooldownTicks());
        assertEquals(320, superCap.cooldownTicks());
        assertEquals(350, strategic.cooldownTicks());
        for (WeaponTuning tuning : java.util.List.of(cap, superCap, strategic)) {
            assertTrue(tuning.heatPerShot() < tuning.warningHeat(), "one shot stays NOMINAL");
            assertTrue(tuning.passiveCoolingPerTick() * tuning.cooldownTicks() >= tuning.heatPerShot(),
                    "a cycle sheds a shot's heat");
        }
        assertTrue(cap.maxRangeCells() < superCap.maxRangeCells()
                && superCap.maxRangeCells() < strategic.maxRangeCells(), "reach grows with the class");
        assertEquals(WeaponKind.PHASER_ARRAY.ordinal() + 1, WeaponKind.NULLSTAR.ordinal());
        assertEquals(12_000, WeaponTuning.forKind(WeaponKind.SPINAL, ComponentGrade.CAPITAL).shotEnergyCost());
    }

    @Test
    void nullstarTuningTablesMatchSpec() {
        NullstarTuning l = NullstarTuning.of(ComponentGrade.LIGHT);
        NullstarTuning s = NullstarTuning.of(ComponentGrade.STANDARD);
        NullstarTuning c = NullstarTuning.of(ComponentGrade.CAPITAL);
        NullstarTuning sc = NullstarTuning.of(ComponentGrade.SUPERCAPITAL);
        NullstarTuning st = NullstarTuning.of(ComponentGrade.STRATEGIC);
        assertArrayEquals(new int[] {20_000, 60_000, 100_000, 175_000, 250_000},
                new int[] {l.budget(), s.budget(), c.budget(), sc.budget(), st.budget()}, "ADR-0174 D6");
        assertArrayEquals(new int[] {5, 9, 25, 25, 25},
                new int[] {l.punchPulses(), s.punchPulses(), c.punchPulses(), sc.punchPulses(), st.punchPulses()});
        assertArrayEquals(
                new int[] {24, 48, 72, 84, 96},
                new int[] {l.punchDepthCells(), s.punchDepthCells(), c.punchDepthCells(), sc.punchDepthCells(),
                        st.punchDepthCells()});
        assertArrayEquals(
                new int[] {48, 96, 160, 160, 160},
                new int[] {l.safetyRadius(), s.safetyRadius(), c.safetyRadius(), sc.safetyRadius(),
                        st.safetyRadius()});
        assertArrayEquals(
                new int[] {512, 1024, 2048, 2048, 2048},
                new int[] {l.breaksPerTick(), s.breaksPerTick(), c.breaksPerTick(), sc.breaksPerTick(),
                        st.breaksPerTick()});
        for (NullstarTuning tuning : java.util.List.of(c, sc, st)) {
            assertEquals(4 * tuning.breaksPerTick(), tuning.popsPerTick());
            assertTrue(tuning.breaksPerTick() <= NullstarTuning.GLOBAL_BREAKS_PER_TICK,
                    "one wave never exceeds the server's break budget");
            assertArrayEquals(new int[] {8, 12, 16}, tuning.splashRadii(), "inside the damage radius ceiling");
        }
        assertArrayEquals(
                new int[] {60, 100, 130, 150, 160},
                new int[] {l.maxWaveTicks(), s.maxWaveTicks(), c.maxWaveTicks(), sc.maxWaveTicks(),
                        st.maxWaveTicks()});
        assertArrayEquals(
                new int[] {3_000, 6_000, 7_000, 9_000, 10_000},
                new int[] {l.splashPulseEnergy(), s.splashPulseEnergy(), c.splashPulseEnergy(),
                        sc.splashPulseEnergy(), st.splashPulseEnergy()});
        assertArrayEquals(
                new int[] {l.maxWaveTicks(), s.maxWaveTicks(), c.maxWaveTicks(), sc.maxWaveTicks(), st.maxWaveTicks()},
                new int[] {l.maxSplashPulses(), s.maxSplashPulses(), c.maxSplashPulses(), sc.maxSplashPulses(),
                        st.maxSplashPulses()},
                "a ship splash lasts no longer than the terrain shockwave of its grade");
        assertArrayEquals(
                new int[] {40, 60, 70, 75, 80},
                new int[] {l.ringVisualTicks(), s.ringVisualTicks(), c.ringVisualTicks(), sc.ringVisualTicks(),
                        st.ringVisualTicks()});
        // The strategic round is the pre-ADR-0174 capital round, whole: 250,000 EU, 25 pulses at half-width 2 to a
        // 96-cell depth, 10,000 a splash pulse and the 2,048-break wave, each checked in the rows above.
        assertEquals(2, st.corridorHalfWidth());
        assertEquals(8_192, st.popsPerTick());
        assertEquals(c.budget(), WeaponTuning.capitalNullstar().shotEnergyCost());
        assertEquals(sc.budget(), WeaponTuning.supercapitalNullstar().shotEnergyCost());
        assertEquals(st.budget(), WeaponTuning.strategicNullstar().shotEnergyCost());
    }
}
