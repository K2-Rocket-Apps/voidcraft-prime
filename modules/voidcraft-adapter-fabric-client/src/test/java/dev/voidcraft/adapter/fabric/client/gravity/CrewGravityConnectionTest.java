package dev.voidcraft.adapter.fabric.client.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import org.junit.jupiter.api.Test;

/**
 * Issue #513: the server believes a report of held feet only when it names as many server position packets as were sent
 * on this connection. What a disconnect queues for the client thread is thrown away when the client leaves its level
 * ({@code Minecraft.clearLevel} drops its queued tasks), so a connection may not rely on the last one's end.
 */
class CrewGravityConnectionTest {

    @Test
    void anOverhangIsStillInReachAfterBeingPushedOutAndSteppingUp() {
        double head = 1.8;
        double ceiling = 2.65;
        assertEquals(true, head + CrewGravityClient.obstacleReach(0.2) >= ceiling);
    }

    @Test
    void aNewConnectionCountsTheServersMovesFromNothing() {
        CrewGravityClientNetworking.registerAll();
        CrewGravityClient.onServerPositionPacket();
        CrewGravityClient.onServerPositionPacket();
        assertEquals(2, CrewGravityClient.positionPackets(), "counted on the last connection");

        ClientPlayConnectionEvents.JOIN.invoker().onPlayReady(null, null, null);

        assertEquals(0, CrewGravityClient.positionPackets(), "the server has sent none on this connection");
    }
}
