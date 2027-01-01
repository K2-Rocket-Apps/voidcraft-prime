package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.WarpEars.Cue;
import dev.voidcraft.client.warp.WarpEars.Place;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** One going and one coming a ship, each hers, and never a roar. */
class WarpEarsTest {

    private static Warp.Event event(Warp.EventKind kind, double x) {
        return new Warp.Event(kind, x, 64, 0, 40f, 0f, 1f);
    }

    @Test
    void twoDrivesAreHeardAndCancelledSeparatelyEvenWhenTheirSpinUpsOverlap() {
        WarpEars<String> ears = new WarpEars<>();
        var faster = new Warp.Event(Warp.EventKind.ENGAGE, 0, 64, 0, 40f, 0f, 1f, Warp.Kind.TRANSWARP);
        assertNotNull(ears.hear(faster, 10, Place.OUTSIDE, null));
        ears.started("transwarp");
        assertNotNull(ears.hear(event(Warp.EventKind.ENGAGE, 3), 10, Place.OUTSIDE, null));
        ears.started("ordinary");
        assertEquals("ordinary", ears.cancelled(event(Warp.EventKind.CANCEL, 3)));
        assertNull(ears.cancelled(event(Warp.EventKind.CANCEL, 3)));
        assertEquals(List.of("transwarp"), ears.clear());
    }

    @Test
    @DisplayName("one ship going is heard once, from her spin-up through her snap")
    void onceGoing() {
        WarpEars<String> ears = new WarpEars<>();
        assertEquals(Cue.GOING, ears.hear(event(Warp.EventKind.ENGAGE, 0), 10, Place.OUTSIDE, null).cue());
        assertNull(ears.hear(event(Warp.EventKind.DEPART, 3), 13, Place.OUTSIDE, null));
    }

    @Test
    @DisplayName("a ship that began out of range is not heard three seconds after she has gone")
    void lateGoing() {
        assertNull(new WarpEars<String>().hear(event(Warp.EventKind.DEPART, 0), 1, Place.OUTSIDE, null));
    }

    @Test
    @DisplayName("one ship coming is heard once, however often it is told")
    void onceComing() {
        WarpEars<String> ears = new WarpEars<>();
        int heard = 0;
        for (int i = 0; i < 5; i++) {
            heard += ears.hear(event(Warp.EventKind.ARRIVE, 0), 10 + i * 0.3, Place.OUTSIDE, null) == null ? 0 : 1;
        }
        assertEquals(1, heard);
    }

    @Test
    @DisplayName("five ships coming are five sounds, together never more than twice one's power")
    void fiveShips() {
        WarpEars<String> ears = new WarpEars<>();
        double loudest = 0;
        for (int i = 0; i < 5; i++) {
            WarpEars.Due due = ears.hear(event(Warp.EventKind.ARRIVE, i * 90), 10 + i * 0.2, Place.OUTSIDE, null);
            assertNotNull(due, "ship " + i);
            assertTrue(i == 0 || due.volume() < loudest, "each that joins starts softer");
            loudest = due.volume();
        }
        assertEquals(Math.sqrt(2.0 / (5 * 6)), loudest, 1e-9);
        assertEquals(1, ears.hear(event(Warp.EventKind.ARRIVE, 900), 15, Place.OUTSIDE, null).volume(), 1e-9);
    }

    @Test
    @DisplayName("her crew never hear their own ship from outside, and others stay under her")
    void ownShip() {
        WarpEars<String> ears = new WarpEars<>();
        double[] own = {2, 64, 5};
        assertNull(ears.hear(event(Warp.EventKind.ARRIVE, 0), 10, Place.ABOARD_WARPING, own));
        assertEquals(WarpEars.UNDER_OWN, ears.hear(event(Warp.EventKind.ARRIVE, 90), 10, Place.ABOARD_WARPING, own)
                .volume(), 1e-9);
        assertNull(ears.hear(event(Warp.EventKind.ARRIVE, 200), 10, Place.IN_WARP, own));
    }

