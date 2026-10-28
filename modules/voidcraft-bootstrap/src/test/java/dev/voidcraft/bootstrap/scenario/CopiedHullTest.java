package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The copy's hull source: the snapshot's blocks, renumbered by a whole number of sections, and nothing else. */
class CopiedHullTest {

    private static final BlockTypeId PLATING = new BlockTypeId("voidcraft", "hull_plating");
    private static final BlockTypeId THRUSTER = new BlockTypeId("voidcraft", "thruster");
    private static final BlockTypeId BREAKER = new BlockTypeId("voidcraft", "power_breaker");
    private static final BlockTypeId TRAPDOOR = new BlockTypeId("minecraft", "oak_trapdoor");

    /** A snapshot of blocks given by cell, read into sections exactly as the Ship API would answer them. */
    private static ShipSnapshot snapshotOf(Map<BlockCell, BlockSection.Entry> blocks) {
        Map<BlockCell, Map<BlockCell, BlockSection.Entry>> bySection = new LinkedHashMap<>();
        blocks.forEach((cell, entry) -> bySection.computeIfAbsent(BlockSection.sectionMinOf(cell),
                min -> new LinkedHashMap<>()).put(cell, entry));
        ShipSnapshot snapshot = new ShipSnapshot();
        bySection.forEach((min, cells) -> {
            List<BlockSection.Entry> palette = new ArrayList<>(List.of(BlockSection.Entry.AIR));
            short[] indices = new short[BlockSection.CELLS];
            cells.forEach((cell, entry) -> {
                int index = palette.indexOf(entry);
                if (index < 0) {
                    index = palette.size();
                    palette.add(entry);
                }
                indices[BlockSection.index(cell.x() - min.x(), cell.y() - min.y(), cell.z() - min.z())] = (short) index;
            });
            snapshot.add(BlockSection.of(min, palette, indices));
        });
        return snapshot;
    }

    private static BlockSection.Entry plain(BlockTypeId type) {
        return new BlockSection.Entry(type, true, Optional.empty());
    }

    /** What a hull places, by hull cell. */
    private static Map<BlockCell, String> placed(CopiedHull hull) {
        Map<BlockCell, String> placed = new LinkedHashMap<>();
        for (HullSource.SectionKey key : hull.sections()) {
            hull.fillSection(key, new HullSource.Sink() {
                @Override
                public void place(int x, int y, int z, BlockTypeId type, Optional<BlockFacing> facing) {
                    throw new AssertionError("a copied hull places its properties too");
                }

                @Override
                public void place(int x, int y, int z, BlockTypeId type, Optional<BlockFacing> facing,
                        BlockProperties properties) {
                    BlockCell cell = new BlockCell(x, y, z);
                    assertEquals(key, HullSource.SectionKey.containing(x, y, z),
                            cell + " lies in the section it was asked of");
                    assertSame(null, placed.put(cell, type + " " + facing.map(Enum::name).orElse("-") + " "
                            + properties), "no cell is placed twice: " + cell);
                }
            });
        }
        return placed;
    }

    @Test
    @DisplayName("every block is placed once, in the section it lies in, with its facing, and nothing else is")
    void everyBlockOnce() {
        Map<BlockCell, BlockSection.Entry> blocks = new LinkedHashMap<>();
        blocks.put(new BlockCell(-37, 70, 1_005), plain(PLATING));
        blocks.put(new BlockCell(-20, 71, 1_005),
                new BlockSection.Entry(THRUSTER, true, Optional.of(BlockFacing.NORTH)));
        blocks.put(new BlockCell(30, 90, 1_040), plain(PLATING));
        CopiedHull hull = new CopiedHull(snapshotOf(blocks));

        assertEquals(3, hull.blockCount());
        assertEquals(0, hull.anchor().x() % 16);
        assertEquals(0, hull.anchor().y() % 16);
        assertEquals(0, hull.anchor().z() % 16);
        Map<BlockCell, String> placed = placed(hull);
        assertEquals(3, placed.size());
        blocks.forEach((cell, entry) -> {
            BlockCell inHull = hull.hullCell(cell);
            assertTrue(hull.bounds().contains(inHull), cell + " is inside the hull's bounds");
            assertEquals(cell, hull.sourceCell(inHull));
            assertTrue(hull.places(inHull));
            assertEquals(entry.type() + " " + entry.facing().map(Enum::name).orElse("-") + " {}",
                    placed.get(inHull));
        });
        assertFalse(hull.places(hull.hullCell(new BlockCell(-37, 70, 1_006))), "an empty cell is not placed");
        assertFalse(hull.places(hull.hullCell(new BlockCell(500, 500, 500))),
                "nor one in a section the ship never had");
    }

