package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.viewscreen.ViewscreenImage;
import dev.voidcraft.client.viewscreen.ViewscreenPanel;
import dev.voidcraft.client.viewscreen.ViewscreenRenderPlan;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0083: the Endeavour's main viewscreen is as large as her bridge's front wall allows. The nose narrows
 * her hull to eleven cells at the bridge's last row, so the air that meets the front wall is nine wide and
 * four high, deck to deckhead; the screen is set into the wall across all of it — one legal panel, facing
 * into the bridge, with the nose's plating behind it and nothing standing in front of it.
 */
class EndeavourViewscreenTest {

    private static final Map<BlockCell, Blueprint.Placement> SHIP = EndeavourHull.blueprint().blocks();

    @Test
    @DisplayName("her screen is one 9×4 panel facing into the bridge")
    void oneNineByFourPanel() {
        List<BlockCell> screens = screens();
        assertEquals(36, screens.size(), "nine by four tiles, where Issue #215 had seven by three");
        for (BlockCell cell : screens) {
            assertEquals(BlockFacing.NORTH, SHIP.get(cell).facing().orElseThrow(),
                    cell + " faces aft, into the bridge");
        }
        ViewscreenPanel.Shape shape = ViewscreenPanel.shape(screens, ViewscreenPanel.Facing.NORTH);
        assertTrue(shape.formed(), shape.describe());
        ViewscreenPanel panel = shape.panel().orElseThrow();
        assertEquals(9, panel.width());
        assertEquals(4, panel.height());
        assertEquals(new BlockCell(-4, 2, EndeavourHull.SCREEN_Z), panel.minimumCell());
        ViewscreenImage image = ViewscreenImage.forPanel(panel.width(), panel.height());
        assertEquals(768, image.width(), "about 64 px a tile: 768×432");
        assertEquals(432, image.height());
    }

    @Test
    @DisplayName("the screen is the whole front wall: every wall cell the bridge's air meets is a screen")
    void itFillsTheFrontWall() {
        int wall = EndeavourHull.SCREEN_Z;
        assertEquals(EndeavourHull.FRONT, wall, "set into the front wall itself");
        int faced = 0;
        int half = EndeavourHull.halfWidth(wall);
        for (int x = -half; x <= half; x++) {
            for (int y = 1; y <= EndeavourHull.roof(wall); y++) {
                BlockCell cell = new BlockCell(x, y, wall);
                assertTrue(SHIP.containsKey(cell), cell + " is her hull or her screen, never a hole");
                // The bridge's air: above the deck, under the deckhead, inside her sides (her lower edges are
                // chamfered, so the air past the side plating is space, not the bridge).
                boolean bridgeAir = y >= 2 && y < EndeavourHull.roof(wall) && Math.abs(x) < half
                        && !SHIP.containsKey(new BlockCell(x, y, wall - 1));
                if (bridgeAir) {
                    faced++;
                    assertEquals(EndeavourHull.VIEWSCREEN, SHIP.get(cell).type(), cell + " meets the bridge's air");
                }
            }
        }
        assertEquals(36, faced, "the bridge's air meets nine by four of the front wall");
        // Behind the screen is the nose's plating: the hull stays whole, and no window shows its back.
        for (BlockCell cell : screens()) {
            BlockCell behind = new BlockCell(cell.x(), cell.y(), cell.z() + 1);
            assertTrue(SHIP.containsKey(behind), cell + " has the nose behind it");
            assertFalse(EndeavourHull.WINDOW.equals(SHIP.get(behind).type()), behind + " is no window");
        }
    }

    @Test
    @DisplayName("nothing stands in front of it, and the bridge is within the near refresh distance")
    void nothingInFrontOfIt() {
        for (BlockCell cell : screens()) {
            BlockCell front = new BlockCell(cell.x(), cell.y(), cell.z() - 1);
            assertFalse(SHIP.containsKey(front), front + " before the screen is clear");
        }
        BlockCell standing = EndeavourHull.BRIDGE_STANDING;
        double metres = EndeavourHull.SCREEN_Z - (standing.z() + 0.5);
        assertTrue(metres <= ViewscreenRenderPlan.FULL_RATE_DISTANCE_METRES, "the crew's standing place is "
                + metres + " m from the screen");
    }

    private static List<BlockCell> screens() {
        List<BlockCell> screens = new ArrayList<>();
        SHIP.forEach((cell, placement) -> {
            if (EndeavourHull.VIEWSCREEN.equals(placement.type())) {
                screens.add(cell);
            }
        });
        return screens;
    }
}
