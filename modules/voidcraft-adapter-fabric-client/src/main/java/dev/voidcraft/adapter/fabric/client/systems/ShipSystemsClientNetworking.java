package dev.voidcraft.adapter.fabric.client.systems;

import dev.voidcraft.adapter.fabric.systems.ShipSystemsPacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * Receives this client's own Captain seat's whole-ship systems display; it derives nothing.
 *
 * <p>A malformed payload is dropped rather than applied, as every Voidcraft receiver does, and the
 * store is cleared at both connection boundaries so a projection from a previous server can never be
 * drawn on this one.
 */
public final class ShipSystemsClientNetworking {

    private ShipSystemsClientNetworking() {
    }

    /** Registers the receiver and the connection-boundary resets. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                ShipSystemsPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    ShipSystemsPacket.Payload payload;
                    try {
                        payload = ShipSystemsPacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> payload.projection().ifPresentOrElse(
                            projection -> ShipSystemsClientState.accept(payload.shipId(), projection),
                            () -> ShipSystemsClientState.clear(payload.shipId())));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(ShipSystemsClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(ShipSystemsClientState::reset));
    }
}
