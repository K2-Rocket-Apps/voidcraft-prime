package dev.voidcraft.model.hullfield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link StealthMath}: load, stability, concealment and the compatibility table (ADR-0148 D5, D6). */
class StealthMathTest {

    private static final CloakTuning STANDARD = CloakTuning.STANDARD;

    @Test
    @DisplayName("load is thrust over the summed rating; a coasting ship puts none on the field")
    void load() {
        assertEquals(0, StealthMath.loadPermille(0.0, 6.0e6));
        assertEquals(500, StealthMath.loadPermille(3.0e6, 6.0e6));
        assertEquals(250, StealthMath.loadPermille(3.0e6, 12.0e6), "two devices halve the load");
        assertEquals(Integer.MAX_VALUE, StealthMath.loadPermille(1.0, 0.0), "no device, any thrust breaks it");
    }

    @Test
    @DisplayName("clean, strained, unstable, breaking — no universal speed limit, only load")
    void stability() {
        assertEquals(StealthMath.Stability.CLEAN, StealthMath.stabilityOf(0));
        assertEquals(StealthMath.Stability.CLEAN, StealthMath.stabilityOf(400));
        assertEquals(StealthMath.Stability.STRAINED, StealthMath.stabilityOf(800));
        assertEquals(StealthMath.Stability.UNSTABLE, StealthMath.stabilityOf(1100));
        assertEquals(StealthMath.Stability.BREAKING, StealthMath.stabilityOf(1300));
        assertEquals(1000, StealthMath.stabilityPermille(100));
        assertEquals(0, StealthMath.stabilityPermille(2000));
    }

    @Test
    @DisplayName("a cloak conceals more than camouflage, and both lose concealment as the engines work harder")
    void concealmentFallsWithLoad() {
        int cloakStill = StealthMath.concealmentPermille(StealthMode.CLOAK, true, STANDARD, 0, false, 0, 0);
        int cloakCruise = StealthMath.concealmentPermille(StealthMode.CLOAK, true, STANDARD, 800, false, 0, 0);
        int cloakHard = StealthMath.concealmentPermille(StealthMode.CLOAK, true, STANDARD, 1200, false, 0, 0);
        int camoStill = StealthMath.concealmentPermille(StealthMode.CAMOUFLAGE, true, STANDARD, 0, false, 0, 0);
        assertEquals(STANDARD.cloakConcealmentPermille(), cloakStill);
        assertTrue(cloakStill > cloakCruise && cloakCruise > cloakHard);
        assertTrue(camoStill < cloakStill);
        assertEquals(0, StealthMath.concealmentPermille(StealthMode.CLOAK, false, STANDARD, 0, false, 0, 0),
                "only an active field conceals");
    }

    @Test
    @DisplayName("firing from camouflage, a hit, and overheating all spoil concealment")
    void exposure() {
        int base = StealthMath.concealmentPermille(StealthMode.CAMOUFLAGE, true, STANDARD, 0, false, 0, 0);
        assertTrue(StealthMath.concealmentPermille(StealthMode.CAMOUFLAGE, true, STANDARD, 0, false, 10, 0) < base);
        assertTrue(StealthMath.concealmentPermille(StealthMode.CAMOUFLAGE, true, STANDARD, 0, false, 0, 5) < base);
        assertTrue(StealthMath.concealmentPermille(StealthMode.CAMOUFLAGE, true, STANDARD, 0, true, 0, 0) < base);
    }

    @Test
    @DisplayName("the spec's compatibility table: polarization 100 / 50 / 0 %, weapons allowed / allowed / refused")
    void compatibilityTable() {
        assertEquals(1.0, StealthMath.polarizationFactor(StealthMode.OFF, StealthPhase.OFF));
        assertEquals(0.5, StealthMath.polarizationFactor(StealthMode.CAMOUFLAGE, StealthPhase.ACTIVE));
        assertEquals(0.0, StealthMath.polarizationFactor(StealthMode.CLOAK, StealthPhase.ACTIVE));
        assertEquals(0.0, StealthMath.polarizationFactor(StealthMode.CLOAK, StealthPhase.ENGAGING));
        assertTrue(StealthMath.weaponsMayFire(StealthMode.OFF, StealthPhase.OFF));
        assertTrue(StealthMath.weaponsMayFire(StealthMode.CAMOUFLAGE, StealthPhase.ACTIVE));
        assertFalse(StealthMath.weaponsMayFire(StealthMode.CLOAK, StealthPhase.ACTIVE));
        assertFalse(StealthMath.weaponsMayFire(StealthMode.CLOAK, StealthPhase.ENGAGING));
        assertFalse(StealthMath.weaponsMayFire(StealthMode.OFF, StealthPhase.RECOVERY), "recovery after decloak");
        assertTrue(StealthMath.weaponsMayFire(StealthMode.CLOAK, StealthPhase.SHIELDS_DROPPING),
                "not yet cloaked while shields drop");
    }

    @Test
    @DisplayName("tractor resistance grows with class and charge, and never reaches the whole force")
    void tractorResistance() {
        double light = TractorResistanceMath.resistance(HullFieldTuning.LIGHT, 1.0, 4);
        double standard = TractorResistanceMath.resistance(HullFieldTuning.STANDARD, 1.0, 4);
        double capital = TractorResistanceMath.resistance(HullFieldTuning.CAPITAL, 1.0, 4);
        assertTrue(light < standard && standard < capital);
        assertTrue(capital < 1.0);
        assertEquals(0.0, TractorResistanceMath.resistance(HullFieldTuning.CAPITAL, 0.0, 4),
                "an empty hull resists nothing");
        assertTrue(TractorResistanceMath.resistance(HullFieldTuning.STANDARD, 0.5, 4) < standard);
        assertEquals(2.0, TractorResistanceMath.drain(1.0e6), 1e-9);
        assertEquals(1, TractorResistanceMath.heat(5.0e5));
    }

    @Test
    @DisplayName("heat climbs with draw, trips at its trip, and stays off until under its warning")
    void heatLadder() {
        HullFieldHeat ladder = new HullFieldHeat(20, 5, 400, 700, 1000);
        assertEquals(15, HullFieldHeatMath.step(0, 1.0, 0, ladder));
        assertEquals(0, HullFieldHeatMath.step(3, 0.0, 0, ladder));
        assertTrue(HullFieldHeatMath.tripped(700, false, ladder));
        assertTrue(HullFieldHeatMath.tripped(500, true, ladder), "still tripped above warning");
        assertFalse(HullFieldHeatMath.tripped(399, true, ladder), "cooled under warning");
        assertFalse(HullFieldHeatMath.tripped(600, false, ladder));
    }
}
