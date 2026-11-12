package dev.voidcraft.model.hullfield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The three classes really are ordered the way Issue #548's table says they are (ADR-0148). */
class HullFieldTuningTest {

    private static final HullFieldTuning L = HullFieldTuning.LIGHT;
    private static final HullFieldTuning S = HullFieldTuning.STANDARD;
    private static final HullFieldTuning C = HullFieldTuning.CAPITAL;

    @Test
    @DisplayName("every relative row of the spec's table is strictly ordered light < standard < capital")
    void emitterClassesAreOrdered() {
        assertTrue(L.coverageRadiusBlocks() < S.coverageRadiusBlocks()
                && S.coverageRadiusBlocks() < C.coverageRadiusBlocks(), "coverage");
        assertTrue(L.capacityEnergy() < S.capacityEnergy() && S.capacityEnergy() < C.capacityEnergy(), "capacity");
        assertTrue(L.regenPerTick() < S.regenPerTick() && S.regenPerTick() < C.regenPerTick(), "regeneration");
        assertTrue(L.breachCellsPerCluster() < S.breachCellsPerCluster()
                && S.breachCellsPerCluster() < C.breachCellsPerCluster(), "breach containment");
        assertTrue(L.tractorResistanceMaxPermille() < S.tractorResistanceMaxPermille()
                && S.tractorResistanceMaxPermille() < C.tractorResistanceMaxPermille(), "tractor resistance");
        assertTrue(L.regenWatts() < S.regenWatts() && S.regenWatts() < C.regenWatts(), "power");
        assertTrue(L.holdWatts() < S.holdWatts() && S.holdWatts() < C.holdWatts(), "power to hold");
    }

    @Test
    @DisplayName("forGrade returns each class's own row")
    void forGradeMapsEveryClass() {
        assertEquals(L, HullFieldTuning.forGrade(ComponentGrade.LIGHT));
        assertEquals(S, HullFieldTuning.forGrade(ComponentGrade.STANDARD));
        assertEquals(C, HullFieldTuning.forGrade(ComponentGrade.CAPITAL));
        assertEquals(CloakTuning.LIGHT, CloakTuning.forGrade(ComponentGrade.LIGHT));
        assertEquals(CloakTuning.CAPITAL, CloakTuning.forGrade(ComponentGrade.CAPITAL));
    }

    @Test
    @DisplayName("no class may take a tractor's whole force off")
    void tractorResistanceIsNeverTotal() {
        assertThrows(IllegalArgumentException.class, () -> new HullFieldTuning(
                ComponentGrade.STANDARD, 32, 1_800, 6, 6, 40, 40, 10, 64, 24, 900, 16, 160, 8, 1000,
                new HullFieldHeat(20, 5, 400, 700, 1000)));
    }

    @Test
    @DisplayName("cloaking devices: rating and draw grow with class, cloak conceals more than camouflage")
    void deviceClassesAreOrdered() {
        assertTrue(CloakTuning.LIGHT.stableThrustNewtons() < CloakTuning.STANDARD.stableThrustNewtons()
                && CloakTuning.STANDARD.stableThrustNewtons() < CloakTuning.CAPITAL.stableThrustNewtons());
        assertTrue(CloakTuning.LIGHT.cloakWatts() < CloakTuning.STANDARD.cloakWatts()
                && CloakTuning.STANDARD.cloakWatts() < CloakTuning.CAPITAL.cloakWatts());
        for (CloakTuning tuning : new CloakTuning[] {CloakTuning.LIGHT, CloakTuning.STANDARD, CloakTuning.CAPITAL}) {
            assertTrue(tuning.concealmentPermille(StealthMode.CAMOUFLAGE)
                    < tuning.concealmentPermille(StealthMode.CLOAK));
            assertEquals(0, tuning.concealmentPermille(StealthMode.OFF));
            assertEquals(0, tuning.drawWatts(StealthMode.OFF));
        }
    }

    @Test
    @DisplayName("heat ladders refuse a trip below their warning")
    void heatLadderIsOrdered() {
        assertThrows(IllegalArgumentException.class, () -> new HullFieldHeat(10, 5, 700, 400, 1000));
    }
}
