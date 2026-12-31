package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The warp strip is never printed over the ship's alerts or the contact picture (ADR-0171 Amendment 8). */
class WarpStripPlaceTest {

    private static final int STRIP = 234;

    @Test
    void itStandsInTheMiddleWhenThatIsFree() {
        assertEquals((960 - STRIP) / 2, WarpStripPlace.left(960, STRIP, 268, 960 - 226), "a wide window");
        assertEquals((640 - STRIP) / 2, WarpStripPlace.left(640, STRIP, 0, 640), "nothing beside it");
    }

    @Test
    void itMakesWayForTheAlertsOnASmallWindow() {
        // The live run's window: 1280 pixels at GUI scale 2, the alerts 220 wide and 6 from the edge.
        int left = WarpStripPlace.left(640, STRIP, 0, 414);
        assertTrue(left + STRIP + WarpStripPlace.GAP <= 414,
                "its right edge at " + (left + STRIP) + ", alerts from 414");
        assertTrue(left >= 0, "still on the screen, at " + left);
    }

    @Test
    void itGoesUnderTheAlertsWhenThePictureIsInTheWayToo() {
        assertEquals(WarpStripPlace.NO_ROOM, WarpStripPlace.left(640, STRIP, 268, 414), "146 between the two");
        assertEquals(WarpStripPlace.NO_ROOM, WarpStripPlace.left(427, STRIP, 0, 201), "a very small window");
    }

    @Test
    void itMakesWayForThePictureToo() {
        // Without alerts there is room to the right of the picture on the same window, but not in the middle.
        int left = WarpStripPlace.left(640, STRIP, 268, 640);
        assertTrue(left >= 268 + WarpStripPlace.GAP, "at " + left + ", the picture ends at 268");
        assertTrue(left + STRIP <= 640, "still on the screen, to " + (left + STRIP));
    }

    @Test
    void theOrbitEntryOrderedWhileTheDriveCoolsStandsUnderTheStrip() {
        // Out of a jump to a planet she cools, and her pilot orders the entry (ADR-0181 D6): both at the top, middle.
        WarpStripPlace.Box strip = new WarpStripPlace.Box(203, 2, 437, 36);
        WarpStripPlace.Box entry = new WarpStripPlace.Box(120, 24, 520, 65);
        assertEquals(36 + WarpStripPlace.GAP, WarpStripPlace.clearOf(strip, entry), "its headline under the strip");
    }

    @Test
    void aPanelTheStripDoesNotTouchStaysWhereItIs() {
        WarpStripPlace.Box entry = new WarpStripPlace.Box(120, 24, 520, 65);
        assertEquals(24, WarpStripPlace.clearOf(WarpStripPlace.Box.NOTHING, entry), "no warp");
        assertEquals(24, WarpStripPlace.clearOf(new WarpStripPlace.Box(526, 2, 760, 36), entry), "beside it");
        assertEquals(24, WarpStripPlace.clearOf(new WarpStripPlace.Box(400, 120, 634, 154), entry),
                "the strip is under the alerts, further down");
    }
}
