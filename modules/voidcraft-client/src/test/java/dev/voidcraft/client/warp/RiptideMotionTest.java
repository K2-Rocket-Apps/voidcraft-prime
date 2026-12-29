package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Riptide against the bridge demo Movie's own numbers (movie.js, kind {@code 'm'}). */
class RiptideMotionTest {

    @Test
    void sheDivesThroughTheWaterAsTheJumpComes() {
        RiptideMotion.Pose rest = RiptideMotion.departure(-3.1, 0, 0, false);
        assertEquals(0, rest.along(), 1e-9);
        assertEquals(1, rest.stretch(), 1e-9);
        assertEquals(0, rest.light(), 1e-9);
        RiptideMotion.Pose jump = RiptideMotion.departure(0, 0, 0, false);
        assertEquals(RiptideMotion.WATER_AHEAD, jump.along(), 1e-9, "her middle is at the water at the jump");
        assertTrue(jump.visible());
        assertFalse(RiptideMotion.departure(0.45, 0, 0, false).visible());
        assertEquals(1, RiptideMotion.departure(-0.6, 0, 0, false).light(), 1e-9);
        assertEquals(0, jump.light(), 1e-9, "her light is gone as she goes under");
    }

    @Test
    void sheComesUpOutOfTheWaterBehindHerPlaceAndSettlesOnIt() {
        assertFalse(RiptideMotion.arrival(-0.31, 0, 0, false).visible());
        RiptideMotion.Pose up = RiptideMotion.arrival(-0.29, 0, 0, false);
        assertTrue(up.visible());
        assertTrue(up.along() < RiptideMotion.WATER_BEHIND, "she starts behind the water");
        assertTrue(RiptideMotion.arrival(0.6, 0, 0, false).along() > RiptideMotion.WATER_BEHIND);
        RiptideMotion.Pose end = RiptideMotion.arrival(RiptideMotion.ARRIVAL_SECONDS, 7, 1, false);
        assertEquals(0, end.along(), 1e-9);
        assertEquals(0, end.right(), 1e-9);
        assertEquals(1, end.stretch(), 1e-9);
    }

    @Test
    void reducedMotionNeverStretchesOrDrifts() {
        for (double q = -3; q < 3.4; q += 0.1) {
            RiptideMotion.Pose in = RiptideMotion.departure(q, q * 3, 1, true);
            RiptideMotion.Pose out = RiptideMotion.arrival(q, q * 3, 1, true);
            RiptideMotion.Pose on = RiptideMotion.underWay(q + 3, q * 3, 0, 1, true);
            for (RiptideMotion.Pose p : new RiptideMotion.Pose[] {in, out, on}) {
                assertEquals(1, p.stretch(), 1e-9);
                assertEquals(0, p.roll(), 1e-9);
                assertEquals(0, p.right(), 1e-9);
            }
        }
    }

    @Test
    void theWaterIsThereBeforeHerAndTheSplashOnlyAfter() {
        assertNull(RiptideMotion.wayIn(Double.NaN, false));
        assertNull(RiptideMotion.wayIn(-2.7, false));
        RiptideMotion.Water still = RiptideMotion.wayIn(-1, false);
        assertNotNull(still);
        assertEquals(1, still.sheet(), 1e-9);
        assertEquals(0, still.crown(), 1e-9);
        assertNull(RiptideMotion.drop(3, still));
        RiptideMotion.Water broken = RiptideMotion.wayIn(0.5, false);
        assertTrue(broken.crown() > 0.9);
        int flying = 0;
        for (int i = 0; i < RiptideMotion.DROPS; i++) {
            flying += RiptideMotion.drop(i, broken) == null ? 0 : 1;
        }
        assertTrue(flying > 100, flying + " droplets in the air");
        assertNull(RiptideMotion.wayOut(Double.NaN));
        assertTrue(RiptideMotion.wayOut(0.5).neck() > 0.9);
        assertEquals(0, RiptideMotion.wayOut(1.3).neck(), 1e-9, "it has pinched off");
    }

    @Test
    void theStreamIsTheMoviesOnItsOwnTrip() {
        assertEquals(1, RiptideMotion.stream(12, 19).stream(), 1e-9);
        assertEquals(1, RiptideMotion.stream(10.8, 20.2).join(), 1e-9);
        assertEquals(0, RiptideMotion.stream(31, 0).stream(), 1e-9);
        assertEquals(10.8, RiptideMotion.closes(31), 1e-9);
        assertEquals(9, RiptideMotion.opens(31), 1e-9);
    }

    @Test
    void aShortTripHasNoStreamAndEveryOtherHasAllOfIt() {
        assertEquals(RiptideMotion.Stream.NONE, RiptideMotion.stream(8, 8));
        assertEquals(RiptideMotion.Stream.NONE, RiptideMotion.stream(5, Double.NaN));
        assertEquals(RiptideMotion.Stream.NONE, RiptideMotion.stream(Double.NaN, 5));
        assertTrue(Double.isNaN(RiptideMotion.closes(19)));
        for (double trip : new double[] {20, 26, 31, 45, 300}) {
            double most = 0;
            for (double gone = 0; gone <= trip; gone += 0.05) {
                most = Math.max(most, RiptideMotion.stream(gone, trip - gone).stream());
            }
            assertTrue(most > 0.95, trip + " s: " + most);
            assertEquals(0, RiptideMotion.stream(0, trip).stream(), 1e-9);
            assertEquals(0, RiptideMotion.stream(trip, 0).stream(), 1e-9);
            assertTrue(RiptideMotion.closes(trip) < trip - RiptideMotion.opens(trip),
                    trip + " s: it closes before it opens");
        }
    }
}
