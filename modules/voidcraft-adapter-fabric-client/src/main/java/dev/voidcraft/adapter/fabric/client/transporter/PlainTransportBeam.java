package dev.voidcraft.adapter.fabric.client.transporter;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.transporter.TransportEffectTimeline;
import dev.voidcraft.client.transporter.TransporterVisualSettings;
import dev.voidcraft.model.transporter.TransportCycleEvent;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * The plain transporter beam (plan section 14.3), drawn from {@link TransportEffects#scenes} while
 * {@code TransporterLook} cannot draw the beam as light: a soft column at each stand with its two bright edges, the
 * helical ribbons and the floor ring at the source, the anchor disc at the destination, motes and sparks riding each
 * stand, and the passenger's own shimmer and flash. Each is drawn up its stand's own axis, so on a tilted deck the
 * column stands on the deck. Client thread only.
 */
final class PlainTransportBeam {

    private static final double COLUMN_RADIUS = 0.45;
    private static final double COLUMN_HEIGHT = 2.1;
    private static final int COLUMN_SIDES = 16;
    private static final int RIBBON_QUADS = 24;
    /** Radians a ribbon turns a metre up the column: one turn over its height. */
    private static final double RIBBON_TWIST = Math.PI * 2 / COLUMN_HEIGHT;
    private static final double RIBBON_WIDTH = 0.07;
    private static final double EDGE_WIDTH = 0.015;
    private static final double RING_RADIUS = 0.6;
    private static final double RING_WIDTH = 0.07;
    private static final double DISC_RADIUS = 0.45;
    private static final int RING_SEGMENTS = 32;

    private PlainTransportBeam() {
    }

    /**
     * The two directions across a stand's axis: with the world's up they are east and south, as the beam was drawn
     * before it knew a deck's tilt.
     *
     * @param up the stand's up, unit
     * @param across set to the first, unit
     * @param along set to the second, unit
     */
    static void basis(Vector3f up, Vector3f across, Vector3f along) {
        up.cross(0.0f, 0.0f, 1.0f, across);
        if (across.lengthSquared() < 1e-6f) {
            up.cross(1.0f, 0.0f, 0.0f, across);
        }
        across.normalize();
        across.cross(up, along).normalize();
    }

    /** Where one stand's beam is drawn from, relative to the camera, and its axes. */
    private static final class Frame {
        private final float x;
        private final float y;
        private final float z;
        private final Vector3f up;
        private final Vector3f across = new Vector3f();
        private final Vector3f along = new Vector3f();

        private Frame(TransportScene.Stand stand, Vec3 camera) {
            Vector3d feet = stand.feet();
            this.x = (float) (feet.x - camera.x);
            this.y = (float) (feet.y - camera.y);
            this.z = (float) (feet.z - camera.z);
            this.up = stand.up();
            basis(up, across, along);
        }

        /** One vertex so far across, along and up from the feet. */
        private void put(BufferBuilder buffer, Matrix4f pose, double a, double b, double h, int red, int green,
                int blue, int alpha) {
            buffer.vertex(pose, x + (float) (across.x * a + along.x * b + up.x * h),
                    y + (float) (across.y * a + along.y * b + up.y * h),
                    z + (float) (across.z * a + along.z * b + up.z * h)).color(red, green, blue, alpha).endVertex();
        }
    }

    /**
     * Draws every scene's beams.
     *
     * @param context the world render
     * @param scenes this frame's scenes
     */
    static void render(WorldRenderContext context, List<TransportScene> scenes) {
        if (scenes.isEmpty() || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        Matrix4f pose = context.matrixStack().last().pose();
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
            for (TransportScene scene : scenes) {
                double tick = scene.tick();
                double since = scene.since();
                float[] rgb = TransportEffects.colour(scene.look(), scene.raw(), coloursSafe);
                double pulse = scene.look() == TransportCycleEvent.Look.EMERGENCY
                        ? 0.7 + 0.3 * TransportEffectTimeline.emergencyPulse(scene.raw()) : 1.0;
                boolean broken = scene.look() == TransportCycleEvent.Look.INVOLUNTARY;
                double gain = brightness * pulse;
                double source = TransportEffectTimeline.sourceColumn(tick, scene.cut(), since) * gain;
                double destination = TransportEffectTimeline.destinationColumn(tick, scene.committed(), scene.cut(),
                        since) * gain;
                double ribbon = TransportEffectTimeline.ribbons(tick, scene.committed(), scene.cut(), since) * gain;
                double ring = TransportEffectTimeline.sourceRing(tick, scene.committed(), scene.cut(), since);
                double anchor = TransportEffectTimeline.anchor(tick, scene.committed(), scene.cut(), since);
                double angle = TransportEffectTimeline.ribbonAngle(tick, reducedMotion);
                for (TransportScene.Stand stand : scene.stands()) {
                    Frame at = new Frame(stand, camera);
                    if (!stand.arriving()) {
                        column(buffer, pose, at, source, rgb);
                        edges(buffer, pose, at, stand, camera, source, rgb);
                        if (ribbons > 0) {
                            ribbons(buffer, pose, at, ribbon, angle, ribbons, broken, rgb);
                        }
                        ring(buffer, pose, at, ring, Math.min(1.0, source + 0.25 * gain), broken, rgb);
                    } else {
                        column(buffer, pose, at, destination, rgb);
                        edges(buffer, pose, at, stand, camera, destination, rgb);
                        disc(buffer, pose, at, anchor * brightness, rgb);
                        ring(buffer, pose, at, 1.0, Math.min(1.0, anchor) * 0.6 * brightness, broken, rgb);
                    }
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
    private static void column(BufferBuilder buffer, Matrix4f pose, Frame at, double strength, float[] rgb) {
        if (strength <= 0.01) {
            return;
        }
        int foot = (int) Math.round(Math.min(1.0, strength) * 110);
        int r = channel(rgb[0], 0.0);
        int g = channel(rgb[1], 0.0);
        int b = channel(rgb[2], 0.0);
        int rt = channel(rgb[0], 0.4);
        int gt = channel(rgb[1], 0.4);
        int bt = channel(rgb[2], 0.4);
        for (int side = 0; side < COLUMN_SIDES; side++) {
            double a0 = Math.PI * 2 * side / COLUMN_SIDES;
            double a1 = Math.PI * 2 * (side + 1) / COLUMN_SIDES;
            double x0 = Math.cos(a0) * COLUMN_RADIUS;
            double z0 = Math.sin(a0) * COLUMN_RADIUS;
            double x1 = Math.cos(a1) * COLUMN_RADIUS;
            double z1 = Math.sin(a1) * COLUMN_RADIUS;
            at.put(buffer, pose, x0, z0, 0.0, r, g, b, foot);
            at.put(buffer, pose, x1, z1, 0.0, r, g, b, foot);
            at.put(buffer, pose, x1, z1, COLUMN_HEIGHT, rt, gt, bt, 0);
            at.put(buffer, pose, x0, z0, COLUMN_HEIGHT, rt, gt, bt, 0);
        }
    }

    /** The column's two bright edges as the camera sees them: thin strips up its axis at its silhouette. */
    private static void edges(BufferBuilder buffer, Matrix4f pose, Frame at, TransportScene.Stand stand, Vec3 camera,
            double strength, float[] rgb) {
        if (strength <= 0.05) {
            return;
        }
        Vector3f up = stand.up();
        Vector3d seen = new Vector3d(stand.feet()).sub(camera.x, camera.y, camera.z);
        double rise = seen.x * up.x + seen.y * up.y + seen.z * up.z;
        seen.sub(up.x * rise, up.y * rise, up.z * rise);
        double flat = seen.length();
        if (flat < 1e-3) {
            return;
        }
        // Across the line of sight in the plane of the deck, in the stand's own axes.
        double towardA = (seen.x * at.across.x + seen.y * at.across.y + seen.z * at.across.z) / flat;
        double towardB = (seen.x * at.along.x + seen.y * at.along.y + seen.z * at.along.z) / flat;
        double pa = -towardB;
        double pb = towardA;
        int a = alpha(strength * 0.8);
        int r = channel(rgb[0], 0.6);
        int g = channel(rgb[1], 0.6);
        int b = channel(rgb[2], 0.6);
        double top = COLUMN_HEIGHT * 0.9;
        for (int sideSign = -1; sideSign <= 1; sideSign += 2) {
            double ca = pa * COLUMN_RADIUS * sideSign;
            double cb = pb * COLUMN_RADIUS * sideSign;
            at.put(buffer, pose, ca - pa * EDGE_WIDTH, cb - pb * EDGE_WIDTH, 0.0, r, g, b, a);
            at.put(buffer, pose, ca + pa * EDGE_WIDTH, cb + pb * EDGE_WIDTH, 0.0, r, g, b, a);
            at.put(buffer, pose, ca + pa * EDGE_WIDTH, cb + pb * EDGE_WIDTH, top, r, g, b, 0);
            at.put(buffer, pose, ca - pa * EDGE_WIDTH, cb - pb * EDGE_WIDTH, top, r, g, b, 0);
        }
    }

    /**
     * The helical ribbons round the passenger (plan section 14.3: six strips of 24 quads), rising with their strength
     * and turning with the tick. An involuntary transport's ribbons are broken into dashes.
     */
    private static void ribbons(BufferBuilder buffer, Matrix4f pose, Frame at, double strength, double turn,
            int count, boolean broken, float[] rgb) {
        if (strength <= 0.01) {
            return;
        }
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
                double x0 = Math.cos(t0) * radius;
                double z0 = Math.sin(t0) * radius;
                double x1 = Math.cos(t1) * radius;
                double z1 = Math.sin(t1) * radius;
                int top = (int) Math.round(a * (1.0 - h1 / COLUMN_HEIGHT));
                int foot = (int) Math.round(a * (1.0 - h0 / COLUMN_HEIGHT));
                at.put(buffer, pose, x0, z0, h0, r, g, b, foot);
                at.put(buffer, pose, x1, z1, h1, r, g, b, top);
                at.put(buffer, pose, x1, z1, h1 + RIBBON_WIDTH, r, g, b, top);
                at.put(buffer, pose, x0, z0, h0 + RIBBON_WIDTH, r, g, b, foot);
            }
        }
    }

    /** The ring decal on the floor under a slot, padless or not; broken into dashes for an involuntary transport. */
    private static void ring(BufferBuilder buffer, Matrix4f pose, Frame at, double share, double strength,
            boolean broken, float[] rgb) {
        if (share <= 0.01 || strength <= 0.01) {
            return;
        }
        double lift = 0.02;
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
            at.put(buffer, pose, Math.cos(a0) * inner, Math.sin(a0) * inner, lift, r, g, b, a);
            at.put(buffer, pose, Math.cos(a0) * outer, Math.sin(a0) * outer, lift, r, g, b, a);
            at.put(buffer, pose, Math.cos(a1) * outer, Math.sin(a1) * outer, lift, r, g, b, a);
            at.put(buffer, pose, Math.cos(a1) * inner, Math.sin(a1) * inner, lift, r, g, b, a);
        }
    }

    /** The anchor disc at a destination slot: brighter and wider at the commit's pulse. */
    private static void disc(BufferBuilder buffer, Matrix4f pose, Frame at, double brightness, float[] rgb) {
        if (brightness <= 0.01) {
            return;
        }
        double lift = 0.015;
        double radius = DISC_RADIUS * (brightness > 1.0 ? 1.0 + (brightness - 1.0) * 0.8 : 1.0);
        int centre = alpha(Math.min(1.0, brightness) * 0.55);
        int r = channel(rgb[0], brightness > 1.0 ? 0.5 : 0.1);
        int g = channel(rgb[1], brightness > 1.0 ? 0.5 : 0.1);
        int b = channel(rgb[2], brightness > 1.0 ? 0.5 : 0.1);
        for (int i = 0; i < RING_SEGMENTS; i++) {
            double a0 = Math.PI * 2 * i / RING_SEGMENTS;
            double a1 = Math.PI * 2 * (i + 1) / RING_SEGMENTS;
            at.put(buffer, pose, 0.0, 0.0, lift, r, g, b, centre);
            at.put(buffer, pose, Math.cos(a0) * radius, Math.sin(a0) * radius, lift, r, g, b, 0);
            at.put(buffer, pose, Math.cos(a1) * radius, Math.sin(a1) * radius, lift, r, g, b, 0);
            at.put(buffer, pose, 0.0, 0.0, lift, r, g, b, centre);
        }
    }

    /**
     * The passenger's own shimmer over the view and the flash at the transfer. An aborted transport's shimmer fades
     * from where it was, and it has no flash.
     *
     * @param graphics the HUD
     * @param carrying every transport carrying this player
     */
    static void hud(GuiGraphics graphics, List<TransportScene> carrying) {
        Minecraft client = Minecraft.getInstance();
        TransporterVisualSettings settings = TransporterSettingsHolder.get();
        if (carrying.isEmpty() || client.options.hideGui || !settings.firstPerson()) {
            return;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        boolean reducedMotion = settings.motionReduced(accessibility);
        boolean reducedFlash = settings.flashesReduced(accessibility);
        double vignette = 0.0;
        double flash = 0.0;
        float[] tint = TransportEffects.colour(TransportCycleEvent.Look.STANDARD, 0, false);
        for (TransportScene scene : carrying) {
            double here = scene.aborted() ? TransportEffectTimeline.vignette(scene.cut(), reducedMotion)
                    * TransportEffectTimeline.cutShare(scene.since())
                    : TransportEffectTimeline.vignette(scene.tick(), reducedMotion);
            if (here > vignette) {
                vignette = here;
                tint = TransportEffects.colour(scene.look(), scene.raw(), settings.coloursSafe(accessibility));
            }
            if (!scene.aborted()) {
                flash = Math.max(flash, TransportEffectTimeline.flash(scene.tick(), reducedFlash));
            }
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

    /**
     * This tick's motes and sparks for one transport (plan section 14.2): motes spiral up the source column in stages
     * 2 and 3 and settle after the commit, sparks run round the ring over the precharge and burst at the arrival,
     * and motes converge on the destination over the materialize. Each rides its stand, and each passenger's beam
     * keeps at most {@value TransporterBeamParticle#MAX_PER_PASSENGER} alive.
     *
     * @param level the level
     * @param random the level's random source
     * @param run the transport
     * @param scene its scene at the start of this tick
     * @param settings the player's transporter settings
     */
    static void emit(ClientLevel level, RandomSource random, TransportRun run, TransportScene scene,
            TransporterVisualSettings settings) {
        if (scene.aborted()) {
            return;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        double share = settings.particleShare();
        boolean reducedMotion = settings.motionReduced(accessibility);
        int tick = (int) Math.floor(scene.tick());
        float[] rgb = TransportEffects.colour(scene.look(), scene.raw(), settings.coloursSafe(accessibility));
        double spin = reducedMotion ? 0.0 : 0.09;
        for (TransportScene.Stand stand : scene.stands()) {
            UUID passenger = stand.passenger();
            boolean arriving = stand.arriving();
            Supplier<TransportScene.Stand> at = () -> run.placed(passenger, arriving);
            var budget = run.budget(passenger);
            if (!arriving) {
                if (tick < 6 && chance(random, share * 0.6)) {
                    TransporterBeamParticle.emit(level, true, at, budget, new TransporterBeamParticle.Motion(
                            random.nextDouble() * Math.PI * 2, COLUMN_RADIUS * 1.1, 0.03, spin * 2, 0.0, 0.0, 10,
                            0.05f), rgb);
                } else if (tick >= 6 && tick < TransportEffectTimeline.COMMIT) {
                    int count = whole(random, share * (tick < 16 ? 1.5 : 2.5));
                    for (int i = 0; i < count; i++) {
                        TransporterBeamParticle.emit(level, false, at, budget,
                                new TransporterBeamParticle.Motion(random.nextDouble() * Math.PI * 2,
                                        COLUMN_RADIUS * (0.3 + 0.6 * random.nextDouble()),
                                        random.nextDouble() * 0.4, spin, 0.05 + random.nextDouble() * 0.04, 0.0,
                                        24 + random.nextInt(10), 0.045f), rgb);
                    }
                } else if (scene.committed() && tick < 50 && chance(random, share * 0.5)) {
                    TransporterBeamParticle.emit(level, false, at, budget,
                            new TransporterBeamParticle.Motion(random.nextDouble() * Math.PI * 2,
                                    COLUMN_RADIUS * random.nextDouble(), 0.4 + random.nextDouble() * 1.4, 0.0,
                                    -0.03, 0.0, 18, 0.035f), rgb);
                }
            } else if (scene.committed()) {
                if (tick == TransportEffectTimeline.COMMIT || tick == TransportEffectTimeline.COMMIT + 1) {
                    int burst = whole(random, share * 4);
                    for (int i = 0; i < burst; i++) {
                        TransporterBeamParticle.emit(level, true, at, budget,
                                new TransporterBeamParticle.Motion(random.nextDouble() * Math.PI * 2, 0.1, 0.05,
                                        0.0, 0.02, 0.04, 10, 0.06f), rgb);
                    }
                } else if (tick > TransportEffectTimeline.COMMIT && tick < 50) {
                    int count = whole(random, share * 2);
                    for (int i = 0; i < count; i++) {
                        TransporterBeamParticle.emit(level, false, at, budget,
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
}
