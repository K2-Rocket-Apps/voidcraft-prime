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
                            projection -> {
                                if (DecompressionClientState.accept(payload.shipId(), projection)) {
                                    announce(client, payload.shipId(), projection);
                                }
                            },
                            // The report is withdrawn when the viewer leaves their console, not when the venting
                            // stops, so what was already heard is kept: sitting down again must not replay it.
                            () -> DecompressionClientState.clear(payload.shipId())));
                });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> {
            DecompressionClientState.reset();
            CUES.reset();
        }));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            DecompressionClientState.reset();
            CUES.reset();
        }));
    }

    private static final dev.voidcraft.client.audio.DecompressionCues CUES =
            new dev.voidcraft.client.audio.DecompressionCues();

    /** A compartment the server newly reports open to vacuum is heard once, at the opening. */
    private static void announce(
            net.minecraft.client.Minecraft client, long shipId,
            dev.voidcraft.contract.atmosphere.DecompressionShipProjection projection) {
        java.util.List<dev.voidcraft.client.audio.DecompressionCues.Vent> vents = new java.util.ArrayList<>();
        java.util.Map<Long, dev.voidcraft.contract.atmosphere.DecompressionSourceProjection> byId =
                new java.util.HashMap<>();
        for (var source : projection.sources()) {
            vents.add(new dev.voidcraft.client.audio.DecompressionCues.Vent(
                    source.connectionId(), source.vacuum(), source.severity()));
            byId.putIfAbsent(source.connectionId(), source);
        }
        for (var opened : CUES.opened(shipId, vents)) {
            var source = byId.get(opened.connectionId());
            if (client.level == null || source == null) {
                continue;
            }
            dev.voidcraft.adapter.fabric.client.audio.ShipPoints.ofShip(client.level, shipId,
                    source.cellX() + 0.5, source.cellY() + 0.5, source.cellZ() + 0.5).ifPresent(at ->
                    dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient.play(client.level,
                            dev.voidcraft.client.audio.CombatAudio.decompression(opened.severity(),
                                    dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder.get(),
                                    dev.voidcraft.adapter.fabric.client.audio.SoundSetHolder.get()), at));
        }
    }
}