    @Test
    @DisplayName("the hull is centred on the plate it is built on, and its lowest block is only 'rise' above the floor")
    void anchorAndRise() {
        Map<BlockCell, BlockSection.Entry> blocks = new LinkedHashMap<>();
        blocks.put(new BlockCell(1_000, 77, -500), plain(PLATING));
        blocks.put(new BlockCell(1_040, 90, -480), plain(PLATING));
        CopiedHull hull = new CopiedHull(snapshotOf(blocks));

        assertEquals(77 - 64, hull.rise(), "her lowest block is 13 above the floor of its section");
        assertEquals(hull.rise(), hull.bounds().min().y(), "and that is the lowest cell the hull places");
        int middle = (hull.bounds().min().x() + hull.bounds().max().x()) / 2;
        assertTrue(Math.abs(middle) <= 16, "centred on x within a section: " + hull.bounds());
        int deep = (hull.bounds().min().z() + hull.bounds().max().z()) / 2;
        assertTrue(Math.abs(deep) <= 16, "centred on z within a section: " + hull.bounds());
    }

    @Test
    @DisplayName("the sections come out bottom up, then along the keel, then across, as a streamed build wants them")
    void commitOrder() {
        Map<BlockCell, BlockSection.Entry> blocks = new LinkedHashMap<>();
        blocks.put(new BlockCell(40, 40, 40), plain(PLATING));
        blocks.put(new BlockCell(8, 8, 8), plain(PLATING));
        blocks.put(new BlockCell(8, 40, 8), plain(PLATING));
        blocks.put(new BlockCell(40, 8, 8), plain(PLATING));
        blocks.put(new BlockCell(8, 8, 40), plain(PLATING));
        List<HullSource.SectionKey> sections = new CopiedHull(snapshotOf(blocks)).sections();
        assertEquals(sections.stream().sorted().toList(), sections);
        assertEquals(5, sections.size());
    }

    @Test
    @DisplayName("state that was built crosses; state the simulation painted on a Voidcraft block does not")
    void builtStateCrossesAndProjectionsDoNot() {
        Map<BlockCell, BlockSection.Entry> blocks = new LinkedHashMap<>();
        blocks.put(new BlockCell(1, 1, 1), new BlockSection.Entry(BREAKER, true, Optional.empty(),
                BlockProperties.of(Map.of("open", "true"))));
        blocks.put(new BlockCell(2, 1, 1), new BlockSection.Entry(TRAPDOOR, true, Optional.of(BlockFacing.EAST),
                BlockProperties.of(Map.of("open", "true", "half", "top"))));
        blocks.put(new BlockCell(3, 1, 1), new BlockSection.Entry(new BlockTypeId("voidcraft", "conn_seat"), true,
                Optional.of(BlockFacing.SOUTH), BlockProperties.of(Map.of("flight_style", "5", "alert_level", "2",
                        "flight_comparison", "false"))));
        Map<BlockCell, String> placed = placed(new CopiedHull(snapshotOf(blocks)));
        CopiedHull hull = new CopiedHull(snapshotOf(blocks));
        assertEquals("voidcraft:power_breaker - {}", placed.get(hull.hullCell(new BlockCell(1, 1, 1))),
                "a breaker's open is its component's state, which the new breaker works out for itself");
        assertEquals("minecraft:oak_trapdoor EAST {half=top, open=true}",
                placed.get(hull.hullCell(new BlockCell(2, 1, 1))), "a trapdoor somebody opened was built open");
        assertEquals("voidcraft:conn_seat SOUTH {flight_comparison=false, flight_style=5}",
                placed.get(hull.hullCell(new BlockCell(3, 1, 1))), "the chair's configuration crosses, its alert not");
    }

