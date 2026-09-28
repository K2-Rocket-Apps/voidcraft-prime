package dev.voidcraft.adapter.fabric.client.tractor;

import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.tractor.TractorBeamPacket;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.adapter.vs.client.tractor.TractorBeamGeometry;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.CuePlay;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.tractor.TractorBeamEffects;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * Receives one ship's authoritative tractor beams (ADR-0073), hands them to the store the renderer
 * draws from, and plays the latch and break one-shots for the transitions the store reports.
 *
 * <p>Thin, like {@code ThrusterPlumeClientNetworking}: the decoder has already dropped anything
 * malformed, and nothing on this path decides whether a beam holds, how hard it works, or why it
 * ended — the packet carries no reason and the client owns no tractor state. The cue comes from
 * {@link TractorBeamEffects#accept}'s answer and its sound from {@link CombatAudio}, which never
 * snaps for a crew's own release.
 *
 * <p>A one-shot plays at the point on the beam nearest the listener, so a crew on either hull, or
 * anyone under the beam, hears it from the beam itself. A beam whose hulls this client cannot place
 * yet is still stored, but its cue is skipped rather than played at a guessed position.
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
        List<TractorBeamEffects.Heard> heard = TractorBeamClientState.effects().accept(
                payload.sourceId(), payload.beams(), TractorBeamClientState.tick());
        if (heard.isEmpty()) {
            return;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        Vec3 listener = client.gameRenderer.getMainCamera().getPosition();
        for (TractorBeamEffects.Heard transition : heard) {
            Optional<Vector3d> at = soundPoint(client, transition, listener);
            if (at.isEmpty()) {
                continue;
            }
            Optional<CuePlay> plan = switch (transition.cue()) {
                case ENGAGED -> CombatAudio.tractorEngage(accessibility);
                case BROKE -> CombatAudio.tractorEnd(true, accessibility);
            };
            CombatAudioClient.play(client.level, plan, at.get());
        }
    }

    private static Optional<Vector3d> soundPoint(
            Minecraft client, TractorBeamEffects.Heard transition, Vec3 listener) {
        Optional<Matrix4dc> source =
                VsClientShipTransforms.renderShipToWorld(client.level, transition.sourceId());
        Optional<Matrix4dc> target =
                VsClientShipTransforms.renderShipToWorld(client.level, transition.beam().targetId());
        if (source.isEmpty() || target.isEmpty()) {
            return Optional.empty();
        }
        Vector3d[] ends = TractorBeamGeometry.worldEnds(source.get(), target.get(), transition.beam());
        return Optional.of(TractorBeamGeometry.nearestPointOnBeam(
                ends[0], ends[1], new Vector3d(listener.x, listener.y, listener.z)));
    }
}
