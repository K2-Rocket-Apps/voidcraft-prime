package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.audio.SoundSetHolder;
import dev.voidcraft.adapter.fabric.client.audio.ProjectileEventAudio;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.adapter.fabric.projectile.ProjectileSnapshotPacket;
import dev.voidcraft.adapter.fabric.time.SimulationTimescalePacket;
import dev.voidcraft.client.audio.CuePlay;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

/**
 * Receives Issue #26's two guided-weapon presentation channels and hands each decoded payload to
 * {@link ProjectileClientState}.
 *
 * <p><b>Why this class is load-bearing rather than optional.</b> {@code ProjectileBroadcast} gates
 * every send on {@code ServerPlayNetworking.canSend(player, CHANNEL)}, which is true only for a
 * client that has declared a receiver on that channel. Without the registration below, every
 * launch, impact, miss, intercept, and periodic snapshot the server commits is dropped before it
 * leaves the server — the entire presentation chain would be inert at runtime while every one of
 * its own tests still passed. This is the client half of the ADR-0022/0023 shield-impact pipeline
 * ADR-0036 Decision 1 says the projectile pipeline mirrors, and it is registered from {@code
 * VoidcraftClientBootstrap} beside {@code ShieldImpactClientNetworking.registerAll()}.
 *
 * <p><b>What it deliberately does not do.</b> It draws nothing itself: this class decodes, and
 * {@link ProjectileRenderer} — Issue #153, the follow-up ADR-0036 Decision 1 named — draws. What is
 * real here is that the data genuinely reaches the client and is genuinely held, bounded, on the
 * client thread.
 *
 * <p>Nothing here decides an outcome. Positions, velocities, and event kinds are all
 * server-committed values, handed to the presentation store unchanged.
 */
public final class ProjectileClientNetworking {

    private ProjectileClientNetworking() {
    }

    /** Plays what the committed moment sounds like, at the authoritative world position it carries. */
    private static void announce(Minecraft client, ProjectileEventPacket.Payload payload) {
        if (client.level == null) {
            return;
        }
        if (FlakFxState.shell(payload.projectileVisualId()) != null) {
            // Issue #716: a flak shell's detonation is heard through its own class's burst, from the burst packet
            // the same moment sends, so the guided round's impact and explosion would be a second, wrong sound.
            return;
        }
        for (CuePlay play : ProjectileEventAudio.plan(
                payload.eventKindOrdinal(), payload.munitionKindOrdinal(), AccessibilityHolder.get(),
                SoundSetHolder.get())) {
            CombatAudioClient.play(client.level, play, payload.worldX(), payload.worldY(), payload.worldZ());
        }
    }

    /** Registers both receivers and the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                ProjectileSnapshotPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    ProjectileSnapshotPacket.Payload payload = ProjectileSnapshotPacket.read(buf);
                    client.execute(() -> ProjectileClientState.acceptSnapshot(payload));
                });
        ClientPlayNetworking.registerGlobalReceiver(
                ProjectileEventPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    ProjectileEventPacket.Payload payload = ProjectileEventPacket.read(buf);
                    client.execute(() -> {
                        // Issue #168: a moment is heard only if the store accepted it, so what is
                        // dropped for the eye — an unknown kind, a non-finite position — is dropped
                        // for the ear too, and no sound is ever predicted.
                        if (ProjectileClientState.acceptEvent(payload)) {
                            announce(client, payload);
                        }
                    });
                });
        // Both resets are handed to the client thread rather than run inline, for the same reason
        // ShieldImpactClientNetworking hands its own over: DISCONNECT can fire from the network
        // thread, and the store is documented as client-thread confined.
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(ProjectileClientState::reset));
        // ADR-0059: the developer timescale paces the clock the stores above are sampled against.
        ClientPlayNetworking.registerGlobalReceiver(
                SimulationTimescalePacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    int thousandths = SimulationTimescalePacket.read(buf);
                    client.execute(() -> ProjectileClientState.timescale(thousandths));
                });
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(() -> {
                    ProjectileClientState.reset();
                    ProjectileClientState.resetTimescale();
                }));
    }
}
