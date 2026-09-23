package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Pins Issue #128's physical atmosphere authoring contract at the domain boundary. */
class AtmosphereDiscoveryRulesTest {

    private static final BlockCell CELL = new BlockCell(7, 3, -2);

    @Test
    @DisplayName("doors and life support register with their exact defaults and topology topic")
    void blocksAuthorExpectedDefaultsAndInvalidation() {
        ComponentDiscoveryCatalog catalog = catalog();

        assertEquals(AtmosphereTypes.DOOR, entry(catalog, AtmosphereTypes.PRESSURE_DOOR).componentType());
        assertEquals(AtmosphereTypes.DOOR, entry(catalog, AtmosphereTypes.BLAST_DOOR).componentType());
        assertEquals(
                AtmosphereTypes.LIFE_SUPPORT,
                entry(catalog, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK).componentType());
        for (BlockTypeId block : new BlockTypeId[] {
            AtmosphereTypes.PRESSURE_DOOR,
            AtmosphereTypes.BLAST_DOOR,
            AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK
        }) {
            assertEquals(
                    java.util.Set.of(InvalidationTopic.ATMOSPHERE_TOPOLOGY),
                    entry(catalog, block).topics(),
                    block + " must invalidate only the typed atmosphere topology consumer");
        }
    }

    @Test
    @DisplayName("a placed door is one closed, operational, one-cell aperture")
    void doorDefaultsAreClosedAndOperational() {
        ComponentDiscoveryCatalog catalog = catalog();

        for (BlockTypeId block : new BlockTypeId[] {
            AtmosphereTypes.PRESSURE_DOOR, AtmosphereTypes.BLAST_DOOR
        }) {
            DiscoveredComponent authored = discover(catalog, block);
            assertEquals(AtmosphereTypes.DOOR, authored.typeId());
            assertEquals(CELL, authored.placement().cell());
            assertEquals(new ModelVector(0, 1, 0), authored.placement().forward());
            assertEquals(AtmosphereDiscoveryRules.DEFAULT_HEALTH, authored.health());
            assertEquals(ComponentOperatingState.OPERATIONAL, authored.operatingState());
            assertEquals(DoorExtension.CLOSED, authored.extension().orElseThrow());
        }
    }

    @Test
    @DisplayName("life support defaults enabled and does not masquerade as a door")
    void lifeSupportDefaultsEnabled() {
        DiscoveredComponent authored = discover(catalog(), AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);

        assertEquals(AtmosphereTypes.LIFE_SUPPORT, authored.typeId());
        assertEquals(LifeSupportExtension.ENABLED, authored.extension().orElseThrow());
        assertEquals(ComponentOperatingState.OPERATIONAL, authored.operatingState());
        assertFalse(AtmosphereTypes.isAtmosphereType(authored.typeId()));
        assertTrue(entry(catalog(), AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK)
                .topics().contains(InvalidationTopic.ATMOSPHERE_TOPOLOGY));
    }

    @Test
    @DisplayName("an airlock controller is discovered parked, not cycling")
    void airlockControllerDefaultsParked() {
        DiscoveredComponent authored =
                discover(catalog(), AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK);

        assertEquals(AtmosphereTypes.AIRLOCK_CONTROLLER, authored.typeId());
        assertEquals(AirlockExtension.PARKED, authored.extension().orElseThrow());
        assertEquals(ComponentOperatingState.OPERATIONAL, authored.operatingState());
        assertFalse(AtmosphereTypes.isAtmosphereType(authored.typeId()),
                "a cycle's phase is not door-shaped work for the topology listener");
        assertTrue(entry(catalog(), AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK)
                        .topics().contains(InvalidationTopic.ATMOSPHERE_TOPOLOGY),
                "the block is solid, so placing one changes the lock's own volume");
    }

    private static ComponentDiscoveryCatalog catalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        AtmosphereDiscoveryRules.registerInto(catalog);
        return catalog;
    }

    private static ComponentDiscoveryCatalog.Entry entry(
            ComponentDiscoveryCatalog catalog, BlockTypeId block) {
        return catalog.find(block).orElseThrow(
                () -> new AssertionError(block + " has no atmosphere discovery rule"));
    }

    private static DiscoveredComponent discover(
            ComponentDiscoveryCatalog catalog, BlockTypeId block) {
        return entry(catalog, block).rule()
                .discover(new BlockSample(CELL, block, true))
                .orElseThrow(() -> new AssertionError(block + " authored no component"));
    }
}
