package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.tractor.TractorBeamClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.adapter.vs.client.tractor.TractorBeamGeometry;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.TractorLoopController;
import dev.voidcraft.client.audio.TractorLoopController.Command;
import dev.voidcraft.client.audio.TractorLoopController.Hum;
import dev.voidcraft.client.audio.TractorLoopController.Key;
import dev.voidcraft.client.tractor.TractorBeamEffects;
import dev.voidcraft.model.audio.CombatCue;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * Drives every tractor beam's hum from the authoritative beams the client already holds (ADR-0073
 * D5), exactly as {@link ThrusterLoopClient} drives the engine burn: it reads the same store
 * {@code TractorBeamRenderer} draws from, so the ear and the eye follow one source of truth, and
 * {@link TractorLoopController} decides the start, the sustain and the cut.
 *
 * <p>A hum sounds at the point on its beam nearest the listener, moved every tick, so it follows
 * both hulls and whoever is under the beam hears it overhead. A beam whose hulls the client cannot
 * place, or which is out of earshot, asks for no hum and its loop winds down.
 *
 * <p>Client-thread confined: the tick event and the connection hooks run on it.
 */
public final class TractorLoopClient {

    private static final TractorLoopController CONTROLLER = new TractorLoopController();
    private static final Map<Key, ThrusterLoopSoundInstance> LOOPS = new HashMap<>();

    private TractorLoopClient() {
    }

    /** Registers the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(() -> reset(client)));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(() -> reset(client)));
    }

    /**
     * Advances every hum by one client tick.
     *
     * @param client the client
     */
    public static void tick(Minecraft client) {
        if (client.level == null) {
            reset(client);
            return;
        }
        Vec3 camera = client.gameRenderer.getMainCamera().getPosition();
        Vector3d listener = new Vector3d(camera.x, camera.y, camera.z);
        List<TractorBeamEffects.Beam> beams =
                TractorBeamClientState.effects().beams(TractorBeamClientState.tick(), 0.0);
        Map<Key, Hum> hums = new HashMap<>();
        Map<Key, Vector3d> points = new HashMap<>();
        for (Map.Entry<Key, Hum> entry : TractorLoopController.humsOf(beams).entrySet()) {
            // ADR-0148: a beam from a ship hidden from this player hums for nobody.
            boolean hidden = dev.voidcraft.adapter.vs.client.defense.VsShipHide.hides(entry.getKey().sourceId());
            Optional<Vector3d> at = hidden ? Optional.empty() : pointOf(client, entry.getKey(), beams, listener);
            if (at.isEmpty() || !CombatAudio.audible(CombatCue.TRACTOR_LOOP, at.get().distanceSquared(listener))) {
                // Out of earshot or unplaceable: it must not hold one of the few hum slots against a
                // beam the viewer can hear, so it is treated like a beam the server stopped reporting.
                continue;
            }
            hums.put(entry.getKey(), entry.getValue());
            points.put(entry.getKey(), at.get());
        }
        apply(client, CONTROLLER.update(hums, AccessibilityHolder.get()), points);
    }

    /** Cuts every hum at once, for a disconnect or on joining a world. */
    static void reset(Minecraft client) {
        apply(client, CONTROLLER.stopAll(), Map.of());
        LOOPS.clear();
    }

    private static Optional<Vector3d> pointOf(
            Minecraft client, Key key, List<TractorBeamEffects.Beam> beams, Vector3d listener) {
        for (TractorBeamEffects.Beam beam : beams) {
            if (beam.ending() || beam.sourceId() != key.sourceId() || !beam.sample().emitter().equals(key.emitter())) {
                continue;
            }
            Optional<Matrix4dc> source = VsClientShipTransforms.renderShipToWorld(client.level, beam.sourceId());
            Optional<Matrix4dc> target =
                    VsClientShipTransforms.renderShipToWorld(client.level, beam.sample().targetId());
            if (source.isEmpty() || target.isEmpty()) {
                return Optional.empty();
            }
            Vector3d[] ends = TractorBeamGeometry.worldEnds(source.get(), target.get(), beam.sample());
            return Optional.of(TractorBeamGeometry.nearestPointOnBeam(ends[0], ends[1], listener));
        }
        return Optional.empty();
    }

    private static void apply(Minecraft client, List<Command> commands, Map<Key, Vector3d> points) {
        for (Command command : commands) {
            ThrusterLoopSoundInstance loop = LOOPS.get(command.key());
            Vector3d at = points.get(command.key());
            switch (command.kind()) {
                case START, SUSTAIN -> {
                    if (loop == null) {
                        if (at != null) {
                            ThrusterLoopSoundInstance started =
                                    new ThrusterLoopSoundInstance(CombatSounds.event(CombatCue.TRACTOR_LOOP));
                            started.follow(at.x, at.y, at.z, command.volume(), command.pitch());
                            LOOPS.put(command.key(), started);
                            client.getSoundManager().play(started);
                        }
                        continue;
                    }
                    if (at != null) {
                        loop.follow(at.x, at.y, at.z, command.volume(), command.pitch());
                    } else {
                        loop.follow(loop.getX(), loop.getY(), loop.getZ(), command.volume(), command.pitch());
                    }
                    // The engine can drop a loop without telling the instance (a resource reload, a
                    // zero slider); ThrusterLoopClient records why asking the engine is the only test.
                    if (!client.getSoundManager().isActive(loop)) {
                        client.getSoundManager().play(loop);
                    }
                }
                case STOP -> {
                    ThrusterLoopSoundInstance ending = LOOPS.remove(command.key());
                    if (ending != null) {
                        ending.end();
                        client.getSoundManager().stop(ending);
                    }
                }
            }
        }
    }
}
