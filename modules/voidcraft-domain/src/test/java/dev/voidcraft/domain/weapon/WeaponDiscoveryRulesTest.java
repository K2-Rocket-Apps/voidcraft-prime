package dev.voidcraft.domain.weapon;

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
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What a placed beam or spinal mount block becomes, over all six facings, and what an unplaceable
 * one does not become. Mirrors {@code ThrusterDiscoveryRulesTest}'s shape for the same reason.
 */
class WeaponDiscoveryRulesTest {

    private static final BlockCell CELL = new BlockCell(5, 1, -7);

    @Test
    @DisplayName("both mount blocks register, naming power topology and the component index")
    void bothBlocksRegisterWithTheTopicsTheirConsumersRead() {
        ComponentDiscoveryCatalog catalog = catalog();

        assertEquals(WeaponTypes.BEAM_MOUNT, entry(catalog, WeaponTypes.BEAM_MOUNT_BLOCK).componentType());
        assertEquals(WeaponTypes.SPINAL_MOUNT, entry(catalog, WeaponTypes.SPINAL_MOUNT_BLOCK).componentType());
        for (BlockTypeId block : new BlockTypeId[] {WeaponTypes.BEAM_MOUNT_BLOCK, WeaponTypes.SPINAL_MOUNT_BLOCK}) {
            assertTrue(entry(catalog, block).topics().contains(InvalidationTopic.POWER_TOPOLOGY),
                    block + " must tell the power graph a load appeared");
            assertTrue(entry(catalog, block).topics().contains(InvalidationTopic.COMPONENT_INDEX));
        }
    }

    @Test
    @DisplayName("a mount's forward axis is the face it was placed on, not the opposite")
    void forwardAxisIsTheFacingItselfAcrossAllSixFacings() {
        ComponentDiscoveryCatalog catalog = catalog();
        for (BlockFacing facing : BlockFacing.values()) {
            DiscoveredComponent authored = discover(catalog, WeaponTypes.BEAM_MOUNT_BLOCK, facing);
            ModelVector expected = new ModelVector(facing.stepX(), facing.stepY(), facing.stepZ());
            assertEquals(expected, authored.placement().forward(),
                    "a mount placed facing " + facing + " must aim that way, not the opposite");
            assertEquals(CELL, authored.placement().cell(), "a rule may not move its own sample");
        }
    }

    @Test
    @DisplayName("the six facings produce six different forward axes, so the rule reads the facing")
    void everyFacingProducesADifferentAxis() {
        ComponentDiscoveryCatalog catalog = catalog();
        ModelVector[] axes = new ModelVector[BlockFacing.values().length];
        int index = 0;
        for (BlockFacing facing : BlockFacing.values()) {
            axes[index++] = discover(catalog, WeaponTypes.SPINAL_MOUNT_BLOCK, facing).placement().forward();
        }
        for (int i = 0; i < axes.length; i++) {
            for (int j = i + 1; j < axes.length; j++) {
                assertFalse(axes[i].equals(axes[j]),
                        "facings " + BlockFacing.values()[i] + " and " + BlockFacing.values()[j]
                                + " authored the same axis, so the facing was ignored");
            }
        }
    }

    @Test
    @DisplayName("a beam mount is authored beam-kind, in-range frequency, and cold")
    void beamExtensionIsTheOneAPlayerGets() {
        DiscoveredComponent authored = discover(catalog(), WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.SOUTH);
        WeaponExtension extension = extensionOf(authored);

        assertEquals(WeaponTypes.BEAM_MOUNT, extension.typeId());
        assertEquals(WeaponKind.BEAM, extension.kind());
        assertEquals(WeaponDiscoveryRules.DEFAULT_FREQUENCY_DECI_GHZ, extension.frequencyDeciGhz());
        assertEquals(WeaponState.initial(), extension.state());
        assertEquals(ComponentOperatingState.OPERATIONAL, authored.operatingState());
        assertEquals(WeaponDiscoveryRules.DEFAULT_HEALTH, authored.health());
    }

