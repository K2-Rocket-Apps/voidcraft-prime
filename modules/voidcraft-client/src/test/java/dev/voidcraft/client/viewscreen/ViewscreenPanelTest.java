package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import java.util.List;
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
    @DisplayName("the configured eight by five panel maximum is accepted")
    void acceptsMaximumPanel() {
        var cells = new java.util.ArrayList<BlockCell>();
        for (int y = 0; y < 5; y++) {
            for (int x = 0; x < 8; x++) {
                cells.add(cell(x, y));
            }
        }

        assertTrue(ViewscreenPanel.of(cells, ViewscreenPanel.Facing.NORTH).isPresent());
    }

    @Test
    @DisplayName("a panel wider than eight cells is refused")
    void refusesTooWidePanel() {
        assertFalse(ViewscreenPanel.of(List.of(
                cell(0, 0), cell(1, 0), cell(2, 0), cell(3, 0), cell(4, 0),
                cell(5, 0), cell(6, 0), cell(7, 0), cell(8, 0)),
                ViewscreenPanel.Facing.NORTH).isPresent());
    }

    @Test
    @DisplayName("a rectangle with a missing interior tile is refused")
    void refusesHoledPanel() {
        assertFalse(ViewscreenPanel.of(List.of(
                cell(0, 0), cell(1, 0), cell(2, 0),
                cell(0, 1), cell(2, 1),
                cell(0, 2), cell(1, 2), cell(2, 2)),
                ViewscreenPanel.Facing.NORTH).isPresent());
    }

    private static BlockCell cell(int x, int y) {
        return new BlockCell(x, y, 4);
    }
}
