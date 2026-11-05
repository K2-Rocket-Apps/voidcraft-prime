package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.topology.InvalidationTopic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** How placed transporter blocks become components, {@link TransporterDiscoveryRules} (ADR-0152 D1). */
class TransporterDiscoveryRulesTest {

    private static final BlockCell CELL = new BlockCell(6, 2, 6);

    private static ComponentDiscoveryCatalog catalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        TransporterDiscoveryRules.registerInto(catalog);
        return catalog;
    }

    private static ComponentDiscoveryCatalog.Entry entry(BlockTypeId block) {
        return catalog().find(block).orElseThrow(() -> new AssertionError(block + " has no transporter rule"));
    }

    @Test
    @DisplayName("every core class is a core of that class, faced to its front, and invalidates power and the index")
    void coresInEveryClass() {
        BlockTypeId[] blocks = {TransporterTypes.CORE_LIGHT_BLOCK, TransporterTypes.CORE_BLOCK,
            TransporterTypes.CORE_CAPITAL_BLOCK};
        ComponentGrade[] grades = {ComponentGrade.LIGHT, ComponentGrade.STANDARD, ComponentGrade.CAPITAL};
        for (int i = 0; i < blocks.length; i++) {
            ComponentDiscoveryCatalog.Entry entry = entry(blocks[i]);
            assertEquals(TransporterTypes.CORE, entry.componentType());
            assertTrue(entry.topics().contains(InvalidationTopic.POWER_TOPOLOGY));
            assertTrue(entry.topics().contains(InvalidationTopic.COMPONENT_INDEX));
            DiscoveredComponent core = entry.rule().discover(
                    BlockSample.oriented(CELL, blocks[i], true, BlockFacing.WEST)).orElseThrow();
            assertEquals(grades[i], core.grade());
            assertEquals(BlockFacingAxes.shipLocalAxis(BlockFacing.WEST), core.placement().forward());
            assertEquals(ComponentOperatingState.OPERATIONAL, core.operatingState());
        }
    }

    @Test
    @DisplayName("a core or buffer with no facing, or facing up or down, authors nothing rather than guess a front")
    void horizontalFacingRequired() {
        for (BlockTypeId block : new BlockTypeId[] {TransporterTypes.CORE_BLOCK, TransporterTypes.BUFFER_BLOCK}) {
            ComponentDiscoveryCatalog.Entry entry = entry(block);
            assertFalse(entry.rule().discover(new BlockSample(CELL, block, true)).isPresent());
            assertFalse(entry.rule().discover(BlockSample.oriented(CELL, block, true, BlockFacing.UP)).isPresent());
            assertFalse(entry.rule().discover(BlockSample.oriented(CELL, block, true, BlockFacing.DOWN)).isPresent());
        }
    }

    @Test
    @DisplayName("a pad needs no facing and points up; an emitter must face down")
    void padsAndEmitters() {
        DiscoveredComponent pad = entry(TransporterTypes.PAD_BLOCK).rule()
                .discover(new BlockSample(CELL, TransporterTypes.PAD_BLOCK, true)).orElseThrow();
        assertEquals(TransporterTypes.PAD, pad.typeId());
        assertEquals(TransporterDiscoveryRules.UP, pad.placement().forward());
        ComponentDiscoveryCatalog.Entry emitter = entry(TransporterTypes.EMITTER_BLOCK);
        assertTrue(emitter.rule().discover(
                BlockSample.oriented(CELL, TransporterTypes.EMITTER_BLOCK, true, BlockFacing.DOWN)).isPresent());
        assertFalse(emitter.rule().discover(
                BlockSample.oriented(CELL, TransporterTypes.EMITTER_BLOCK, true, BlockFacing.NORTH)).isPresent());
        assertFalse(emitter.rule().discover(new BlockSample(CELL, TransporterTypes.EMITTER_BLOCK, true)).isPresent());
    }

    @Test
    @DisplayName("the capital buffer is a capital pattern buffer")
    void capitalBuffer() {
        DiscoveredComponent buffer = entry(TransporterTypes.BUFFER_CAPITAL_BLOCK).rule().discover(
                BlockSample.oriented(CELL, TransporterTypes.BUFFER_CAPITAL_BLOCK, true, BlockFacing.EAST))
                .orElseThrow();
        assertEquals(TransporterTypes.PATTERN_BUFFER, buffer.typeId());
        assertEquals(ComponentGrade.CAPITAL, buffer.grade());
    }
}
