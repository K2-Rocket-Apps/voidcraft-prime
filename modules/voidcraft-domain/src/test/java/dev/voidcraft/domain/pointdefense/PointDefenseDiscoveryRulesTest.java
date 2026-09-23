package dev.voidcraft.domain.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What a placed point-defense mount block becomes. Mirrors {@code ThrusterDiscoveryRulesTest}. */
class PointDefenseDiscoveryRulesTest {

    private static final BlockCell CELL = new BlockCell(-4, 0, 9);

    @Test
    @DisplayName("the mount block registers, naming power topology and the component index")
    void registersWithTheTopicsItsConsumersRead() {
        ComponentDiscoveryCatalog catalog = catalog();
        ComponentDiscoveryCatalog.Entry entry = entry(catalog);
        assertEquals(PointDefenseTypes.MOUNT, entry.componentType());
        assertTrue(entry.topics().contains(InvalidationTopic.POWER_TOPOLOGY));
        assertTrue(entry.topics().contains(InvalidationTopic.COMPONENT_INDEX));
    }

    @Test
    @DisplayName("the mount's forward axis is the face it was placed on, not the opposite")
    void forwardAxisAcrossAllSixFacings() {
        ComponentDiscoveryCatalog catalog = catalog();
        for (BlockFacing facing : BlockFacing.values()) {
            DiscoveredComponent authored = discover(catalog, facing);
            ModelVector expected = new ModelVector(facing.stepX(), facing.stepY(), facing.stepZ());
            assertEquals(expected, authored.placement().forward());
            assertEquals(CELL, authored.placement().cell());
        }
    }

    @Test
    @DisplayName("a mount is authored cold, off cooldown, in AUTO mode")
    void extensionIsTheOneAPlayerGets() {
        DiscoveredComponent authored = discover(catalog(), BlockFacing.UP);
        PointDefenseExtension extension = (PointDefenseExtension) authored.extension().orElseThrow();

        assertSame(PointDefenseExtension.class, extension.getClass());
        assertEquals(PointDefenseTypes.MOUNT, extension.typeId());
        assertEquals(PointDefenseState.initial(), extension.state());
        assertEquals(ComponentOperatingState.OPERATIONAL, authored.operatingState());
        assertEquals(PointDefenseDiscoveryRules.DEFAULT_HEALTH, authored.health());
    }

    @Test
    @DisplayName("a mount block sampled with no facing is refused, not given a default field of fire")
    void aSampleWithNoFacingIsRefused() {
        Optional<DiscoveredComponent> refused =
                entry(catalog()).rule().discover(new BlockSample(CELL, PointDefenseTypes.MOUNT_BLOCK, true));
        assertTrue(refused.isEmpty());
    }

    @Test
    @DisplayName("the authored type is a type the registry will actually accept")
    void theAuthoredTypeIsRegistered() {
        ComponentTypeCatalog types = PointDefenseTypes.catalog();
        assertTrue(types.contains(PointDefenseTypes.MOUNT));
    }

    @Test
    @DisplayName("isPointDefenseBlock names the mount block and nothing else")
    void pointDefenseBlockPredicate() {
        assertTrue(PointDefenseDiscoveryRules.isPointDefenseBlock(PointDefenseTypes.MOUNT_BLOCK));
        assertFalse(PointDefenseDiscoveryRules.isPointDefenseBlock(new BlockTypeId("voidcraft", "power_conduit")));
    }

    private static ComponentDiscoveryCatalog catalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        PointDefenseDiscoveryRules.registerInto(catalog);
        return catalog;
    }

    private static ComponentDiscoveryCatalog.Entry entry(ComponentDiscoveryCatalog catalog) {
        return catalog.find(PointDefenseTypes.MOUNT_BLOCK).orElseThrow(
                () -> new AssertionError("no discovery rule for the mount block"));
    }

    private static DiscoveredComponent discover(ComponentDiscoveryCatalog catalog, BlockFacing facing) {
        return entry(catalog).rule()
                .discover(BlockSample.oriented(CELL, PointDefenseTypes.MOUNT_BLOCK, true, facing))
                .orElseThrow(() -> new AssertionError("facing " + facing + " authored nothing"));
    }
}
