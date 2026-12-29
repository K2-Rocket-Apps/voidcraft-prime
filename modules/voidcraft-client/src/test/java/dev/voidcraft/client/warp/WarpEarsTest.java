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
    @DisplayName("five ships coming are five sounds, together no louder than one")
    void fiveShips() {
        WarpEars<String> ears = new WarpEars<>();
        double loudest = 0;
        for (int i = 0; i < 5; i++) {
            WarpEars.Due due = ears.hear(event(Warp.EventKind.ARRIVE, i * 90), 10 + i * 0.2, Place.OUTSIDE, null);
            assertNotNull(due, "ship " + i);
            assertTrue(i == 0 || due.volume() < loudest, "each that joins starts softer");
            loudest = due.volume();
        }
        assertEquals(1 / Math.sqrt(5), loudest, 1e-9);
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
    @DisplayName("a transwarp's far end is heard cracking, then she is heard coming out, once each and full")
    void crackThenBurst() {
        WarpEars<String> ears = new WarpEars<>();
        assertEquals(Cue.OPENING, ears.hear(event(Warp.EventKind.OPENING, 0), 10, Place.OUTSIDE, null).cue());
        assertNull(ears.hear(event(Warp.EventKind.OPENING, 0), 11, Place.OUTSIDE, null));
        WarpEars.Due out = ears.hear(event(Warp.EventKind.ARRIVE, 0), 12.4, Place.OUTSIDE, null);
        assertEquals(Cue.COMING, out.cue());
        assertEquals(1, out.volume(), 1e-9);
    }
}
