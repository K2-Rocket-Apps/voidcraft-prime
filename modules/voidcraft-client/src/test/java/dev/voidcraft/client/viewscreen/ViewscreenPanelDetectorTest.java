package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0083: a panel is flood-filled once per shape change, not once per tile per frame, and a 1,296-tile
 * wall costs one flood of about 1,296 cell reads — not the 1,679,616 reads a frame Issue #215's per-tile
 * flood would have made of it.
 */
class ViewscreenPanelDetectorTest {

    private static final long VIEW = 77L;
    private static final Object WORLD = new Object();

    /** A level of screen tiles that counts every question asked of it. */
    private static final class Wall implements ViewscreenPanelDetector.Tiles {

        final Map<BlockCell, ViewscreenPanel.Facing> screens = new HashMap<>();
        final Map<BlockCell, Long> views = new HashMap<>();
        long reads;

        Wall add(int x, int y, int z, ViewscreenPanel.Facing facing) {
            BlockCell cell = new BlockCell(x, y, z);
            screens.put(cell, facing);
            views.put(cell, VIEW);
            return this;
        }

        Wall rectangle(int width, int height, int z) {
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    add(x, 70 + y, z, ViewscreenPanel.Facing.NORTH);
                }
            }
            return this;
        }

        @Override
        public boolean matches(BlockCell cell, long viewKey, ViewscreenPanel.Facing facing) {
            reads++;
            return screens.get(cell) == facing && views.get(cell) == viewKey;
        }

        @Override
        public boolean mixedNeighbour(BlockCell cell, ViewscreenPanel.Facing facing) {
            reads += 6;
            int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
            for (int[] step : steps) {
                ViewscreenPanel.Facing other = screens.get(cell.offset(step[0], step[1], step[2]));
                if (other != null && other != facing) {
                    return true;
                }
            }
            return false;
        }
    }

    @Test
    @DisplayName("every tile of a 48×27 wall is answered from one flood, each with its own slot")
    void oneFloodAnswersTheWholeWall() {
        Wall wall = new Wall().rectangle(48, 27, 10);
        ViewscreenPanelDetector detector = new ViewscreenPanelDetector();
        Set<Long> keys = new HashSet<>();
        for (int frame = 0; frame < 3; frame++) {
            for (BlockCell cell : wall.screens.keySet()) {
                ViewscreenPanelDetector.Detection detection =
                        detector.detect(WORLD, 1L, cell, VIEW, ViewscreenPanel.Facing.NORTH, wall);
                ViewscreenPanel panel = detection.panel().orElseThrow(() -> new AssertionError(detection.shape()
                        .describe()));
                assertEquals(48, panel.width());
                assertEquals(27, panel.height());
                assertEquals(cell.x(), detection.across(), "column of " + cell);
                assertEquals(cell.y() - 70, detection.vertical(), "row of " + cell);
                keys.add(detection.key());
            }
        }
        assertEquals(1L, detector.floods(), "three frames of 1,296 tiles: one flood");
        assertEquals(1, keys.size(), "one panel identity");
        // The flood reads each tile, the ring of cells around it, and each tile's six faces once.
        long ring = 2L * (48 + 27);
        assertTrue(detector.cellsVisited() <= 1_296 + ring, "cells visited " + detector.cellsVisited());
        assertTrue(wall.reads <= 1_296 + ring + 6L * 1_296, "level reads " + wall.reads);
        assertEquals(1_296, detector.remembered());
    }

    @Test
    @DisplayName("a shape change re-floods once; the same generation never does")
    void aShapeChangeReFloodsOnce() {
        Wall wall = new Wall().rectangle(8, 5, 0);
        ViewscreenPanelDetector detector = new ViewscreenPanelDetector();
        for (BlockCell cell : wall.screens.keySet()) {
            detector.detect(WORLD, 1L, cell, VIEW, ViewscreenPanel.Facing.NORTH, wall);
        }
        assertEquals(1L, detector.floods());
        // A ninth column is placed: the client's count moves on, and the wall is one flood again.
        for (int y = 0; y < 5; y++) {
            wall.add(8, 70 + y, 0, ViewscreenPanel.Facing.NORTH);
        }
        for (BlockCell cell : wall.screens.keySet()) {
            assertEquals(9, detector.detect(WORLD, 2L, cell, VIEW, ViewscreenPanel.Facing.NORTH, wall).panel()
                    .orElseThrow().width());
        }
        assertEquals(2L, detector.floods());
        detector.detect(new Object(), 2L, new BlockCell(0, 70, 0), VIEW, ViewscreenPanel.Facing.NORTH, wall);
        assertEquals(3L, detector.floods(), "another level forgets");
    }

    @Test
    @DisplayName("a 49-wide wall is refused at every tile, from one flood, with the width it found")
    void aWallTooWideIsRefusedEverywhere() {
        Wall wall = new Wall().rectangle(49, 27, 3);
        ViewscreenPanelDetector detector = new ViewscreenPanelDetector();
        for (BlockCell cell : wall.screens.keySet()) {
            ViewscreenPanel.Shape shape =
                    detector.detect(WORLD, 5L, cell, VIEW, ViewscreenPanel.Facing.NORTH, wall).shape();
            assertEquals(Optional.of(ViewscreenPanel.Refusal.TOO_WIDE), shape.refusal());
            assertEquals(49, shape.width());
        }
        assertEquals(1L, detector.floods());
    }

    @Test
    @DisplayName("a screen facing another way beside the wall refuses the whole wall, at every tile")
    void aMixedFacingNeighbourRefusesTheWall() {
        Wall wall = new Wall().rectangle(6, 3, 0).add(6, 71, 0, ViewscreenPanel.Facing.EAST);
        ViewscreenPanelDetector detector = new ViewscreenPanelDetector();
        for (int x = 0; x < 6; x++) {
            ViewscreenPanel.Shape shape = detector.detect(WORLD, 1L, new BlockCell(x, 70, 0), VIEW,
                    ViewscreenPanel.Facing.NORTH, wall).shape();
            assertEquals(Optional.of(ViewscreenPanel.Refusal.MIXED_FACING), shape.refusal(), "tile " + x);
        }
        assertEquals(1L, detector.floods());
        assertEquals(Optional.of(ViewscreenPanel.Refusal.MIXED_FACING), detector.detect(WORLD, 1L,
                new BlockCell(6, 71, 0), VIEW, ViewscreenPanel.Facing.EAST, wall).shape().refusal(),
                "and the odd screen out is refused from its side too");
    }

    @Test
    @DisplayName("a run of screens past the flood limit stops counting and is refused, each tile flooding at most once")
    void aRunPastTheLimitIsRefused() {
        Wall wall = new Wall().rectangle(100, 60, 0);
        ViewscreenPanelDetector detector = new ViewscreenPanelDetector();
        for (BlockCell cell : wall.screens.keySet()) {
            ViewscreenPanel.Shape shape =
                    detector.detect(WORLD, 1L, cell, VIEW, ViewscreenPanel.Facing.NORTH, wall).shape();
            assertEquals(Optional.of(ViewscreenPanel.Refusal.TOO_MANY_TILES), shape.refusal());
        }
        // Each flood files every tile it reached, so only the corners the first flood did not reach flood
        // again: a handful, never one per tile.
        assertTrue(detector.floods() <= 8L, "6,000 tiles, " + ViewscreenPanelDetector.FLOOD_LIMIT
                + " a flood: " + detector.floods() + " floods");
        assertTrue(detector.cellsVisited() <= 8L * (ViewscreenPanelDetector.FLOOD_LIMIT + 4L * 100),
                "cells visited " + detector.cellsVisited());
    }

    @Test
    @DisplayName("tiles showing another view are another panel; an answer is filed under its own view")
    void aDifferentViewIsAnotherPanel() {
        Wall wall = new Wall().rectangle(4, 2, 0);
        wall.views.put(new BlockCell(3, 70, 0), 99L);
        wall.views.put(new BlockCell(3, 71, 0), 99L);
        ViewscreenPanelDetector detector = new ViewscreenPanelDetector();
        ViewscreenPanelDetector.Detection left =
                detector.detect(WORLD, 1L, new BlockCell(0, 70, 0), VIEW, ViewscreenPanel.Facing.NORTH, wall);
        ViewscreenPanelDetector.Detection right =
                detector.detect(WORLD, 1L, new BlockCell(3, 70, 0), 99L, ViewscreenPanel.Facing.NORTH, wall);
        assertEquals(3, left.panel().orElseThrow().width());
        assertEquals(1, right.panel().orElseThrow().width());
        assertTrue(left.key() != right.key());
        assertSame(left, detector.detect(WORLD, 1L, new BlockCell(0, 70, 0), VIEW, ViewscreenPanel.Facing.NORTH,
                wall), "remembered");
    }
}
