package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ComponentSpatialIndexTest {

    @Test
    @DisplayName("a query does not return a component just outside the inclusive region")
    void regionIsInclusiveAndBounded() {
        ComponentSpatialIndex index = new ComponentSpatialIndex();
        ComponentKey inside = new ComponentKey(1L);
        ComponentKey outside = new ComponentKey(2L);
        index.put(inside, new BlockCell(0, 0, 0));
        index.put(outside, new BlockCell(1, 0, 0));
        List<ComponentKey> found = index.inRegion(BlockRegion.of(new BlockCell(0, 0, 0)));
        assertEquals(List.of(inside), found);
    }

    @Test
    @DisplayName("negative coordinates hash into their own cube, not cube zero")
    void negativeCoordinatesAreIndexed() {
        ComponentSpatialIndex index = new ComponentSpatialIndex();
        ComponentKey negative = new ComponentKey(1L);
        ComponentKey origin = new ComponentKey(2L);
        index.put(negative, new BlockCell(-1, -1, -1));
        index.put(origin, new BlockCell(0, 0, 0));
        List<ComponentKey> found = index.inRegion(BlockRegion.of(new BlockCell(-1, -1, -1)));
        assertEquals(List.of(negative), found);
        assertEquals(ComponentSpatialIndex.Cube.of(new BlockCell(-1, 0, 0)), new ComponentSpatialIndex.Cube(-1, 0, 0));
    }

    @Test
    @DisplayName("cells 15 and 16 sit in adjacent cubes, and a region spanning both finds both")
    void cubeBoundary() {
        ComponentSpatialIndex index = new ComponentSpatialIndex();
        ComponentKey a = new ComponentKey(1L);
        ComponentKey b = new ComponentKey(2L);
        index.put(a, new BlockCell(15, 0, 0));
        index.put(b, new BlockCell(16, 0, 0));
        assertEquals(
                ComponentSpatialIndex.Cube.of(new BlockCell(15, 0, 0)),
                new ComponentSpatialIndex.Cube(0, 0, 0));
        assertEquals(
                ComponentSpatialIndex.Cube.of(new BlockCell(16, 0, 0)),
                new ComponentSpatialIndex.Cube(1, 0, 0));
        List<ComponentKey> found =
                index.inRegion(BlockRegion.between(new BlockCell(15, 0, 0), new BlockCell(16, 0, 0)));
        assertEquals(List.of(a, b), found);
    }

    @Test
    @DisplayName("a seeded random layout matches a brute-force filter, so the index is not a scan of everything")
    void randomLayoutMatchesBruteForce() {
        Random random = new Random(9L);
        ComponentSpatialIndex index = new ComponentSpatialIndex();
        List<BlockCell> cells = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            BlockCell cell = new BlockCell(random.nextInt(64) - 16, random.nextInt(32) - 8, random.nextInt(64) - 16);
            cells.add(cell);
            index.put(new ComponentKey(i), cell);
        }
        BlockRegion region = BlockRegion.between(new BlockCell(-4, -2, -4), new BlockCell(10, 6, 10));
        Set<ComponentKey> indexed = new HashSet<>(index.inRegion(region));
        Set<ComponentKey> brute = new HashSet<>();
        for (int i = 0; i < cells.size(); i++) {
            if (region.contains(cells.get(i))) {
                brute.add(new ComponentKey(i + 1L));
            }
        }
        assertEquals(brute, indexed);
        assertTrue(indexed.size() < 200);
    }

    @Test
    @DisplayName("moving a component updates the index so the old cell no longer finds it")
    void moveUpdatesTheIndex() {
        ComponentSpatialIndex index = new ComponentSpatialIndex();
        ComponentKey key = new ComponentKey(1L);
        index.put(key, new BlockCell(0, 0, 0));
        index.put(key, new BlockCell(32, 0, 0));
        assertTrue(index.inRegion(BlockRegion.of(new BlockCell(0, 0, 0))).isEmpty());
        assertEquals(List.of(key), index.inRegion(BlockRegion.of(new BlockCell(32, 0, 0))));
        index.remove(key);
        assertEquals(0, index.size());
    }

    @Test
    @DisplayName("a one-cell query reads that cell's components only, not every component of its cube")
    void aOneCellQueryReadsOnlyThatCell() {
        ComponentSpatialIndex index = new ComponentSpatialIndex();
        long key = 1;
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = 0; y < 4; y++) {
                    index.put(new ComponentKey(key++), new BlockCell(x, y, z));
                }
            }
        }
        ComponentKey breaker = new ComponentKey(key);
        index.put(breaker, new BlockCell(7, 9, 7));
        long before = index.keysRead();
        assertEquals(List.of(breaker), index.inRegion(BlockRegion.of(new BlockCell(7, 9, 7))));
        assertEquals(List.of(), index.inRegion(BlockRegion.of(new BlockCell(7, 10, 7))));
        assertTrue(index.keysRead() - before <= 1, "read " + (index.keysRead() - before) + " keys");
    }

    @Test
    @DisplayName("a one-cell query answers what the cube scan answers, in its order, after random puts, moves "
            + "and removals, with and without a match limit")
    void aOneCellQueryAnswersAsTheScanDoes() {
        for (long seed = 1; seed <= 6; seed++) {
            Random random = new Random(seed);
            ComponentSpatialIndex index = new ComponentSpatialIndex();
            java.util.LinkedHashMap<ComponentKey, BlockCell> model = new java.util.LinkedHashMap<>();
            for (int step = 0; step < 3_000; step++) {
                ComponentKey key = new ComponentKey(1 + random.nextInt(200));
                if (random.nextInt(5) == 0) {
                    index.remove(key);
                    model.remove(key);
                } else {
                    BlockCell cell = new BlockCell(random.nextInt(6) - 3, random.nextInt(3), random.nextInt(6) - 3);
                    index.put(key, cell);
                    model.remove(key);
                    model.put(key, cell);
                }
                BlockCell probe = new BlockCell(random.nextInt(6) - 3, random.nextInt(3), random.nextInt(6) - 3);
                List<ComponentKey> expected = model.entrySet().stream()
                        .filter(entry -> entry.getValue().equals(probe)).map(java.util.Map.Entry::getKey).toList();
                assertEquals(expected, index.inRegion(BlockRegion.of(probe)), "seed " + seed + " step " + step);
                int limit = 1 + random.nextInt(2);
                assertEquals(expected.subList(0, Math.min(expected.size(), limit + 1)),
                        index.inRegion(BlockRegion.of(probe), limit), "seed " + seed + " step " + step);
                assertEquals(model.size(), index.size());
            }
        }
    }
}
