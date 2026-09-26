package dev.voidcraft.adapter.fabric.client.alert;

import dev.voidcraft.adapter.fabric.alert.ShipAlertPacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * Receives Issue #161 alert projections into {@link ShipAlertClientState}. A malformed packet is
 * dropped, never partially applied; there is no client ingress on this channel.
 */
public final class ShipAlertClientNetworking {

    private ShipAlertClientNetworking() {
    }

    /** Registers the receiver and the connection resets. Called once at client start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                ShipAlertPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    ShipAlertPacket.Payload payload;
                    try {
                        payload = ShipAlertPacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> payload.projection().ifPresentOrElse(
                            projection -> ShipAlertClientState.accept(payload.shipId(), projection),
                            () -> ShipAlertClientState.clear(payload.shipId())));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(ShipAlertClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(ShipAlertClientState::reset));
    }
}
