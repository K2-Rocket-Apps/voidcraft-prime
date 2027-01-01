package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import org.junit.jupiter.api.Test;

/** The break-in's clocks: what gives way does so at the tear, and all of it is over at the end. */
class BreachFilmTest {

    /** When the gap closes behind one who comes alone, and when the longest film is over. */
    private static final double SHUT = BreachFilm.Bore.shut(1);
    private static final double LAST = BreachFilm.last(Warp.Kind.NORMAL);

    @Test
    void nothingIsOpenBeforeTheTearAndAllIsHealedAfter() {
        for (double q = BreachFilm.FIRST; q < -0.12; q += 0.05) {
            assertEquals(0, BreachFilm.open(q), 1e-9);
            assertEquals(0, BreachFilm.Bore.open(q, SHUT), 1e-9);
            assertEquals(0, BreachFilm.flash(q), 1e-9);
            assertEquals(0, BreachFilm.shared(q), 1e-9);
        }
        assertTrue(BreachFilm.open(1) > 0.99);
        assertTrue(BreachFilm.Bore.open(1, SHUT) > 0.99);
        assertEquals(1, BreachFilm.flash(0), 1e-9);
        double end = BreachFilm.HEALED;
        assertEquals(0, BreachFilm.open(end), 1e-9);
        assertEquals(0, BreachFilm.Bore.open(end, SHUT), 1e-9);
        assertEquals(0, BreachFilm.Bore.seams(end, SHUT), 1e-9);
        assertEquals(0, BreachFilm.Soak.reach(end), 1e-9);
        assertEquals(1, BreachFilm.shared(end), 1e-9);
        assertEquals(1, BreachFilm.Soak.melt(end), 1e-9);
        assertEquals(0, BreachFilm.Bore.square(LAST, SHUT), 1e-9);
    }

    @Test
    void herOwnBubbleComesWithHerAndIsGoneOnceSheIsIn() {
        assertEquals(1, BreachFilm.ownLeft(-60), 1e-9);
        assertEquals(1, BreachFilm.ownLeft(-2), 1e-9);
        assertEquals(0, BreachFilm.ownLeft(1), 1e-9);
    }

    /** The Movie has those after the first at the wall half their delay sooner before their own tear. */
    @Test
    void whoeverComesLaterLeansOnTheWallForLonger() {
        for (double later : new double[] {0, 0.45, 0.85, 1.2, 1.55}) {
            double meets = -4 - later / 2;
            assertEquals(0, BreachFilm.push(meets, later), 1e-9);
            assertTrue(BreachFilm.push(meets + 0.3, later) > 0, "she leans on it from " + meets);
            assertEquals(1, BreachFilm.push(-0.15, later), 1e-9);
            assertEquals(0, BreachFilm.ripple(meets - 0.3, later), 1e-9);
            assertTrue(BreachFilm.ripple(meets, later) > 0);
            assertEquals(0, BreachFilm.crack(meets + 1.3, later), 1e-9);
            assertTrue(BreachFilm.crack(meets + 1.7, later) > 0);
            assertEquals(1, BreachFilm.ownSqueeze(meets, later), 1e-9);
            assertTrue(BreachFilm.ownSqueeze(-0.15, later) < 0.85);
        }
    }

    /** What comes to nothing falls away astern and is not simply gone. */
    @Test
    void whoeverGivesUpDropsBackFasterAndFaster() {
        assertEquals(0, BreachFilm.dropped(1), 1e-9);
        double before = 0;
        double step = 0;
        for (double much = 0.95; much >= 0; much -= 0.05) {
            double at = BreachFilm.dropped(much);
            assertTrue(at - before > step - 1e-9, "at " + much);
            step = at - before;
            before = at;
        }
        assertTrue(BreachFilm.dropped(0) > 5, "out of sight in lengths of hers");
    }

    @Test
    void theShakingBuildsKnocksOnceAndIsStillForReducedMotion() {
        assertEquals(0, BreachFilm.shake(-4.5, false), 1e-9);
        assertEquals(0.45, BreachFilm.shake(-1, false), 1e-6);
        assertEquals(1, BreachFilm.shake(0, false), 1e-6);
        assertTrue(BreachFilm.shake(3, false) < 0.01);
        for (double q = -5; q < 6; q += 0.1) {
            assertEquals(0, BreachFilm.shake(q, true), 0);
        }
    }

