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
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import dev.voidcraft.model.tractor.TractorTuning;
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

    @Test
    @DisplayName("each class's block is discovered as the one emitter type in its own grade, health and tuning"
            + " (ADR-0081 D1)")
    void eachClassIsDiscoveredWithItsGrade() {
        ComponentDiscoveryCatalog catalog = catalog();
        assertEquals(new BlockTypeId("voidcraft", "tractor_emitter_light"), TractorTypes.EMITTER_LIGHT_BLOCK);
        assertEquals(new BlockTypeId("voidcraft", "tractor_emitter_capital"), TractorTypes.EMITTER_CAPITAL_BLOCK);
        record Want(BlockTypeId block, ComponentGrade grade, int health, double force, double range, int power) {
        }
        for (Want want : java.util.List.of(
                new Want(TractorTypes.EMITTER_LIGHT_BLOCK, ComponentGrade.LIGHT, 60, 500_000.0, 64.0, 500),
                new Want(TractorTypes.EMITTER_BLOCK, ComponentGrade.STANDARD, 100, 1_500_000.0, 96.0, 1000),
                new Want(TractorTypes.EMITTER_CAPITAL_BLOCK, ComponentGrade.CAPITAL, 250, 12_000_000.0, 160.0,
                        6000))) {
            ComponentDiscoveryCatalog.Entry entry = catalog.find(want.block())
                    .orElseThrow(() -> new AssertionError(want.block() + " has no rule"));
            assertEquals(TractorTypes.EMITTER, entry.componentType(), want.block().toString());
            assertEquals(Set.of(InvalidationTopic.POWER_TOPOLOGY, InvalidationTopic.COMPONENT_INDEX), entry.topics());
            DiscoveredComponent authored = entry.rule()
                    .discover(BlockSample.oriented(CELL, want.block(), true, BlockFacing.NORTH))
                    .orElseThrow(() -> new AssertionError(want.block() + " authored nothing"));
            assertEquals(want.grade(), authored.grade(), want.block().toString());
            assertEquals(want.health(), authored.health().maximum(), want.block().toString());
            assertEquals(want.health(), authored.health().current(), want.block().toString());
            assertEquals(new ModelVector(0, 0, -1), authored.placement().forward(), "every class aims by its facing");
            assertEquals(TractorEmitterExtension.initial(TractorTypes.EMITTER), authored.extension().orElseThrow());
            TractorTuning tuning = TractorTypes.tuningOf(TractorTypes.EMITTER, want.grade()).orElseThrow();
            assertEquals(want.grade().id(), tuning.grade());
            assertEquals(want.force(), tuning.maxForceNewtons());
            assertEquals(want.range(), tuning.rangeMetres());
            assertEquals(want.power(), tuning.powerMultiplierPermille());
            assertTrue(TractorDiscoveryRules.isEmitterBlock(want.block()));
            assertTrue(entry.rule().discover(new BlockSample(CELL, want.block(), true)).isEmpty(),
                    "every class refuses a sample with no facing");
        }
        assertSame(TractorTuning.STANDARD, TractorTypes.tuningOf(TractorTypes.EMITTER).orElseThrow(),
                "a type with no grade yet is the standard class");
        assertTrue(TractorTypes.tuningOf(new ComponentTypeId("voidcraft", "weapon/beam_mount"), ComponentGrade.CAPITAL)
                .isEmpty());
        assertTrue(TractorTypes.catalog().find(TractorTypes.EMITTER).orElseThrow().supportedGrades()
                .containsAll(Set.of(ComponentGrade.LIGHT, ComponentGrade.STANDARD, ComponentGrade.CAPITAL)));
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