    @Test
    @DisplayName("standing one ship down stops hers and leaves the others")
    void cancelOne() {
        WarpEars<String> ears = new WarpEars<>();
        ears.hear(event(Warp.EventKind.ENGAGE, 0), 10, Place.OUTSIDE, null);
        ears.started("first");
        ears.hear(event(Warp.EventKind.ENGAGE, 90), 10.5, Place.OUTSIDE, null);
        ears.started("second");
        assertEquals("first", ears.cancelled(event(Warp.EventKind.CANCEL, 1)));
        assertEquals(List.of("second"), ears.clear());
        assertNull(ears.cancelled(event(Warp.EventKind.CANCEL, 90)));
    }

    @Test
    @DisplayName("a ship heard going who is hidden since is heard no more, and the others still are")
    void hiddenSince() {
        WarpEars<String> ears = new WarpEars<>();
        ears.hear(event(Warp.EventKind.ENGAGE, 0), 10, Place.OUTSIDE, null);
        ears.started("cloaked");
        ears.hear(event(Warp.EventKind.ENGAGE, 90), 10.5, Place.OUTSIDE, null);
        ears.started("seen");
        assertEquals(List.of(), ears.silence(e -> false));
        assertEquals(List.of("cloaked"), ears.silence(e -> e.x() < 45));
        // Once is enough, and she is not heard going again for being told again.
        assertEquals(List.of(), ears.silence(e -> e.x() < 45));
        assertNull(ears.hear(event(Warp.EventKind.ENGAGE, 1), 11, Place.OUTSIDE, null));
        assertNull(ears.cancelled(event(Warp.EventKind.CANCEL, 1)));
        assertEquals(List.of("seen"), ears.clear());
    }

    @Test
    @DisplayName("a transwarp's far end is heard cracking, then she is heard coming out, once each and full")
    void crackThenBurst() {
        WarpEars<String> ears = new WarpEars<>();
        assertEquals(Cue.OPENING, ears.hear(event(Warp.EventKind.OPENING, 0), 10, Place.OUTSIDE, null).cue());
        assertNull(ears.hear(event(Warp.EventKind.OPENING, 0), 11, Place.OUTSIDE, null));
        WarpEars.Due out = ears.hear(event(Warp.EventKind.ARRIVE, 0), 12.4, Place.OUTSIDE, null);
        assertEquals(Cue.COMING, out.cue());
        assertEquals(1, out.volume(), 1e-9);
    }

    @Test
    @DisplayName("seven ships going on one tick, and coming on one: seven sounds, each once, and never a roar")
    void sevenTogether() {
        for (Warp.EventKind kind : new Warp.EventKind[] {Warp.EventKind.ENGAGE, Warp.EventKind.ARRIVE}) {
            for (Place place : new Place[] {Place.OUTSIDE, Place.ABOARD}) {
                WarpEars<String> ears = new WarpEars<>();
                double power = 0;
                double amplitude = 0;
                // The arrowhead of scenario warp 7: 90 m a rank out, 60 m a rank ahead.
                double[][] at = {{0, 0}, {90, 60}, {-90, 60}, {180, 120}, {-180, 120}, {270, 180}, {-270, 180}};
                for (int i = 0; i < at.length; i++) {
                    WarpEars.Due due = ears.hear(new Warp.Event(kind, at[i][0], 64, at[i][1], 40f, 0f, 1f), 10,
                            place, null);
                    assertNotNull(due, "ship " + i);
                    power += due.volume() * due.volume();
                    amplitude += due.volume();
                }
                double one = place == Place.OUTSIDE ? 1 : WarpEars.ABOARD;
                // The first is as loud as one ship alone; all seven together are never more than twice its power
                // (3 dB), and even started in step, their sum is under three times its level.
                assertTrue(power <= 2 * one * one + 1e-9, kind + " " + place + " power " + power);
                assertTrue(amplitude < 3 * one, kind + " " + place + " amplitude " + amplitude);
                // Told again, by any of them, no ship is heard twice.
                for (int i = 0; i < at.length; i++) {
                    assertNull(ears.hear(new Warp.Event(kind, at[i][0], 64, at[i][1], 40f, 0f, 1f), 11, place, null));
                }
            }
        }
    }
}
