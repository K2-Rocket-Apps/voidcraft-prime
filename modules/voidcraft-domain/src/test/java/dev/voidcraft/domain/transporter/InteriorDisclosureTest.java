package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0155 D3: which rooms of a ship each side knows, and for how long. */
class InteriorDisclosureTest {

    private static final ShipKey OURS = new ShipKey(1);
    private static final ShipKey ALLY = new ShipKey(2);
    private static final ShipKey THEIRS = new ShipKey(3);
    private static final ShipKey ENEMY = new ShipKey(4);
    private static final CompartmentId ROOM = new CompartmentId(7);
    private static final UUID OUR_CREW = new UUID(1, 1);
    private static final UUID STRANGER = new UUID(9, 9);

    private final InteriorDisclosure disclosure = new InteriorDisclosure(
            (player, ship) -> player.equals(OUR_CREW) && (ship.equals(OURS) || ship.equals(ALLY)),
            (a, b) -> a.equals(b) || Set.of(a, b).equals(Set.of(OURS, ALLY)));

    private static ShipHandle theirs(long epoch) {
        return new ShipHandle(THEIRS, new ShipEpoch(epoch));
    }

    @Test
    @DisplayName("a crew member's visit discloses the room to their side, and to nobody else")
    void visits() {
        disclosure.visited(theirs(1), ROOM, STRANGER);
        assertFalse(disclosure.disclosed(OURS, theirs(1), ROOM), "a stranger's visit tells us nothing");
        disclosure.visited(theirs(1), ROOM, OUR_CREW);
        assertEquals(Set.of(InteriorDisclosure.Cause.VISITED), disclosure.causes(OURS, theirs(1), ROOM));
        assertTrue(disclosure.disclosed(ALLY, theirs(1), ROOM), "our ally's side is ours");
        assertFalse(disclosure.disclosed(ENEMY, theirs(1), ROOM));
    }

    @Test
    @DisplayName("a scan or a beacon discloses to the scanner's side; a new incarnation starts unknown")
    void scansBeaconsAndIncarnations() {
        disclosure.scanned(theirs(1), OURS, List.of(ROOM));
        assertTrue(disclosure.causes(ALLY, theirs(1), ROOM).contains(InteriorDisclosure.Cause.SCANNED));
        disclosure.beacon(theirs(1), ALLY, ROOM);
        assertTrue(disclosure.causes(OURS, theirs(1), ROOM).contains(InteriorDisclosure.Cause.BEACON));
        assertFalse(disclosure.disclosed(OURS, theirs(2), ROOM), "rebuilt: nothing known of her");
        disclosure.scanned(theirs(2), OURS, List.of(ROOM));
        disclosure.forget(THEIRS);
        assertFalse(disclosure.disclosed(OURS, theirs(2), ROOM), "retired: forgotten");
        disclosure.scanned(theirs(2), OURS, List.of(ROOM));
        disclosure.clear();
        assertFalse(disclosure.disclosed(OURS, theirs(2), ROOM), "a match reset forgets every interior");
    }

    @Test
    @DisplayName("bounded: a room keeps at most its cap of visitors, a ship at most its cap of rooms")
    void bounded() {
        for (int i = 0; i < InteriorDisclosure.MAX_VISITORS + 5; i++) {
            disclosure.visited(theirs(1), ROOM, new UUID(5, i));
        }
        disclosure.visited(theirs(1), ROOM, OUR_CREW);
        assertFalse(disclosure.disclosed(OURS, theirs(1), ROOM), "the visitor list was full before we came");
        for (int i = 0; i < InteriorDisclosure.MAX_ROOMS + 10; i++) {
            disclosure.scanned(theirs(1), OURS, List.of(new CompartmentId(1_000 + i)));
        }
        assertFalse(disclosure.disclosed(OURS, theirs(1), new CompartmentId(1_000 + InteriorDisclosure.MAX_ROOMS)));
    }
}
