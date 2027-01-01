package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.tractor.TractorBeamClientState;
import dev.voidcraft.adapter.fabric.client.tractor.TractorEmitterClientState;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.CuePlay;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.tractor.TractorBeamEffects;
import dev.voidcraft.client.tractor.TractorBeamGeometry;
import dev.voidcraft.client.tractor.TractorSoundCues;
import dev.voidcraft.client.tractor.TractorSoundCues.Sound;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleScreens;
import dev.voidcraft.adapter.fabric.client.propulsion.ThrusterPlumeClientState;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.client.propulsion.ThrusterPlumeEffects;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * Plays the tractor's one-shots that {@link TractorSoundCues} picks from the server's emitter states and group events
 * (tractor v2, join item A), each where it happens: at the emitter, at the held hull, or on the beam nearest the
 * listener. A sound whose ship this client cannot place is not played at a guessed point. Client-thread confined.
 */
public final class TractorSoundClient {

    private static final TractorSoundCues CUES = new TractorSoundCues();

    private TractorSoundClient() {
    }

    /** Registers the listeners and the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        TractorEmitterClientState.onEmitters(TractorSoundClient::emitters);
        TractorEmitterClientState.cues().subscribe(heard -> {
            Minecraft client = Minecraft.getInstance();
            play(client, CUES.cue(heard.cue(), ClientShips.engine()::hides, TractorSoundClient::holding,
                    TractorEmitterClientState.tick()));
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(CUES::reset));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(CUES::reset));
    }

    private static void emitters(long ship, Map<BlockCell, TractorEmitterSample> before,
            List<TractorEmitterSample> now) {
        play(Minecraft.getInstance(), CUES.emitters(ship, before, now, ClientShips.engine().hides(ship),
                TractorEmitterClientState.tick()));
    }

    /** One client tick: the beams that land now, the held ships' engines, the seat's own designation. */
    public static void tick(Minecraft client) {
        if (client.level == null) {
            return;
        }
        long tick = TractorEmitterClientState.tick();
        play(client, CUES.due(tick, (ship, cell) -> TractorEmitterClientState.emitters()
                .phaseOf(ship, cell, tick).beamOut(), ClientShips.engine()::hides));
        Map<Long, TractorSoundCues.Holder> held = new HashMap<>();
        for (TractorBeamEffects.Beam beam
                : TractorBeamClientState.effects().beams(TractorBeamClientState.tick(), 0.0)) {
            if (!beam.ending()) {
                ModelPoint at = beam.sample().emitter();
                held.putIfAbsent(beam.sample().targetId(), new TractorSoundCues.Holder(beam.sourceId(),
                        new BlockCell((int) Math.floor(at.x()), (int) Math.floor(at.y()), (int) Math.floor(at.z()))));
            }
        }
        Set<Long> burning = new HashSet<>();
        for (ThrusterPlumeEffects.ShipExhaust exhaust
                : ThrusterPlumeClientState.effects().freshExhaust(ThrusterPlumeClientState.tick())) {
            if (exhaust.plumes().stream().anyMatch(plume -> plume.intensity() > 0.0)) {
                burning.add(exhaust.shipId());
            }
        }
        play(client, CUES.fight(tick, held, burning, ClientShips.engine()::hides));
        // SEEK is the seat's own: heard only at a console that aims the beams, from its own sensor report.
        if (ConsoleScreens.aimsTractors(client.screen)) {
            play(client, CUES.seek(ScienceClientState.current().flatMap(report -> report.solution())
                    .map(TargetSolutionProjection::contact).map(token -> OptionalLong.of(token.value()))
                    .orElse(OptionalLong.empty()), tick));
        } else {
            CUES.unseated();
        }
    }

    /** Whether a beam of the one ship holds the other now, as the beams drawn say. */
    private static boolean holding(long source, long target) {
        return TractorBeamClientState.effects().beams(TractorBeamClientState.tick(), 0.0).stream()
                .anyMatch(beam -> !beam.ending() && beam.sourceId() == source && beam.sample().targetId() == target);
    }

    private static void play(Minecraft client, List<Sound> sounds) {
        if (sounds.isEmpty() || client.level == null) {
            return;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        Vec3 camera = client.gameRenderer.getMainCamera().getPosition();
        Vector3d listener = new Vector3d(camera.x, camera.y, camera.z);
        for (Sound sound : sounds) {
            Optional<Vector3d> at = where(client, sound, listener);
            if (at.isEmpty()) {
                continue;
            }
            Optional<CuePlay> plan = switch (sound.cue()) {
                case TRACTOR_CHARGE -> CombatAudio.tractorCharge(sound.ticks(), false, accessibility);
                case TRACTOR_CHARGE_QUICK -> CombatAudio.tractorCharge(sound.ticks(), true, accessibility);
                default -> CombatAudio.tractorCue(sound.cue(), accessibility);
            };
            CombatAudioClient.play(client.level, plan, at.get());
        }
    }

    private static Optional<Vector3d> where(Minecraft client, Sound sound, Vector3d listener) {
        if (sound.where() == TractorSoundCues.Where.LISTENER) {
            return Optional.of(new Vector3d(listener));
        }
        Optional<Matrix4dc> source = ClientShips.engine().renderShipToWorld(client.level, sound.sourceId());
        if (source.isEmpty()) {
            return Optional.empty();
        }
        ModelPoint emitter = sound.emitter().centreInModel();
        Vector3d atEmitter = source.get().transformPosition(new Vector3d(emitter.x(), emitter.y(), emitter.z()));
        if (sound.where() == TractorSoundCues.Where.EMITTER) {
            return Optional.of(atEmitter);
        }
        for (TractorBeamEffects.Beam beam : TractorBeamClientState.effects().beams(TractorBeamClientState.tick(),
                0.0)) {
            if (beam.sourceId() != sound.sourceId() || !beam.sample().emitter().equals(emitter)) {
                continue;
            }
            Optional<Matrix4dc> target = ClientShips.engine().renderShipToWorld(client.level,
                    beam.sample().targetId());
            if (target.isEmpty()) {
                break;
            }
            Vector3d[] ends = TractorBeamGeometry.worldEnds(source.get(), target.get(), beam.sample());
            return Optional.of(sound.where() == TractorSoundCues.Where.HULL ? ends[1]
                    : TractorBeamGeometry.nearestPointOnBeam(ends[0], ends[1], listener));
        }
        if (sound.where() == TractorSoundCues.Where.HULL && sound.targetId() != 0L) {
            // No beam on her any more (her lamps after a release): the middle of her hull.
            Optional<Vector3d> hull = middleOf(client, sound.targetId());
            if (hull.isPresent()) {
                return hull;
            }
        }
        // The beam is gone already (a snap, a release): it is heard where it left.
        return Optional.of(atEmitter);
    }

    private static Optional<Vector3d> middleOf(Minecraft client, long ship) {
        Optional<Matrix4dc> toWorld = ClientShips.engine().renderShipToWorld(client.level, ship);
        return ClientShips.engine().blockExtent(client.level, ship).flatMap(box -> toWorld.map(matrix ->
                matrix.transformPosition(new Vector3d((box.min().x() + box.max().x() + 1) * 0.5,
                        (box.min().y() + box.max().y() + 1) * 0.5, (box.min().z() + box.max().z() + 1) * 0.5))));
    }
}
