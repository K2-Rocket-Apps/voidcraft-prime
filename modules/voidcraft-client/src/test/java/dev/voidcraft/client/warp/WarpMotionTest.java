package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.WarpMotion.Pose;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The Movie's normal-warp motion ({@code movie.js} {@code tripShip}, kind 'n'), number for number. */
class WarpMotionTest {

    private static final double EPS = 1e-9;

    @Test
    void sheStaysPutUntilTheCrouchThenTheBubbleHasFormed() {
        Pose early = WarpMotion.departure(-2.0, 0, false);
        assertEquals(0, early.along(), EPS);
        assertEquals(1, early.stretch(), EPS);
        assertTrue(early.visible());
        // The bubble fades in from 3 s to 1.3 s before the snap, the sweep from 3.1 s to 1.2 s.
        assertEquals(0, WarpMotion.departure(-3.0, 0, false).bubble(), EPS);
        assertEquals(1, WarpMotion.departure(-1.3, 0, false).bubble(), EPS);
        assertEquals(0, WarpMotion.departure(-3.1, 0, false).reveal(), EPS);
        assertEquals(1, WarpMotion.departure(-1.2, 0, false).reveal(), EPS);
        assertEquals(0.5, WarpMotion.departure(-2.15, 0, false).reveal(), EPS);
    }

    @Test
    void sheCrouchesBackATenthShorterAndShakesBeforeTheSnap() {
        Pose crouched = WarpMotion.departure(-0.05, 1.234, false);
        assertEquals(-WarpMotion.CROUCH, crouched.along(), EPS);
        assertEquals(0.9, crouched.stretch(), EPS);
        assertEquals(WarpMotion.jolt(1.234, 3) * 0.008, crouched.right(), EPS);
        assertEquals(WarpMotion.jolt(1.234, 6) * 0.008, crouched.up(), EPS);
        Pose half = WarpMotion.departure(-0.675, 0, false);
        assertEquals(-WarpMotion.CROUCH * 0.5, half.along(), EPS);
        // The engines brighten all through the spin-up, to 1.9 at the snap.
        assertEquals(1.9, WarpMotion.departure(0, 0, false).engines(), EPS);
        assertEquals(1.0, WarpMotion.departure(-3, 0, false).engines(), EPS);
    }

    @Test
    void atTheSnapSheStretchesAndShootsOffBowFirstGoneInThreeTenths() {
        Pose snap = WarpMotion.departure(0, 0, false);
        assertEquals(-WarpMotion.CROUCH, snap.along(), EPS);
        assertEquals(0.9, snap.stretch(), EPS);
        Pose tenth = WarpMotion.departure(0.1, 0, false);
        assertEquals(-0.62 + 0.7 + 8.2, tenth.along(), 1e-9);
        assertEquals(0.9 + 5.2, tenth.stretch(), 1e-9);
        assertTrue(tenth.visible());
        assertFalse(WarpMotion.departure(0.3, 0, false).visible());
        assertEquals(0, WarpMotion.departure(0.31, 0, false).bubble(), EPS);
    }

    @Test
    void sheArrivesStretchedThenTheNetThrowsHerOnAndBack() {
        Pose coming = WarpMotion.arrival(-0.1, false);
        assertEquals(-(0.7 + 8.2), coming.along(), 1e-9);
        assertEquals(1 + 5.2, coming.stretch(), 1e-9);
        assertTrue(coming.visible());
        assertFalse(WarpMotion.arrival(-0.31, false).visible());
        assertEquals(0, WarpMotion.arrival(0, false).along(), EPS);
        assertEquals(0.8, WarpMotion.arrival(0, false).stretch(), EPS);
        // The bounce: thrown on past where she stops, then back behind it, then settled.
        double peak = WarpMotion.arrival(0.2, false).along();
        double back = WarpMotion.arrival(0.7, false).along();
        assertTrue(peak > 1.4 && peak < 1.6, "pushed on about one and a half of her lengths: " + peak);
        assertTrue(back < -0.5, "sprung back behind where she stops: " + back);
        assertEquals(0, WarpMotion.arrival(20, false).along(), 1e-6);
        assertEquals(WarpMotion.netZ(0.4) * 0.95, WarpMotion.arrival(0.4, false).along(), EPS);
    }

