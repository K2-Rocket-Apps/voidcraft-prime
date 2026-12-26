package dev.voidcraft.adapter.fabric.client.gravity;

import dev.voidcraft.adapter.fabric.gravity.CrewGravityPacket;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/** Receives ADR-0079's gravity state for the local player. */
public final class CrewGravityClientNetworking {

    private CrewGravityClientNetworking() {
    }

    /** Called once from the client entry point. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(CrewGravityPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    CrewGravityPacket.Payload payload = CrewGravityPacket.read(buf);
                    client.execute(() -> CrewGravityClient.onServerState(payload));
                });
        ClientTickEvents.START_CLIENT_TICK.register(client -> CrewGravityClient.carryToPlace(client.player));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(CrewGravityClient::reset));
        // Leaving a level throws away what that queued. JOIN comes on the client thread, before any position packet.
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> CrewGravityClient.reset());
    }
}
