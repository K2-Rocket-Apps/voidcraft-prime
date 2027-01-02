package dev.voidcraft.adapter.fabric.client.transporter;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.transporter.TransporterNetworking;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.transporter.TransportEffectTimeline;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportCycleEvent;
import dev.voidcraft.client.transporter.TransporterVisualSettings;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws and sounds every transport the server tells this client of (ADR-0152 Amendment 5, plan section 14): the
 * columns at both pads, their particles, the cues at their moments, the passenger's first-person shimmer and flash,
 * and the two-tick hide either side of the move. Every effect starts from a {@link TransportCycleEvent}: the client
 * never begins, advances past the commit, or ends a transport on its own; {@link TransportEffectTimeline} decides
 * the shape. A late or lagging client starts where the server's sequence tick says. Client thread only.
 */
public final class TransportEffects {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/transporter");
    private static final long WARN_GAP_NANOS = 10_000_000_000L;
    private static final AtomicLong LAST_WARNED = new AtomicLong(System.nanoTime() - WARN_GAP_NANOS);
    /** A sequence tick this far from the local clock re-anchors it. */
    private static final int RESYNC_TICKS = 3;
    /** How long an ended effect lingers to fade out. */
    private static final int FADE_TICKS = 20;
    /** The most effects followed at once. */
    private static final int MAX_EFFECTS = 32;
    private static final double COLUMN_RADIUS = 0.45;
    private static final double COLUMN_HEIGHT = 2.1;
    private static final int COLUMN_SIDES = 16;
    /** The most transports drawn at once, nearest first (plan section 14.3). */
    private static final int MAX_DRAWN = 16;
    private static final int RIBBON_QUADS = 24;
    /** Radians a ribbon turns a metre up the column: one turn over its height. */
    private static final double RIBBON_TWIST = Math.PI * 2 / COLUMN_HEIGHT;
    private static final double RIBBON_WIDTH = 0.07;
    private static final double EDGE_WIDTH = 0.015;
    private static final double RING_RADIUS = 0.6;
    private static final double RING_WIDTH = 0.07;
    private static final double DISC_RADIUS = 0.45;
    private static final int RING_SEGMENTS = 32;

    private static final Map<UUID, Effect> EFFECTS = new HashMap<>();
    private static ClientLevel lastLevel;
    private static long clientTick;

    private TransportEffects() {
    }

