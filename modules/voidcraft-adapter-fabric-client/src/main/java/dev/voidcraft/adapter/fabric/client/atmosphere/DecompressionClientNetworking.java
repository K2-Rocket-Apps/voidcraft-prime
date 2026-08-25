package dev.voidcraft.adapter.fabric.client.atmosphere;

import dev.voidcraft.adapter.fabric.atmosphere.DecompressionStatePacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/** Receives role-scoped server state; it never computes a force, pressure, or bulkhead outcome. */
public final class DecompressionClientNetworking {

    private DecompressionClientNetworking() {
    }

    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                DecompressionStatePacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    DecompressionStatePacket.Payload payload;
                    try {
                        payload = DecompressionStatePacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> payload.projection().ifPresentOrElse(
                            projection -> DecompressionClientState.accept(
                                    payload.shipId(), projection),
                            () -> DecompressionClientState.clear(payload.shipId())));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(DecompressionClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(DecompressionClientState::reset));
    }
}
