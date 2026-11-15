package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 4.5's request limits. */
class TransportRequestLimitsTest {

    @Test
    @DisplayName("10 transporter requests a second a player; the eleventh waits for the window to slide")
    void requests() {
        TransportRequestLimits limits = new TransportRequestLimits();
        for (int i = 0; i < TransportRequestLimits.REQUESTS_PER_WINDOW; i++) {
            assertTrue(limits.admitRequest("alice", 100 + i));
        }
        assertFalse(limits.admitRequest("alice", 109), "the eleventh in a second");
        assertTrue(limits.admitRequest("bob", 109), "a limit a player");
        assertTrue(limits.admitRequest("alice", 120), "the first has left the window");
    }

    @Test
    @DisplayName("one new operation an installation every 10 ticks; another installation is its own")
    void operations() {
        TransportRequestLimits limits = new TransportRequestLimits();
        ShipKey ship = new ShipKey(1);
        assertTrue(limits.admitOperation(ship, new ComponentKey(5), 40));
        assertFalse(limits.admitOperation(ship, new ComponentKey(5), 49));
        assertTrue(limits.admitOperation(ship, new ComponentKey(6), 49));
        assertTrue(limits.admitOperation(ship, new ComponentKey(5), 50));
    }

    @Test
    @DisplayName("4 communicator requests in 5 s a player")
    void communicator() {
        TransportRequestLimits limits = new TransportRequestLimits();
        for (int i = 0; i < TransportRequestLimits.COMMUNICATOR_REQUESTS; i++) {
            assertTrue(limits.admitCommunicator("alice", i * 10));
        }
        assertFalse(limits.admitCommunicator("alice", 60));
        assertTrue(limits.admitCommunicator("alice", 100), "five seconds on");
    }
}
