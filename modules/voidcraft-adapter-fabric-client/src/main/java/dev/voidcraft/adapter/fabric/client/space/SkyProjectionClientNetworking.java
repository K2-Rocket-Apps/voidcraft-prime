package dev.voidcraft.adapter.fabric.client.space;

import dev.voidcraft.adapter.fabric.space.SkyProjectionPacket;
import dev.voidcraft.contract.space.SkyProjection;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/** Receives the sky this player is shown; it computes nothing the server did not send. */
public final class SkyProjectionClientNetworking {

    private SkyProjectionClientNetworking() {
    }

    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                SkyProjectionPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    SkyProjection sky;
                    try {
                        sky = SkyProjectionPacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> SkyProjectionClientState.accept(sky));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(SkyProjectionClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(SkyProjectionClientState::reset));
    }
}