    @Test
    @DisplayName("a spinal mount is authored spinal-kind, distinct only by kind and type id")
    void spinalExtensionDiffersOnlyByKindAndType() {
        DiscoveredComponent authored = discover(catalog(), WeaponTypes.SPINAL_MOUNT_BLOCK, BlockFacing.NORTH);
        WeaponExtension extension = extensionOf(authored);

        assertEquals(WeaponTypes.SPINAL_MOUNT, extension.typeId());
        assertEquals(WeaponKind.SPINAL, extension.kind());
        assertEquals(WeaponDiscoveryRules.DEFAULT_FREQUENCY_DECI_GHZ, extension.frequencyDeciGhz());
    }

    @Test
    @DisplayName("a mount block sampled with no facing is refused, not given a default axis")
    void aSampleWithNoFacingIsRefused() {
        ComponentDiscoveryCatalog catalog = catalog();
        for (BlockTypeId block : new BlockTypeId[] {WeaponTypes.BEAM_MOUNT_BLOCK, WeaponTypes.SPINAL_MOUNT_BLOCK}) {
            Optional<DiscoveredComponent> refused =
                    entry(catalog, block).rule().discover(new BlockSample(CELL, block, true));
            assertTrue(refused.isEmpty(), block + " authored a mount whose forward axis nobody chose");
        }
    }

    @Test
    @DisplayName("both authored types are types the registry will actually accept")
    void theAuthoredTypesAreRegistered() {
        ComponentTypeCatalog types = WeaponTypes.catalog();
        assertTrue(types.contains(WeaponTypes.BEAM_MOUNT));
        assertTrue(types.contains(WeaponTypes.SPINAL_MOUNT));
    }

    @Test
    @DisplayName("the forward-axis helper and the rule cannot disagree")
    void theHelperIsTheRule() {
        ComponentDiscoveryCatalog catalog = catalog();
        for (BlockFacing facing : BlockFacing.values()) {
            assertEquals(
                    WeaponDiscoveryRules.forwardAxisOf(facing),
                    discover(catalog, WeaponTypes.BEAM_MOUNT_BLOCK, facing).placement().forward());
        }
    }

    @Test
    @DisplayName("isWeaponMountBlock names both blocks and nothing else")
    void weaponMountBlockPredicate() {
        assertTrue(WeaponDiscoveryRules.isWeaponMountBlock(WeaponTypes.BEAM_MOUNT_BLOCK));
        assertTrue(WeaponDiscoveryRules.isWeaponMountBlock(WeaponTypes.SPINAL_MOUNT_BLOCK));
        assertFalse(WeaponDiscoveryRules.isWeaponMountBlock(new BlockTypeId("voidcraft", "power_conduit")));
        assertFalse(WeaponDiscoveryRules.isWeaponMountBlock(BlockTypeId.AIR));
    }

    private static ComponentDiscoveryCatalog catalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        WeaponDiscoveryRules.registerInto(catalog);
        return catalog;
    }

    private static ComponentDiscoveryCatalog.Entry entry(ComponentDiscoveryCatalog catalog, BlockTypeId block) {
        return catalog.find(block).orElseThrow(
                () -> new AssertionError(block + " has no discovery rule, so placing one does nothing"));
    }

    private static DiscoveredComponent discover(
            ComponentDiscoveryCatalog catalog, BlockTypeId block, BlockFacing facing) {
        return entry(catalog, block).rule()
                .discover(BlockSample.oriented(CELL, block, true, facing))
                .orElseThrow(() -> new AssertionError(block + " facing " + facing + " authored nothing"));
    }

    private static WeaponExtension extensionOf(DiscoveredComponent authored) {
        Object extension = authored.extension().orElseThrow(
                () -> new AssertionError("both mount types require an extension"));
        assertSame(WeaponExtension.class, extension.getClass());
        return (WeaponExtension) extension;
    }
}
