package dev.voidcraft.model.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link TractorPowerHeatMath}: the draw, the served share, and the heat ladder (ADR-0072 D5). */
class TractorPowerHeatMathTest {

    private static final TractorTuning STANDARD = TractorTuning.STANDARD;
    private static final TractorBehaviour BEHAVIOUR = TractorBehaviour.DEFAULT;

    @Test
    @DisplayName("the standard emitter draws 40 to 240 W: base plus strength scaled by reach")
    void demandSpansFortyToTwoHundredForty() {
        assertEquals(140, TractorPowerHeatMath.demandWatts(STANDARD, 1000, 0.0));
        assertEquals(240, TractorPowerHeatMath.demandWatts(STANDARD, 1000, 96.0));
        assertEquals(240, TractorPowerHeatMath.demandWatts(STANDARD, 1000, 500.0), "reach is clamped at range");
        assertEquals(190, TractorPowerHeatMath.demandWatts(STANDARD, 1000, 48.0));
        // 40 + 200 × 0.1 × 0.5 = 50.
        assertEquals(50, TractorPowerHeatMath.demandWatts(STANDARD, 100, 0.0));
        assertEquals(40, TractorPowerHeatMath.demandWatts(STANDARD, 0, 0.0));
    }

    @Test
    @DisplayName("a class's power multiplier scales the whole draw, as the capital class's ×6 will")
    void powerMultiplierScalesTheDraw() {
        TractorTuning heavy = new TractorTuning("heavy", 12_000_000.0, 160.0, 6_000, BEHAVIOUR);
        assertEquals(6 * 240, TractorPowerHeatMath.demandWatts(heavy, 1000, 160.0));
    }

    @Test
    @DisplayName("the served share is served over demanded, clamped, and zero for no demand")
    void servedFraction() {
        assertEquals(0.5, TractorPowerHeatMath.servedFraction(70, 140), 1e-12);
        assertEquals(1.0, TractorPowerHeatMath.servedFraction(500, 140), 0.0);
        assertEquals(0.0, TractorPowerHeatMath.servedFraction(0, 140), 0.0);
        assertEquals(0.0, TractorPowerHeatMath.servedFraction(50, 0), 0.0);
        assertTrue(TractorPowerHeatMath.underPowered(0.24, BEHAVIOUR));
        assertFalse(TractorPowerHeatMath.underPowered(0.25, BEHAVIOUR));
    }

    @Test
    @DisplayName("heat rises with delivered force, cools passively, and is clamped to [0, ceiling]")
    void heatStep() {
        assertEquals(7.0, TractorPowerHeatMath.heatStep(0.0, 1.0, BEHAVIOUR), 1e-12);
        assertEquals(2.0, TractorPowerHeatMath.heatStep(0.0, 0.5, BEHAVIOUR), 1e-12);
        assertEquals(0.0, TractorPowerHeatMath.heatStep(1.0, 0.0, BEHAVIOUR), 0.0);
        assertEquals(1000.0, TractorPowerHeatMath.heatStep(999.0, 1.0, BEHAVIOUR), 0.0);
    }

    @Test
    @DisplayName("held at full force from cold, an emitter warns, then takes damage, then trips")
    void fullForceLadder() {
        double heat = 0.0;
        boolean tripped = false;
        int warnedAt = -1;
        int damagedAt = -1;
        int trippedAt = -1;
        int damagingTicks = 0;
        for (int tick = 1; tick <= 400 && !tripped; tick++) {
            heat = TractorPowerHeatMath.heatStep(heat, 1.0, BEHAVIOUR);
            tripped = TractorPowerHeatMath.tripped(heat, tripped, BEHAVIOUR);
            if (warnedAt < 0 && heat >= BEHAVIOUR.heatWarning()) {
                warnedAt = tick;
            }
            if (TractorPowerHeatMath.damaging(heat, BEHAVIOUR)) {
                damagingTicks++;
                if (damagedAt < 0) {
                    damagedAt = tick;
                }
            }
            if (tripped) {
                trippedAt = tick;
            }
        }
        assertTrue(0 < warnedAt && warnedAt < damagedAt && damagedAt < trippedAt,
                warnedAt + " < " + damagedAt + " < " + trippedAt);
        // +7 a tick: 600 at tick 86, 800 at tick 115, 900 at tick 129 — six and a half seconds.
        assertEquals(86, warnedAt);
        assertEquals(115, damagedAt);
        assertEquals(129, trippedAt);
        assertEquals(15, damagingTicks, "a full-force hold to trip costs this many health points");
    }

    @Test
    @DisplayName("a tripped emitter stays tripped until it has cooled to the lockout's 300 (tractor v2)")
    void tripHysteresis() {
        assertTrue(TractorPowerHeatMath.tripped(900.0, false, BEHAVIOUR));
        assertFalse(TractorPowerHeatMath.tripped(899.0, false, BEHAVIOUR));
        assertTrue(TractorPowerHeatMath.tripped(700.0, true, BEHAVIOUR));
        assertTrue(TractorPowerHeatMath.tripped(599.0, true, BEHAVIOUR), "below the warning it is still locked");
        assertTrue(TractorPowerHeatMath.tripped(301.0, true, BEHAVIOUR));
        assertFalse(TractorPowerHeatMath.tripped(TractorTuning.TRIP_RESET_HEAT, true, BEHAVIOUR));
    }

    @Test
    @DisplayName("the alarm reads damaging, then tripped, then warning, then nominal")
    void alarmLadder() {
        assertEquals(ThermalAlarmLevel.NOMINAL, TractorPowerHeatMath.alarmOf(100.0, false, BEHAVIOUR));
        assertEquals(ThermalAlarmLevel.WARNING, TractorPowerHeatMath.alarmOf(650.0, false, BEHAVIOUR));
        assertEquals(ThermalAlarmLevel.CRITICAL, TractorPowerHeatMath.alarmOf(650.0, true, BEHAVIOUR));
        assertEquals(ThermalAlarmLevel.DAMAGING, TractorPowerHeatMath.alarmOf(850.0, false, BEHAVIOUR));
    }

    @Test
    @DisplayName("persisted heat is rounded down to a whole quantum")
    void quantisedHeat() {
        assertEquals(0, TractorPowerHeatMath.quantised(9.99, BEHAVIOUR));
        assertEquals(10, TractorPowerHeatMath.quantised(10.0, BEHAVIOUR));
        assertEquals(870, TractorPowerHeatMath.quantised(879.5, BEHAVIOUR));
    }

    @Test
    @DisplayName("reeling moves the commanded length 2 m/s × strength, per Voidcraft tick")
    void reelRate() {
        assertEquals(0.1, BEHAVIOUR.reelMetresPerTick(1000), 1e-12);
        assertEquals(0.05, BEHAVIOUR.reelMetresPerTick(500), 1e-12);
    }
}
