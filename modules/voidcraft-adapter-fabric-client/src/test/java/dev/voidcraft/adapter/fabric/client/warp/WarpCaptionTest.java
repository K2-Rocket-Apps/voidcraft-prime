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

    /** Her ground is late: she is still coming, and the crew must go on reading so for as long as it takes. */
    @Test
    void theWarningOfAHeldShipStaysAndCountsNothing() {
        WarpBreachAlert held = new WarpBreachAlert(WarpBreachAlert.Kind.CLOSING, 1, 0, 0);
        assertEquals(1, WarpCaption.shown(WarpCaption.age(held), WarpCaption.left(held)), 1e-9);
        assertEquals("VESSEL CLOSING IN SLIPSTREAM - CONTACT IMMINENT", held.line());
        assertEquals("voidcraft.warp.alert.closing_held", held.translationKey());
        assertEquals(0, held.args().length);
        WarpBreachAlert two = new WarpBreachAlert(WarpBreachAlert.Kind.CLOSING, 2, 0, 0);
        assertEquals("2 VESSELS CLOSING IN SLIPSTREAM - CONTACT IMMINENT", two.line());
        assertEquals("voidcraft.warp.alert.closing_held_many", two.translationKey());
        assertEquals(1, two.args().length);
        WarpBreachAlert coming = new WarpBreachAlert(WarpBreachAlert.Kind.CLOSING, 1, 100, 0);
        assertEquals(12, WarpCaption.age(coming), 1e-9);
        assertEquals(5, WarpCaption.left(coming), 1e-9);
    }

    @Test
    void theyStandOverTheHotbarAndFitTheScreen() {
        for (int[] screen : new int[][] {{320, 240}, {427, 240}, {640, 360}, {960, 540}}) {
            for (int lines = 0; lines <= 5; lines++) {
                WarpCaption.Layout at = WarpCaption.Layout.of(screen[0], screen[1], 420, lines, 0);
                assertTrue(at.titleTop() >= 48, "clear of the warp strip at the top: " + at);
                assertTrue(at.titleTop() + 9 * at.scale() <= at.lineTop(), "the title is over its line");
                assertTrue(at.lineTop() + lines * 11 <= screen[1] - 68, "over the action bar");
                assertTrue(420 * at.scale() <= screen[0], "no wider than the screen");
            }
        }
        assertEquals(2f, WarpCaption.Layout.of(640, 360, 120, 1, 0).scale());
    }

    /** The strip's checks reach further down the longer the list of them is; the words go under it, smaller. */
    @Test
    void theyStandUnderTheStripsFailingChecks() {
        assertEquals(WarpCaption.HEAD, WarpCaption.head(false, false, 0));
        assertEquals(WarpCaption.HEAD, WarpCaption.head(true, false, 0));
        assertTrue(WarpCaption.head(true, true, 0) >= 50, "clear of her sensors' line");
        for (int failing = 1; failing <= 6; failing++) {
            int foot = 39 + 10 * Math.min(4, failing);
            int head = WarpCaption.head(true, false, failing);
            assertTrue(head > foot, failing + " checks end at " + foot + ", the title starts at " + head);
            WarpCaption.Layout at = WarpCaption.Layout.of(427, 240, 200, 1, head);
            assertTrue(at.lineTop() + 11 <= 240 / 2 - 8, "and over the crosshair still: " + at);
        }
    }

    @Test
    void aNumberTooLongToCountIsLeftAsItIs() {
        String far = "Contact in 99999999999999999999 s";
        assertEquals(far, WarpCaption.counted(far, 3));
    }

    @Test
    void throughOnesOwnEyesTheyLeaveTheChatAndTheCrosshairFree() {
        for (int[] screen : new int[][] {{427, 240}, {640, 360}, {960, 540}}) {
            for (int lines = 0; lines <= 2; lines++) {
                WarpCaption.Layout at = WarpCaption.Layout.of(screen[0], screen[1], 200, lines, WarpCaption.HEAD);
                assertTrue(at.titleTop() >= 48, "clear of the warp strip at the top: " + at);
                assertTrue(at.titleTop() + 9 * at.scale() <= at.lineTop(), "the title is over its line");
                assertTrue(at.lineTop() + lines * 11 <= screen[1] / 2 - 8, "over the crosshair: " + at);
            }
        }
    }
}
