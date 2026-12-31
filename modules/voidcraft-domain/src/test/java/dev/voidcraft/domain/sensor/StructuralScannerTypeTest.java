package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 6.3, item 2: the structural scanner is one more sensor array type, found through the one sensor capability and
 * built in all five classes. Narrow, very short, slow and very hot, and DEEP at best: the instrument a crew fits to
 * take a capital ship apart system by system.
 */
class StructuralScannerTypeTest {

    @Test
    @DisplayName("its tuning row is the plan's: 400 m over 30 degrees, slow, very hot, DEEP at best")
    void itsRowIsThePlans() {
        SensorArrayTuning tuning = SensorTypes.tuningOf(SensorTypes.STRUCTURAL_SCANNER).orElseThrow();
        assertEquals(SensorTypes.STRUCTURAL_TUNING, tuning);
        assertEquals(400, tuning.baseRangeMetres());
        assertEquals(30, tuning.baseArcDegrees());
        assertEquals(ScanTier.DEEP, tuning.bestTier());
        assertTrue(tuning.baseRangeMetres() < SensorTypes.SURVEY_TUNING.baseRangeMetres() / 4, "very short");
        assertTrue(tuning.baseRevisitIntervalTicks() > SensorTypes.SURVEY_TUNING.baseRevisitIntervalTicks(), "slow");
        assertTrue(tuning.heatPerSweep() > SensorTypes.SURVEY_TUNING.heatPerSweep(), "very hot");
        assertTrue(tuning.powerDrawWatts() > SensorTypes.SURVEY_TUNING.powerDrawWatts(), "and hungry");
        assertEquals(1000, tuning.estimatePermille(), "its point is depth, not a tighter estimate");
    }

    @Test
    @DisplayName("it is registered with the sensor capability, in every class, and its mode is Science's")
    void itIsRegisteredInEveryClass() {
        ComponentTypeCatalog catalog = SensorTypes.catalog();
        var descriptor = catalog.find(SensorTypes.STRUCTURAL_SCANNER).orElseThrow();
        assertTrue(descriptor.capabilities().contains(SensorTypes.SENSOR_ARRAY));
        assertEquals(ComponentGrade.all(), descriptor.supportedGrades());
        assertFalse(SensorTypes.firesControl(SensorTypes.STRUCTURAL_SCANNER),
                "it serves Science's analysis, so Science's sensor.set_mode runs it");
    }

    @Test
    @DisplayName("a light scanner classifies at best, as every light array is one tier shallower")
    void aLightScannerClassifies() {
        assertEquals(ScanTier.BETTER, SensorTypes.STRUCTURAL_TUNING.inClass(ComponentGrade.LIGHT).bestTier());
        assertEquals(ScanTier.DEEP, SensorTypes.STRUCTURAL_TUNING.inClass(ComponentGrade.CAPITAL).bestTier());
    }

    @Test
    @DisplayName("every mode of every class is sustainable at its own cadence")
    void everyModeIsSustainable() {
        FireControlArrayTypeTest.assertSustainable(SensorTypes.STRUCTURAL_TUNING);
    }

    @Test
    @DisplayName("a placed structural scanner block authors the scanner, pointing where it faces, in ACTIVE")
    void thePlacedBlockAuthorsTheScanner() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        SensorDiscoveryRules.registerInto(catalog);
        FireControlArrayTypeTest.assertDiscovered(
                catalog, SensorTypes.STRUCTURAL_SCANNER_BLOCK, SensorTypes.STRUCTURAL_SCANNER);
    }
}
