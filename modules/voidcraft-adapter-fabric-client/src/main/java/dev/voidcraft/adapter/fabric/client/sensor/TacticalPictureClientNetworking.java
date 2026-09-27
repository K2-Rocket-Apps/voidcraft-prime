package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.adapter.fabric.sensor.TacticalPicturePacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/** Receives the bridge tactical picture this player is shown; it computes nothing the server did not send. */
public final class TacticalPictureClientNetworking {

    private TacticalPictureClientNetworking() {
    }

    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                TacticalPicturePacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    TacticalPicturePacket.Decoded decoded;
                    try {
                        decoded = TacticalPicturePacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> TacticalPictureClientState.accept(
                            decoded.engineShipId(), decoded.picture()));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(TacticalPictureClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(TacticalPictureClientState::reset));
    }
}