    @Test
    void theGapStaysOpenUntilTheLastOfThemIsThrough() {
        for (int together = 1; together <= 5; together++) {
            double shut = BreachFilm.Bore.shut(together);
            double last = dev.voidcraft.model.warp.ChaseBerths.delay(Warp.Kind.TRANSWARP, together - 1);
            assertTrue(shut >= last + 3, "it closes on the last of " + together);
            assertEquals(1, BreachFilm.Bore.open(last + 1, shut), 1e-9);
            assertEquals(0, BreachFilm.Bore.open(shut + 1.2, shut), 1e-9);
        }
    }

    @Test
    void everyCurveIsFiniteAndInItsRangeHoweverEarlyOrLateItIsRead() {
        java.util.Map<String, java.util.function.DoubleUnaryOperator> unit = new java.util.LinkedHashMap<>();
        unit.put("push", q -> BreachFilm.push(q, 0));
        unit.put("ripple", q -> BreachFilm.ripple(q, 0));
        unit.put("open", BreachFilm::open);
        unit.put("flash", BreachFilm::flash);
        unit.put("strain", BreachFilm::strain);
        unit.put("ownLeft", BreachFilm::ownLeft);
        unit.put("shared", BreachFilm::shared);
        unit.put("shake", q -> BreachFilm.shake(q, false));
        unit.put("bore push", BreachFilm.Bore::push);
        unit.put("bore seams", q -> BreachFilm.Bore.seams(q, SHUT));
        unit.put("bore open", q -> BreachFilm.Bore.open(q, SHUT));
        unit.put("bore flash", BreachFilm.Bore::flash);
        unit.put("soak reach", BreachFilm.Soak::reach);
        unit.put("soak melt", BreachFilm.Soak::melt);
        unit.put("soak colour", BreachFilm.Soak::colour);
        for (double q = -40; q <= 40; q += 0.01) {
            for (java.util.Map.Entry<String, java.util.function.DoubleUnaryOperator> e : unit.entrySet()) {
                double v = e.getValue().applyAsDouble(q);
                assertTrue(v >= 0 && v <= 1, e.getKey() + " is " + v + " at " + q);
            }
            assertTrue(BreachFilm.ownSize(q) >= 1 && BreachFilm.ownSize(q) <= 1.35 + 1e-12, "own size at " + q);
            assertTrue(BreachFilm.ownSqueeze(q, 0) > 0.8 && BreachFilm.ownSqueeze(q, 0) <= 1, "squeeze at " + q);
            assertTrue(BreachFilm.Soak.tail(q) >= 1.6 && BreachFilm.Soak.tail(q) <= 2.7 + 1e-12, "tail at " + q);
            assertTrue(BreachFilm.Soak.comet(q) > 0.6 && BreachFilm.Soak.comet(q) < 1.8, "comet at " + q);
            assertTrue(BreachFilm.Bore.square(q, SHUT) >= 0 && Double.isFinite(BreachFilm.crack(q, 0)),
                    "square, crack");
        }
    }

    @Test
    void aFilmThatIsOverShowsNothingOfIt() {
        for (double q = LAST; q < 60; q += 0.25) {
            assertEquals(0, BreachFilm.push(q, 0) + BreachFilm.ripple(q, 0) + BreachFilm.open(q) + BreachFilm.strain(q)
                    + BreachFilm.ownLeft(q) + BreachFilm.Bore.push(q) + BreachFilm.Bore.seams(q, SHUT)
                    + BreachFilm.Bore.open(q, SHUT) + BreachFilm.Bore.square(q, SHUT) + BreachFilm.Soak.reach(q),
                    1e-6, "at " + q);
            assertTrue(BreachFilm.flash(q) < 1e-8 && BreachFilm.Bore.flash(q) < 1e-8 && BreachFilm.shake(q, false)
                    < 1e-8, "light and shaking at " + q);
            assertEquals(1, BreachFilm.shared(q), 1e-12);
            assertEquals(1, BreachFilm.Soak.melt(q), 1e-12);
        }
    }
}
