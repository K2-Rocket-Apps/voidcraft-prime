package dev.voidcraft.domain.launcher;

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
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What placed launcher mount and magazine blocks become. Mirrors {@code
 * ThrusterDiscoveryRulesTest}'s shape; the magazine half proves it is authored unassociated rather
 * than refusing outright, since {@code LauncherMagazineAssociationSystemTest} owns association.
 */
class LauncherDiscoveryRulesTest {

    private static final BlockCell CELL = new BlockCell(2, 4, -1);

    @Test
    @DisplayName("both blocks register, and only the mount names power topology")
    void bothBlocksRegisterWithTheirTopics() {
        ComponentDiscoveryCatalog catalog = catalog();

        assertEquals(
                LauncherTypes.LAUNCHER_MOUNT, entry(catalog, LauncherTypes.LAUNCHER_MOUNT_BLOCK).componentType());
        assertEquals(LauncherTypes.MAGAZINE, entry(catalog, LauncherTypes.MAGAZINE_BLOCK).componentType());
        assertTrue(entry(catalog, LauncherTypes.LAUNCHER_MOUNT_BLOCK).topics()
                .contains(InvalidationTopic.POWER_TOPOLOGY));
        assertFalse(entry(catalog, LauncherTypes.MAGAZINE_BLOCK).topics().contains(InvalidationTopic.POWER_TOPOLOGY),
                "a magazine draws no power");
        assertTrue(entry(catalog, LauncherTypes.MAGAZINE_BLOCK).topics().contains(InvalidationTopic.COMPONENT_INDEX));
    }

    @Test
    @DisplayName("a launcher mount's forward axis is the face it was placed on, not the opposite")
    void mountForwardAxisAcrossAllSixFacings() {
        ComponentDiscoveryCatalog catalog = catalog();
        for (BlockFacing facing : BlockFacing.values()) {
            DiscoveredComponent authored = discoverMount(catalog, facing);
            ModelVector expected = new ModelVector(facing.stepX(), facing.stepY(), facing.stepZ());
            assertEquals(expected, authored.placement().forward());
            assertEquals(CELL, authored.placement().cell());
        }
    }

    @Test
    @DisplayName("a launcher mount is authored chambered, cold, off cooldown")
    void mountExtensionIsTheOneAPlayerGets() {
        DiscoveredComponent authored = discoverMount(catalog(), BlockFacing.EAST);
        LauncherExtension extension = (LauncherExtension) authored.extension().orElseThrow();

        assertSame(LauncherExtension.class, extension.getClass());
        assertEquals(LauncherTypes.LAUNCHER_MOUNT, extension.typeId());
        assertEquals(LauncherDiscoveryRules.DEFAULT_MUNITION_KIND, extension.chamberedKind());
        assertEquals(LauncherState.initial(), extension.state());
        assertEquals(ComponentOperatingState.OPERATIONAL, authored.operatingState());
        assertEquals(LauncherDiscoveryRules.DEFAULT_HEALTH, authored.health());
    }

    @Test
    @DisplayName("a launcher mount block sampled with no facing is refused")
    void mountWithNoFacingIsRefused() {
        Optional<DiscoveredComponent> refused = entry(catalog(), LauncherTypes.LAUNCHER_MOUNT_BLOCK).rule()
                .discover(new BlockSample(CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK, true));
        assertTrue(refused.isEmpty());
    }

    @Test
    @DisplayName("a magazine is authored loaded but unassociated, never refused for lacking a facing")
    void magazineIsAuthoredUnassociated() {
        ComponentDiscoveryCatalog catalog = catalog();
        DiscoveredComponent authored = entry(catalog, LauncherTypes.MAGAZINE_BLOCK).rule()
                .discover(new BlockSample(CELL, LauncherTypes.MAGAZINE_BLOCK, true))
                .orElseThrow(() -> new AssertionError("a magazine needs no facing to be authored"));
        MagazineExtension extension = (MagazineExtension) authored.extension().orElseThrow();

        assertEquals(LauncherTypes.MAGAZINE, extension.typeId());
        assertEquals(Optional.empty(), extension.feedsLauncher(),
                "a discovery rule cannot know a real launcher's key; association happens afterward");
        assertEquals(LauncherDiscoveryRules.DEFAULT_MUNITION_KIND, extension.loadedKind());
        assertTrue(extension.state().roundsLoaded() > 0, "a freshly placed magazine starts loaded");
        assertEquals(CELL, authored.placement().cell());
    }

    @Test
    @DisplayName("both authored types are types the registry will actually accept")
    void theAuthoredTypesAreRegistered() {
        ComponentTypeCatalog types = LauncherTypes.catalog();
        assertTrue(types.contains(LauncherTypes.LAUNCHER_MOUNT));
        assertTrue(types.contains(LauncherTypes.MAGAZINE));
    }

    @Test
    @DisplayName("isLauncherBlock names both blocks and nothing else")
    void launcherBlockPredicate() {
        assertTrue(LauncherDiscoveryRules.isLauncherBlock(LauncherTypes.LAUNCHER_MOUNT_BLOCK));
        assertTrue(LauncherDiscoveryRules.isLauncherBlock(LauncherTypes.MAGAZINE_BLOCK));
        assertFalse(LauncherDiscoveryRules.isLauncherBlock(new BlockTypeId("voidcraft", "power_conduit")));
    }

    private static ComponentDiscoveryCatalog catalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        LauncherDiscoveryRules.registerInto(catalog);
        return catalog;
    }

    private static ComponentDiscoveryCatalog.Entry entry(ComponentDiscoveryCatalog catalog, BlockTypeId block) {
        return catalog.find(block).orElseThrow(
                () -> new AssertionError(block + " has no discovery rule, so placing one does nothing"));
    }

    private static DiscoveredComponent discoverMount(ComponentDiscoveryCatalog catalog, BlockFacing facing) {
        return entry(catalog, LauncherTypes.LAUNCHER_MOUNT_BLOCK).rule()
                .discover(BlockSample.oriented(CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK, true, facing))
                .orElseThrow(() -> new AssertionError("facing " + facing + " authored nothing"));
    }
}
