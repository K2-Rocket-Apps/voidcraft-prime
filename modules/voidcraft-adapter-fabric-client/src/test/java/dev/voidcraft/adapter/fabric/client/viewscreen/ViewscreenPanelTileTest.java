package dev.voidcraft.adapter.fabric.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    @DisplayName("ADR-0083: the one quad a panel is drawn with, from any of its tiles, gives every tile's corners"
            + " the UVs the per-tile face gave them")
    void thePanelQuadAgreesWithEveryTile() {
        for (ViewscreenPanel.Facing facing : ViewscreenPanel.Facing.values()) {
            ViewscreenPanel panel = new ViewscreenPanel(facing, new BlockCell(0, 0, 0), 5, 3);
            for (int drawAcross = 0; drawAcross < panel.width(); drawAcross++) {
                for (int drawRow = 0; drawRow < panel.height(); drawRow++) {
                    ViewscreenPanelFinder.PanelTile drawing =
                            new ViewscreenPanelFinder.PanelTile(panel, drawAcross, drawRow);
                    float[][] quad = ViewscreenBlockEntityRenderer.panelFace(direction(facing), drawing, 1.0f, 1.0f);
                    for (int across = 0; across < panel.width(); across++) {
                        for (int row = 0; row < panel.height(); row++) {
                            ViewscreenPanelFinder.PanelTile tile =
                                    new ViewscreenPanelFinder.PanelTile(panel, across, row);
                            float[][] corners = ViewscreenBlockEntityRenderer.texturedFace(direction(facing), tile);
                            for (float[] corner : corners) {
                                // The tile's corner, in the drawing tile's block space.
                                float x = corner[0];
                                float z = corner[2];
                                float offset = across - drawAcross;
                                switch (facing) {
                                    case NORTH, SOUTH -> x += offset;
                                    case EAST, WEST -> z += offset;
                                }
                                float y = corner[1] + row - drawRow;
                                float[] uv = interpolate(quad, x, y, z, facing);
                                String what = facing + " tile " + across + "," + row + " drawn from " + drawAcross + ","
                                        + drawRow;
                                assertEquals(corner[3], uv[0], 1.0e-5f, what + " u");
                                assertEquals(corner[4], uv[1], 1.0e-5f, what + " v");
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("a picture smaller than its pooled target is sampled from the target's lower-left corner only")
    void aSmallerPictureIsSampledFromItsCorner() {
        ViewscreenPanel panel = new ViewscreenPanel(ViewscreenPanel.Facing.SOUTH, new BlockCell(0, 0, 0), 4, 2);
        float[][] quad = ViewscreenBlockEntityRenderer.panelFace(Direction.SOUTH,
                new ViewscreenPanelFinder.PanelTile(panel, 1, 1), 0.25f, 0.5f);
        float maxU = 0;
        float maxV = 0;
        for (float[] vertex : quad) {
            maxU = Math.max(maxU, vertex[3]);
            maxV = Math.max(maxV, vertex[4]);
            assertTrue(vertex[3] >= 0 && vertex[4] >= 0);
        }
        assertEquals(0.25f, maxU);
        assertEquals(0.5f, maxV);
        assertEquals(-1.0f, quad[0][0], "from the panel's first column, one left of the drawing tile");
        assertEquals(-1.0f, quad[0][1], "from its bottom row, one below");
        assertEquals(3.0f, quad[2][0], "to past its last column");
        assertEquals(1.0f, quad[2][1], "to its top");
    }

    /** The quad's UV at a point on its plane: it is axis-aligned, so U runs along one axis and V up. */
    private static float[] interpolate(float[][] quad, float x, float y, float z, ViewscreenPanel.Facing facing) {
        boolean alongX = facing == ViewscreenPanel.Facing.NORTH || facing == ViewscreenPanel.Facing.SOUTH;
        float[] a = quad[0];
        float[] b = quad[1];
        float[] top = quad[3];
        float t = alongX ? (x - a[0]) / (b[0] - a[0]) : (z - a[2]) / (b[2] - a[2]);
        float s = (y - a[1]) / (top[1] - a[1]);
        return new float[] {a[3] + t * (b[3] - a[3]), a[4] + s * (top[4] - a[4])};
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
