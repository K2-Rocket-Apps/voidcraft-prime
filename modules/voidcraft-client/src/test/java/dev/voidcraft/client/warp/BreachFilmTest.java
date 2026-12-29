package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The break-in's clocks: what gives way does so at the tear, and all of it is over at the end. */
class BreachFilmTest {

    @Test
    void nothingIsOpenBeforeTheTearAndAllIsHealedAfter() {
        for (double q = BreachFilm.FIRST; q < -0.12; q += 0.05) {
            assertEquals(0, BreachFilm.open(q), 1e-9);
            assertEquals(0, BreachFilm.Bore.open(q), 1e-9);
            assertEquals(0, BreachFilm.flash(q), 1e-9);
            assertEquals(0, BreachFilm.shared(q), 1e-9);
        }
        assertTrue(BreachFilm.open(1) > 0.99);
        assertTrue(BreachFilm.Bore.open(1) > 0.99);
        assertEquals(1, BreachFilm.flash(0), 1e-9);
        double end = BreachFilm.HEALED;
        assertEquals(0, BreachFilm.open(end), 1e-9);
        assertEquals(0, BreachFilm.Bore.open(end), 1e-9);
        assertEquals(0, BreachFilm.Bore.seams(end), 1e-9);
        assertEquals(0, BreachFilm.Soak.reach(end), 1e-9);
        assertEquals(1, BreachFilm.shared(end), 1e-9);
        assertEquals(1, BreachFilm.Soak.melt(end), 1e-9);
        assertEquals(0, BreachFilm.Bore.square(BreachFilm.LAST), 1e-9);
    }

    @Test
    void herOwnBubbleComesWithHerAndIsGoneOnceSheIsIn() {
        assertEquals(0, BreachFilm.ownLeft(BreachFilm.FIRST), 1e-9);
        assertEquals(1, BreachFilm.ownLeft(-2), 1e-9);
        assertEquals(0, BreachFilm.ownLeft(1), 1e-9);
        assertEquals(1, BreachFilm.Soak.ownLeft(0), 1e-9);
        assertEquals(0, BreachFilm.Soak.ownLeft(4), 1e-9);
    }

    @Test
    void theShakingBuildsKnocksOnceAndIsStillForReducedMotion() {
        assertEquals(0, BreachFilm.shake(-4.5, false), 1e-9);
        assertEquals(0.45, BreachFilm.shake(-1, false), 1e-6);
        assertEquals(1, BreachFilm.shake(0, false), 1e-6);
        assertTrue(BreachFilm.shake(3, false) < 0.01);
        for (double q = -5; q < 6; q += 0.1) {
            assertEquals(0, BreachFilm.shake(q, true), 0);
            assertEquals(0, BreachFilm.Bore.roll(q, true), 0);
            assertEquals(0, BreachFilm.Soak.roll(q, true), 0);
        }
    }

    @Test
    void sheIsLevelAgainWhenSheReachesHerPlace() {
        assertEquals(0, BreachFilm.Bore.roll(6, false), 1e-9);
        assertEquals(0, BreachFilm.Soak.roll(5.4, false), 1e-9);
    }

    @Test
    void everyCurveIsFiniteAndInItsRangeHoweverEarlyOrLateItIsRead() {
        java.util.Map<String, java.util.function.DoubleUnaryOperator> unit = new java.util.LinkedHashMap<>();
        unit.put("push", BreachFilm::push);
        unit.put("ripple", BreachFilm::ripple);
        unit.put("open", BreachFilm::open);
        unit.put("flash", BreachFilm::flash);
        unit.put("strain", BreachFilm::strain);
        unit.put("ownLeft", BreachFilm::ownLeft);
        unit.put("shared", BreachFilm::shared);
        unit.put("shake", q -> BreachFilm.shake(q, false));
        unit.put("bore push", BreachFilm.Bore::push);
        unit.put("bore seams", BreachFilm.Bore::seams);
        unit.put("bore open", BreachFilm.Bore::open);
        unit.put("bore flash", BreachFilm.Bore::flash);
        unit.put("soak reach", BreachFilm.Soak::reach);
        unit.put("soak melt", BreachFilm.Soak::melt);
        unit.put("soak colour", BreachFilm.Soak::colour);
        unit.put("soak ownLeft", BreachFilm.Soak::ownLeft);
        for (double q = -40; q <= 40; q += 0.01) {
            for (java.util.Map.Entry<String, java.util.function.DoubleUnaryOperator> e : unit.entrySet()) {
                double v = e.getValue().applyAsDouble(q);
                assertTrue(v >= 0 && v <= 1, e.getKey() + " is " + v + " at " + q);
            }
            assertTrue(BreachFilm.ownSize(q) >= 1 && BreachFilm.ownSize(q) <= 1.35 + 1e-12, "own size at " + q);
            assertTrue(BreachFilm.ownSqueeze(q) > 0.8 && BreachFilm.ownSqueeze(q) <= 1, "squeeze at " + q);
            assertTrue(BreachFilm.Soak.ownLength(q) >= 1 && BreachFilm.Soak.ownLength(q) <= 1.5 + 1e-12, "length");
            assertTrue(BreachFilm.Bore.square(q) >= 0 && Double.isFinite(BreachFilm.crack(q)), "square, crack");
            assertTrue(Double.isFinite(BreachFilm.Bore.roll(q, false)) && Double.isFinite(BreachFilm.Soak.roll(q,
                    false)), "roll at " + q);
        }
    }

    @Test
    void aFilmThatIsOverShowsNothingOfIt() {
        for (double q = BreachFilm.LAST; q < 60; q += 0.25) {
            assertEquals(0, BreachFilm.push(q) + BreachFilm.ripple(q) + BreachFilm.open(q) + BreachFilm.strain(q)
                    + BreachFilm.ownLeft(q) + BreachFilm.Bore.push(q) + BreachFilm.Bore.seams(q)
                    + BreachFilm.Bore.open(q) + BreachFilm.Bore.square(q) + BreachFilm.Soak.reach(q)
                    + BreachFilm.Soak.ownLeft(q) + BreachFilm.Bore.roll(q, false) + BreachFilm.Soak.roll(q, false),
                    1e-6, "at " + q);
            assertTrue(BreachFilm.flash(q) < 1e-8 && BreachFilm.Bore.flash(q) < 1e-8 && BreachFilm.shake(q, false)
                    < 1e-8, "light and shaking at " + q);
            assertEquals(1, BreachFilm.shared(q), 1e-12);
            assertEquals(1, BreachFilm.Soak.melt(q), 1e-12);
        }
    }
}
