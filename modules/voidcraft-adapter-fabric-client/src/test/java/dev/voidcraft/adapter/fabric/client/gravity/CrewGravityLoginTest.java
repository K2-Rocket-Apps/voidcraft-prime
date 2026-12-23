package dev.voidcraft.adapter.fabric.client.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A held player's client names, in each report of their feet, how many times the server has moved them on this
 * connection; the server believes no report whose number is not its own (Issue #513).
 */
class CrewGravityLoginTest {

    @BeforeAll
    static void asTheClientStarts() {
        CrewGravityClientNetworking.registerAll();
    }

    /**
     * Leaving a server by the menu closes the connection and then empties the client's queue of tasks
     * ({@code Minecraft.clearLevel}), and the word that the connection is gone comes through that queue: it may never
     * be heard. So a login has to start from nothing by itself.
     */
    @Test
    @DisplayName("a login counts the server's moves from nothing, though nobody heard the last connection end")
    void aLoginCountsFromNothing() {
        CrewGravityClient.onServerPositionPacket();
        CrewGravityClient.onServerPositionPacket();
        assertEquals(2, CrewGravityClient.positionPackets(), "moved twice on the connection before");

        ClientPlayConnectionEvents.JOIN.invoker().onPlayReady(null, null, null);
        CrewGravityClient.onServerPositionPacket();

        assertEquals(1, CrewGravityClient.positionPackets(), "the login's own placement is this connection's first");
    }
}
