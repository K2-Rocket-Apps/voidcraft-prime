package dev.voidcraft.adapter.fabric.client.tactical;

import dev.voidcraft.adapter.fabric.tactical.TacticalReadinessPacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * Receives this client's own Tactical armament report; it derives nothing.
 *
 * <p>A malformed payload is dropped rather than applied, as every Voidcraft receiver does, and the
 * store is cleared at both connection boundaries so a report from a previous server can never be
 * drawn on this one.
 */
public final class TacticalReadinessClientNetworking {

    private TacticalReadinessClientNetworking() {
    }

    /** Registers the receiver and the connection-boundary resets. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                TacticalReadinessPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    TacticalReadinessPacket.Payload payload;
                    try {
                        payload = TacticalReadinessPacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> payload.report().ifPresentOrElse(
                            report -> TacticalReadinessClientState.accept(payload.shipId(), report),
                            () -> TacticalReadinessClientState.clear(payload.shipId())));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(TacticalReadinessClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(TacticalReadinessClientState::reset));
    }
}
