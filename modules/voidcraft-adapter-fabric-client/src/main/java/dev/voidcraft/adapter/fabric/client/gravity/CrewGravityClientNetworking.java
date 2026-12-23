package dev.voidcraft.adapter.fabric.client.gravity;

import dev.voidcraft.adapter.fabric.gravity.CrewGravityPacket;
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
        // A login starts from nothing, here and now, before the first packet of its own is handled. The task below may
        // be lost: leaving by the menu empties the client's queue right after the connection closes
        // (Minecraft.clearLevel).
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> CrewGravityClient.reset());
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(CrewGravityClient::reset));
    }
}