    @Test
    void theArrivalBubbleFadesAsItSwellsByTwoFifths() {
        assertEquals(1, WarpMotion.arrival(-0.1, false).bubble(), EPS);
        assertEquals(1, WarpMotion.arrival(0, false).bubble(), EPS);
        assertEquals(Math.exp(-1.9), WarpMotion.arrival(1, false).bubble(), EPS);
        assertEquals(1, WarpMotion.arrival(0, false).swell(), EPS);
        assertEquals(1.4, WarpMotion.arrival(30, false).swell(), 1e-9);
        assertEquals(1 + 0.4 * (1 - Math.exp(-3)), WarpMotion.arrival(1, false).swell(), EPS);
    }

    @Test
    void reducedMotionNeverShakesStretchesOrThrowsHer() {
        for (double k = -3; k < 2; k += 0.05) {
            Pose p = WarpMotion.departure(k, k * 7, true);
            assertEquals(0, p.right(), EPS);
            assertEquals(0, p.up(), EPS);
            assertEquals(1, p.stretch(), EPS);
            assertTrue(p.along() >= -WarpMotion.CROUCH * 0.25 - EPS && p.along() <= EPS);
            Pose a = WarpMotion.arrival(k, true);
            assertEquals(0, a.along(), EPS);
            assertEquals(1, a.stretch(), EPS);
        }
    }

    @Test
    void theNetPushIsTheMovies() {
        assertEquals(0, WarpMotion.netZ(0), EPS);
        assertEquals(0, WarpMotion.netZ(-1), EPS);
        assertEquals(2.5 * Math.exp(-0.38) * Math.sin(1.28), WarpMotion.netZ(0.2), EPS);
    }

    @Test
    void theBubbleIsHalfHerSizePlusAFifthOfHerLength() {
        // An Endeavour-like hull: 21 across, 13 high, 61 long.
        double la = WarpMotion.shipLength(21, 13, 61);
        assertEquals(61, la, EPS);
        assertEquals(27.3 * 1, WarpMotion.shipLength(21, 3, 10), EPS);
        assertEquals(17 * 1.7, WarpMotion.shipLength(5, 17, 10), EPS);
        assertArrayEquals(new double[] {10.5 + 12.2, 6.5 + 13.42, 30.5 + 14.64}, WarpMotion.bubbleRadii(21, 13, 61),
                1e-9);
        // The bow net: at least 0.62 of her length, or 1.55 times the bubble's breadth.
        assertEquals(Math.max(0.62 * 61, (10.5 + 12.2) * 1.55), WarpMotion.bowScale(21, 13, 61), 1e-9);
        // The bubble lengthens with her only once she is stretched past 1.25.
        assertEquals(10, WarpMotion.bubbleLength(10, 1.2), EPS);
        assertEquals(40, WarpMotion.bubbleLength(10, 5), EPS);
    }

    @Test
    void theBowTightensThenRings() {
        assertEquals(0, WarpMotion.tension(-2), EPS);
        assertEquals(1, WarpMotion.tension(-0.05), EPS);
        assertEquals(0.55, WarpMotion.tension(0), EPS);
        assertTrue(WarpMotion.tension(0.2) < 0, "it rings past slack");
    }

    @Test
    void sheSwaysAsTheMoviesShipsDoAndNeverJumpsIntoOrOutOfIt() {
        double[] s = WarpMotion.sway(2, false);
        assertEquals(WarpMotion.wob(1.4, 1) * 0.03, s[0], EPS);
        assertEquals(WarpMotion.wob(1.2, 2) * 0.04, s[1], EPS);
        assertEquals(WarpMotion.wob(0.9, 3) * 0.05, s[2], EPS);
        assertEquals(WarpMotion.wob(2, 5) * 0.05, s[3], EPS);
        double[] under = WarpMotion.sway(2, true);
        assertEquals(s[0] * 1.3, under[0], EPS);
        assertEquals(s[3] + 0.12 * Math.sin(0.8), under[3], EPS);
        double most = 0;
        for (double t = 0; t < 60; t += 0.05) {
            double[] deck = WarpMotion.deck(t);
            most = Math.max(most, Math.abs(deck[2]));
            assertTrue(Math.abs(deck[0]) < 0.07 && Math.abs(deck[1]) < 0.06, "the eye never reaches a wall");
            assertTrue(Math.abs(WarpMotion.deck(t + 0.05)[2] - deck[2]) < 0.003, "slow, never a jerk");
        }
        assertTrue(Math.toDegrees(most) > 2 && Math.toDegrees(most) < 4, "felt, and no more: " + most);
        assertEquals(0, WarpMotion.departureSway(-3), EPS);
        assertEquals(1, WarpMotion.departureSway(0), EPS);
        assertEquals(1, WarpMotion.arrivalSway(-0.3), EPS);
        assertEquals(0, WarpMotion.arrivalSway(WarpMotion.ARRIVAL_SECONDS), EPS);
    }

