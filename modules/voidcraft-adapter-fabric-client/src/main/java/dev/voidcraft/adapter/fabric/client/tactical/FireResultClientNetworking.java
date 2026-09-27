package dev.voidcraft.adapter.fabric.client.tactical;

import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.tactical.FireResultPacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * Receives this client's own Tactical seat's fire results (ADR-0064); it derives nothing.
 *
 * <p>A malformed payload is dropped rather than applied, as every Voidcraft receiver does, and the
 * store is cleared at both connection boundaries so a report from a previous server can never be
 * drawn on this one.
 */
public final class FireResultClientNetworking {

    private FireResultClientNetworking() {
    }

    /** Registers the receiver and the connection-boundary resets. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                FireResultPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    FireResultPacket.Payload payload;
                    try {
                        payload = FireResultPacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> payload.results().ifPresentOrElse(
                            results -> FireResultClientState.accept(
                                    payload.shipId(), results, ScienceClientState.tick()),
                            () -> FireResultClientState.clear(payload.shipId())));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(FireResultClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(FireResultClientState::reset));
    }
}
