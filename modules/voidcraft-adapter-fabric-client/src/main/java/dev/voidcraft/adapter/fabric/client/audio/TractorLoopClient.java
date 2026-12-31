package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.tractor.TractorBeamClientState;
import dev.voidcraft.adapter.fabric.client.tractor.TractorEmitterClientState;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.TractorLoopController;
import dev.voidcraft.client.audio.TractorLoopController.Command;
import dev.voidcraft.client.audio.TractorLoopController.Hum;
import dev.voidcraft.client.audio.TractorLoopController.Key;
import dev.voidcraft.client.tractor.TractorBeamEffects;
import dev.voidcraft.client.tractor.TractorBeamGeometry;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.space.BlockCell;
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
 * D5), exactly as {@link EngineSoundClient} drives the engine burns: it reads the same store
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
    /** The hulls the server said are docked, by (holding ship, docked ship), while a beam still holds them. */
    private static final java.util.Set<List<Long>> DOCKED = new java.util.HashSet<>();

    private TractorLoopClient() {
    }

    /** Registers the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        TractorEmitterClientState.cues().subscribe(heard -> {
            if (heard.cue().kind() == dev.voidcraft.model.tractor.TractorGroupEventKind.DOCKED) {
                DOCKED.add(List.of(heard.cue().sourceId(), heard.cue().targetId()));
            }
        });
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
        // Tractor v2: one hum a group, and its reel, push or tow beside it.
        TractorLoopController.GroupOf groups = (ship, emitter) -> TractorEmitterClientState.emitters()
                .find(ship, new BlockCell((int) Math.floor(emitter.x()), (int) Math.floor(emitter.y()),
                        (int) Math.floor(emitter.z())))
                .map(view -> view.sample().groupId()).orElse(0);
        // A docked hull stays docked while a beam of that ship holds her; she is not reeled in any more.
        DOCKED.removeIf(pair -> beams.stream().noneMatch(beam -> !beam.ending() && beam.sourceId() == pair.get(0)
                && beam.sample().targetId() == pair.get(1)));
        TractorLoopController.Docked docked = (source, target) -> DOCKED.contains(List.of(source, target));
        Map<Key, List<TractorBeamEffects.Beam>> members = TractorLoopController.groupsOf(beams, groups, docked);
        for (Map.Entry<Key, Hum> entry : TractorLoopController.loopsOf(beams, groups, docked).entrySet()) {
            // ADR-0148: a beam from or to a ship hidden from this player sounds for nobody.
            Key key = entry.getKey();
            boolean hidden = ClientShips.engine().hides(key.sourceId()) || members.getOrDefault(key, List.of()).stream()
                    .anyMatch(beam -> ClientShips.engine().hides(beam.sample().targetId()));
            Optional<Vector3d> at = hidden ? Optional.empty()
                    : pointOf(client, key, members.getOrDefault(key, List.of()), listener);
            if (at.isEmpty() || !CombatAudio.audible(key.cue(), at.get().distanceSquared(listener))) {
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
        DOCKED.clear();
    }

    /** The point of the group's beams nearest the listener; a tow is heard at the towing ship's emitter. */
    private static Optional<Vector3d> pointOf(
            Minecraft client, Key key, List<TractorBeamEffects.Beam> beams, Vector3d listener) {
        Vector3d best = null;
        for (TractorBeamEffects.Beam beam : beams) {
            Optional<Matrix4dc> source = ClientShips.engine().renderShipToWorld(client.level, beam.sourceId());
            Optional<Matrix4dc> target =
                    ClientShips.engine().renderShipToWorld(client.level, beam.sample().targetId());
            if (source.isEmpty() || target.isEmpty()) {
                continue;
            }
            Vector3d[] ends = TractorBeamGeometry.worldEnds(source.get(), target.get(), beam.sample());
            Vector3d at = key.cue() == CombatCue.TRACTOR_TOW ? ends[0]
                    : TractorBeamGeometry.nearestPointOnBeam(ends[0], ends[1], listener);
            if (best == null || at.distanceSquared(listener) < best.distanceSquared(listener)) {
                best = at;
            }
        }
        return Optional.ofNullable(best);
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
                                    new ThrusterLoopSoundInstance(CombatSounds.event(command.key().cue()));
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
                    // zero slider); EngineSoundClient records why asking the engine is the only test.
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
