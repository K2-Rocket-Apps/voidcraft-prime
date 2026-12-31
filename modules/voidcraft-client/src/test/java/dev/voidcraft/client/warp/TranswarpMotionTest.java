package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.TranswarpMotion.Pose;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TranswarpMotionTest {

    @Test
    @DisplayName("she starts at rest where she is and moves smoothly until the hole has swallowed her")
    void goesInWithoutAJump() {
        Pose before = TranswarpMotion.departure(-3.4, 40, 1, false);
        assertEquals(0, before.along(), 1e-9);
        assertEquals(1, before.stretch(), 1e-9);
        for (double k = -3.4; k < 0.14; k += 0.005) {
            Pose now = TranswarpMotion.departure(k, 43.4 + k, 1, false);
            assertTrue(now.visible(), "seen at " + k);
            assertTrue(Math.abs(now.along() - before.along()) < 0.09, "a jump at " + k);
            before = now;
        }
        assertFalse(TranswarpMotion.departure(0.16, 40, 1, false).visible());
        assertTrue(before.along() > TranswarpMotion.HOLE_AHEAD, "through the hole before she is gone");
        assertTrue(before.stretch() > 2.2 && before.roll() > 2.5, "stretched and twisted");
    }

    @Test
    @DisplayName("she is as far from the hole as the Movie's ship is")
    void theMoviesDistance() {
        // movie.js: the hole at 3.6, her at .42(t - J), before the pull,
        // with the lunge just before the hole has her.
        assertEquals(3.6 + 0.42 * 1.2 - 0.5 * WarpMotion.ease(-1.6, 0, -0.15),
                TranswarpMotion.HOLE_AHEAD - TranswarpMotion.departure(-1.2, 0, 0, false).along(), 1e-9);
        Pose out = TranswarpMotion.arrival(1e-9, 0, 0, false);
        assertEquals(-0.9, out.along() - TranswarpMotion.HOLE_BEHIND, 1e-6);
    }

    @Test
    @DisplayName("she is thrown out of the hole behind her place and comes to rest in it")
    void comesOutToRest() {
        assertFalse(TranswarpMotion.arrival(-0.1, 40, 1, false).visible());
        double before = TranswarpMotion.arrival(0.001, 40, 0, false).along();
        for (double q = 0.02; q < 3; q += 0.02) {
            double now = TranswarpMotion.arrival(q, 40, 0, false).along();
            assertTrue(now >= before - 0.004, "back at " + q);
            before = now;
        }
        Pose rest = TranswarpMotion.arrival(TranswarpMotion.ARRIVAL_SECONDS, 40, 1, false);
        assertEquals(0, rest.along(), 1e-9);
        assertEquals(0, rest.right(), 1e-9);
        assertEquals(0, rest.roll(), 1e-9);
        assertEquals(1, rest.stretch(), 1e-6);
    }

    @Test
    @DisplayName("the way in cracks, opens, lets her through and is shut by a square of light")
    void wayIn() {
        assertFalse(TranswarpMotion.wayIn(-3.4).seen());
        assertTrue(TranswarpMotion.wayIn(-2.9).seams() > 0.3);
        assertTrue(TranswarpMotion.wayIn(-2.9).open() < 0.05);
        assertEquals(1, TranswarpMotion.wayIn(0).open(), 1e-9);
        assertEquals(0, TranswarpMotion.wayIn(1.2).open(), 1e-9);
        assertEquals(0, TranswarpMotion.wayIn(1).square(), 1e-9);
        assertTrue(TranswarpMotion.wayIn(2).square() > 2);
        assertNull(TranswarpMotion.draggedIn(-3.3));
        assertNotNull(TranswarpMotion.draggedIn(-1));
        assertNotNull(TranswarpMotion.backInPlace(0.5, true));
        assertNull(TranswarpMotion.backInPlace(-1, true));
    }

    @Test
    @DisplayName("the way out is not open before it bursts, and is shut when the arrival is over")
    void wayOut() {
        assertTrue(TranswarpMotion.wayOut(-1).seams() > 0.4);
        assertEquals(0, TranswarpMotion.wayOut(-TranswarpMotion.BURST_SECONDS).open(), 1e-9);
        assertTrue(TranswarpMotion.wayOut(0).open() > 0.99);
        assertNull(TranswarpMotion.blownOut(-0.4));
        assertNotNull(TranswarpMotion.blownOut(0));
        assertEquals(0, TranswarpMotion.wayOut(3).open(), 1e-9);
        assertEquals(0, TranswarpMotion.wayOut(3.2).seams(), 1e-9);
    }

    @Test
    @DisplayName("the flash, the shake and the breaking of the picture come at one moment")
    void oneMoment() {
        assertEquals(0, TranswarpMotion.flash(TranswarpMotion.CUT_SECONDS, Double.NaN), 1e-9);
        double after = TranswarpMotion.CUT_SECONDS + 0.01;
        assertTrue(TranswarpMotion.flash(after, Double.NaN) > 0.45);
        assertTrue(TranswarpMotion.blow(after, Double.NaN, true).thrown() > 0.38);
        assertTrue(TranswarpMotion.shake(after, Double.NaN, true) > TranswarpMotion.shake(0.09, Double.NaN, false) + 1);
        assertTrue(TranswarpMotion.flash(Double.NaN, 0.01) > 0.8);
        assertNull(TranswarpMotion.blow(Double.NaN, -0.4, true));
    }

    @Test
    @DisplayName("reduced motion takes out the twist, the stretch and the roll")
    void calm() {
        Pose in = TranswarpMotion.departure(0, 40, 1, true);
        assertEquals(1, in.stretch(), 1e-9);
        assertEquals(0, in.roll(), 1e-9);
        assertEquals(0, TranswarpMotion.arrival(0.2, 40, 1, true).along(), 1e-9);
        assertEquals(0, TranswarpMotion.underWay(40, 1, true).roll(), 1e-9);
    }
}
