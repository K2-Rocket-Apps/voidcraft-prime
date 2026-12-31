package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.propulsion.ThrusterPlumeClientState;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.propulsion.ThrusterPlumeGeometry;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.audio.EngineSort;
import dev.voidcraft.client.audio.EngineSoundController;
import dev.voidcraft.client.audio.EngineSoundController.Engine;
import dev.voidcraft.client.audio.EngineSoundController.Frame;
import dev.voidcraft.client.audio.EngineSoundController.Loop;
import dev.voidcraft.client.audio.EngineSoundController.Shot;
import dev.voidcraft.client.audio.EngineSoundController.View;
import dev.voidcraft.client.propulsion.ThrusterPlumeEffects;
import dev.voidcraft.client.propulsion.ThrusterPlumeEffects.Plume;
import dev.voidcraft.client.propulsion.ThrusterPlumeEffects.ShipExhaust;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.TreeSet;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * Plays every ship's engine sounds from the authoritative exhaust the client already holds (ADR-0189).
 *
 * <p>Each client tick this reads the plume store the exhaust renderer draws from, so the ear and the eye follow one
 * source of truth: an engine sounds because the server's plume set says it applies thrust. It names each engine's
 * sort from its block, places it in the world at this one boundary, and hands the lot to {@link
 * EngineSoundController}, which decides every loop and one-shot. This class only applies the answers.
 *
 * <p>A ship the client cannot place, or one hidden from this player (ADR-0148), is told to the controller as not
 * heard: it goes quiet without a cut, and is an arrival when it is heard again. A level change, joining and leaving
 * reset it, so engines already burning afterwards start their loops with no ignite. A pause does not: the loops run on
 * through it and after it, as they were, until the server's word on each ship is fresh again.
 *
 * <p>Client-thread confined: the tick event and the connection hooks run on it.
 */
public final class EngineSoundClient {

    private static final double SECONDS_PER_TICK = 0.05;
    private static final EngineSoundController CONTROLLER = new EngineSoundController(new Random());
    private static final Map<Key, ThrusterLoopSoundInstance> LOOPS = new HashMap<>();

    private static ClientLevel heardLevel;
    private static boolean paused;

    private record Key(long shipId, EngineSort sort) {
    }

    private EngineSoundClient() {
    }

    /** Registers the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(() -> reset(client)));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(() -> reset(client)));
    }

    /**
     * Advances every engine sound by one client tick.
     *
     * @param client the client
     */
    public static void tick(Minecraft client) {
        ClientLevel level = client.level;
        if (level == null) {
            reset(client);
            return;
        }
        if (client.isPaused()) {
            // The plume store's clock runs on while the game is paused, so its ships go stale until the server's next
            // word. The controller holds every loop as it was over that gap: no cut, no restart, no ignite.
            paused = true;
            return;
        }
        if (level != heardLevel) {
            reset(client);
            heardLevel = level;
        } else if (paused) {
            CONTROLLER.rebase();
        }
        paused = false;
        long tick = ThrusterPlumeClientState.tick();
        Vec3 ear = client.gameRenderer.getMainCamera().getPosition();
        Frame frame = CONTROLLER.update(tick * SECONDS_PER_TICK, views(level, tick), ear.x, ear.y, ear.z,
                AccessibilityHolder.get());
        apply(client, frame.loops());
        for (Shot shot : frame.shots()) {
            CombatAudioClient.onShip(level, shot.play(), shot.shipId(), shot.at(),
                    new Vector3d(shot.x(), shot.y(), shot.z()));
        }
    }

    /** Cuts every engine sound at once, for joining, leaving or a level change. */
    static void reset(Minecraft client) {
        apply(client, CONTROLLER.reset());
        for (ThrusterLoopSoundInstance loop : LOOPS.values()) {
            loop.end();
            client.getSoundManager().stop(loop);
        }
        LOOPS.clear();
        heardLevel = null;
    }

    /** A replacement publication origin must not inherit a previous ship incarnation's sound. */
    public static void forget(Minecraft client, long shipId) {
        apply(client, CONTROLLER.forget(shipId));
    }

