package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.cosco.ScaleProbeHull;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A hull source yields exactly its blocks, once each, section by section, the same way every time. */
class HullSourceTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId ENGINE = new BlockTypeId("voidcraft", "main_engine");

    @Test
    void aBlueprintAsASourceYieldsEveryBlockOnceInItsSection() {
        Blueprint blueprint = new Blueprint()
                .fill(new BlockCell(-20, 0, -20), new BlockCell(20, 2, 20), PLATE)
                .set(new BlockCell(-17, 1, -33), ENGINE, BlockFacing.NORTH);
        HullSource source = blueprint.asSource();
        Map<BlockCell, String> seen = collect(source);
        assertEquals(blueprint.size(), seen.size());
        assertEquals(blueprint.size(), source.blockCount());
        for (Map.Entry<BlockCell, Blueprint.Placement> block : blueprint.blocks().entrySet()) {
            assertEquals(block.getValue().type() + "" + block.getValue().facing(), seen.get(block.getKey()),
                    "at " + block.getKey());
        }
        assertEquals(BlockRegion.between(new BlockCell(-20, 0, -33), new BlockCell(20, 2, 20)), source.bounds());
    }

    @Test
    void theProbeHullIsDeterministicInsideItsBoundsAndCountedExactly() {
        ScaleProbeHull hull = new ScaleProbeHull(160);
        Map<BlockCell, String> first = collect(hull);
        Map<BlockCell, String> second = collect(hull);
        assertEquals(first, second, "the same section always yields the same blocks");
        assertEquals(hull.blockCount(), first.size());
        BlockRegion bounds = hull.bounds();
        for (BlockCell cell : first.keySet()) {
            assertTrue(bounds.contains(cell), cell + " lies outside " + bounds);
            assertTrue(cell.y() >= 1, "nothing is placed in the plate layer: " + cell);
        }
        List<HullSource.SectionKey> sorted = new ArrayList<>(hull.sections());
        sorted.sort(null);
        assertEquals(sorted, hull.sections(), "sections are listed in keel-up commit order");
    }

    private static Map<BlockCell, String> collect(HullSource source) {
        Map<BlockCell, String> blocks = new LinkedHashMap<>();
        Set<HullSource.SectionKey> sections = new HashSet<>();
        for (HullSource.SectionKey section : source.sections()) {
            assertTrue(sections.add(section), "section listed twice: " + section);
            source.fillSection(section, (x, y, z, type, facing) -> {
                BlockCell cell = new BlockCell(x, y, z);
                assertEquals(section, HullSource.SectionKey.containing(x, y, z), cell + " is not in " + section);
                String previous = blocks.put(cell, type + "" + facing);
                assertEquals(null, previous, "cell placed twice: " + cell);
            });
        }
        return blocks;
    }

    @SuppressWarnings("unused")
    private static Optional<BlockFacing> none() {
        return Optional.empty();
    }
}
