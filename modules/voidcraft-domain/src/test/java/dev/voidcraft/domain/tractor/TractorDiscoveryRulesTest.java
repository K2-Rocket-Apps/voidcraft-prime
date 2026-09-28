package dev.voidcraft.domain.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.weapon.WeaponDiscoveryRules;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What a placed {@code voidcraft:tractor_emitter} becomes over all six facings, and what an unoriented
 * one does not become (ADR-0072, issue #274). The shape of {@code WeaponDiscoveryRulesTest}, because
 * the rule follows ADR-0049 D1's weapon-mount pattern.
 */
class TractorDiscoveryRulesTest {

    private static final BlockCell CELL = new BlockCell(4, 1, 2);

    @Test
    @DisplayName("the emitter block registers, naming power topology and the component index")
    void theBlockRegistersWithTheTopicsItsConsumersRead() {
        ComponentDiscoveryCatalog.Entry entry = entry(catalog());
        assertEquals(TractorTypes.EMITTER, entry.componentType());
        assertEquals(Set.of(InvalidationTopic.POWER_TOPOLOGY, InvalidationTopic.COMPONENT_INDEX), entry.topics());
    }

    @Test
    @DisplayName("the beam axis is the face the emitter was placed toward, across all six facings")
    void theBeamAxisIsTheFacingItself() {
        ComponentDiscoveryCatalog catalog = catalog();
        Set<ModelVector> axes = new HashSet<>();
        for (BlockFacing facing : BlockFacing.values()) {
            DiscoveredComponent authored = discover(catalog, facing);
            ModelVector expected = new ModelVector(facing.stepX(), facing.stepY(), facing.stepZ());
            assertEquals(expected, authored.placement().forward(),
                    "an emitter placed facing " + facing + " must reach that way, not the opposite");
            assertEquals(CELL, authored.placement().cell(), "a rule may not move its own sample");
            axes.add(authored.placement().forward());
        }
        assertEquals(BlockFacing.values().length, axes.size(), "two facings authored one axis");
    }

    @Test
    @DisplayName("the beam axis agrees with a weapon mount's and opposes a thruster's force axis")
    void theAxisConventionIsTheWeaponMountsNotTheThrusters() {
        for (BlockFacing facing : BlockFacing.values()) {
            assertEquals(WeaponDiscoveryRules.forwardAxisOf(facing), TractorDiscoveryRules.beamAxisOf(facing),
                    "an emitter aims the way a mount placed the same way aims");
            assertNotEquals(TractorDiscoveryRules.beamAxisOf(facing), ThrusterDiscoveryRules.thrustAxisOf(facing),
                    "a thruster's facing is its exhaust, so its force is the opposite; an emitter's is the beam");
        }
    }

    @Test
    @DisplayName("a placed emitter is the standard class, healthy, operational, released and cold")
    void theAuthoredExtensionIsTheOneAPlayerGets() {
        DiscoveredComponent authored = discover(catalog(), BlockFacing.EAST);
        Object extension = authored.extension().orElseThrow(
                () -> new AssertionError("the emitter type requires an extension"));
        assertSame(TractorEmitterExtension.class, extension.getClass());
        assertEquals(TractorEmitterExtension.initial(TractorTypes.EMITTER), extension);
        assertEquals(TractorTypes.EMITTER, authored.typeId());
        assertEquals(ComponentOperatingState.OPERATIONAL, authored.operatingState());
        assertEquals(TractorDiscoveryRules.DEFAULT_HEALTH, authored.health());
        assertEquals("standard", TractorTypes.tuningOf(TractorTypes.EMITTER).orElseThrow().grade());
    }

    @Test
    @DisplayName("an emitter sampled with no facing is refused, not given a default axis")
    void aSampleWithNoFacingIsRefused() {
        BlockSample unoriented = new BlockSample(CELL, TractorTypes.EMITTER_BLOCK, true);
        assertTrue(entry(catalog()).rule().discover(unoriented).isEmpty(),
                "an emitter whose beam axis nobody chose was authored");
    }

    @Test
    @DisplayName("the authored type is one the registry accepts, and the block predicate names only it")
    void theAuthoredTypeIsRegisteredAndThePredicateIsExact() {
        assertTrue(TractorTypes.catalog().contains(TractorTypes.EMITTER));
        assertTrue(TractorDiscoveryRules.isEmitterBlock(TractorTypes.EMITTER_BLOCK));
        assertFalse(TractorDiscoveryRules.isEmitterBlock(new BlockTypeId("voidcraft", "beam_mount")));
        assertFalse(TractorDiscoveryRules.isEmitterBlock(BlockTypeId.AIR));
    }

    private static ComponentDiscoveryCatalog catalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        TractorDiscoveryRules.registerInto(catalog);
        return catalog;
    }

    private static ComponentDiscoveryCatalog.Entry entry(ComponentDiscoveryCatalog catalog) {
        return catalog.find(TractorTypes.EMITTER_BLOCK).orElseThrow(
                () -> new AssertionError("no discovery rule, so placing an emitter does nothing"));
    }

    private static DiscoveredComponent discover(ComponentDiscoveryCatalog catalog, BlockFacing facing) {
        return entry(catalog).rule()
                .discover(BlockSample.oriented(CELL, TractorTypes.EMITTER_BLOCK, true, facing))
                .orElseThrow(() -> new AssertionError("an emitter facing " + facing + " authored nothing"));
    }
}
