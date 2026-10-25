package dev.voidcraft.bootstrap.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A moment's outage of a ship's computer keeps what it holds; a longer one gives it up, once (ADR-0141 D2). */
class OutageGraceTest {

    private static final ShipKey SHIP = new ShipKey(7);

    private final Set<ShipKey> out = new HashSet<>();
    private final OutageGrace grace = new OutageGrace(ship -> !out.contains(ship));

    @Test
    @DisplayName("a computer that works holds; one out for less than the grace still holds")
    void shortOutageHolds() {
        grace.advance(100);
        assertTrue(grace.holds(SHIP));
        out.add(SHIP);
        assertTrue(grace.holds(SHIP), "the first tick out");
        grace.advance(100 + OutageGrace.GRACE_TICKS - 1);
        assertTrue(grace.holds(SHIP), "the last tick of the grace");
        out.remove(SHIP);
        grace.advance(200);
        assertTrue(grace.holds(SHIP));
        assertEquals(0, grace.size(), "working again forgets the outage");
    }

    @Test
    @DisplayName("past the grace it lets go, and keeps letting go: asking again does not start a new grace")
    void longOutageLetsGo() {
        grace.advance(100);
        out.add(SHIP);
        assertTrue(grace.holds(SHIP));
        grace.advance(100 + OutageGrace.GRACE_TICKS);
        assertFalse(grace.holds(SHIP));
        grace.advance(100 + OutageGrace.GRACE_TICKS + 5);
        assertFalse(grace.holds(SHIP), "no fresh grace for a ship still out");
    }

    @Test
    @DisplayName("before the first tick an outage is not measured: out is out")
    void noClockNoGrace() {
        out.add(SHIP);
        assertFalse(grace.holds(SHIP));
        assertEquals(0, grace.size());
    }

    @Test
    @DisplayName("an outage nobody asks about any more is forgotten, so the record stays bounded")
    void forgotten() {
        grace.advance(100);
        out.add(SHIP);
        grace.holds(SHIP);
        assertEquals(1, grace.size());
        grace.advance(100 + 601);
        assertEquals(0, grace.size());
    }
}
