package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Keeping a distant destination loaded (plan section 7): the hold's bounds, its release and its lapse. */
class TransportWorldHoldTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    private static TransportLoadHold.Key key(long core) {
        return new TransportLoadHold.Key(new ShipKey(1), new ComponentKey(core));
    }

    @Test
    @DisplayName("9 chunks a hold, 64 a server: the eighth hold is refused, an existing one still renews")
    void bounds() {
        TransportLoadHoldBook book = new TransportLoadHoldBook();
        for (int core = 1; core <= TransportLoadHoldBook.MAX_HOLDS; core++) {
            assertTrue(book.hold(key(core), SPACE, new WorldPoint(core * 1000.0, 64, 0), 40).held());
        }
        assertEquals(63, book.chunksHeld());
        assertTrue(book.chunksHeld() <= TransportLoadHold.MAX_CHUNKS_PER_SERVER);
        TransportLoadHoldBook.Decision refused = book.hold(key(99), SPACE, new WorldPoint(0, 64, 0), 40);
        assertFalse(refused.held(), "the server's bound is spent");
        assertTrue(refused.place().isEmpty());
        assertTrue(book.hold(key(1), SPACE, new WorldPoint(1000, 64, 0), 80).held(), "a renewal is not a new hold");
    }

    @Test
    @DisplayName("a hold that moves with its destination lifts the chunk it left; a release lifts it once")
    void movesAndReleases() {
        TransportLoadHoldBook book = new TransportLoadHoldBook();
        TransportLoadHoldBook.Decision first = book.hold(key(1), SPACE, new WorldPoint(5, 64, 5), 40);
        assertEquals(Optional.of(new TransportLoadHoldBook.Centre(SPACE, 0, 0)), first.place());
        TransportLoadHoldBook.Decision moved = book.hold(key(1), SPACE, new WorldPoint(-20, 64, 40), 41);
        assertEquals(Optional.of(new TransportLoadHoldBook.Centre(SPACE, -2, 2)), moved.place());
        assertEquals(Optional.of(new TransportLoadHoldBook.Centre(SPACE, 0, 0)), moved.lift());
        assertEquals(Optional.of(new TransportLoadHoldBook.Centre(SPACE, -2, 2)), book.release(key(1)));
        assertEquals(Optional.empty(), book.release(key(1)), "released once");
        assertEquals(0, book.chunksHeld());
    }

    @Test
    @DisplayName("two holds on one chunk: the first released keeps the ticket for the second")
    void sharedCentre() {
        TransportLoadHoldBook book = new TransportLoadHoldBook();
        book.hold(key(1), SPACE, new WorldPoint(3, 64, 3), 40);
        book.hold(key(2), SPACE, new WorldPoint(9, 64, 9), 40);
        assertEquals(Optional.empty(), book.release(key(1)), "still held by the other");
        assertEquals(Optional.of(new TransportLoadHoldBook.Centre(SPACE, 0, 0)), book.release(key(2)));
    }

    @Test
    @DisplayName("a hold not renewed lapses, so nothing stays held after a crash or a lost release")
    void lapses() {
        TransportLoadHoldBook book = new TransportLoadHoldBook();
        book.hold(key(1), SPACE, new WorldPoint(0, 64, 0), 40);
        book.hold(key(2), SPACE, new WorldPoint(100, 64, 0), 60);
        assertTrue(book.lapse(40).isEmpty(), "held through its last tick");
        assertEquals(List.of(new TransportLoadHoldBook.Centre(SPACE, 0, 0)), book.lapse(41));
        assertEquals(1, book.holds());
        assertEquals(List.of(new TransportLoadHoldBook.Centre(SPACE, 6, 0)), book.lapse(61));
        assertEquals(0, book.holds());
    }
}
