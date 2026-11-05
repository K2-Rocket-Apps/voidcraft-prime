package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.transporter.TransporterPowerHeatMath.DemandState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Energy, demand and heat of {@link TransporterPowerHeatMath} and the tuning of {@link TransporterTuning}. */
class TransporterPowerHeatMathTest {

    @Test
    @DisplayName("the plan's Endeavour example: 6,562.5 W·t, rounded up to 6,563, is 22 ticks of pre-charge at 300 W")
    void endeavourExample() {
        long energy = TransporterPowerHeatMath.operationEnergy(TransporterTuning.LIGHT, 1, 200, 0);
        assertEquals(6_563, energy, "3,000 + 2,000 + 2,000 × 200/256 = 6,562.5, rounded up");
        assertEquals(22, TransporterPowerHeatMath.preChargeTicks(TransporterTuning.LIGHT, energy));
    }

    @Test
    @DisplayName("range energy stops growing at the nominal range, and interference adds a quarter a step")
    void rangeAndInterference() {
        long full = TransporterPowerHeatMath.operationEnergy(TransporterTuning.STANDARD, 2, 1_024, 0);
        assertEquals(full, TransporterPowerHeatMath.operationEnergy(TransporterTuning.STANDARD, 2, 5_000, 0));
        assertEquals(16_000, full);
        assertEquals(24_000, TransporterPowerHeatMath.operationEnergy(TransporterTuning.STANDARD, 2, 1_024, 2));
        assertThrows(IllegalArgumentException.class,
                () -> TransporterPowerHeatMath.operationEnergy(TransporterTuning.STANDARD, 0, 10, 0));
        assertThrows(IllegalArgumentException.class,
                () -> TransporterPowerHeatMath.operationEnergy(TransporterTuning.STANDARD, 1, -1, 0));
    }

    @Test
    @DisplayName("demand per state: idle during the sequence, the charging draw only while pre-charging")
    void demandByState() {
        TransporterTuning capital = TransporterTuning.CAPITAL;
        assertEquals(0, TransporterPowerHeatMath.demandWatts(capital, DemandState.OFFLINE));
        assertEquals(80, TransporterPowerHeatMath.demandWatts(capital, DemandState.IDLE));
        assertEquals(250, TransporterPowerHeatMath.demandWatts(capital, DemandState.TARGETING));
        assertEquals(1_500, TransporterPowerHeatMath.demandWatts(capital, DemandState.PRE_CHARGING));
        assertEquals(80, TransporterPowerHeatMath.demandWatts(capital, DemandState.SEQUENCE));
    }

    @Test
    @DisplayName("heat follows consumed energy; warning at 60%, trip at 85% latched until under the warning")
    void heat() {
        TransporterTuning light = TransporterTuning.LIGHT;
        assertEquals(66, TransporterPowerHeatMath.heatFor(light, 6_562));
        assertFalse(TransporterPowerHeatMath.warning(light, 599));
        assertTrue(TransporterPowerHeatMath.warning(light, 600));
        assertFalse(TransporterPowerHeatMath.tripped(light, 849, false));
        assertTrue(TransporterPowerHeatMath.tripped(light, 850, false));
        assertTrue(TransporterPowerHeatMath.tripped(light, 700, true), "cooling from a trip stays tripped");
        assertTrue(TransporterPowerHeatMath.tripped(light, 600, true));
        assertFalse(TransporterPowerHeatMath.tripped(light, 599, true), "released under the warning");
        assertFalse(TransporterPowerHeatMath.tripped(light, 700, false), "never tripped: not tripped by cooling");
        assertFalse(TransporterPowerHeatMath.damaging(light, 1_000));
        assertTrue(TransporterPowerHeatMath.damaging(light, 1_001));
        assertEquals(0, TransporterPowerHeatMath.cool(light, 1));
        assertEquals(98, TransporterPowerHeatMath.cool(light, 100));
        assertEquals(ThermalAlarmLevel.NOMINAL, TransporterPowerHeatMath.alarmOf(light, 100, false));
        assertEquals(ThermalAlarmLevel.WARNING, TransporterPowerHeatMath.alarmOf(light, 650, false));
        assertEquals(ThermalAlarmLevel.CRITICAL, TransporterPowerHeatMath.alarmOf(light, 700, true));
        assertEquals(ThermalAlarmLevel.DAMAGING, TransporterPowerHeatMath.alarmOf(light, 1_001, true));
    }

    @Test
    @DisplayName("the per-grade tuning table is exactly the plan's (sections 5.2 and 13), heat values per ADR-0152")
    void goldenTuningTable() {
        int[][] expected = {
            // pads, range, binding, idle, targeting, charging, base, passenger, rangeE, heat/kWt, cool, cap, cooldown
            {1, 256, 8, 20, 60, 300, 3_000, 2_000, 2_000, 10, 2, 1_000, 240},
            {2, 1_024, 12, 40, 120, 600, 6_000, 3_000, 4_000, 8, 3, 1_600, 200},
            {4, 4_096, 16, 80, 250, 1_500, 12_000, 4_000, 8_000, 6, 6, 3_000, 160},
        };
        TransporterTuning[] grades = {TransporterTuning.LIGHT, TransporterTuning.STANDARD, TransporterTuning.CAPITAL};
        for (int i = 0; i < grades.length; i++) {
            TransporterTuning t = grades[i];
            int[] actual = {t.pads(), (int) t.rangeMetres(), t.bindingRadius(), t.idleWatts(), t.targetingWatts(),
                t.chargingWatts(), t.baseEnergy(), t.passengerEnergy(), t.rangeEnergy(), t.heatPerKiloWattTick(),
                t.coolingPerTick(), t.heatCapacity(), t.cooldownTicks()};
            assertArrayEquals(expected[i], actual, t.grade().name());
        }
        assertEquals(12 * 20, TransporterTuning.LIGHT.cooldownTicks(), "12 s");
        assertEquals(8 * 20, TransporterTuning.CAPITAL.cooldownTicks(), "8 s");
    }

    @Test
    @DisplayName("every grade has its own tuning and the classes scale up")
    void tuningByGrade() {
        assertSame(TransporterTuning.LIGHT, TransporterTuning.of(ComponentGrade.LIGHT));
        assertSame(TransporterTuning.STANDARD, TransporterTuning.of(ComponentGrade.STANDARD));
        assertSame(TransporterTuning.CAPITAL, TransporterTuning.of(ComponentGrade.CAPITAL));
        assertEquals(1, TransporterTuning.LIGHT.pads());
        assertEquals(2, TransporterTuning.STANDARD.pads());
        assertEquals(4, TransporterTuning.CAPITAL.pads());
        assertTrue(TransporterTuning.LIGHT.rangeMetres() < TransporterTuning.STANDARD.rangeMetres());
        assertTrue(TransporterTuning.STANDARD.rangeMetres() < TransporterTuning.CAPITAL.rangeMetres());
    }

    @Test
    @DisplayName("the largest standard operation still pre-charges within a few seconds at full draw")
    void preChargeBound() {
        long worst = TransporterPowerHeatMath.operationEnergy(TransporterTuning.STANDARD, 2, 1_024, 1);
        assertTrue(TransporterPowerHeatMath.preChargeTicks(TransporterTuning.STANDARD, worst) <= 40);
    }
}
