package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.topology.InvalidationTopic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The block-to-array contract Issue #133 adds to incremental discovery. */
class SensorDiscoveryRulesTest {

    private static final BlockTypeId SEARCH_ARRAY_BLOCK = new BlockTypeId("voidcraft", "search_array");
    private static final BlockTypeId SURVEY_ARRAY_BLOCK = new BlockTypeId("voidcraft", "survey_array");
    private static final BlockCell CELL = new BlockCell(4, 5, 6);

    @Test
    @DisplayName("placed arrays preserve their boresight, receive active defaults, and refuse no-facing samples")
    void placedArraysAuthorTheConfiguredHardware() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        SensorDiscoveryRules.registerInto(catalog);

        assertArray(catalog, SEARCH_ARRAY_BLOCK, SensorTypes.SEARCH_ARRAY);
        assertArray(catalog, SURVEY_ARRAY_BLOCK, SensorTypes.SURVEY_ARRAY);
    }

    private static void assertArray(
            ComponentDiscoveryCatalog catalog, BlockTypeId block, dev.voidcraft.model.component.ComponentTypeId type) {
        ComponentDiscoveryCatalog.Entry entry = catalog.find(block).orElseThrow(
                () -> new AssertionError(block + " has no sensor discovery rule"));
        assertEquals(type, entry.componentType());
        assertTrue(entry.topics().contains(InvalidationTopic.SENSOR_TOPOLOGY),
                "the sensor sweep must learn its installed array set changed");
        assertTrue(entry.topics().contains(InvalidationTopic.POWER_TOPOLOGY),
                "the allocator must learn a continuously powered array was placed");

        assertFalse(entry.rule().discover(new BlockSample(CELL, block, true)).isPresent(),
                "a sensor with no facing has no boresight and must not scan in an invented direction");

        DiscoveredComponent discovered = entry.rule().discover(
                BlockSample.oriented(CELL, block, true, BlockFacing.NORTH)).orElseThrow();
        assertEquals(type, discovered.typeId());
        assertEquals(CELL, discovered.placement().cell());
        assertEquals(BlockFacingAxes.shipLocalAxis(BlockFacing.NORTH), discovered.placement().forward(),
                "the dish points where its placed block faces; sensor arcs are not omnidirectional");
        assertEquals(new ComponentHealth(100, 100), discovered.health());
        assertEquals(ComponentOperatingState.OPERATIONAL, discovered.operatingState());
        SensorExtension extension = (SensorExtension) discovered.extension().orElseThrow();
        assertEquals(type, extension.typeId());
        assertEquals(SensorMode.ACTIVE, extension.mode(),
                "a newly fitted array must begin in the explicit active default");
    }
}
