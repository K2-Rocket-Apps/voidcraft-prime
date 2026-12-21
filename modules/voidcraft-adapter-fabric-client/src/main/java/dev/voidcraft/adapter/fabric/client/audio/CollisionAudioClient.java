package dev.voidcraft.adapter.fabric.client.audio;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.adapter.fabric.collision.CollisionEventNetworking;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.CuePlay;
import dev.voidcraft.client.collision.CollisionClientSettings;
import dev.voidcraft.client.collision.CollisionScrapeLoops;
import dev.voidcraft.client.collision.CollisionShake;
import dev.voidcraft.client.collision.CollisionSoundPlan;
import dev.voidcraft.client.collision.CollisionVoiceGate;
import dev.voidcraft.client.collision.DebrisPass;
import dev.voidcraft.contract.collision.CollisionEventProjection;
import dev.voidcraft.contract.collision.CrewJoltWire;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.collision.CollisionCue;
import dev.voidcraft.model.space.WorldVector;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #684 (E2): the collision cues and the bridge shake on a client.
 *
 * <p>Every sound comes from a {@code voidcraft:collision_event} the server sent about a committed outcome on a ship
 * this client already draws (E1 hands each one here before its particles), and every shake from a {@code
 * voidcraft:crew_jolt} the server sent this player alone. {@link CollisionSoundPlan} decides what is heard, {@link
 * CollisionVoiceGate} keeps a burst to one voice an episode and four a tick, {@link CollisionScrapeLoops} decides when
 * each grind stops, and {@link CollisionShake} how far the view moves. Each cue sounds at its ship-local anchor carried
 * through the ship's current transform, and a grind follows its ship every tick. Nothing here is gameplay.
 *
 * <p>Evidence: the first {@link #LOGGED} decisions are logged on {@code voidcraft/collision} as {@code collision audio
 * ...}, {@code collision scrape ...} and {@code collision jolt ...} lines, and {@link #describe} counts the rest.
 */
public final class CollisionAudioClient {
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/collision");
    private static final String SETTINGS_FILE = "voidcraft-collision-client.json";
    private static final double NEAR_BLOCKS = 16.0;
    private static final int LOGGED = 96;
    private static final long WARN_GAP_NANOS = 10_000_000_000L;
    private static final AtomicLong LAST_WARNED = new AtomicLong(System.nanoTime() - WARN_GAP_NANOS);

    private static final CollisionVoiceGate GATE = new CollisionVoiceGate();
    private static final CollisionScrapeLoops LOOPS = new CollisionScrapeLoops();
    private static final CollisionShake SHAKE = new CollisionShake();
    private static final Map<CollisionVoiceGate.Key, Grind> GRINDS = new HashMap<>();
    private static volatile CollisionClientSettings settings = CollisionClientSettings.defaults();
    private static long tick;
    private static int logged;
    private static long played;
    private static long jolts;
    private static CollisionAudioProbe probe;

    /** One grind's sound and where it is on its ship. */
    private record Grind(ThrusterLoopSoundInstance sound, double x, double y, double z, float pitch) {
    }

    private CollisionAudioClient() {
    }

    /** Registers the jolt receiver, the tick and the connection resets; once, at client start. */
    public static void registerAll() {
        settings = CollisionClientSettings.load(settingsPath());
        if (FabricLoader.getInstance().isDevelopmentEnvironment()
                && "1".equals(System.getenv("COLLISION_AUDIO_PROBE"))) {
            probe = new CollisionAudioProbe();
        }
        ClientPlayNetworking.registerGlobalReceiver(CollisionEventNetworking.JOLT, (client, handler, buf, sender) -> {
            CrewJoltWire.Jolt jolt;
            try {
                byte[] bytes = buf.readByteArray(CrewJoltWire.BYTES);
                if (buf.isReadable()) {
                    throw new IllegalArgumentException("trailing bytes");
                }
                jolt = CrewJoltWire.decode(bytes);
            } catch (RuntimeException malformed) {
                long now = System.nanoTime();
                long last = LAST_WARNED.get();
                if (now - last >= WARN_GAP_NANOS && LAST_WARNED.compareAndSet(last, now)) {
                    LOG.warn("dropped a malformed crew jolt: {}", malformed.getMessage());
                }
                return;
            }
            client.execute(() -> jolt(jolt));
        });
        ClientTickEvents.END_CLIENT_TICK.register(CollisionAudioClient::tick);
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(CollisionAudioClient::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(CollisionAudioClient::reset));
    }

    /** @return the collision presentation settings */
    public static CollisionClientSettings settings() {
        return settings;
    }

    /**
     * Replaces and saves the collision presentation settings.
     *
     * @param updated the new settings
     */
    public static void settings(CollisionClientSettings updated) {
        if (updated.volume() != settings.volume()) {
            // A paused client gets no ticks. Stop the old sound even while the slider is open.
            LOOPS.reset().forEach(stop -> end(Minecraft.getInstance(), stop));
        }
        settings = updated;
        try {
            updated.save(settingsPath());
        } catch (IOException failed) {
            LOG.warn("could not save Voidcraft collision settings", failed);
        }
    }

    private static Path settingsPath() {
        return FabricLoader.getInstance().getConfigDir().resolve(SETTINGS_FILE);
    }

    private static void jolt(CrewJoltWire.Jolt jolt) {
        jolts++;
        SHAKE.jolt(jolt.felt());
        double share = CollisionShake.share(AccessibilityHolder.get(), settings.shake());
        if (logged < LOGGED) {
            logged++;
            LOG.info("collision jolt felt={} tier={} amplitude={} share={}",
                    String.format(Locale.ROOT, "%.2f", jolt.felt()), jolt.tier(),
                    String.format(Locale.ROOT, "%.3f", SHAKE.amplitude()), String.format(Locale.ROOT, "%.2f", share));
        }
    }

    /**
     * One collision event E1 has drawn: what it sounds like here.
     *
     * @param client the client
     * @param event the event
     * @param transform the ship's render transform this frame
     */
    public static void event(Minecraft client, CollisionEventProjection event, Matrix4dc transform) {
        if (client.level == null || client.gameRenderer == null) {
            return;
        }
        if (probe != null) {
            probe.observe(event);
        }
        CollisionVoiceGate.Key key = new CollisionVoiceGate.Key(event.engineId(), event.generation(),
                event.ordinal(), event.kind() == CollisionCue.Kind.FIELD_ABSORB);
        Vector3d at = transform.transformPosition(new Vector3d(event.anchor().x(), event.anchor().y(),
                event.anchor().z()));
        var eye = client.gameRenderer.getMainCamera().getPosition();
        boolean aboard = client.player != null && ShieldImpactClientState.aboard(client.player)
                .filter(ship -> ship == event.engineId()).isPresent();
        CombatAudio.HullVantage vantage = !aboard ? CombatAudio.HullVantage.OUTSIDE
                : at.distanceSquared(eye.x, eye.y, eye.z) <= NEAR_BLOCKS * NEAR_BLOCKS
                        ? CombatAudio.HullVantage.ABOARD_NEAR : CombatAudio.HullVantage.ABOARD_FAR;
        double distance = at.distanceSquared(eye.x, eye.y, eye.z);
        boolean vacuum = client.level.dimension().equals(SpaceDimension.LEVEL);
        if ((!aboard && vacuum) || settings.volume() == 0) {
            return;
        }
        boolean blocked = client.player != null && distance > 1 && distance <= 128 * 128
                && client.level.clip(new ClipContext(eye, new Vec3(at.x, at.y, at.z), ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, client.player)).getType() == HitResult.Type.BLOCK;
        double share = CollisionSoundPlan.transmission(vantage, vacuum, blocked);
        CollisionSoundPlan.Material material = event.fracture() == CollisionCue.Fracture.NONE
                ? material(client, event) : CollisionSoundPlan.Material.of(event.fracture());
        var n = event.normal();
        double outwardY = transform.transformDirection(new Vector3d(n.x(), n.y(), n.z())).normalize().y;
        CollisionSoundPlan.Planned plan = CollisionSoundPlan.plan(event.kind(), event.band(), event.against(),
                material, vantage, AccessibilityHolder.get(), settings.volume() * share, outwardY);
        boolean audible = !plan.toViewer().isEmpty()
                || plan.atAnchor().stream().anyMatch(play -> CombatAudio.audible(play.cue(), distance));
        if (!audible && !GRINDS.containsKey(key)) {
            return;
        }
        CollisionVoiceGate.Decision decision = GATE.offer(key, event.band(), tick);
        if (plan.scrape() && plan.scrapeVolume() > 0
                && (decision != CollisionVoiceGate.Decision.DROPPED || GRINDS.containsKey(key))) {
            // Every scrape event keeps its grind alive, clustered or not; the gate only spares the one-shots.
            CollisionScrapeLoops.Touch touch = LOOPS.touch(key, tick, plan.scrapePitch(), plan.scrapeVolume());
            if (touch == CollisionScrapeLoops.Touch.STARTED) {
                ThrusterLoopSoundInstance sound = new ThrusterLoopSoundInstance(
                        CombatSounds.event(CombatCue.COLLISION_SCRAPE_LOOP));
                sound.follow(at.x, at.y, at.z, plan.scrapeVolume(), plan.scrapePitch());
                client.getSoundManager().play(sound);
                GRINDS.put(key, new Grind(sound, event.anchor().x(), event.anchor().y(), event.anchor().z(),
                        plan.scrapePitch()));
            } else if (touch == CollisionScrapeLoops.Touch.KEPT && GRINDS.containsKey(key)) {
                Grind grind = GRINDS.get(key);
                GRINDS.put(key, new Grind(grind.sound(), event.anchor().x(), event.anchor().y(),
                        event.anchor().z(), plan.scrapePitch()));
            }
            log("collision scrape {} ship={} episode=ce-{}-{} touch={} pitch={} volume={}", event.band(),
                    event.engineId(), event.generation(), event.ordinal(), touch,
                    fmt(plan.scrapePitch()), fmt(plan.scrapeVolume()));
        }
        if (decision != CollisionVoiceGate.Decision.SOUND) {
            if (probe != null && event.generation() == Long.MAX_VALUE) {
                return; // The probe logs aggregate drops without consuming the range's log budget.
            }
            log("collision audio {} {} ship={} episode=ce-{}-{} decision={}", event.kind(), event.band(),
                    event.engineId(), event.generation(), event.ordinal(), decision);
            return;
        }
        var admitted = new java.util.ArrayList<CuePlay>();
        for (CuePlay play : plan.atAnchor()) {
            if (CombatAudioClient.onShip(client.level, play, event.engineId(), event.anchor(), at)) {
                admitted.add(play);
            }
        }
        for (CuePlay play : plan.toViewer()) {
            if (CombatAudioClient.viewer(play)) {
                admitted.add(play);
            }
        }
        played += admitted.size();
        log("collision audio {} {} against={} material={} vantage={} ship={} episode=ce-{}-{} cues={}",
                event.kind(), event.band(), event.against(), material, vantage, event.engineId(),
                event.generation(), event.ordinal(), describe(admitted));
    }

    /**
     * What the struck cell was made of: the block at the anchor, or, when the crush took it, the first block behind
     * it along the struck surface's inward normal (up to three cells).
     */
    private static CollisionSoundPlan.Material material(Minecraft client, CollisionEventProjection event) {
        for (int step = 0; step <= 3; step++) {
            BlockPos pos = BlockPos.containing(event.anchor().x() - event.normal().x() * step,
                    event.anchor().y() - event.normal().y() * step, event.anchor().z() - event.normal().z() * step);
            BlockState state = client.level.getBlockState(pos);
            if (state.isAir()) {
                continue;
            }
            if (state.getSoundType() == SoundType.GLASS) {
                return CollisionSoundPlan.Material.GLASS;
            }
            return state.getBlock().getExplosionResistance() >= 20.0f ? CollisionSoundPlan.Material.ARMOR
                    : CollisionSoundPlan.Material.PLATING;
        }
        return CollisionSoundPlan.Material.PLATING;
    }

    /** A near miss follows a particle until it dies or the sample ends. The sample has its own voice budget. */
    public static void flyby(Minecraft client, Particle shard, Vector3d velocity) {
        var level = client.level;
        if (level == null || level.dimension().equals(SpaceDimension.LEVEL) || client.player == null) {
            return;
        }
        var eye = client.gameRenderer.getMainCamera().getPosition();
        Vec3 start = shard.getBoundingBox().getCenter();
        var path = vector(eye.subtract(start));
        var motion = new WorldVector(velocity.x, velocity.y, velocity.z);
        var cue = CombatCue.COLLISION_FLYBY;
        float gain = (float) (settings.volume() * AccessibilityHolder.get().scaleVolume(0.6));
        if (gain <= 0 || !DebrisPass.nearMiss(path, motion)
                || client.level.clip(new ClipContext(eye, start, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, client.player)).getType() == HitResult.Type.BLOCK) {
            return;
        }
        var play = new CuePlay(cue, gain, DebrisPass.pitch(path, motion));
        if (!CombatAudioClient.admit(play, start.x, start.y, start.z)) {
            return;
        }
        client.getSoundManager().play(new AbstractTickableSoundInstance(CombatSounds.event(cue),
                SoundSource.BLOCKS, SoundInstance.createUnseededRandom()) {
            {
                x = start.x;
                y = start.y;
                z = start.z;
                volume = gain;
                pitch = play.pitch();
            }

            @Override
            public void tick() {
                if (client.level != level || !shard.isAlive() || settings.volume() == 0) {
                    stop();
                    return;
                }
                Vec3 now = shard.getBoundingBox().getCenter();
                var delta = vector(now.subtract(x, y, z));
                pitch = DebrisPass.pitch(vector(client.gameRenderer.getMainCamera().getPosition().subtract(now)),
                        delta);
                x = now.x;
                y = now.y;
                z = now.z;
            }
        });
    }

    private static WorldVector vector(Vec3 v) {
        return new WorldVector(v.x, v.y, v.z);
    }

    private static void tick(Minecraft client) {
        if (!GRINDS.isEmpty() && (client.level == null || AccessibilityHolder.get().volumeScale() == 0)) {
            LOOPS.reset().forEach(stop -> end(client, stop));
        }
        if (client.isPaused()) {
            return;
        }
        tick++;
        SHAKE.advance();
        for (CollisionScrapeLoops.Stop stop : LOOPS.advance(tick)) {
            end(client, stop);
        }
        if (client.level == null) {
            return;
        }
        for (Map.Entry<CollisionVoiceGate.Key, Grind> entry : List.copyOf(GRINDS.entrySet())) {
            Grind grind = entry.getValue();
            Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(client.level,
                    entry.getKey().engineId());
            if (transform.isEmpty()) {
                for (CollisionScrapeLoops.Stop stop : LOOPS.shipGone(entry.getKey().engineId(), tick)) {
                    end(client, stop);
                }
                continue;
            }
            Vector3d at = transform.get().transformPosition(new Vector3d(grind.x(), grind.y(), grind.z()));
            CollisionScrapeLoops.Loop loop = LOOPS.playing().get(entry.getKey());
            if (loop != null) {
                grind.sound().follow(at.x, at.y, at.z, loop.volume(), loop.pitch());
            }
        }
    }

    private static void end(Minecraft client, CollisionScrapeLoops.Stop stop) {
        Grind grind = GRINDS.remove(stop.key());
        if (grind == null) {
            return;
        }
        grind.sound().end();
        log("collision scrape end ship={} episode=ce-{}-{} cause={} played={} ticks", stop.key().engineId(),
                stop.key().generation(), stop.key().ordinal(), stop.cause(), stop.playedTicks());
        if (stop.cause() == CollisionScrapeLoops.StopCause.RESET || client.level == null) {
            return;
        }
        VsClientShipTransforms.renderShipToWorld(client.level, stop.key().engineId()).ifPresent(transform -> {
            Vector3d at = transform.transformPosition(new Vector3d(grind.x(), grind.y(), grind.z()));
            double level = Math.min(1.0, AccessibilityHolder.get().scaleVolume(0.6) * settings.volume());
            if (level > 0) {
                CombatAudioClient.onShip(client.level, new CuePlay(CombatCue.COLLISION_SCRAPE_END, (float) level,
                        Math.max(0.6f, grind.pitch())), stop.key().engineId(),
                        new dev.voidcraft.model.space.ModelPoint(grind.x(), grind.y(), grind.z()), at);
            }
        });
    }

    /**
     * Applies the crash shake to the world view, from the hurt-tilt hook.
     *
     * @param pose the view's pose stack
     * @param partialTick the frame's share of the tick
     */
    public static void applyShake(PoseStack pose, float partialTick) {
        if (!SHAKE.active()) {
            return;
        }
        double[] offset = SHAKE.offset(partialTick, AccessibilityHolder.get(), settings.shake());
        if (offset[2] != 0.0) {
            pose.mulPose(Axis.ZP.rotationDegrees((float) offset[2]));
        }
        if (offset[0] != 0.0) {
            pose.mulPose(Axis.XP.rotationDegrees((float) offset[0]));
        }
        if (offset[1] != 0.0) {
            pose.mulPose(Axis.YP.rotationDegrees((float) offset[1]));
        }
    }

    private static void reset() {
        Minecraft client = Minecraft.getInstance();
        for (CollisionScrapeLoops.Stop stop : LOOPS.reset()) {
            end(client, stop);
        }
        GRINDS.values().forEach(grind -> grind.sound().end());
        GRINDS.clear();
        GATE.reset();
        SHAKE.reset();
    }

    private static void log(String format, Object... args) {
        if (logged < LOGGED) {
            logged++;
            LOG.info(format, args);
        }
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static String describe(List<CuePlay> plays) {
        StringBuilder out = new StringBuilder("[");
        for (CuePlay play : plays) {
            out.append(out.length() == 1 ? "" : ", ").append(play.cue().name()).append('@')
                    .append(fmt(play.volume())).append('/').append(fmt(play.pitch()));
        }
        return out.append(']').toString();
    }

    /** @return the client's collision audio and shake counters, for its diagnostics */
    public static String describe() {
        return "collision audio #684: played=" + played + " " + GATE.describe() + " scrape " + LOOPS.describe()
                + " jolts=" + jolts + " lastJolt=" + fmt(SHAKE.lastJolt()) + " shake=" + fmt(settings.shake())
                + " volume=" + fmt(settings.volume());
    }
}
