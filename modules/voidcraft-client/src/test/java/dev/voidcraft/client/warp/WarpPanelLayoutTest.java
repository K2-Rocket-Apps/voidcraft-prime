package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.EngineeringConsoleLayout.Rect;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The warp panel fits the smallest screen, with every drive, every factor and every order a place of its own. */
class WarpPanelLayoutTest {

    private static final int[] SCREENS = {240, 270, 300, 360, 540};

    private static List<Rect> parts(WarpPanelLayout layout) {
        List<Rect> parts = new ArrayList<>(layout.drives());
        parts.addAll(layout.factors());
        parts.addAll(layout.gauges());
        parts.addAll(layout.orders());
        parts.addAll(List.of(layout.back(), layout.scanner(), layout.chase(), layout.survey(), layout.checks(),
                layout.emergency()));
        return parts;
    }

    @Test
    @DisplayName("on every screen from 427 by 240 up, all of it is on the panel and nothing lies on anything else")
    void everythingHasItsOwnPlace() {
        assertTrue(WarpPanelLayout.WIDTH <= 427);
        for (int screen : SCREENS) {
            for (int orders = 2; orders <= 6; orders++) {
                WarpPanelLayout layout = WarpPanelLayout.of(screen, 3, orders);
                assertTrue(layout.height() <= screen, "height " + layout.height() + " on " + screen);
                List<Rect> parts = parts(layout);
                for (int i = 0; i < parts.size(); i++) {
                    Rect part = parts.get(i);
                    assertTrue(part.width() > 0 && part.height() > 0, part + " has room on " + screen);
                    assertTrue(part.x() >= WarpPanelLayout.EDGE && part.right() <= WarpPanelLayout.WIDTH
                            - WarpPanelLayout.EDGE && part.y() >= 0 && part.bottom() <= layout.height(),
                            part + " is on the panel on " + screen);
                    for (int j = i + 1; j < parts.size(); j++) {
                        assertFalse(part.overlaps(parts.get(j)), part + " lies on " + parts.get(j) + " on " + screen);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("the hold key is inside the emergency box, and the gauges have room for a ring and its name")
    void theInsidesFit() {
        for (int screen : SCREENS) {
            WarpPanelLayout layout = WarpPanelLayout.of(screen, 3, 6);
            Rect box = layout.emergency();
            Rect hold = layout.hold();
            assertTrue(hold.x() > box.x() && hold.right() < box.right() && hold.y() > box.y()
                    && hold.bottom() < box.bottom(), hold + " in " + box);
            assertTrue(layout.gauges().get(0).height() >= 44, "gauges get " + layout.gauges().get(0).height());
            assertTrue(layout.checks().height() >= 44, "four checks and a heading");
            assertTrue(layout.wordsY() + 22 <= layout.gauges().get(0).y(), "two lines of words over the gauges");
        }
    }

    @Test
    @DisplayName("the panel's name keeps its room left of the keys beside it")
    void theNameHasRoom() {
        assertTrue(WarpPanelLayout.of(300, 3, 6).survey().x() >= 84, "WARP DRIVE is 62 wide from 10");
    }

    @Test
    @DisplayName("there are nine factor keys, the first right of their name and the last at the panel's edge")
    void nineFactors() {
        WarpPanelLayout layout = WarpPanelLayout.of(300, 3, 6);
        assertEquals(9, layout.factors().size());
        assertTrue(layout.factors().get(0).x() >= WarpPanelLayout.EDGE + WarpPanelLayout.FACTOR_LABEL);
        assertEquals(WarpPanelLayout.WIDTH - WarpPanelLayout.EDGE, layout.factors().get(8).right());
    }
}
