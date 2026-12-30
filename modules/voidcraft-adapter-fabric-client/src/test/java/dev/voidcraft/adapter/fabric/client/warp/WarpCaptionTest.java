package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The words over the picture: when they show, how they count, and that they fit. */
class WarpCaptionTest {

    @Test
    void theyEaseInHoldAndEaseOut() {
        assertEquals(0, WarpCaption.shown(0, 8));
        assertEquals(1, WarpCaption.shown(1, 7), 1e-9);
        assertEquals(0, WarpCaption.shown(8, 0));
        assertTrue(WarpCaption.shown(7.7, 0.3) < WarpCaption.shown(7.5, 0.5));
    }

    @Test
    void theSecondsToContactGoOnCounting() {
        assertEquals("Contact in 17 s", WarpCaption.counted("Contact in 17 s", 0.4));
        assertEquals("Contact in 12 s", WarpCaption.counted("Contact in 17 s", 5.2));
        assertEquals("Hold on. Contact in 1 s.", WarpCaption.counted("Hold on. Contact in 3 s.", 60));
        assertEquals("You go after her in 5 s.", WarpCaption.counted("You go after her in 5 s.", 3));
        assertEquals("", WarpCaption.counted("", 3));
    }

    /** A scenario's words say it already, and a breach has the ship's own alert: nothing is said twice. */
    @Test
    void theClosingWarningStandsOnlyWhereNothingElseSaysIt() {
        var closing = Optional.of(new WarpBreachAlert(WarpBreachAlert.Kind.CLOSING, 2, 280, 0));
        assertEquals(closing, WarpCaption.closing(closing, false));
        assertEquals(Optional.empty(), WarpCaption.closing(closing, true));
        assertEquals(Optional.empty(), WarpCaption.closing(Optional.of(new WarpBreachAlert(
                WarpBreachAlert.Kind.BREACHED, 1, 0, 0)), false));
        assertEquals(Optional.empty(), WarpCaption.closing(Optional.empty(), false));
    }

    @Test
    void theyStandOverTheHotbarAndFitTheScreen() {
        for (int[] screen : new int[][] {{320, 240}, {427, 240}, {640, 360}, {960, 540}}) {
            for (int lines = 0; lines <= 5; lines++) {
                WarpCaption.Layout at = WarpCaption.Layout.of(screen[0], screen[1], 420, lines, false);
                assertTrue(at.titleTop() >= 48, "clear of the warp strip at the top: " + at);
                assertTrue(at.titleTop() + 9 * at.scale() <= at.lineTop(), "the title is over its line");
                assertTrue(at.lineTop() + lines * 11 <= screen[1] - 68, "over the action bar");
                assertTrue(420 * at.scale() <= screen[0], "no wider than the screen");
            }
        }
        assertEquals(2f, WarpCaption.Layout.of(640, 360, 120, 1, false).scale());
    }

    @Test
    void throughOnesOwnEyesTheyLeaveTheChatAndTheCrosshairFree() {
        for (int[] screen : new int[][] {{427, 240}, {640, 360}, {960, 540}}) {
            for (int lines = 0; lines <= 2; lines++) {
                WarpCaption.Layout at = WarpCaption.Layout.of(screen[0], screen[1], 200, lines, true);
                assertTrue(at.titleTop() >= 48, "clear of the warp strip at the top: " + at);
                assertTrue(at.titleTop() + 9 * at.scale() <= at.lineTop(), "the title is over its line");
                assertTrue(at.lineTop() + lines * 11 <= screen[1] / 2 - 8, "over the crosshair: " + at);
            }
        }
    }
}
