package dev.voidcraft.adapter.fabric.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.viewscreen.ViewscreenPanel;
import dev.voidcraft.model.space.BlockCell;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** UV direction stays stable when the front face's emitted vertex order changes by axis. */
class ViewscreenPanelTileTest {

    @Test
    @DisplayName("north and east panels reverse their local across index before assigning U")
    void flipsMirroredFaceUvs() {
        assertEquals(0.5f, tile(ViewscreenPanel.Facing.NORTH, 0).u0());
        assertEquals(0.0f, tile(ViewscreenPanel.Facing.NORTH, 1).u0());
        assertEquals(0.5f, tile(ViewscreenPanel.Facing.EAST, 0).u0());
        assertEquals(0.0f, tile(ViewscreenPanel.Facing.EAST, 1).u0());
        assertEquals(0.0f, tile(ViewscreenPanel.Facing.SOUTH, 0).u0());
        assertEquals(0.5f, tile(ViewscreenPanel.Facing.WEST, 1).u0());
    }

    private static ViewscreenPanelFinder.PanelTile tile(ViewscreenPanel.Facing facing, int across) {
        ViewscreenPanel panel = new ViewscreenPanel(facing, new BlockCell(0, 0, 0), 2, 1);
        return new ViewscreenPanelFinder.PanelTile(panel, across, 0);
    }
}
