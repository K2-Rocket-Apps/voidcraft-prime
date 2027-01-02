package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.transporter.look.TransporterLook;
import dev.voidcraft.adapter.fabric.transporter.TransporterNetworking;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.transporter.TransportEffectTimeline;
import dev.voidcraft.client.transporter.TransporterVisualSettings;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportCycleEvent;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Follows every transport the server tells this client of (ADR-0152 Amendment 5, plan section 14, #1114): its events,
 * its clock, its cues at their moments, and the two-tick hide either side of the move. Each frame it answers
 * {@link #scenes}: one {@link TransportScene} a transport, with each end placed where it stands this frame, on a ship's
 * deck through her drawn transform and turned with her. What draws them is {@link TransporterLook}; while it cannot,
 * {@link PlainTransportBeam} draws the plain beam. Every effect starts from a {@link TransportCycleEvent}: the client
 * never begins, advances past the commit, or ends a transport on its own; {@link TransportRun} keeps the clock and
 * {@link TransportEffectTimeline} decides the shape. A late or lagging client starts where the server's sequence tick
 * says. Client thread only.
 */
public final class TransportEffects {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/transporter");
    private static final long WARN_GAP_NANOS = 10_000_000_000L;
    private static final AtomicLong LAST_WARNED = new AtomicLong(System.nanoTime() - WARN_GAP_NANOS);
    /** How long an ended effect lingers to fade out. */
    static final int FADE_TICKS = 20;
    /** How long a transport the server says nothing more of is followed: it was dropped, or this viewer left. */
    private static final int LOST_TICKS = 100;
    /** The most effects followed at once. */
    private static final int MAX_EFFECTS = 32;
    /** A ship's id where an overhead search is of the world's blocks. */
    private static final long WORLD = Long.MIN_VALUE;
    private static final Vector3f WORLD_UP = new Vector3f(0.0f, 1.0f, 0.0f);
    private static final double STANDING_HEIGHT = 1.8;

    private static final Map<UUID, TransportRun> EFFECTS = new HashMap<>();
    /** What is over each end this tick, read once a tick; a frame reads it and never writes it. */
    private static Map<OverheadKey, BeamDeck.Overhead> overheads = Map.of();
    /** The emitter cells those searches found, as {@link BlockPos#asLong}. */
    private static LongOpenHashSet emitters = new LongOpenHashSet();
    private static ClientLevel lastLevel;
    private static long clientTick;

    private TransportEffects() {
    }

    /** Registers the receiver, the tick, the draw passes and the look; once. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(TransporterNetworking.CYCLE, (client, handler, buf, sender) -> {
            TransportCycleEvent decoded;
            try {
                decoded = TransportCycleEvent.decode(buf.readByteArray(TransportCycleEvent.MAX_BYTES));
            } catch (RuntimeException malformed) {
                long now = System.nanoTime();
                long last = LAST_WARNED.get();
                if (now - last >= WARN_GAP_NANOS && LAST_WARNED.compareAndSet(last, now)) {
                    LOG.warn("dropped a malformed transporter cycle event: {}", malformed.getMessage());
                }
                return;
            }
            client.execute(() -> accept(decoded));
        });
        ClientTickEvents.END_CLIENT_TICK.register(TransportEffects::tick);
        WorldRenderEvents.AFTER_TRANSLUCENT.register(context -> {
            if (!EFFECTS.isEmpty() && !TransporterLook.loaded() && context.camera() != null) {
                PlainTransportBeam.render(context, scenes(context.camera().getPosition(), context.tickDelta()));
            }
        });
        HudRenderCallback.EVENT.register((graphics, tickDelta) -> {
            Minecraft client = Minecraft.getInstance();
            if (!EFFECTS.isEmpty() && !TransporterLook.loaded() && client.player != null) {
                PlainTransportBeam.hud(graphics, carrying(client.player.getUUID(), tickDelta));
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(TransportEffects::clear));
        TransporterBeamParticle.registerAll();
        TransporterLook.registerAll();
    }

    /**
     * Every transport this frame, as whoever draws it is given it: the {@value TransportRun#MAX_SCENES} nearest the
     * camera and of their stands the {@value TransportRun#MAX_STANDS} nearest, nearest first. An end on a ship is
     * placed where she is drawn this frame and turned with her; one on a ship kept out of this player's frame is left
     * out; one whose ship this client does not hold stands where the server last placed it, moved smoothly between its
     * updates, upright, and is left out once the server has been quiet for a while. Changes nothing, so a viewscreen's
     * pass may ask as well.
     *
     * @param camera the camera, in the world
     * @param partialTick the frame's fraction of a tick
     * @return the scenes, empty when there are none
     */
    public static List<TransportScene> scenes(Vec3 camera, float partialTick) {
        ClientLevel level = Minecraft.getInstance().level;
        if (EFFECTS.isEmpty() || level == null) {
            return List.of();
        }
        TransportRun.StandMaker maker = maker(level);
        List<TransportScene> all = new ArrayList<>(EFFECTS.size());
        for (TransportRun run : EFFECTS.values()) {
            all.add(run.scene(clientTick, partialTick, maker));
        }
        return TransportRun.nearest(all, new Vector3d(camera.x, camera.y, camera.z));
    }

    /** Every transport carrying one passenger this frame, every end of it told; for the plain beam's HUD. */
    static List<TransportScene> carrying(UUID passenger, float partialTick) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return List.of();
        }
        List<TransportScene> scenes = new ArrayList<>();
        TransportRun.StandMaker maker = maker(level);
        for (TransportRun run : EFFECTS.values()) {
            if (run.carries(passenger)) {
                scenes.add(run.scene(clientTick, partialTick, maker));
            }
        }
        return scenes;
    }

    /**
     * Whether an entity is a passenger between dematerialize and materialize, and so is not drawn.
     *
     * @param entity the entity's UUID
     * @return whether to hide it this frame
     */
    public static boolean hides(UUID entity) {
        for (TransportRun run : EFFECTS.values()) {
            if (run.hidden(clientTick) && run.carries(entity)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A passenger's body this frame (plan section 14.4): for the whole time a transport carries them, from ENERGIZE
     * until its fade, also while it is solid, so light can gather on the body before the dissolve starts. When two
     * carry them, an abort's fade and a new transport on the same pad, the one that has dissolved them further, and
     * the others beside it, whose light falls on the body too.
     *
     * @param entity the entity's UUID
     * @param partialTick the frame's fraction of a tick
     * @return its dissolve, empty when no transport carries it
     */
    public static Optional<Dissolve> dissolveOf(UUID entity, float partialTick) {
        ClientLevel level = Minecraft.getInstance().level;
        if (EFFECTS.isEmpty() || level == null) {
            return Optional.empty();
        }
        Optional<TransportRun> carrying = TransportRun.carrying(EFFECTS.values(), entity, clientTick, partialTick);
        if (carrying.isEmpty()) {
            return Optional.empty();
        }
        TransportRun run = carrying.get();
        TransportRun.StandMaker maker = maker(level);
        TransportScene scene = run.scene(clientTick, partialTick, maker);
        List<TransportRun> others = TransportRun.others(EFFECTS.values(), run, entity);
        List<TransportScene> otherScenes = List.of();
        if (!others.isEmpty()) {
            otherScenes = new ArrayList<>(others.size());
            for (TransportRun other : others) {
                otherScenes.add(other.scene(clientTick, partialTick, maker));
            }
        }
        boolean leaving = TransportEffectTimeline.fromFeet(run.committed());
        return Optional.of(new Dissolve(run.dissolve(clientTick, partialTick), leaving, TransportRun.seed(entity),
                colour(run.look(), scene.raw(), TransporterSettingsHolder.get().coloursSafe(AccessibilityHolder.get())),
                scene, otherScenes));
    }

    /**
     * One passenger's body this frame.
     *
     * @param progress 0 solid to 1 gone; 0 also before the dissolve starts and after the body is whole again
     * @param leaving whether it runs from the feet upward (leaving) or from the ends toward the middle (arriving)
     * @param seed the noise offset, the same for the passenger all the way through
     * @param edge the glow band's colour, the beam's
     * @param scene the transport that carries them, this frame
     * @param others the other transports carrying them this frame, nearly always none
     */
    public record Dissolve(double progress, boolean leaving, float seed, float[] edge, TransportScene scene,
            List<TransportScene> others) {
    }

    /**
     * Whether the overhead search of an end followed this tick found an emitter in this cell: its beam comes from that
     * lens. Read once a tick, so a block entity's renderer may ask every frame.
     *
     * @param emitter the emitter's cell, where the level stores it as a block entity's position is: the world, or a
     *     ship's own coordinates, which no other ship's and no world block share
     * @return whether a beam followed this tick starts at it
     */
    public static boolean beamAt(BlockPos emitter) {
        return emitters.contains(emitter.asLong());
    }

    /** @return how many transports are being followed */
    public static int active() {
        return EFFECTS.size();
    }

    static void accept(TransportCycleEvent event) {
        TransportRun run = EFFECTS.get(event.operation());
        boolean live;
        if (run == null) {
            if (event.kind() == TransportCycleEvent.Kind.COMPLETE || event.kind() == TransportCycleEvent.Kind.ABORT) {
                return;
            }
            if (EFFECTS.size() >= MAX_EFFECTS) {
                return;
            }
            run = new TransportRun(event, clientTick);
            EFFECTS.put(event.operation(), run);
            live = true;
        } else {
            live = !run.ended() && !run.committed();
            run.accept(event, clientTick);
        }
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        if (event.kind() == TransportCycleEvent.Kind.COMMIT && live) {
            for (TransportCycleEvent.Leg leg : run.legs()) {
                play(level, CombatCue.TRANSPORTER_TRANSFER, leg.from());
            }
        } else if (event.kind() == TransportCycleEvent.Kind.ABORT && live) {
            for (TransportCycleEvent.Leg leg : run.legs()) {
                play(level, CombatCue.TRANSPORTER_ABORT, leg.from());
            }
        }
    }

    private static void clear() {
        EFFECTS.values().forEach(TransportRun::drop);
        EFFECTS.clear();
        overheads = Map.of();
        emitters = new LongOpenHashSet();
    }

    private static void tick(Minecraft client) {
        ClientLevel level = client.level;
        if (level != lastLevel) {
            // A dimension change or a new world: nothing drawn for the old one carries over, and no hull is kept.
            lastLevel = level;
            clear();
            dev.voidcraft.adapter.fabric.client.bridge.TransporterHologramCache.release();
            dev.voidcraft.adapter.fabric.client.bridge.TransporterHologramCache.releasePhysical();
            dev.voidcraft.adapter.fabric.client.bridge.TransporterProjectionRenderer.release();
            HullAppearanceClient.reset();
        }
        if (level == null || client.isPaused()) {
            // Paused, the clock holds: nothing runs on toward the commit while the game stands still.
            return;
        }
        clientTick++;
        Iterator<TransportRun> each = EFFECTS.values().iterator();
        while (each.hasNext()) {
            TransportRun run = each.next();
            run.hold(clientTick);
            int raw = run.tick(clientTick);
            boolean faded = run.ended() && clientTick - run.endedAt() > FADE_TICKS;
            boolean past = raw > run.commitTick() + (TransportEffectTimeline.LENGTH - TransportEffectTimeline.COMMIT)
                    + FADE_TICKS * 4;
            if (faded || past || clientTick - run.heardAt() > LOST_TICKS) {
                run.drop();
                each.remove();
                continue;
            }
            int tick = run.standard(clientTick);
            for (CombatCue cue : TransportEffectTimeline.cues(run.lastCueTick(), tick, run.committed())) {
                if (run.ended() && !run.committed()) {
                    break;
                }
                for (TransportCycleEvent.Leg leg : run.legs()) {
                    boolean atDestination = cue == CombatCue.TRANSPORTER_MATERIALIZE
                            || cue == CombatCue.TRANSPORTER_COMPLETE;
                    play(level, cue, atDestination ? leg.to() : leg.from());
                }
            }
            run.lastCueTick(tick);
        }
        readOverheads(level);
        TransportRun.StandMaker maker = maker(level);
        for (TransportRun run : EFFECTS.values()) {
            run.placed(run.scene(clientTick, 0.0f, maker).stands());
        }
        if (!TransporterLook.loaded()) {
            Vec3 eye = client.gameRenderer.getMainCamera().getPosition();
            TransporterVisualSettings settings = TransporterSettingsHolder.get();
            List<TransportRun> runs = new ArrayList<>(EFFECTS.values());
            runs.sort(Comparator.comparingDouble(run -> run.distanceSquared(eye.x, eye.y, eye.z)));
            for (TransportRun run : runs.subList(0, Math.min(runs.size(), TransportRun.MAX_SCENES))) {
                PlainTransportBeam.emit(level, level.random, run, run.scene(clientTick, 0.0f, maker), settings);
            }
        }
    }

    /**
     * What is over every end this tick, and the emitters found: the one read of the level's blocks a tick.
     *
     * @param level the level
     */
    private static void readOverheads(ClientLevel level) {
        if (EFFECTS.isEmpty()) {
            overheads = Map.of();
            if (!emitters.isEmpty()) {
                emitters = new LongOpenHashSet();
            }
            return;
        }
        ClientShipEngine engine = ClientShips.engine();
        Map<OverheadKey, BeamDeck.Overhead> read = new HashMap<>();
        LongOpenHashSet found = new LongOpenHashSet();
        for (TransportRun run : EFFECTS.values()) {
            for (TransportCycleEvent.Leg leg : run.legs()) {
                for (Optional<TransportCycleEvent.End> end : List.of(leg.from(), leg.to())) {
                    if (end.isEmpty()) {
                        continue;
                    }
                    OverheadKey key = keyOf(engine, level, end.get());
                    if (read.containsKey(key)) {
                        continue;
                    }
                    BeamDeck.Overhead overhead = BeamDeck.Reader.over(level, key.x(), key.y(), key.z());
                    read.put(key, overhead);
                    if (overhead.emitter()) {
                        found.add(BlockPos.asLong(Mth.floor(key.x()), overhead.cell(), Mth.floor(key.z())));
                    }
                }
            }
        }
        overheads = read;
        emitters = found;
    }

    /**
     * Where an end's overhead is searched: on her deck, in her own coordinates, while her blocks are here; otherwise
     * in the world's, at the place the server last gave, never the smoothed one, so a frame finds the tick's search.
     */
    private static OverheadKey keyOf(ClientShipEngine engine, ClientLevel level, TransportCycleEvent.End end) {
        Optional<TransportCycleEvent.Deck> deck = end.deck().filter(on -> engine.isLoaded(level, on.ship()));
        if (deck.isPresent()) {
            TransportCycleEvent.Deck on = deck.get();
            return OverheadKey.of(on.ship(), on.x(), on.y(), on.z());
        }
        return OverheadKey.of(WORLD, end.at().x(), end.at().y(), end.at().z());
    }

    /** Places each end through the client's ship engine. */
    private static TransportRun.StandMaker maker(ClientLevel level) {
        ClientShipEngine engine = ClientShips.engine();
        Map<OverheadKey, BeamDeck.Overhead> known = overheads;
        return (passenger, arriving, end, at, fresh, seed) -> {
            Vector3d feet;
            Vector3f up;
            Optional<TransportCycleEvent.Deck> deck = end.deck();
            Optional<Matrix4dc> toWorld = Optional.empty();
            if (deck.isPresent()) {
                if (engine.hides(deck.get().ship())) {
                    return Optional.empty();
                }
                toWorld = engine.renderShipToWorld(level, deck.get().ship());
                if (toWorld.isEmpty() && !fresh) {
                    return Optional.empty();
                }
            }
            if (toWorld.isPresent()) {
                TransportCycleEvent.Deck on = deck.get();
                feet = toWorld.get().transformPosition(on.x(), on.y(), on.z(), new Vector3d());
                Vector3d turned = toWorld.get().transformDirection(0.0, 1.0, 0.0, new Vector3d());
                if (turned.lengthSquared() < 1e-12) {
                    return Optional.empty();
                }
                turned.normalize();
                up = new Vector3f((float) turned.x, (float) turned.y, (float) turned.z);
            } else {
                feet = new Vector3d(at.x(), at.y(), at.z());
                up = new Vector3f(WORLD_UP);
            }
            OverheadKey key = keyOf(engine, level, end);
            BeamDeck.Overhead overhead = known.get(key);
            if (overhead == null) {
                // Heard of since this tick's search: read here until the next tick's.
                overhead = BeamDeck.Reader.over(level, key.x(), key.y(), key.z());
            }
            Player body = level.getPlayerByUUID(passenger);
            double height = body != null ? body.getBbHeight() : STANDING_HEIGHT;
            return Optional.of(new TransportScene.Stand(passenger, arriving, feet, up, overhead.headroom(),
                    overhead.emitter(), height, seed));
        };
    }

    /**
     * Where an overhead search was made: the world's blocks or one ship's, and the feet in them.
     *
     * @param ship the ship's engine id, or {@link #WORLD}
     * @param x the feet, where the level stores the blocks
     * @param y the same
     * @param z the same
     */
    private record OverheadKey(long ship, double x, double y, double z) {

        static OverheadKey of(long ship, double x, double y, double z) {
            return new OverheadKey(ship, x, y, z);
        }
    }

    /**
     * The beam's colour (plan section 14.2): blue-white, an involuntary transport red-violet, an emergency one pulsing
     * amber; the colour-safe palette takes hues told apart without red-green vision. Shape tells them apart as well
     * (the involuntary ring and ribbons are broken, the emergency beam pulses), never hue alone.
     *
     * @param look how the transport is drawn
     * @param tick the server's tick, with its fraction: what the pulse goes by
     * @param coloursSafe whether the colour-safe palette is asked for
     * @return red, green and blue, 0 to 1
     */
    static float[] colour(TransportCycleEvent.Look look, double tick, boolean coloursSafe) {
        float[] base = {150 / 255f, 220 / 255f, 1.0f};
        return switch (look) {
            case STANDARD -> base;
            case INVOLUNTARY -> coloursSafe ? new float[] {204 / 255f, 121 / 255f, 167 / 255f}
                    : new float[] {217 / 255f, 77 / 255f, 191 / 255f};
            case EMERGENCY -> {
                float[] amber = coloursSafe ? new float[] {230 / 255f, 159 / 255f, 0f}
                        : new float[] {1.0f, 176 / 255f, 51 / 255f};
                float w = (float) TransportEffectTimeline.emergencyPulse(tick);
                yield new float[] {base[0] + (amber[0] - base[0]) * w, base[1] + (amber[1] - base[1]) * w,
                    base[2] + (amber[2] - base[2]) * w};
            }
        };
    }

    private static void play(ClientLevel level, CombatCue cue, Optional<TransportCycleEvent.End> end) {
        end.ifPresent(at -> play(level, cue, at.at()));
    }

    private static void play(ClientLevel level, CombatCue cue, WorldPoint at) {
        CombatAudio.personal(cue, 1.0, 1.0f, AccessibilityHolder.get())
                .ifPresent(play -> CombatAudioClient.play(level, play, at.x(), at.y(), at.z()));
    }
}
