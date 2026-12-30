package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.EngineeringConsoleLayout.Rect;
import dev.voidcraft.model.celestial.CelestialKey;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The page of the survey ahead fits the smallest screen, and draws a place in the same spot every time. */
class WarpSurveyLayoutTest {

    private static CelestialKey key(String path) {
        return new CelestialKey("voidcraft", path);
    }

    @Test
    @DisplayName("on a 427 by 240 screen all of it is on the panel and nothing lies on anything else")
    void everythingHasItsOwnPlace() {
        assertTrue(WarpSurveyLayout.WIDTH <= 427 && WarpSurveyLayout.HEIGHT <= 240);
        WarpSurveyLayout layout = WarpSurveyLayout.of();
        List<Rect> parts = new ArrayList<>(layout.instruments());
        parts.addAll(layout.finds());
        parts.addAll(List.of(layout.back(), layout.view(), layout.heading(), layout.foot()));
        for (int i = 0; i < parts.size(); i++) {
            Rect part = parts.get(i);
            assertTrue(part.x() >= WarpSurveyLayout.EDGE && part.y() >= 0
                    && part.right() <= WarpSurveyLayout.WIDTH - WarpSurveyLayout.EDGE
                    && part.bottom() <= WarpSurveyLayout.HEIGHT - WarpSurveyLayout.EDGE, part + " is on the panel");
            for (int j = i + 1; j < parts.size(); j++) {
                assertFalse(part.overlaps(parts.get(j)), part + " lies on " + parts.get(j));
            }
        }
        assertEquals(WarpSurveyLayout.INSTRUMENTS, layout.instruments().size());
        assertEquals(WarpSurveyLayout.ROWS, layout.finds().size());
        assertEquals(layout.view().width(), layout.view().height(), "the view is round");
    }

    @Test
    @DisplayName("a system's own places are told from another system's, also when one name begins with another")
    void aPlaceBelongsToItsOwnSystem() {
        assertTrue(WarpSurveyLayout.within(key("sol"), key("sol/mars")));
        assertFalse(WarpSurveyLayout.within(key("sol"), key("sol")), "the system itself is its star");
        assertFalse(WarpSurveyLayout.within(key("sol"), key("solaris/one")));
        assertFalse(WarpSurveyLayout.within(key("sol"), new CelestialKey("other", "sol/mars")));
    }

    @Test
    @DisplayName("every orbit is clear of the star and inside the systems at the rim, and used again past the last")
    void orbitsStayInTheirRoom() {
        for (int orbit = 0; orbit < 24; orbit++) {
            double[] at = WarpSurveyLayout.body(key("sol/p" + orbit), orbit, orbit * 7.3);
            double out = Math.hypot(at[0], at[1] / WarpSurveyLayout.FLAT);
            assertEquals(WarpSurveyLayout.orbitOut(orbit), out, 1e-9);
            assertTrue(out >= 0.2 && out < 0.72, "orbit " + orbit + " is " + out + " out");
        }
        double[] star = WarpSurveyLayout.star(key("barnard"));
        assertEquals(0.78, Math.hypot(star[0], star[1]), 1e-9);
    }

    @Test
    @DisplayName("a place is drawn in the same spot every time, and names alike but for a letter stand apart")
    void aPlaceKeepsItsSpot() {
        assertArrayEquals(WarpSurveyLayout.star(key("vael")), WarpSurveyLayout.star(key("vael")));
        double[] one = WarpSurveyLayout.body(key("vael/b1"), 0, 0);
        double[] two = WarpSurveyLayout.body(key("vael/b2"), 0, 0);
        assertTrue(Math.hypot(one[0] - two[0], one[1] - two[1]) > 0.02, "they lie on each other");
    }

    @Test
    @DisplayName("the list scrolls to its last find and no farther")
    void theListScrolls() {
        assertEquals(0, WarpSurveyLayout.scrolled(-1, 20));
        assertEquals(4, WarpSurveyLayout.scrolled(9, WarpSurveyLayout.ROWS + 4));
        assertEquals(0, WarpSurveyLayout.scrolled(3, 2));
    }
}
