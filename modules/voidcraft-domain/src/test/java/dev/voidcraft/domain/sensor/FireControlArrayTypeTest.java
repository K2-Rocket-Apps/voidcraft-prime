package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 6.3, item 1: the fire-control array is one more sensor array type, found through the one sensor capability and
 * built in all five classes, whose whole behaviour is its tuning row.
 */
class FireControlArrayTypeTest {

    @Test
    @DisplayName("its tuning row is the plan's: 800 m over 20 degrees, a fast revisit, BETTER at best, cool")
    void itsRowIsThePlans() {
        SensorArrayTuning tuning = SensorTypes.tuningOf(SensorTypes.FIRE_CONTROL_ARRAY).orElseThrow();
        assertEquals(SensorTypes.FIRE_CONTROL_TUNING, tuning);
        assertEquals(800, tuning.baseRangeMetres());
        assertEquals(20, tuning.baseArcDegrees());
        assertEquals(ScanTier.BETTER, tuning.bestTier(), "it sees nothing the search array does not");
        assertTrue(tuning.baseRevisitIntervalTicks() < SensorTypes.SEARCH_TUNING.baseRevisitIntervalTicks(),
                "it revisits faster than the search array");
        assertTrue(tuning.heatPerSweep() < SensorTypes.SEARCH_TUNING.heatPerSweep(), "and runs cooler");
        assertTrue(tuning.estimatePermille() < 1000, "its point is a tighter estimate");
        assertEquals(1000, SensorTypes.SEARCH_TUNING.estimatePermille());
        assertEquals(1000, SensorTypes.SURVEY_TUNING.estimatePermille());
    }

    @Test
    @DisplayName("it is registered with the sensor capability, in every class")
    void itIsRegisteredInEveryClass() {
        ComponentTypeCatalog catalog = SensorTypes.catalog();
        var descriptor = catalog.find(SensorTypes.FIRE_CONTROL_ARRAY).orElseThrow();
        assertTrue(descriptor.capabilities().contains(SensorTypes.SENSOR_ARRAY));
        assertEquals(ComponentGrade.all(), descriptor.supportedGrades());
    }

    @Test
    @DisplayName("a light array is one tier shallower, as every light array is: a bare detection")
    void aLightArrayDetectsOnly() {
        assertEquals(ScanTier.BASIC, SensorTypes.FIRE_CONTROL_TUNING.inClass(ComponentGrade.LIGHT).bestTier());
        assertEquals(ScanTier.BETTER,
                SensorTypes.FIRE_CONTROL_TUNING.inClass(ComponentGrade.STRATEGIC).bestTier());
    }

    @Test
    @DisplayName("every mode of every class is sustainable at its own cadence")
    void everyModeIsSustainable() {
        assertSustainable(SensorTypes.FIRE_CONTROL_TUNING);
    }

    @Test
    @DisplayName("a placed fire-control block authors the array, pointing where it faces, in ACTIVE")
    void thePlacedBlockAuthorsTheArray() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        SensorDiscoveryRules.registerInto(catalog);
        assertDiscovered(catalog, SensorTypes.FIRE_CONTROL_ARRAY_BLOCK, SensorTypes.FIRE_CONTROL_ARRAY);
    }

    static void assertSustainable(SensorArrayTuning hardware) {
        for (ComponentGrade grade : ComponentGrade.values()) {
            SensorArrayTuning tuning = hardware.inClass(grade);
            for (SensorMode mode : SensorMode.values()) {
                int heat = (int) ((long) tuning.heatPerSweep() * mode.heatPermille() / 1000L);
                int revisit = Math.max(1,
                        (int) ((long) tuning.baseRevisitIntervalTicks() * mode.revisitPermille() / 1000L));
                int shed = tuning.coolingPerTick() * (revisit - 1);
                assertTrue(shed >= heat, grade + " " + mode + " makes " + heat + " heat per sweep and sheds only "
                        + shed + " between sweeps, so it diverges");
            }
        }
    }

    static void assertDiscovered(
            ComponentDiscoveryCatalog catalog, dev.voidcraft.model.block.BlockTypeId block, ComponentTypeId type) {
        ComponentDiscoveryCatalog.Entry entry = catalog.find(block).orElseThrow(
                () -> new AssertionError(block + " has no sensor discovery rule"));
        assertEquals(type, entry.componentType());
        assertTrue(entry.topics().containsAll(
                List.of(InvalidationTopic.SENSOR_TOPOLOGY, InvalidationTopic.POWER_TOPOLOGY)));
        BlockCell cell = new BlockCell(1, 2, 3);
        DiscoveredComponent discovered = entry.rule().discover(
                BlockSample.oriented(cell, block, true, BlockFacing.EAST)).orElseThrow();
        assertEquals(type, discovered.typeId());
        assertEquals(BlockFacingAxes.shipLocalAxis(BlockFacing.EAST), discovered.placement().forward());
        SensorExtension extension = (SensorExtension) discovered.extension().orElseThrow();
        assertEquals(type, extension.typeId());
        assertEquals(SensorMode.ACTIVE, extension.mode());
    }
}