    @Test
    void theSnapRattlesThoseNearHerMost() {
        assertEquals(1.6, WarpMotion.rattle(0, 0, 100), EPS);
        assertEquals(0, WarpMotion.rattle(-1.4, 0, 100), EPS);
        assertEquals(1.5 * Math.exp(-4.5) + 0.3 * Math.exp(-1.6), WarpMotion.rattle(1, 700, 100), EPS);
        assertEquals(WarpMotion.rattle(1, 0, 100) / 2, WarpMotion.rattle(1, 1400, 100), EPS);
    }

    @Test
    void easeAndBumpAreTheMovies() {
        assertEquals(0.5, WarpMotion.ease(0, 2, 1), EPS);
        assertEquals(0.5, WarpMotion.ease(2, 0, 1), EPS);
        assertEquals(1, WarpMotion.bump(1, 0, 0.5, 2, 3), EPS);
        assertEquals(0, WarpMotion.bump(3, 0, 0.5, 2, 3), EPS);
    }

    @Test
    @DisplayName("from the bridge the bow draws away as she crouches, and she is thrown through it at the snap")
    void bowFromBridge() {
        assertEquals(0.45, WarpMotion.bowFromBridge(-2, 1, false)[2], 1e-9);
        double drawn = WarpMotion.bowFromBridge(-0.05, 1, false)[2];
        assertEquals(0.45 + 0.62, drawn, 1e-6);
        // The Movie: 7 k + 820 k squared of her lengths, so past her middle within a twentieth of a second.
        assertTrue(WarpMotion.bowFromBridge(0.04, 1, false)[2] < -0.4);
        assertEquals(0.45, WarpMotion.bowFromBridge(0.05, 1, false)[2], 1e-9);
        assertEquals(0.45, WarpMotion.bowFromBridge(0.04, 1, true)[2], 1e-9);
        assertEquals(0.95, WarpMotion.netFromBridge(0, false), 1e-9);
        assertTrue(WarpMotion.netFromBridge(0.2, false) < 0, "she is thrown on through the net");
    }

    @Test
    void oneWhoDropsOutBeforeHerDrawsAwayAheadAndIsGone() {
        org.junit.jupiter.api.Assertions.assertArrayEquals(new double[] {0, 1, 1},
                WarpMotion.outOfLane(Double.NaN, false), 0);
        org.junit.jupiter.api.Assertions.assertArrayEquals(new double[] {0, 1, 1},
                WarpMotion.outOfLane(WarpMotion.LEAVING_SECONDS, false), 0);
        double before = 0;
        for (double left = 0.79; left > 0; left -= 0.01) {
            double[] o = WarpMotion.outOfLane(left, false);
            double at = left;
            org.junit.jupiter.api.Assertions.assertTrue(o[0] > before && o[1] > 1 && o[2] == 1, () -> "at " + at);
            before = o[0];
        }
        org.junit.jupiter.api.Assertions.assertEquals(0, WarpMotion.outOfLane(0, false)[2], 0);
        org.junit.jupiter.api.Assertions.assertArrayEquals(new double[] {0, 1, 1}, WarpMotion.outOfLane(0.2, true), 0);
    }

    @Test
    void sheShakesRightUpToTheSnapAndSettlesOnlyWhenTheServerIsLate() {
        double onTime = 0;
        double before = 0;
        for (double t = 0; t < 20; t += 0.013) {
            before = Math.max(before, Math.abs(WarpMotion.departure(-0.05, t, false).right()));
            onTime = Math.max(onTime, Math.abs(WarpMotion.departure(WarpVisuals.heldClock(0.03), t, false).right()));
            Pose late = WarpMotion.departure(WarpVisuals.heldClock(1), t, false);
            assertEquals(0, late.right(), 2e-5, "held for a late server, she is not thrown about");
            assertEquals(0, late.up(), 2e-5);
        }
        assertTrue(before > 0.007 && onTime > 0.9 * before, "her last shake is hers on time: " + onTime);
    }

    @Test
    void theHeldClockRunsToTheSnapAndNeverReachesIt() {
        assertEquals(-1.5, WarpVisuals.heldClock(-1.5), EPS);
        double last = -3;
        for (double run = -3; run < 60; run += 0.007) {
            double k = WarpVisuals.heldClock(run);
            assertTrue(k >= last && k < 0, "0 is the snap itself: " + run + " gave " + k);
            last = k;
        }
    }
}
