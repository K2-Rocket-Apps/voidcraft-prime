package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.alert.ShipAlertDrawing;
import dev.voidcraft.client.alert.ShipAlertBoard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #161: the console alert strip never covers the console it belongs to, at any screen size. */
class ConsoleAlertStripTest {

    /** Panel sizes of the six station screens: width, height. */
    private static final int[][] PANELS = {{476, 266}, {216, 350}, {216, 90}, {256, 230}, {300, 220}, {280, 250}};

    @Test
    @DisplayName("at every GUI size, the strip and everything it draws stays off the panel and on screen")
    void neverOverlapsThePanel() {
        int[][] screens = {{427, 240}, {640, 360}, {960, 540}, {1920, 1080}};
        for (int[] screen : screens) {
            for (int[] panel : PANELS) {
                int left = Math.max(0, (screen[0] - panel[0]) / 2);
                int top = Math.max(0, (screen[1] - panel[1]) / 2);
                ConsoleAlertStrip.Placement placement =
                        ConsoleAlertStrip.place(screen[0], screen[1], left, top, panel[0], panel[1]);
                if (placement.lines() < 2) {
                    continue;
                }
                // The tallest frame this placement allows: header, its rows, and a "+n more" line.
                int drawn = 1 + placement.rows() + 1;
                int height = drawn * ShipAlertDrawing.ROW_HEIGHT + 4;
                int y = placement.below() ? placement.edge() : placement.edge() - height;
                String where = "screen " + screen[0] + "x" + screen[1] + " panel " + panel[0] + "x" + panel[1];
                int x = placement.x();
                boolean clearVertically = y + height <= top || y >= top + panel[1];
                boolean clearHorizontally = x + placement.width() <= left || x >= left + panel[0];
                assertTrue(clearVertically || clearHorizontally, "strip overlaps the panel at " + where);
                assertTrue(y >= 0 && y + height <= screen[1], "strip leaves the screen at " + where);
                assertTrue(x >= 0 && x + placement.width() <= screen[0], "strip leaves the screen at " + where);
            }
        }
    }

    @Test
    @DisplayName("a tall console on a small GUI gets its strip beside it rather than none")
    void tallPanelGetsASideStrip() {
        ConsoleAlertStrip.Placement placement = ConsoleAlertStrip.place(640, 360, 212, 5, 216, 350);
        assertEquals(212 + 216 + 2, placement.x());
        assertEquals(ShipAlertBoard.CONSOLE_DISPLAY_CAP, placement.rows());
        assertTrue(placement.width() >= ConsoleAlertStrip.MIN_SIDE_WIDTH);
    }

    @Test
    @DisplayName("with room, a strip shows all three rows and is widened for a narrow station")
    void roomyScreenShowsTheFullStrip() {
        ConsoleAlertStrip.Placement placement = ConsoleAlertStrip.place(960, 540, 372, 95, 216, 350);
        assertTrue(placement.below());
        assertEquals(ShipAlertBoard.CONSOLE_DISPLAY_CAP, placement.rows());
        assertEquals(ConsoleAlertStrip.MIN_WIDTH, placement.width());
    }
}
