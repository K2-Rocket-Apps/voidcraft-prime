package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.audio.SoundSetHolder;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.projectile.NullstarDetonatePacket;
import dev.voidcraft.adapter.fabric.projectile.NullstarWaveEndPacket;
import dev.voidcraft.adapter.fabric.projectile.NullstarWaveProgressPacket;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.SoundSet;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

/**
 * Receives the server's Nullstar detonate / wave-progress / wave-end packets (ADR-0151) and feeds
 * {@link NullstarFxState}; spawns the bounded break particles at the server's sampled cells (at most
 * 64 per packet) and plays the flash and shockwave sounds. Decides nothing; malformed payloads drop.
 */
public final class NullstarClientNetworking {

    private NullstarClientNetworking() {
    }

    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(NullstarDetonatePacket.CHANNEL,
                (client, handler, buf, sender) -> {
                    NullstarDetonatePacket.Payload p;
                    try {
                        p = NullstarDetonatePacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> detonate(client, p));
                });
        ClientPlayNetworking.registerGlobalReceiver(NullstarWaveProgressPacket.CHANNEL,
                (client, handler, buf, sender) -> {
                    NullstarWaveProgressPacket.Payload p;
                    try {
                        p = NullstarWaveProgressPacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> progress(client, p));
                });
        ClientPlayNetworking.registerGlobalReceiver(NullstarWaveEndPacket.CHANNEL,
                (client, handler, buf, sender) -> {
                    NullstarWaveEndPacket.Payload p;
                    try {
                        p = NullstarWaveEndPacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> NullstarFxState.end(p.projectileVisualId(), p.finalRadius()));
                });
        ClientTickEvents.END_CLIENT_TICK.register(client -> NullstarFxState.advance());
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(NullstarFxState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(NullstarFxState::reset));
    }

    private static void detonate(Minecraft client, NullstarDetonatePacket.Payload p) {
        Optional<ComponentGrade> grade = ComponentGrade.fromWireCode(p.gradeWireCode());
        if (grade.isEmpty() || !Double.isFinite(p.worldX()) || !Double.isFinite(p.worldY())
                || !Double.isFinite(p.worldZ())) {
            return;
        }
        NullstarFxState.detonate(p.projectileVisualId(), grade.get(), p.worldX(), p.worldY(), p.worldZ());
        if (client.level == null) {
            return;
        }
        float scale = switch (grade.get()) {
            case LIGHT -> 1.0f;
            case STANDARD -> 2.0f;
            case CAPITAL -> 3.0f;
            case SUPERCAPITAL -> 5.0f;
            case STRATEGIC -> 6.0f;
        };
        if (SoundSetHolder.get() == SoundSet.CLASSIC) {
            // The classic set is what this played before the Nullstar had a cue of its own.
            client.level.playLocalSound(p.worldX(), p.worldY(), p.worldZ(), SoundEvents.WARDEN_SONIC_BOOM,
                    SoundSource.BLOCKS, 4.0f * scale, 0.6f, false);
            client.level.playLocalSound(p.worldX(), p.worldY(), p.worldZ(), SoundEvents.GENERIC_EXPLODE,
                    SoundSource.BLOCKS, 6.0f * scale, 0.5f, false);
        } else {
            CombatAudio.nullstarDetonation(grade.get(), AccessibilityHolder.get()).ifPresent(play ->
                    CombatAudioClient.play(client.level, play, p.worldX(), p.worldY(), p.worldZ()));
        }
        client.level.addParticle(ParticleTypes.EXPLOSION_EMITTER, p.worldX(), p.worldY(), p.worldZ(), 0, 0, 0);
        client.level.addParticle(ParticleTypes.FLASH, p.worldX(), p.worldY(), p.worldZ(), 0, 0, 0);
    }

    private static void progress(Minecraft client, NullstarWaveProgressPacket.Payload p) {
        NullstarFxState.progress(p.projectileVisualId(), p.radius());
        if (client.level == null) {
            return;
        }
        List<Integer> c = p.sampleCoords();
        int samples = Math.min(NullstarWaveProgressPacket.MAX_SAMPLES, c.size() / 3);
        for (int i = 0; i < samples; i++) {
            double x = c.get(i * 3) + 0.5;
            double y = c.get(i * 3 + 1) + 0.5;
            double z = c.get(i * 3 + 2) + 0.5;
            client.level.addParticle(i % 4 == 0 ? ParticleTypes.EXPLOSION : ParticleTypes.LARGE_SMOKE,
                    x, y, z, 0, 0.05, 0);
        }
        if (samples > 0 && p.brokenSinceLast() > 0 && NullstarFxState.tick() % 10 == 0) {
            if (SoundSetHolder.get() == SoundSet.CLASSIC) {
                client.level.playLocalSound(c.get(0) + 0.5, c.get(1) + 0.5, c.get(2) + 0.5,
                        SoundEvents.GENERIC_EXPLODE, SoundSource.BLOCKS, 2.0f, 0.8f, false);
            } else {
                double x = c.get(0) + 0.5;
                double y = c.get(1) + 0.5;
                double z = c.get(2) + 0.5;
                CombatAudio.nullstarWave(AccessibilityHolder.get()).ifPresent(play ->
                        CombatAudioClient.play(client.level, play, x, y, z));
            }
        }
    }
}
