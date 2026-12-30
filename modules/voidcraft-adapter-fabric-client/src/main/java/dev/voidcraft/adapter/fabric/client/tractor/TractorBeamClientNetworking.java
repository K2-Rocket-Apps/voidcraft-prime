package dev.voidcraft.adapter.fabric.client.tractor;

import dev.voidcraft.adapter.fabric.tractor.TractorBeamPacket;
import dev.voidcraft.client.tractor.TractorBeamEffects;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

/**
 * Receives one ship's authoritative tractor beams (ADR-0073) and hands them to the store the renderer
 * draws from.
 *
 * <p>Thin, like {@code ThrusterPlumeClientNetworking}: the decoder has already dropped anything
 * malformed, and nothing on this path decides whether a beam holds, how hard it works, or why it
 * ended. Since tractor v2 it plays no sound: the fire, the latch, the snap and the release are the
 * emitters' states and the group events' ({@code TractorSoundClient}), so a beam's latch and break are
 * not heard twice.
 */
public final class TractorBeamClientNetworking {

    private TractorBeamClientNetworking() {
    }

    /** Registers the beam receiver and the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                TractorBeamPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    TractorBeamPacket.Payload payload = TractorBeamPacket.read(buf);
                    client.execute(() -> apply(client, payload));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(TractorBeamClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(TractorBeamClientState::reset));
    }

    private static void apply(Minecraft client, TractorBeamPacket.Payload payload) {
        if (client.level == null) {
            return;
        }
        TractorBeamClientState.effects().accept(payload.sourceId(), payload.beams(), TractorBeamClientState.tick());
    }
}
