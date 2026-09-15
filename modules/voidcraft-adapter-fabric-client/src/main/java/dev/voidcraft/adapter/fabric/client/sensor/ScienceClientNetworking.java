package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.adapter.fabric.sensor.ScienceReportPacket;
import dev.voidcraft.contract.sensor.ScienceProjection;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/** Receives this player's own Science picture; it never computes a fact the server did not send. */
public final class ScienceClientNetworking {

    private ScienceClientNetworking() {
    }

    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                ScienceReportPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    ScienceProjection report;
                    try {
                        report = ScienceReportPacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> ScienceClientState.accept(report));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(ScienceClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(ScienceClientState::reset));
    }
}