    /** What the client can hear of every ship the plume store holds. */
    private static Map<Long, View> views(ClientLevel level, long tick) {
        ThrusterPlumeEffects effects = ThrusterPlumeClientState.effects();
        Map<Long, ShipExhaust> live = new HashMap<>();
        for (ShipExhaust ship : effects.freshExhaust(tick)) {
            live.put(ship.shipId(), ship);
        }
        // A ship whose plumes are only fading is one whose engines went out: heard, burning nothing.
        TreeSet<Long> held = new TreeSet<>(live.keySet());
        for (ShipExhaust ship : effects.exhaust(tick, 0.0)) {
            held.add(ship.shipId());
        }
        Map<Long, View> views = new HashMap<>();
        for (long id : held) {
            Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(level, id);
            if (transform.isEmpty() || VsShipHide.hides(id)) {
                views.put(id, View.hidden());
                continue;
            }
            ShipExhaust ship = live.get(id);
            views.put(id, View.heard(ship == null ? List.of() : engines(level, ship, transform.get())));
        }
        return views;
    }

    private static List<Engine> engines(ClientLevel level, ShipExhaust ship, Matrix4dc shipToWorld) {
        Matrix4dc anchored = ThrusterPlumeGeometry.anchoredTransform(shipToWorld, ship.modelAnchor());
        ModelPoint anchor = ship.modelAnchor();
        List<Engine> engines = new ArrayList<>(ship.plumes().size());
        for (Plume plume : ship.plumes()) {
            ActuatorPlumeSample sample = plume.sample();
            ModelPoint position = sample.position();
            ResourceLocation block = blockOf(level, anchor, position);
            EngineSort sort = EngineSort.of(block == null ? "" : block.getNamespace(),
                    block == null ? null : block.getPath(), sample.actuatorClass());
            Vector3d world = anchored.transformPosition(new Vector3d(position.x(), position.y(), position.z()));
            ModelPoint at = new ModelPoint(anchor.x() + position.x(), anchor.y() + position.y(),
                    anchor.z() + position.z());
            engines.add(new Engine(at, sort, sample.magnitude(), sample.impaired(), world.x, world.y, world.z));
        }
        return engines;
    }

    /** The block an engine is, or null while the client does not have its chunk. */
    private static ResourceLocation blockOf(ClientLevel level, ModelPoint anchor, ModelPoint position) {
        double x = anchor.x() + position.x();
        double y = anchor.y() + position.y();
        double z = anchor.z() + position.z();
        if (Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Math.abs(x) <= 30_000_000 && Math.abs(z) <= 30_000_000
                && y >= level.getMinBuildHeight() && y < level.getMaxBuildHeight()) {
            BlockPos cell = BlockPos.containing(x, y, z);
            if (level.hasChunkAt(cell)) {
                return BuiltInRegistries.BLOCK.getKey(level.getBlockState(cell).getBlock());
            }
        }
        return null;
    }

    private static void apply(Minecraft client, List<Loop> commands) {
        for (Loop command : commands) {
            Key key = new Key(command.shipId(), command.sort());
            ThrusterLoopSoundInstance loop = LOOPS.get(key);
            switch (command.kind()) {
                case START, SUSTAIN -> {
                    Vector3d at = where(client, command);
                    if (loop == null) {
                        ThrusterLoopSoundInstance started =
                                new ThrusterLoopSoundInstance(CombatSounds.event(command.sort().loop()));
                        started.follow(at.x, at.y, at.z, command.volume(), command.pitch());
                        LOOPS.put(key, started);
                        client.getSoundManager().play(started);
                        continue;
                    }
                    loop.follow(at.x, at.y, at.z, command.volume(), command.pitch());
                    // The sound engine can drop a loop without telling the instance: a resource reload or F3+S
                    // clears its channels without calling stop(), and it discards one whose Blocks slider is at
                    // zero, or skips a play at zero master volume. So the engine is asked, and the same instance
                    // played again once audio returns; a play the engine skips is retried on the next tick.
                    if (!client.getSoundManager().isActive(loop)) {
                        client.getSoundManager().play(loop);
                    }
                }
                case STOP -> {
                    ThrusterLoopSoundInstance ending = LOOPS.remove(key);
                    if (ending != null) {
                        ending.end();
                        client.getSoundManager().stop(ending);
                    }
                }
            }
        }
    }

    /** Where a loop sounds: its engines' middle on the ship as she is drawn now, or where she was last placed. */
    private static Vector3d where(Minecraft client, Loop command) {
        ModelPoint at = command.at();
        return VsClientShipTransforms.renderShipToWorld(client.level, command.shipId())
                .map(transform -> transform.transformPosition(new Vector3d(at.x(), at.y(), at.z())))
                .orElseGet(() -> new Vector3d(command.x(), command.y(), command.z()));
    }
}
