package dev.voidcraft.adapter.fabric.client.transporter.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.transporter.TransportScene;
import dev.voidcraft.adapter.fabric.client.transporter.look.TransportFilm.Picture;
import dev.voidcraft.model.transporter.TransportCycleEvent.Look;
import java.util.List;
import org.junit.jupiter.api.Test;

class TransportFilmTest {

    private static final double NEAR = 1e-6;

    private static TransportScene running(double tick, boolean committed) {
        return new TransportScene(Look.STANDARD, tick, tick, committed, -1.0, -1.0, List.of());
    }

    private static TransportScene cut(double at, double since) {
        return new TransportScene(Look.STANDARD, at + since, at + since, false, at, since, List.of());
    }

    private static Picture leaving(double tick) {
        return TransportFilm.at(running(tick, tick >= TransportFilm.COMMIT), false);
    }

    private static Picture arriving(double tick) {
        return TransportFilm.at(running(tick, tick >= TransportFilm.COMMIT), true);
    }

    @Test
    void theBodyGoesBetweenTheServersMomentsAndIsWholeAgainByFortyNine() {
        assertEquals(0.0, leaving(16.0).gone(), NEAR);
        assertEquals(0.475, leaving(23.0).gone(), NEAR);
        assertEquals(0.95, leaving(30.0).gone(), NEAR);
        assertEquals(1.0, leaving(31.0).gone(), NEAR);
        assertEquals(1.0, arriving(33.0).gone(), NEAR);
        assertEquals(0.5, arriving(41.0).gone(), NEAR);
        assertEquals(0.0, arriving(49.0).gone(), NEAR);
    }

    @Test
    void nobodyIsSeenAtBothEnds() {
        for (double tick = 0.0; tick < 60.0; tick += 0.25) {
            boolean here = leaving(tick).gone() < 1.0;
            boolean there = arriving(tick).gone() < 1.0;
            assertFalse(here && there, "tick " + tick);
        }
    }

    @Test
    void beforeTheCommitTheFarEndShowsNoFigure() {
        for (double tick = 0.0; tick < TransportFilm.COMMIT; tick += 0.5) {
            Picture far = arriving(tick);
            assertEquals(0.0, far.outline(), NEAR);
            assertEquals(0.0, far.thread(), NEAR);
            assertEquals(1.0, far.gone(), NEAR);
            assertTrue(far.power() <= 0.2, "tick " + tick);
        }
    }

    @Test
    void theColumnClosesToAThreadOnlyOnceTheServerHasMovedThem() {
        // The server is late: the clock has run past the commit, and it has said nothing.
        Picture late = TransportFilm.at(running(36.0, false), false);
        assertEquals(0.0, late.thread(), NEAR);
        assertTrue(late.power() > 0.9 && late.width() > 0.99);
        Picture moved = leaving(34.5);
        assertTrue(moved.thread() > 0.99 && moved.width() < 0.07);
        assertFalse(leaving(50.0).shows());
        assertFalse(arriving(60.0).shows());
    }

    @Test
    void aTransportThatIsCutOffOnlyEverGoesDown() {
        for (double at = 0.0; at < TransportFilm.COMMIT; at += 1.0) {
            for (boolean arriving : new boolean[] {false, true}) {
                Picture last = TransportFilm.at(running(at, false), arriving);
                for (double since = 0.0; since <= 20.0; since += 0.25) {
                    Picture now = TransportFilm.at(cut(at, since), arriving);
                    String when = "cut at " + at + ", " + since + " later";
                    assertTrue(now.power() <= last.power() + NEAR, when);
                    assertTrue(now.lamp() <= last.lamp() + NEAR, when);
                    assertTrue(now.ringLight() <= last.ringLight() + NEAR, when);
                    assertTrue(now.strands() <= last.strands() + NEAR, when);
                    assertTrue(now.gone() <= last.gone() + NEAR, when);
                    assertTrue(last.gone() - now.gone() < 0.05, when + ": the body comes back bit by bit");
                    last = now;
                }
                assertFalse(last.shows(), "cut at " + at);
                assertEquals(arriving ? 1.0 : 0.0, last.gone(), NEAR);
            }
        }
    }

    @Test
    void nothingJumpsWhileItRuns() {
        for (boolean arriving : new boolean[] {false, true}) {
            Picture last = TransportFilm.at(running(0.0, false), arriving);
            for (double tick = 0.1; tick < 60.0; tick += 0.1) {
                Picture now = TransportFilm.at(running(tick, tick >= TransportFilm.COMMIT), arriving);
                // The commit is a flash, and the one place where it may.
                if (Math.abs(tick - TransportFilm.COMMIT) > 0.15) {
                    assertEquals(last.power(), now.power(), 0.06, "power at " + tick);
                    assertEquals(last.width(), now.width(), 0.09, "width at " + tick);
                    assertEquals(last.lamp(), now.lamp(), 0.25, "lamp at " + tick);
                }
                last = now;
            }
        }
    }

    /** #1114: reduced flashes, by either page's setting, mean no peak of light as the passenger is moved. */
    @Test
    void withFlashesReducedTheRoomIsNeverLitBrighterThanTheBeamLitIt() {
        double before = TransportFilm.at(running(31.99, false), false, true).lamp();
        double brightest = 0.0;
        for (double tick = TransportFilm.COMMIT; tick < 62.0; tick += 0.1) {
            Picture from = TransportFilm.at(running(tick, true), false, true);
            Picture to = TransportFilm.at(running(tick, true), true, true);
            String when = "tick " + tick;
            assertTrue(from.lamp() <= before + NEAR, when);
            assertEquals(to.power(), to.lamp(), NEAR, when);
            assertTrue(from.thread() <= TransportFilm.SOFT_THREAD && to.thread() <= TransportFilm.SOFT_THREAD, when);
            assertTrue(from.ringLight() <= TransportFilm.SOFT_RING && to.ringLight() <= TransportFilm.SOFT_RING, when);
            assertEquals(TransportFilm.at(running(tick, true), false).gone(), from.gone(), NEAR, when);
            brightest = Math.max(brightest, leaving(tick).lamp());
        }
        assertTrue(brightest > 2.0 * before, "with flashes, the move is one");
    }

    @Test
    void withFlashesReducedNothingElseIsDifferentBeforeTheMove() {
        for (double tick = 0.0; tick < TransportFilm.COMMIT; tick += 0.5) {
            assertEquals(leaving(tick), TransportFilm.at(running(tick, false), false, true));
            assertEquals(arriving(tick), TransportFilm.at(running(tick, false), true, true));
        }
    }
}