    /** Registers the receiver, the tick and the two draw passes; once. */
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
        WorldRenderEvents.AFTER_TRANSLUCENT.register(TransportEffects::render);
        HudRenderCallback.EVENT.register(TransportEffects::hud);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            EFFECTS.values().forEach(effect -> effect.gone = true);
            EFFECTS.clear();
        }));
        TransporterBeamParticle.registerAll();
    }

    /**
     * Whether an entity is a passenger between dematerialize and materialize, and so is not drawn.
     *
     * @param entity the entity's UUID
     * @return whether to hide it this frame
     */
    public static boolean hides(UUID entity) {
        for (Effect effect : EFFECTS.values()) {
            if (TransportEffectTimeline.hidden(effect.standard(), effect.committed, effect.ended)
                    && effect.carries(entity)) {
                return true;
            }
        }
        return false;
    }

    /**
     * How far a passenger's body has dissolved this frame (plan section 14.4).
     *
     * @param entity the entity's UUID
     * @param partialTick the frame's fraction of a tick
     * @return its dissolve, 0 solid to 1 gone, and whether it is leaving (feet upward) or arriving; empty when no
     *     transport carries it or it is solid
     */
    public static Optional<Dissolve> dissolveOf(UUID entity, float partialTick) {
        for (Effect effect : EFFECTS.values()) {
            if (!effect.carries(entity)) {
                continue;
            }
            double tick = TransportEffectTimeline.standardTick(effect.tick() + partialTick, effect.commitTick);
            double progress = TransportEffectTimeline.dissolve(tick, effect.committed, effect.cut,
                    effect.since(partialTick));
            if (progress > 0.0) {
                return Optional.of(new Dissolve(progress, TransportEffectTimeline.fromFeet(effect.committed),
                        (entity.getLeastSignificantBits() & 0xFFFF) / 1024.0f, colour(effect.look, tick,
                                TransporterSettingsHolder.get().coloursSafe(AccessibilityHolder.get()))));
            }
        }
        return Optional.empty();
    }

    /**
     * One passenger's dissolve this frame.
     *
     * @param progress 0 solid to 1 gone
     * @param leaving whether it runs from the feet upward (leaving) or from the ends toward the middle (arriving)
     * @param seed the noise offset, the same for the passenger all the way through
     * @param edge the glow band's colour, the beam's
     */
    public record Dissolve(double progress, boolean leaving, float seed, float[] edge) {
    }

    /** @return how many transports are being drawn */
    public static int active() {
        return EFFECTS.size();
    }

    static void accept(TransportCycleEvent event) {
        Effect effect = EFFECTS.get(event.operation());
        if (effect == null) {
            if (event.kind() == TransportCycleEvent.Kind.COMPLETE || event.kind() == TransportCycleEvent.Kind.ABORT) {
                return;
            }
            if (EFFECTS.size() >= MAX_EFFECTS) {
                return;
            }
            effect = new Effect(clientTick - event.sequenceTick());
            EFFECTS.put(event.operation(), effect);
        } else if (Math.abs(effect.tick() - event.sequenceTick()) > RESYNC_TICKS) {
            effect.start = clientTick - event.sequenceTick();
        }
        if (!event.legs().isEmpty()) {
            effect.legs = event.legs();
        }
        effect.look = event.look();
        effect.commitTick = event.commitTick();
        ClientLevel level = Minecraft.getInstance().level;
        switch (event.kind()) {
            case COMMIT -> {
                effect.committed = true;
                if (level != null) {
                    for (TransportCycleEvent.Leg leg : effect.legs) {
                        play(level, CombatCue.TRANSPORTER_TRANSFER, leg.from());
                    }
                }
            }
            case COMPLETE -> {
                effect.committed = true;
                effect.ended = true;
                effect.endedAt = clientTick;
            }
            case ABORT -> {
                if (!effect.ended && !effect.committed) {
                    effect.cut = effect.standard();
                }
                if (!effect.ended && level != null && !effect.committed) {
                    for (TransportCycleEvent.Leg leg : effect.legs) {
                        play(level, CombatCue.TRANSPORTER_ABORT, leg.from());
                    }
                }
                effect.ended = true;
                effect.endedAt = clientTick;
            }
            default -> {
            }
        }
    }

    private static void tick(Minecraft client) {
        clientTick++;
        ClientLevel level = client.level;
        if (level != lastLevel) {
            // A dimension change or a new world: nothing drawn for the old one carries over, and no hull is kept.
            lastLevel = level;
            EFFECTS.values().forEach(effect -> effect.gone = true);
            EFFECTS.clear();
            dev.voidcraft.adapter.fabric.client.bridge.TransporterHologramCache.release();
            dev.voidcraft.adapter.fabric.client.bridge.TransporterHologramCache.releasePhysical();
            dev.voidcraft.adapter.fabric.client.bridge.TransporterProjectionRenderer.release();
            HullAppearanceClient.reset();
        }
        if (level == null) {
            return;
        }
        TransporterVisualSettings settings = TransporterSettingsHolder.get();
        boolean reducedMotion = settings.motionReduced(AccessibilityHolder.get());
        RandomSource random = level.random;
        Iterator<Effect> each = EFFECTS.values().iterator();
        while (each.hasNext()) {
            Effect effect = each.next();
            int raw = effect.tick();
            boolean faded = effect.ended && clientTick - effect.endedAt > FADE_TICKS;
            if (faded || raw > effect.commitTick + (TransportEffectTimeline.LENGTH - TransportEffectTimeline.COMMIT)
                    + FADE_TICKS * 4) {
                effect.gone = true;
                each.remove();
                continue;
            }
            int tick = effect.standard();
            for (CombatCue cue : TransportEffectTimeline.cues(effect.lastCueTick, tick, effect.committed)) {
                if (effect.ended && !effect.committed) {
                    break;
                }
                for (TransportCycleEvent.Leg leg : effect.legs) {
                    boolean atDestination = cue == CombatCue.TRANSPORTER_MATERIALIZE
                            || cue == CombatCue.TRANSPORTER_COMPLETE;
                    play(level, cue, atDestination ? leg.to() : leg.from());
                }
            }
            effect.lastCueTick = tick;
        }
        Vec3 eye = client.gameRenderer.getMainCamera().getPosition();
        for (Effect effect : nearest(eye)) {
            emit(level, random, effect, settings.particleShare(), reducedMotion, settings.coloursSafe(
                    AccessibilityHolder.get()));
        }
    }

    /** The effects drawn: the {@value #MAX_DRAWN} nearest the camera. */
    private static List<Effect> nearest(Vec3 eye) {
        List<Effect> all = new ArrayList<>(EFFECTS.values());
        if (all.size() > MAX_DRAWN) {
            all.sort(Comparator.comparingDouble(effect -> effect.distanceSquared(eye)));
            return all.subList(0, MAX_DRAWN);
        }
        return all;
    }

    /**
     * This tick's motes and sparks for one transport (plan section 14.2): motes spiral up the source column in stages
     * 2 and 3 and settle after the commit, sparks run round the ring over the precharge and burst at the arrival,
     * and motes converge on the destination over the materialize. Each rides its slot.
     */
    private static void emit(ClientLevel level, RandomSource random, Effect effect, double share,
            boolean reducedMotion, boolean coloursSafe) {
        if (effect.ended && !effect.committed) {
            return;
        }
        int tick = effect.standard();
        float[] rgb = colour(effect.look, effect.tick(), coloursSafe);
        double spin = reducedMotion ? 0.0 : 0.09;
        for (TransportCycleEvent.Leg leg : effect.legs) {
            UUID passenger = leg.passenger();
            if (leg.from().isPresent()) {
                Supplier<WorldPoint> from = () -> effect.gone ? null : effect.from(passenger);
                if (tick < 6 && chance(random, share * 0.6)) {
                    TransporterBeamParticle.emit(level, true, from, effect.budget, new TransporterBeamParticle.Motion(
                            random.nextDouble() * Math.PI * 2, COLUMN_RADIUS * 1.1, 0.03, spin * 2, 0.0, 0.0, 10,
                            0.05f), rgb);
                } else if (tick >= 6 && tick < TransportEffectTimeline.COMMIT) {
                    int count = whole(random, share * (tick < 16 ? 1.5 : 2.5));
                    for (int i = 0; i < count; i++) {
                        TransporterBeamParticle.emit(level, false, from, effect.budget,
                                new TransporterBeamParticle.Motion(random.nextDouble() * Math.PI * 2,
                                        COLUMN_RADIUS * (0.3 + 0.6 * random.nextDouble()),
                                        random.nextDouble() * 0.4, spin, 0.05 + random.nextDouble() * 0.04, 0.0,
                                        24 + random.nextInt(10), 0.045f), rgb);
                    }
                } else if (effect.committed && tick < 50 && chance(random, share * 0.5)) {
                    TransporterBeamParticle.emit(level, false, from, effect.budget,
                            new TransporterBeamParticle.Motion(random.nextDouble() * Math.PI * 2,
                                    COLUMN_RADIUS * random.nextDouble(), 0.4 + random.nextDouble() * 1.4, 0.0,
                                    -0.03, 0.0, 18, 0.035f), rgb);
                }
            }
            if (leg.to().isPresent() && effect.committed) {
                Supplier<WorldPoint> to = () -> effect.gone ? null : effect.to(passenger);
                if (tick == TransportEffectTimeline.COMMIT || tick == TransportEffectTimeline.COMMIT + 1) {
                    int burst = whole(random, share * 4);
                    for (int i = 0; i < burst; i++) {
                        TransporterBeamParticle.emit(level, true, to, effect.budget,
                                new TransporterBeamParticle.Motion(random.nextDouble() * Math.PI * 2, 0.1, 0.05,
                                        0.0, 0.02, 0.04, 10, 0.06f), rgb);
                    }
                } else if (tick > TransportEffectTimeline.COMMIT && tick < 50) {
                    int count = whole(random, share * 2);
                    for (int i = 0; i < count; i++) {
                        TransporterBeamParticle.emit(level, false, to, effect.budget,
                                new TransporterBeamParticle.Motion(random.nextDouble() * Math.PI * 2,
                                        COLUMN_RADIUS * 1.3, random.nextDouble() * COLUMN_HEIGHT, -spin, 0.0,
                                        -0.025, 20, 0.04f), rgb);
                    }
                }
            }
        }
    }

    private static boolean chance(RandomSource random, double odds) {
        return random.nextDouble() < odds;
    }

    private static int whole(RandomSource random, double mean) {
        int count = (int) mean;
        return count + (random.nextDouble() < mean - count ? 1 : 0);
    }

    /**
     * The beam's colour this tick (plan section 14.2): blue-white, an involuntary transport red-violet, an emergency
     * one pulsing amber; the colour-safe palette takes hues told apart without red-green vision. Shape tells them
     * apart as well (the involuntary ring and ribbons are broken, the emergency beam pulses), never hue alone.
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

    private static void render(WorldRenderContext context) {
        if (EFFECTS.isEmpty() || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        Matrix4f pose = context.matrixStack().last().pose();
        float partial = context.tickDelta();
        TransporterVisualSettings settings = TransporterSettingsHolder.get();
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        boolean reducedMotion = settings.motionReduced(accessibility);
        boolean coloursSafe = settings.coloursSafe(accessibility);
        double brightness = settings.brightness();
        int ribbons = settings.ribbons();
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        try {
            for (Effect effect : nearest(camera)) {
                double raw = effect.tick() + partial;
                double tick = TransportEffectTimeline.standardTick(raw, effect.commitTick);
                float[] rgb = colour(effect.look, raw, coloursSafe);
                double pulse = effect.look == TransportCycleEvent.Look.EMERGENCY
                        ? 0.7 + 0.3 * TransportEffectTimeline.emergencyPulse(raw) : 1.0;
                boolean broken = effect.look == TransportCycleEvent.Look.INVOLUNTARY;
                double gain = brightness * pulse;
                double since = effect.since(partial);
                double source = TransportEffectTimeline.sourceColumn(tick, effect.cut, since) * gain;
                double destination = TransportEffectTimeline.destinationColumn(tick, effect.committed, effect.cut,
                        since) * gain;
                double ribbon = TransportEffectTimeline.ribbons(tick, effect.committed, effect.cut, since) * gain;
                double ring = TransportEffectTimeline.sourceRing(tick, effect.committed, effect.cut, since);
                double anchor = TransportEffectTimeline.anchor(tick, effect.committed, effect.cut, since);
                double angle = TransportEffectTimeline.ribbonAngle(tick, reducedMotion);
                for (TransportCycleEvent.Leg leg : effect.legs) {
                    leg.from().map(TransportCycleEvent.End::at).ifPresent(at -> {
                        column(buffer, pose, camera, at, source, rgb);
                        edges(buffer, pose, camera, at, source, rgb);
                        if (ribbons > 0) {
                            ribbons(buffer, pose, camera, at, ribbon, angle, ribbons, broken, rgb);
                        }
                        ring(buffer, pose, camera, at, ring, Math.min(1.0, source + 0.25 * gain), broken, rgb);
                    });
                    leg.to().map(TransportCycleEvent.End::at).ifPresent(at -> {
                        column(buffer, pose, camera, at, destination, rgb);
                        edges(buffer, pose, camera, at, destination, rgb);
                        disc(buffer, pose, camera, at, anchor * brightness, rgb);
                        ring(buffer, pose, camera, at, 1.0, Math.min(1.0, anchor) * 0.6 * brightness, broken, rgb);
                    });
                }
            }
        } finally {
            tesselator.end();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    private static int alpha(double share) {
        return (int) Math.round(Math.max(0.0, Math.min(1.0, share)) * 255);
    }

    private static int channel(float value, double lift) {
        return (int) Math.round(Math.min(1.0, value + (1.0 - value) * lift) * 255);
    }

    /** A soft cylinder of light standing on a pad: bright at its foot, fading to nothing at its head. */
    private static void column(BufferBuilder buffer, Matrix4f pose, Vec3 camera, WorldPoint at, double strength,
            float[] rgb) {
        if (strength <= 0.01) {
            return;
        }
        float x = (float) (at.x() - camera.x);
        float y = (float) (at.y() - camera.y);
        float z = (float) (at.z() - camera.z);
        int foot = (int) Math.round(Math.min(1.0, strength) * 110);
        int r = channel(rgb[0], 0.0);
        int g = channel(rgb[1], 0.0);
        int b = channel(rgb[2], 0.0);
        int rt = channel(rgb[0], 0.4);
        int gt = channel(rgb[1], 0.4);
        int bt = channel(rgb[2], 0.4);
        float top = y + (float) COLUMN_HEIGHT;
        for (int side = 0; side < COLUMN_SIDES; side++) {
            double a0 = Math.PI * 2 * side / COLUMN_SIDES;
            double a1 = Math.PI * 2 * (side + 1) / COLUMN_SIDES;
            float x0 = x + (float) (Math.cos(a0) * COLUMN_RADIUS);
            float z0 = z + (float) (Math.sin(a0) * COLUMN_RADIUS);
            float x1 = x + (float) (Math.cos(a1) * COLUMN_RADIUS);
            float z1 = z + (float) (Math.sin(a1) * COLUMN_RADIUS);
            buffer.vertex(pose, x0, y, z0).color(r, g, b, foot).endVertex();
            buffer.vertex(pose, x1, y, z1).color(r, g, b, foot).endVertex();
            buffer.vertex(pose, x1, top, z1).color(rt, gt, bt, 0).endVertex();
            buffer.vertex(pose, x0, top, z0).color(rt, gt, bt, 0).endVertex();
        }
    }

    /** The column's two bright edges as the camera sees them: thin vertical strips at its silhouette. */
    private static void edges(BufferBuilder buffer, Matrix4f pose, Vec3 camera, WorldPoint at, double strength,
            float[] rgb) {
        if (strength <= 0.05) {
            return;
        }
        double dx = at.x() - camera.x;
        double dz = at.z() - camera.z;
        double length = Math.sqrt(dx * dx + dz * dz);
        if (length < 1e-3) {
            return;
        }
        double px = -dz / length;
        double pz = dx / length;
        int a = alpha(strength * 0.8);
        int r = channel(rgb[0], 0.6);
        int g = channel(rgb[1], 0.6);
        int b = channel(rgb[2], 0.6);
        float y = (float) (at.y() - camera.y);
        float top = y + (float) (COLUMN_HEIGHT * 0.9);
        for (int sideSign = -1; sideSign <= 1; sideSign += 2) {
            double cx = dx + px * COLUMN_RADIUS * sideSign;
            double cz = dz + pz * COLUMN_RADIUS * sideSign;
            float x0 = (float) (cx - px * EDGE_WIDTH);
            float z0 = (float) (cz - pz * EDGE_WIDTH);
            float x1 = (float) (cx + px * EDGE_WIDTH);
            float z1 = (float) (cz + pz * EDGE_WIDTH);
            buffer.vertex(pose, x0, y, z0).color(r, g, b, a).endVertex();
            buffer.vertex(pose, x1, y, z1).color(r, g, b, a).endVertex();
            buffer.vertex(pose, x1, top, z1).color(r, g, b, 0).endVertex();
            buffer.vertex(pose, x0, top, z0).color(r, g, b, 0).endVertex();
        }
    }

    /**
     * The helical ribbons round the passenger (plan section 14.3: six strips of 24 quads), rising with their strength
     * and turning with the tick. An involuntary transport's ribbons are broken into dashes.
     */
    private static void ribbons(BufferBuilder buffer, Matrix4f pose, Vec3 camera, WorldPoint at, double strength,
            double turn, int count, boolean broken, float[] rgb) {
        if (strength <= 0.01) {
            return;
        }
        float x = (float) (at.x() - camera.x);
        float y = (float) (at.y() - camera.y);
        float z = (float) (at.z() - camera.z);
        double radius = COLUMN_RADIUS * 0.82;
        double reach = COLUMN_HEIGHT * Math.min(1.0, strength + 0.1);
        int a = alpha(strength * 0.55);
        int r = channel(rgb[0], 0.3);
        int g = channel(rgb[1], 0.3);
        int b = channel(rgb[2], 0.3);
        for (int ribbon = 0; ribbon < count; ribbon++) {
            double phase = turn + Math.PI * 2 * ribbon / count;
            for (int i = 0; i < RIBBON_QUADS; i++) {
                if (broken && i % 4 == 3) {
                    continue;
                }
                double h0 = COLUMN_HEIGHT * i / RIBBON_QUADS;
                double h1 = COLUMN_HEIGHT * (i + 1) / RIBBON_QUADS;
                if (h0 >= reach) {
                    break;
                }
                double t0 = phase + h0 * RIBBON_TWIST;
                double t1 = phase + h1 * RIBBON_TWIST;
                float x0 = x + (float) (Math.cos(t0) * radius);
                float z0 = z + (float) (Math.sin(t0) * radius);
                float x1 = x + (float) (Math.cos(t1) * radius);
                float z1 = z + (float) (Math.sin(t1) * radius);
                int top = (int) Math.round(a * (1.0 - h1 / COLUMN_HEIGHT));
                int foot = (int) Math.round(a * (1.0 - h0 / COLUMN_HEIGHT));
                buffer.vertex(pose, x0, y + (float) h0, z0).color(r, g, b, foot).endVertex();
                buffer.vertex(pose, x1, y + (float) h1, z1).color(r, g, b, top).endVertex();
                buffer.vertex(pose, x1, y + (float) (h1 + RIBBON_WIDTH), z1).color(r, g, b, top).endVertex();
                buffer.vertex(pose, x0, y + (float) (h0 + RIBBON_WIDTH), z0).color(r, g, b, foot).endVertex();
            }
        }
    }

    /** The ring decal on the floor under a slot, padless or not; broken into dashes for an involuntary transport. */
    private static void ring(BufferBuilder buffer, Matrix4f pose, Vec3 camera, WorldPoint at, double share,
            double strength, boolean broken, float[] rgb) {
        if (share <= 0.01 || strength <= 0.01) {
            return;
        }
        float x = (float) (at.x() - camera.x);
        float y = (float) (at.y() - camera.y) + 0.02f;
        float z = (float) (at.z() - camera.z);
        double outer = RING_RADIUS * share;
        double inner = Math.max(0.0, outer - RING_WIDTH);
        int a = alpha(strength * 0.7);
        int r = channel(rgb[0], 0.2);
        int g = channel(rgb[1], 0.2);
        int b = channel(rgb[2], 0.2);
        for (int i = 0; i < RING_SEGMENTS; i++) {
            if (broken && i % 2 == 1) {
                continue;
            }
            double a0 = Math.PI * 2 * i / RING_SEGMENTS;
            double a1 = Math.PI * 2 * (i + 1) / RING_SEGMENTS;
            buffer.vertex(pose, x + (float) (Math.cos(a0) * inner), y, z + (float) (Math.sin(a0) * inner))
                    .color(r, g, b, a).endVertex();
            buffer.vertex(pose, x + (float) (Math.cos(a0) * outer), y, z + (float) (Math.sin(a0) * outer))
                    .color(r, g, b, a).endVertex();
            buffer.vertex(pose, x + (float) (Math.cos(a1) * outer), y, z + (float) (Math.sin(a1) * outer))
                    .color(r, g, b, a).endVertex();
            buffer.vertex(pose, x + (float) (Math.cos(a1) * inner), y, z + (float) (Math.sin(a1) * inner))
                    .color(r, g, b, a).endVertex();
        }
    }

    /** The anchor disc at a destination slot: brighter and wider at the commit's pulse. */
    private static void disc(BufferBuilder buffer, Matrix4f pose, Vec3 camera, WorldPoint at, double brightness,
            float[] rgb) {
        if (brightness <= 0.01) {
            return;
        }
        float x = (float) (at.x() - camera.x);
        float y = (float) (at.y() - camera.y) + 0.015f;
        float z = (float) (at.z() - camera.z);
        double radius = DISC_RADIUS * (brightness > 1.0 ? 1.0 + (brightness - 1.0) * 0.8 : 1.0);
        int centre = alpha(Math.min(1.0, brightness) * 0.55);
        int r = channel(rgb[0], brightness > 1.0 ? 0.5 : 0.1);
        int g = channel(rgb[1], brightness > 1.0 ? 0.5 : 0.1);
        int b = channel(rgb[2], brightness > 1.0 ? 0.5 : 0.1);
        for (int i = 0; i < RING_SEGMENTS; i++) {
            double a0 = Math.PI * 2 * i / RING_SEGMENTS;
            double a1 = Math.PI * 2 * (i + 1) / RING_SEGMENTS;
            buffer.vertex(pose, x, y, z).color(r, g, b, centre).endVertex();
            buffer.vertex(pose, x + (float) (Math.cos(a0) * radius), y, z + (float) (Math.sin(a0) * radius))
                    .color(r, g, b, 0).endVertex();
            buffer.vertex(pose, x + (float) (Math.cos(a1) * radius), y, z + (float) (Math.sin(a1) * radius))
                    .color(r, g, b, 0).endVertex();
            buffer.vertex(pose, x, y, z).color(r, g, b, centre).endVertex();
        }
    }

    private static void hud(GuiGraphics graphics, float tickDelta) {
        Minecraft client = Minecraft.getInstance();
        TransporterVisualSettings settings = TransporterSettingsHolder.get();
        if (EFFECTS.isEmpty() || client.player == null || client.options.hideGui || !settings.firstPerson()) {
            return;
        }
        UUID self = client.player.getUUID();
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        boolean reducedMotion = settings.motionReduced(accessibility);
        boolean reducedFlash = settings.flashesReduced(accessibility);
        double vignette = 0.0;
        double flash = 0.0;
        float[] tint = colour(TransportCycleEvent.Look.STANDARD, 0, false);
        for (Effect effect : EFFECTS.values()) {
            if (!effect.carries(self) || (effect.ended && !effect.committed)) {
                continue;
            }
            int tick = effect.standard();
            double here = TransportEffectTimeline.vignette(tick, reducedMotion);
            if (here > vignette) {
                vignette = here;
                tint = colour(effect.look, effect.tick(), settings.coloursSafe(accessibility));
            }
            flash = Math.max(flash, TransportEffectTimeline.flash(tick, reducedFlash));
        }
        vignette *= settings.brightness();
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        if (vignette > 0.0) {
            int rgb = (channel(tint[0], 0.0) << 16) | (channel(tint[1], 0.0) << 8) | channel(tint[2], 0.0);
            int bands = 12;
            int depth = Math.max(4, Math.min(width, height) / 5);
            for (int band = 0; band < bands; band++) {
                int inset = depth * band / bands;
                int alpha = (int) Math.round(vignette * 70 * (bands - band) / bands);
                int argb = (alpha << 24) | rgb;
                int step = Math.max(1, depth / bands);
                graphics.fill(inset, inset, width - inset, inset + step, argb);
                graphics.fill(inset, height - inset - step, width - inset, height - inset, argb);
                graphics.fill(inset, inset + step, inset + step, height - inset - step, argb);
                graphics.fill(width - inset - step, inset + step, width - inset, height - inset - step, argb);
            }
        }
        if (flash > 0.0) {
            graphics.fill(0, 0, width, height, ((int) Math.round(flash * 150 * settings.brightness()) << 24)
                    | 0xE8F6FF);
        }
    }

    private static final class Effect {
        private long start;
        private List<TransportCycleEvent.Leg> legs = List.of();
        private TransportCycleEvent.Look look = TransportCycleEvent.Look.STANDARD;
        private int commitTick = TransportCycleEvent.STANDARD_COMMIT;
        private final AtomicInteger budget = new AtomicInteger();
        private volatile boolean gone;
        private boolean committed;
        private boolean ended;
        private long endedAt;
        /** The standard tick it was aborted at, under 0 when it was not. */
        private double cut = TransportEffectTimeline.NOT_CUT;
        private int lastCueTick = -1;

        private Effect(long start) {
            this.start = start;
        }

        private int tick() {
            return (int) Math.max(0, Math.min(Integer.MAX_VALUE, clientTick - start));
        }

        /** @return the tick on the standard table: an involuntary transport's stretched */
        private int standard() {
            return TransportEffectTimeline.standardTick(tick(), commitTick);
        }

        private WorldPoint from(UUID passenger) {
            for (TransportCycleEvent.Leg leg : legs) {
                if (leg.passenger().equals(passenger)) {
                    return leg.from().map(TransportCycleEvent.End::at).orElse(null);
                }
            }
            return null;
        }

        private WorldPoint to(UUID passenger) {
            for (TransportCycleEvent.Leg leg : legs) {
                if (leg.passenger().equals(passenger)) {
                    return leg.to().map(TransportCycleEvent.End::at).orElse(null);
                }
            }
            return null;
        }

        private double distanceSquared(Vec3 eye) {
            double best = Double.MAX_VALUE;
            for (TransportCycleEvent.Leg leg : legs) {
                for (Optional<TransportCycleEvent.End> end : List.of(leg.from(), leg.to())) {
                    if (end.isPresent()) {
                        double dx = end.get().at().x() - eye.x;
                        double dy = end.get().at().y() - eye.y;
                        double dz = end.get().at().z() - eye.z;
                        best = Math.min(best, dx * dx + dy * dy + dz * dz);
                    }
                }
            }
            return best;
        }

        private boolean carries(UUID entity) {
            for (TransportCycleEvent.Leg leg : legs) {
                if (leg.passenger().equals(entity)) {
                    return true;
                }
            }
            return false;
        }

        /** @return ticks since it ended, with the frame's fraction; under 0 while it runs */
        private double since(float partialTick) {
            return ended ? clientTick - endedAt + partialTick : TransportEffectTimeline.NOT_CUT;
        }
    }
}
