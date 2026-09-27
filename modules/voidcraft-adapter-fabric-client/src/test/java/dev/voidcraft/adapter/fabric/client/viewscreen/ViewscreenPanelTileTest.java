package dev.voidcraft.adapter.fabric.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.viewscreen.ViewscreenPanel;
import dev.voidcraft.model.space.BlockCell;
import net.minecraft.core.Direction;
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

    @Test
    @DisplayName("each tile's bottom edge takes its slot's lower V, because the target's origin is bottom-left")
    void tilesAreUprightInTheirSlots() {
        for (ViewscreenPanel.Facing facing : ViewscreenPanel.Facing.values()) {
            ViewscreenPanel panel = new ViewscreenPanel(facing, new BlockCell(0, 0, 0), 1, 3);
            for (int vertical = 0; vertical < 3; vertical++) {
                ViewscreenPanelFinder.PanelTile tile = new ViewscreenPanelFinder.PanelTile(panel, 0, vertical);
                for (float[] vertex : ViewscreenBlockEntityRenderer.texturedFace(direction(facing), tile)) {
                    float expected = vertex[1] == 0.0f ? vertical / 3.0f : (vertical + 1) / 3.0f;
                    assertEquals(expected, vertex[4], 1.0e-6f, facing + " tile " + vertical + " at y " + vertex[1]);
                }
            }
        }
    }

    private static Direction direction(ViewscreenPanel.Facing facing) {
        return switch (facing) {
            case NORTH -> Direction.NORTH;
            case SOUTH -> Direction.SOUTH;
            case EAST -> Direction.EAST;
            case WEST -> Direction.WEST;
        };
    }

    private static ViewscreenPanelFinder.PanelTile tile(ViewscreenPanel.Facing facing, int across) {
        ViewscreenPanel panel = new ViewscreenPanel(facing, new BlockCell(0, 0, 0), 2, 1);
        return new ViewscreenPanelFinder.PanelTile(panel, across, 0);
    }
}
