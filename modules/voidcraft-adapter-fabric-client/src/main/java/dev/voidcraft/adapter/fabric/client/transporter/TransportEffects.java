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
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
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
import net.minecraft.core.particles.ParticleTypes;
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
    private static final int COLUMN_SIDES = 10;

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
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(EFFECTS::clear));
    }

    /**
     * Whether an entity is a passenger between dematerialize and materialize, and so is not drawn.
     *
     * @param entity the entity's UUID
     * @return whether to hide it this frame
     */
    public static boolean hides(UUID entity) {
        for (Effect effect : EFFECTS.values()) {
            if (TransportEffectTimeline.hidden(effect.tick(), effect.committed, effect.ended)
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
            double tick = effect.tick() + partialTick;
            double progress = TransportEffectTimeline.dissolve(tick, effect.committed, effect.ended);
            if (progress > 0.0) {
                return Optional.of(new Dissolve(progress, TransportEffectTimeline.fromFeet(effect.committed),
                        (entity.getLeastSignificantBits() & 0xFFFF) / 1024.0f));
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
     */
    public record Dissolve(double progress, boolean leaving, float seed) {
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
        ClientLevel level = Minecraft.getInstance().level;
        switch (event.kind()) {
            case COMMIT -> {
                effect.committed = true;
                if (level != null) {
                    for (TransportCycleEvent.Leg leg : effect.legs) {
                        leg.from().ifPresent(at -> play(level, CombatCue.TRANSPORTER_TRANSFER, at));
                    }
                }
            }
            case COMPLETE -> {
                effect.committed = true;
                effect.ended = true;
                effect.endedAt = clientTick;
            }
            case ABORT -> {
                if (!effect.ended && level != null && !effect.committed) {
                    for (TransportCycleEvent.Leg leg : effect.legs) {
                        leg.from().ifPresent(at -> play(level, CombatCue.TRANSPORTER_ABORT, at));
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
            EFFECTS.clear();
            dev.voidcraft.adapter.fabric.client.bridge.TransporterHologramCache.release();
            dev.voidcraft.adapter.fabric.client.bridge.TransporterHologramCache.releasePhysical();
            dev.voidcraft.adapter.fabric.client.bridge.TransporterProjectionRenderer.release();
        }
        if (level == null) {
            return;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        RandomSource random = level.random;
        Iterator<Effect> each = EFFECTS.values().iterator();
        while (each.hasNext()) {
            Effect effect = each.next();
            int tick = effect.tick();
            boolean faded = effect.ended && clientTick - effect.endedAt > FADE_TICKS;
            if (faded || tick > TransportEffectTimeline.LENGTH + FADE_TICKS * 4) {
                each.remove();
                continue;
            }
            for (CombatCue cue : TransportEffectTimeline.cues(effect.lastCueTick, tick, effect.committed)) {
                if (effect.ended && !effect.committed) {
                    break;
                }
                for (TransportCycleEvent.Leg leg : effect.legs) {
                    boolean atDestination = cue == CombatCue.TRANSPORTER_MATERIALIZE
                            || cue == CombatCue.TRANSPORTER_COMPLETE;
                    (atDestination ? leg.to() : leg.from()).ifPresent(at -> play(level, cue, at));
                }
            }
            effect.lastCueTick = tick;
            int sparks = accessibility.motionReduced() ? 1 : 3;
            for (TransportCycleEvent.Leg leg : effect.legs) {
                leg.from().ifPresent(at -> particles(level, random, at, effect.sourceStrength(), sparks));
                leg.to().ifPresent(at -> particles(level, random, at, effect.destinationStrength(), sparks));
            }
        }
    }

    private static void particles(ClientLevel level, RandomSource random, WorldPoint at, double strength, int most) {
        int count = (int) Math.round(strength * most);
        for (int i = 0; i < count; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double radius = COLUMN_RADIUS * Math.sqrt(random.nextDouble());
            level.addParticle(i % 2 == 0 ? ParticleTypes.END_ROD : ParticleTypes.ELECTRIC_SPARK,
                    at.x() + Math.cos(angle) * radius, at.y() + random.nextDouble() * COLUMN_HEIGHT,
                    at.z() + Math.sin(angle) * radius, 0.0, 0.02 + random.nextDouble() * 0.03, 0.0);
        }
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
            for (Effect effect : EFFECTS.values()) {
                for (TransportCycleEvent.Leg leg : effect.legs) {
                    leg.from().ifPresent(at -> column(buffer, pose, camera, at, effect.sourceStrength()));
                    leg.to().ifPresent(at -> column(buffer, pose, camera, at, effect.destinationStrength()));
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

    /** A soft cylinder of light standing on a pad: bright at its foot, fading to nothing at its head. */
    private static void column(BufferBuilder buffer, Matrix4f pose, Vec3 camera, WorldPoint at, double strength) {
        if (strength <= 0.01) {
            return;
        }
        float x = (float) (at.x() - camera.x);
        float y = (float) (at.y() - camera.y);
        float z = (float) (at.z() - camera.z);
        int foot = (int) Math.round(Math.min(1.0, strength) * 110);
        for (int side = 0; side < COLUMN_SIDES; side++) {
            double a0 = Math.PI * 2 * side / COLUMN_SIDES;
            double a1 = Math.PI * 2 * (side + 1) / COLUMN_SIDES;
            float x0 = x + (float) (Math.cos(a0) * COLUMN_RADIUS);
            float z0 = z + (float) (Math.sin(a0) * COLUMN_RADIUS);
            float x1 = x + (float) (Math.cos(a1) * COLUMN_RADIUS);
            float z1 = z + (float) (Math.sin(a1) * COLUMN_RADIUS);
            float top = y + (float) COLUMN_HEIGHT;
            buffer.vertex(pose, x0, y, z0).color(150, 220, 255, foot).endVertex();
            buffer.vertex(pose, x1, y, z1).color(150, 220, 255, foot).endVertex();
            buffer.vertex(pose, x1, top, z1).color(200, 240, 255, 0).endVertex();
            buffer.vertex(pose, x0, top, z0).color(200, 240, 255, 0).endVertex();
        }
    }

    private static void hud(GuiGraphics graphics, float tickDelta) {
        Minecraft client = Minecraft.getInstance();
        if (EFFECTS.isEmpty() || client.player == null || client.options.hideGui) {
            return;
        }
        UUID self = client.player.getUUID();
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        double vignette = 0.0;
        double flash = 0.0;
        for (Effect effect : EFFECTS.values()) {
            if (!effect.carries(self) || (effect.ended && !effect.committed)) {
                continue;
            }
            vignette = Math.max(vignette,
                    TransportEffectTimeline.vignette(effect.tick(), accessibility.motionReduced()));
            flash = Math.max(flash, TransportEffectTimeline.flash(effect.tick(), accessibility.flashReduced()));
        }
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        if (vignette > 0.0) {
            int bands = 12;
            int depth = Math.max(4, Math.min(width, height) / 5);
            for (int band = 0; band < bands; band++) {
                int inset = depth * band / bands;
                int alpha = (int) Math.round(vignette * 70 * (bands - band) / bands);
                int argb = (alpha << 24) | 0x8FD8FF;
                int step = Math.max(1, depth / bands);
                graphics.fill(inset, inset, width - inset, inset + step, argb);
                graphics.fill(inset, height - inset - step, width - inset, height - inset, argb);
                graphics.fill(inset, inset + step, inset + step, height - inset - step, argb);
                graphics.fill(width - inset - step, inset + step, width - inset, height - inset - step, argb);
            }
        }
        if (flash > 0.0) {
            graphics.fill(0, 0, width, height, ((int) Math.round(flash * 150) << 24) | 0xE8F6FF);
        }
    }

    private static final class Effect {
        private long start;
        private List<TransportCycleEvent.Leg> legs = List.of();
        private boolean committed;
        private boolean ended;
        private long endedAt;
        private int lastCueTick = -1;

        private Effect(long start) {
            this.start = start;
        }

        private int tick() {
            return (int) Math.max(0, Math.min(Integer.MAX_VALUE, clientTick - start));
        }

        private boolean carries(UUID entity) {
            for (TransportCycleEvent.Leg leg : legs) {
                if (leg.passenger().equals(entity)) {
                    return true;
                }
            }
            return false;
        }

        private double sourceStrength() {
            double strength = TransportEffectTimeline.sourceColumn(tick(), ended && !committed);
            return ended && !committed ? strength * fade() : strength;
        }

        private double destinationStrength() {
            return ended && !committed ? 0.0 : TransportEffectTimeline.destinationColumn(tick(), committed);
        }

        private double fade() {
            return Math.max(0.0, 1.0 - (clientTick - endedAt) / (double) FADE_TICKS);
        }
    }
}