    @Test
    @DisplayName("a narrow hull far off its plate still has the plate inside its bounds, so its chunks are loaded")
    void boundsCoverThePlate() {
        Map<BlockCell, BlockSection.Entry> blocks = new LinkedHashMap<>();
        // Three blocks wide, 15 blocks east of the section the hull is anchored in: the plate lies west of it.
        blocks.put(new BlockCell(31, 70, 3), plain(PLATING));
        blocks.put(new BlockCell(33, 70, 3), plain(PLATING));
        ShipSnapshot snapshot = snapshotOf(blocks);
        CopiedHull bare = new CopiedHull(snapshot);
        CopiedHull withPlate = new CopiedHull(snapshot, 4);
        assertTrue(bare.bounds().min().x() > -4, "without the plate the bounds stop short of it: " + bare.bounds());
        assertTrue(withPlate.bounds().min().x() <= -4 && withPlate.bounds().max().x() >= 4
                && withPlate.bounds().min().z() <= -4 && withPlate.bounds().max().z() >= 4,
                "with it, the bounds hold the plate's cells: " + withPlate.bounds());
        assertEquals(bare.bounds().min().y(), withPlate.bounds().min().y(), "heights are the hull's");
        assertEquals(bare.bounds().max().y(), withPlate.bounds().max().y());
        assertEquals(bare.rise(), withPlate.rise());
    }

    @Test
    @DisplayName("a hull that has been built lets go of its blocks and places nothing more")
    void forgets() {
        Map<BlockCell, BlockSection.Entry> blocks = new LinkedHashMap<>();
        blocks.put(new BlockCell(1, 1, 1), plain(PLATING));
        CopiedHull hull = new CopiedHull(snapshotOf(blocks));
        assertEquals(1, placed(hull).size());
        hull.forget();
        assertEquals(0, placed(hull).size());
        assertFalse(hull.places(hull.hullCell(new BlockCell(1, 1, 1))));
    }

    @Test
    @DisplayName("there is nothing to copy from a ship with no blocks")
    void emptyShip() {
        assertTrue(new ShipSnapshot().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new CopiedHull(new ShipSnapshot()));
    }

    @Test
    @DisplayName("a section that holds only air is not kept, and the bounds are the tight box round the blocks")
    void snapshotKeepsOnlyBlocks() {
        ShipSnapshot snapshot = new ShipSnapshot();
        snapshot.add(BlockSection.empty(new BlockCell(0, 0, 0)));
        assertTrue(snapshot.isEmpty());
        Map<BlockCell, BlockSection.Entry> blocks = new LinkedHashMap<>();
        blocks.put(new BlockCell(3, 4, 5), plain(PLATING));
        blocks.put(new BlockCell(9, 2, 7), plain(PLATING));
        ShipSnapshot read = snapshotOf(blocks);
        assertEquals(2, read.blockCount());
        assertEquals(1, read.sectionCount());
        assertEquals(new BlockCell(3, 2, 5), read.bounds().orElseThrow().min());
        assertEquals(new BlockCell(9, 4, 7), read.bounds().orElseThrow().max());
        assertEquals(PLATING, read.entryAt(new BlockCell(3, 4, 5)).type());
        assertTrue(read.entryAt(new BlockCell(4, 4, 5)).isAir());
    }
}
