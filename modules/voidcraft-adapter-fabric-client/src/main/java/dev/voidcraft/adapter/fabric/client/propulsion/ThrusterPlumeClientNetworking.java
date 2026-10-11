package dev.voidcraft.adapter.fabric.client.propulsion;

import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumePacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

/**
 * Receives one ship's authoritative exhaust and hands it to the store the renderer draws from.
 *
 * <p>Deliberately thin, and mirroring {@code WeaponFireClientNetworking}'s decode discipline: the
 * packet decoder has already dropped anything malformed, so all that is left here is to move the
 * set onto the client thread and record it against the ship it belongs to. Nothing on this path
 * re-decides whether an actuator is firing or how hard — the client owns no propulsion state to
 * decide it with, which is the architecture rule this channel exists to respect.
 *
 * <p>An empty set is not an error and is not ignored: it is how a server says a ship has stopped
 * burning, and passing it straight through is what gives {@code ThrusterPlumeEffects} its clean,
 * bounded cutoff.
 */
public final class ThrusterPlumeClientNetworking {

    private ThrusterPlumeClientNetworking() {
    }

    /** Registers the plume receiver and the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                ThrusterPlumePacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    ThrusterPlumePacket.Payload payload = ThrusterPlumePacket.read(buf);
                    client.execute(() -> apply(client, payload));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(ThrusterPlumeClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(ThrusterPlumeClientState::reset));
    }

    private static void apply(Minecraft client, ThrusterPlumePacket.Payload payload) {
        if (client.level == null) {
            return;
        }
        boolean originChanged = ThrusterPlumeClientState.effects().accept(
                payload.shipId(), payload.modelAnchor(), payload.plumes(), ThrusterPlumeClientState.tick());
        if (originChanged) {
            dev.voidcraft.adapter.fabric.client.audio.ThrusterLoopClient.forget(client, payload.shipId());
        }
    }
}
