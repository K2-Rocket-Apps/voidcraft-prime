package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Rectangle bounds are pure presentation data, not a client authority path. */
class ViewscreenPanelTest {

    @Test
    @DisplayName("a solid two by two north-facing panel has stable dimensions")
    void buildsSolidRectangle() {
        var panel = ViewscreenPanel.of(List.of(
                cell(0, 0), cell(1, 0), cell(0, 1), cell(1, 1)),
                ViewscreenPanel.Facing.NORTH);

        assertTrue(panel.isPresent());
        assertEquals(2, panel.orElseThrow().width());
        assertEquals(2, panel.orElseThrow().height());
        assertEquals(new BlockCell(0, 0, 4), panel.orElseThrow().minimumCell());
    }

    @Test
    @DisplayName("Issue #215's eight by five maximum still forms")
    void acceptsTheOldMaximumPanel() {
        assertTrue(ViewscreenPanel.of(grid(8, 5), ViewscreenPanel.Facing.NORTH).isPresent());
    }

    @Test
    @DisplayName("ADR-0083: a 48 by 27 panel, 1,296 tiles at 16:9, forms on every face")
    void acceptsTheMassiveMaximumPanel() {
        assertEquals(48, ViewscreenPanel.MAX_WIDTH);
        assertEquals(27, ViewscreenPanel.MAX_HEIGHT);
        assertEquals(1_296, ViewscreenPanel.MAX_TILES);
        assertEquals(16.0 / 9.0, ViewscreenPanel.MAX_WIDTH / (double) ViewscreenPanel.MAX_HEIGHT, 1e-12);
        for (ViewscreenPanel.Facing facing : ViewscreenPanel.Facing.values()) {
            List<BlockCell> cells = new ArrayList<>();
            for (int y = 0; y < 27; y++) {
                for (int across = 0; across < 48; across++) {
                    cells.add(facing.cell(4, across - 20, y + 60));
                }
            }
            ViewscreenPanel.Shape shape = ViewscreenPanel.shape(cells, facing);
            assertTrue(shape.formed(), facing + ": " + shape.describe());
            ViewscreenPanel panel = shape.panel().orElseThrow();
            assertEquals(48, panel.width());
            assertEquals(27, panel.height());
            assertEquals(1_296, panel.tiles());
            assertEquals(facing.cell(4, -20, 60), panel.minimumCell());
            assertEquals(Optional.empty(), shape.reason());
        }
    }

    @Test
    @DisplayName("a panel 49 wide is refused, and the refusal says it is 49 wide and the most is 48")
    void refusesTooWidePanel() {
        ViewscreenPanel.Shape shape = ViewscreenPanel.shape(grid(49, 27), ViewscreenPanel.Facing.NORTH);
        assertFalse(shape.formed());
        assertEquals(Optional.of(ViewscreenPanel.Refusal.TOO_WIDE), shape.refusal());
        assertEquals(49, shape.width());
        assertEquals("refused: 49 tiles wide, the most is 48", shape.describe());
        ConsoleText reason = shape.reason().orElseThrow();
        assertEquals("voidcraft.viewscreen.panel.too_wide", reason.key());
        assertEquals(List.of(49, 27, 48, 27, 49 * 27, 1_296), reason.args(),
                "the width found, the height, both limits, the tiles and the most tiles, for the stated reason");
        assertFalse(ViewscreenPanel.of(grid(49, 1), ViewscreenPanel.Facing.NORTH).isPresent(), "even one row");
        assertThrows(IllegalArgumentException.class,
                () -> new ViewscreenPanel(ViewscreenPanel.Facing.NORTH, cell(0, 0), 49, 1));
    }

    @Test
    @DisplayName("a panel 28 tall is refused, saying so")
    void refusesTooTallPanel() {
        ViewscreenPanel.Shape shape = ViewscreenPanel.shape(grid(4, 28), ViewscreenPanel.Facing.SOUTH);
        assertEquals(Optional.of(ViewscreenPanel.Refusal.TOO_TALL), shape.refusal());
        assertEquals("refused: 28 tiles tall, the most is 27", shape.describe());
        assertEquals("voidcraft.viewscreen.panel.too_tall", shape.reason().orElseThrow().key());
    }

    @Test
    @DisplayName("a rectangle with a missing interior tile is refused as not solid")
    void refusesHoledPanel() {
        ViewscreenPanel.Shape shape = ViewscreenPanel.shape(List.of(
                cell(0, 0), cell(1, 0), cell(2, 0),
                cell(0, 1), cell(2, 1),
                cell(0, 2), cell(1, 2), cell(2, 2)),
                ViewscreenPanel.Facing.NORTH);
        assertEquals(Optional.of(ViewscreenPanel.Refusal.NOT_SOLID), shape.refusal());
        assertEquals("refused: a 3×3 rectangle with 1 tiles missing", shape.describe());
        List<BlockCell> wall = new ArrayList<>(grid(48, 27));
        wall.remove(cell(30, 13));
        assertEquals(Optional.of(ViewscreenPanel.Refusal.NOT_SOLID),
                ViewscreenPanel.shape(wall, ViewscreenPanel.Facing.NORTH).refusal(), "one hole in a whole wall");
    }

    @Test
    @DisplayName("tiles in two planes, a tile offered twice and no tiles at all are each refused by name")
    void refusesTheOtherShapes() {
        List<BlockCell> twoPlanes = new ArrayList<>(grid(2, 1));
        twoPlanes.add(new BlockCell(0, 1, 5));
        assertEquals(Optional.of(ViewscreenPanel.Refusal.NOT_ONE_PLANE),
                ViewscreenPanel.shape(twoPlanes, ViewscreenPanel.Facing.NORTH).refusal());
        assertEquals(Optional.of(ViewscreenPanel.Refusal.DUPLICATE_TILE),
                ViewscreenPanel.shape(List.of(cell(0, 0), cell(0, 0)), ViewscreenPanel.Facing.NORTH).refusal());
        assertEquals(Optional.of(ViewscreenPanel.Refusal.NO_TILES),
                ViewscreenPanel.shape(List.of(), ViewscreenPanel.Facing.NORTH).refusal());
        for (ViewscreenPanel.Refusal refusal : ViewscreenPanel.Refusal.values()) {
            assertTrue(refusal.key().startsWith("voidcraft.viewscreen.panel."), refusal.key());
        }
    }

    private static List<BlockCell> grid(int width, int height) {
        List<BlockCell> cells = new ArrayList<>();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                cells.add(cell(x, y));
            }
        }
        return cells;
    }

    private static BlockCell cell(int x, int y) {
        return new BlockCell(x, y, 4);
    }
}
