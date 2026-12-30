package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.adapter.fabric.sensor.HullSilhouettePacket;
import dev.voidcraft.adapter.fabric.sensor.ScienceReportPacket;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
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
                    client.execute(() -> {
                        ScienceClientState.accept(report);
                        TacticalMapClient.retain(report);
                    });
                });
        ClientPlayNetworking.registerGlobalReceiver(
                dev.voidcraft.adapter.fabric.sensor.TacticalWirePacket.CHANNEL,
                (client, handler, buf, sender) -> {
                    dev.voidcraft.contract.sensor.TacticalWirePage page;
                    try {
                        page = dev.voidcraft.adapter.fabric.sensor.TacticalWirePacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> {
                        if (client.getConnection() == handler) {
                            TacticalMapClient.acceptWires(page);
                        }
                    });
                });
        ClientPlayNetworking.registerGlobalReceiver(
                dev.voidcraft.adapter.fabric.sensor.SubsystemMapPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    dev.voidcraft.contract.sensor.SubsystemMapProjection page;
                    try {
                        page = dev.voidcraft.adapter.fabric.sensor.SubsystemMapPacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> TacticalMapClient.accept(page));
                });
        // ADR-0134: a contact's exterior shell, sent once per change for the few contacts that warrant one.
        ClientPlayNetworking.registerGlobalReceiver(
                HullSilhouettePacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    HullSilhouetteProjection silhouette;
                    try {
                        silhouette = HullSilhouettePacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> HullSilhouetteClientState.accept(silhouette));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(() -> {
                    ScienceClientState.reset();
                    HullSilhouetteClientState.reset();
                    TacticalMapClient.reset();
                }));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(() -> {
                    ScienceClientState.reset();
                    HullSilhouetteClientState.reset();
                    TacticalMapClient.reset();
                }));
    }
}
