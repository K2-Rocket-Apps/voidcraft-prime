package dev.voidcraft.client.tactical.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0135 Amendment 3: the holo console's layout at the window sizes Issue #505 audits, 960 by 540 at GUI scale 2
 * up to 1920 by 1080 at scale 1, and the two most players have.
 */
class HoloLayoutTest {

    @Test
    void focusKeepsHullContextAndPlacesThePickedFaceTowardTheCamera() {
        var east = new TargetFrame.Point(0.8, 0.25, 0);
        var front = TargetFrame.choose(List.of(east), 0);
        assertTrue(Math.sin(front.yaw()) > 0.8);
        assertTrue(front.pitch() > 0);
        assertTrue(front.zoom() >= 1.1 && front.zoom() <= 1.9);
        var both = TargetFrame.choose(List.of(east, new TargetFrame.Point(-0.9, 0, 0)), 0);
        assertTrue(both.zoom() < front.zoom());
        assertEquals(1.0, TargetFrame.choose(List.of(), 2.5).zoom());
    }

    @Test
    void pickingUsesTheProjectedFaceAndCutPlane() {
        BoxMesh box = BoxMesh.ofBoxes(new double[][] {{0, 0, 0, 2, 1, 1}});
        HoloCam camera = HoloCam.orbit(0, 0, 360, 260, 0, 0, 5.4, 0, 0, 0, 0.7);
        assertEquals(dev.voidcraft.model.targeting.HullArea.BOW_UPPER,
                HullPick.area(box, camera, 222, 120, 1).orElseThrow());
        assertTrue(HullPick.area(box, camera, 222, 120, -1).isEmpty());
        assertTrue(HullPick.area(box, camera, 5, 20, 1).isEmpty());
    }

    @org.junit.jupiter.api.Test
    void targetFirstAndSixSeparatePages() {
        org.junit.jupiter.api.Assertions.assertEquals(
                java.util.List.of("TARGET", "BATTLESPACE", "WEAPONS", "DEFENSE", "VIEW", "FLEET"),
                java.util.Arrays.stream(HoloPage.values()).map(Enum::name).toList());
    }

    private static final int[][] WINDOWS = {
        {960, 540, 2}, {1280, 720, 2}, {1920, 1080, 4}, {1920, 1080, 2}, {1920, 1080, 1}, {2560, 1440, 4},
        {1366, 768, 2}, {854, 480, 2}, {3840, 2160, 4}};

    @Test
    @DisplayName("the unit is a whole number of pixels and the space is never under 640 by 360")
    void wholePixels() {
        for (int[] window : WINDOWS) {
            HoloLayout layout = HoloLayout.of(window[0], window[1], window[2]);
            assertEquals(Math.rint(layout.unit()), layout.unit(), window[0] + "x" + window[1]);
            assertTrue(layout.width() >= HoloLayout.MIN_WIDTH, window[0] + "x" + window[1]);
            assertTrue(layout.height() >= HoloLayout.MIN_HEIGHT, window[0] + "x" + window[1]);
            assertTrue(layout.width() * layout.unit() <= window[0]);
            assertTrue(layout.height() * layout.unit() <= window[1]);
        }
    }

    @Test
    @DisplayName("the common windows get the game's own text size or the nearest that leaves room")
    void units() {
        assertEquals(new HoloLayout(2, 640, 360), HoloLayout.of(1280, 720, 2));
        assertEquals(new HoloLayout(3, 640, 360), HoloLayout.of(1920, 1080, 4), "the automatic scale is too large");
        assertEquals(new HoloLayout(2, 960, 540), HoloLayout.of(1920, 1080, 2));
        assertEquals(new HoloLayout(1, 1920, 1080), HoloLayout.of(1920, 1080, 1));
        assertEquals(new HoloLayout(1, 960, 540), HoloLayout.of(960, 540, 2));
    }

    @Test
    @DisplayName("a window below the minimum is laid out at the minimum and drawn smaller")
    void tinyWindow() {
        HoloLayout layout = HoloLayout.of(480, 270, 2);
        assertTrue(layout.unit() < 1.0);
        assertEquals(HoloLayout.MIN_WIDTH, layout.width());
        assertEquals(HoloLayout.MIN_HEIGHT, layout.height());
    }

    @Test
    @DisplayName("the bars, the three columns and the two-panel pages lie inside the space and do not overlap")
    void regions() {
        for (int[] window : WINDOWS) {
            HoloLayout layout = HoloLayout.of(window[0], window[1], window[2]);
            HoloLayout.Box space = new HoloLayout.Box(0, 0, layout.width(), layout.height());
            List<HoloLayout.Box> three = List.of(layout.bar(), layout.commands(), layout.left(), layout.centre(),
                    layout.right());
            List<HoloLayout.Box> two = List.of(layout.bar(), layout.commands(), layout.hero(), layout.beside());
            for (List<HoloLayout.Box> page : List.of(three, two)) {
                for (int i = 0; i < page.size(); i++) {
                    HoloLayout.Box box = page.get(i);
                    assertTrue(box.w() > 0 && box.h() > 0, "a region has a size");
                    assertTrue(box.x() >= 0 && box.y() >= 0 && box.right() <= space.right()
                            && box.bottom() <= space.bottom(), "inside the space at " + window[0] + "x" + window[1]);
                    for (int j = i + 1; j < page.size(); j++) {
                        assertFalse(box.overlaps(page.get(j)), i + " and " + j + " at " + window[0] + "x" + window[1]);
                    }
                }
            }
            assertTrue(layout.centre().w() >= 280, "the holotank keeps room at " + window[0] + "x" + window[1]);
        }
    }

    @Test
    @DisplayName("the five tabs and seven command keys stand in their bars, in order, without touching")
    void keys() {
        for (int[] window : WINDOWS) {
            HoloLayout layout = HoloLayout.of(window[0], window[1], window[2]);
            List<HoloLayout.Box> tabs = new ArrayList<>();
            for (int index = 0; index < HoloPage.values().length; index++) {
                tabs.add(layout.tab(index, HoloPage.values().length));
            }
            List<HoloLayout.Box> commands = new ArrayList<>();
            for (int index = 0; index < 7; index++) {
                commands.add(layout.command(index, 7));
            }
            for (List<HoloLayout.Box> row : List.of(tabs, commands)) {
                for (int i = 0; i < row.size(); i++) {
                    HoloLayout.Box key = row.get(i);
                    assertTrue(key.x() >= 0 && key.right() <= layout.width());
                    assertTrue(key.w() >= 54, "wide enough for its label at " + window[0] + "x" + window[1]);
                    if (i > 0) {
                        assertTrue(key.x() >= row.get(i - 1).right(), "in order, not touching");
                    }
                }
            }
            for (HoloLayout.Box tab : tabs) {
                assertTrue(tab.bottom() <= layout.bar().bottom());
            }
            for (HoloLayout.Box command : commands) {
                assertTrue(command.y() >= layout.commands().y() && command.bottom() <= layout.commands().bottom());
            }
        }
    }

    @Test
    @DisplayName("a box holds its own corner and not its far edge")
    void box() {
        HoloLayout.Box box = new HoloLayout.Box(10, 20, 30, 40);
        assertTrue(box.holds(10, 20));
        assertFalse(box.holds(40, 20));
        assertFalse(box.holds(10, 60));
        assertEquals(new HoloLayout.Box(12, 22, 26, 36), box.inset(2));
    }
}
