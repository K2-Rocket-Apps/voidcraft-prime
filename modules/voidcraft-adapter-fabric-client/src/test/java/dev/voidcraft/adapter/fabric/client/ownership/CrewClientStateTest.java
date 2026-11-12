package dev.voidcraft.adapter.fabric.client.ownership;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Inbox and transfer-offer snapshots the pages draw. */
class CrewClientStateTest {

    @AfterEach
    void clear() {
        CrewClientState.clear();
    }

    @Test
    @DisplayName("inbox rows keep expiry and ownership offers, and clear drops both")
    void inboxKeepsExpiryAndTransfers() {
        CrewClientState.inbox(
                List.of(new CrewClientState.Invite(4L, "Hawk", "officer", "OwnA", 9_000L)),
                List.of(new CrewClientState.TransferOffer("Hawk", "OwnA")));
        assertEquals(1, CrewClientState.inbox().size());
        assertEquals(9_000L, CrewClientState.inbox().get(0).expiresAtMillis());
        assertEquals("OwnA", CrewClientState.transfers().get(0).from());
        int generation = CrewClientState.generation();
        CrewClientState.clear();
        assertTrue(CrewClientState.inbox().isEmpty());
        assertTrue(CrewClientState.transfers().isEmpty());
        assertTrue(CrewClientState.generation() > generation);
    }
}
