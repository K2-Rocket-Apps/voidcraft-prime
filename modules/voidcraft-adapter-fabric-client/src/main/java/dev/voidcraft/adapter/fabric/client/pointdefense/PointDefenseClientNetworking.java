package dev.voidcraft.adapter.fabric.client.pointdefense;

import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseFirePacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

/**
 * Receives point-defense volleys and hands each decoded payload to {@link PointDefenseClientState}.
 *
 * <p><b>Why this class is load-bearing rather than optional.</b> {@code PointDefenseFireBroadcast}
 * gates every send on {@code ServerPlayNetworking.canSend(player, CHANNEL)}, which is true only for a
 * client that has declared a receiver on that channel. Without the registration below, every volley
 * the server commits is dropped before it leaves the server and the whole presentation chain is
 * inert at runtime while every one of its own tests still passes. It is registered from {@code
 * VoidcraftClientBootstrap}, and a wiring test fails if that call is deleted.
 *
 * <p><b>What it deliberately does not do.</b> It draws nothing itself: this class decodes, and {@link
 * PointDefenseRenderer} draws. It plays no sound — the point-defense burst cue belongs to Issue #168's
 * audio work and is not part of this change. Nothing here decides an outcome; every value is
 * server-committed and handed to the presentation store unchanged.
 */
public final class PointDefenseClientNetworking {

    private PointDefenseClientNetworking() {
    }

    /** Registers the receiver and the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                PointDefenseFirePacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    PointDefenseFirePacket.Payload payload = PointDefenseFirePacket.read(buf);
                    client.execute(() -> apply(client, payload));
                });
        // Both resets are handed to the client thread rather than run inline, for the reason
        // ProjectileClientNetworking hands its own over: DISCONNECT can fire from the network
        // thread, and the store is documented as client-thread confined.
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(PointDefenseClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(PointDefenseClientState::reset));
    }

    private static void apply(Minecraft client, PointDefenseFirePacket.Payload payload) {
        if (client.level == null) {
            return;
        }
        PointDefenseClientState.acceptVolley(payload);
    }
}
