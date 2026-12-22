package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * What an observer outside a warping ship sees (Issue #43, ADR-0171 D9), from the server's {@code voidcraft:warp_event}
 * alone: at a departure, a white-blue flash where the hull was, a light line streaking off down the lane and a ring
 * of shock spreading round it; at an arrival, a line converging from up the lane into a flash; at an emergency
 * drop-out, the same in red. Drawn in world space after the translucent pass, additive, for two seconds each. At most
 * {@link #MAX_EFFECTS} at once; reduced flash dims the flash to a glow.
 */
final class WarpEventEffects {

    static final int MAX_EFFECTS = 16;
    static final long LIFETIME_NANOS = 2_000_000_000L;
    private static final double STREAK_METRES = 900;

    private record Effect(Warp.Event event, long start) { }

    private static final List<Effect> EFFECTS = new ArrayList<>();

    private WarpEventEffects() {
    }

    static void add(Warp.Event event, long now) {
        if (EFFECTS.size() >= MAX_EFFECTS) {
            EFFECTS.remove(0);
        }
        EFFECTS.add(new Effect(event, now));
    }

    static void clear() {
        EFFECTS.clear();
    }

    static void render(WorldRenderContext context) {
        if (EFFECTS.isEmpty() || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        long now = System.nanoTime();
        boolean reducedFlash = AccessibilityHolder.get().flashReduced();
        Vec3 camera = context.camera().getPosition();
        PoseStack poses = context.matrixStack();
        Matrix4f pose = poses.last().pose();
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        try {
            for (Iterator<Effect> it = EFFECTS.iterator(); it.hasNext(); ) {
                Effect effect = it.next();
                double age = (now - effect.start()) / (double) LIFETIME_NANOS;
                if (age >= 1) {
                    it.remove();
                    continue;
                }
                draw(buffer, pose, effect.event(), age, camera, reducedFlash);
            }
        } finally {
            tesselator.end();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    private static void draw(BufferBuilder buffer, Matrix4f pose, Warp.Event e, double age, Vec3 camera,
            boolean reducedFlash) {
        double cx = e.x() - camera.x;
        double cy = e.y() - camera.y;
        double cz = e.z() - camera.z;
        boolean red = e.kind() == Warp.EventKind.DROP_OUT;
        int[] core = red ? new int[] {255, 90, 70} : new int[] {220, 238, 255};
        int[] line = red ? new int[] {255, 120, 80} : new int[] {140, 200, 255};
        double r = e.radius();
        // The flash: brightest at once, gone by a third of the effect.
        double flash = Math.max(0, 1 - age * 3);
        if (reducedFlash) {
            flash *= 0.25;
        }
        billboard(buffer, pose, cx, cy, cz, r * (1.2 + age * 2), core, (float) (flash * 0.9), camera);
        billboard(buffer, pose, cx, cy, cz, r * (3 + age * 6), line, (float) (flash * 0.35), camera);
        // The streak: a departure leaves down the lane, an arrival comes in from up it.
        double hx = e.course().x();
        double hz = e.course().z();
        double streak = STREAK_METRES * (e.kind() == Warp.EventKind.DEPART ? Math.min(1, age * 4) : 1 - age);
        double fade = 1 - age;
        double sx = e.kind() == Warp.EventKind.DEPART ? cx : cx - hx * streak;
        double sz = e.kind() == Warp.EventKind.DEPART ? cz : cz - hz * streak;
        double ex = e.kind() == Warp.EventKind.DEPART ? cx + hx * streak : cx;
        double ez = e.kind() == Warp.EventKind.DEPART ? cz + hz * streak : cz;
        beam(buffer, pose, sx, cy, sz, ex, cy, ez, r * 0.25 * (1 - age * 0.7), line, (float) (fade * 0.8));
        // The shock ring, spreading flat round the point where the bubble formed or burst.
        ring(buffer, pose, cx, cy, cz, r * (1 + age * 8), r * 0.2, line, (float) (fade * 0.5));
    }

    private static void billboard(BufferBuilder buffer, Matrix4f pose, double x, double y, double z, double size,
            int[] rgb, float alpha, Vec3 camera) {
        if (alpha <= 0) {
            return;
        }
        // Facing the camera: two axes perpendicular to the line of sight.
        double length = Math.sqrt(x * x + y * y + z * z);
        if (length < 1e-6) {
            return;
        }
        double fx = x / length;
        double fy = y / length;
        double fz = z / length;
        double ux = 0;
        double uy = 1;
        double uz = 0;
        double rx = fy * uz - fz * uy;
        double ry = fz * ux - fx * uz;
        double rz = fx * uy - fy * ux;
        double rl = Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (rl < 1e-6) {
            rx = 1;
            ry = 0;
            rz = 0;
            rl = 1;
        }
        rx /= rl;
        ry /= rl;
        rz /= rl;
        ux = ry * fz - rz * fy;
        uy = rz * fx - rx * fz;
        uz = rx * fy - ry * fx;
        int a = (int) (Math.min(1, alpha) * 255);
        int segments = 16;
        for (int s = 0; s < segments; s++) {
            double t0 = s * Math.PI * 2 / segments;
            double t1 = (s + 1) * Math.PI * 2 / segments;
            float x0 = (float) (x + (rx * Math.cos(t0) + ux * Math.sin(t0)) * size);
            float y0 = (float) (y + (ry * Math.cos(t0) + uy * Math.sin(t0)) * size);
            float z0 = (float) (z + (rz * Math.cos(t0) + uz * Math.sin(t0)) * size);
            float x1 = (float) (x + (rx * Math.cos(t1) + ux * Math.sin(t1)) * size);
            float y1 = (float) (y + (ry * Math.cos(t1) + uy * Math.sin(t1)) * size);
            float z1 = (float) (z + (rz * Math.cos(t1) + uz * Math.sin(t1)) * size);
            buffer.vertex(pose, (float) x, (float) y, (float) z).color(rgb[0], rgb[1], rgb[2], a).endVertex();
            buffer.vertex(pose, (float) x, (float) y, (float) z).color(rgb[0], rgb[1], rgb[2], a).endVertex();
            buffer.vertex(pose, x0, y0, z0).color(rgb[0], rgb[1], rgb[2], 0).endVertex();
            buffer.vertex(pose, x1, y1, z1).color(rgb[0], rgb[1], rgb[2], 0).endVertex();
        }
    }

    private static void beam(BufferBuilder buffer, Matrix4f pose, double x0, double y0, double z0, double x1,
            double y1, double z1, double width, int[] rgb, float alpha) {
        double sx = x1 - x0;
        double sy = y1 - y0;
        double sz = z1 - z0;
        double mx = (x0 + x1) / 2;
        double my = (y0 + y1) / 2;
        double mz = (z0 + z1) / 2;
        double wx = sy * mz - sz * my;
        double wy = sz * mx - sx * mz;
        double wz = sx * my - sy * mx;
        double l = Math.sqrt(wx * wx + wy * wy + wz * wz);
        if (l < 1e-9 || alpha <= 0) {
            return;
        }
        wx = wx / l * width;
        wy = wy / l * width;
        wz = wz / l * width;
        int a = (int) (Math.min(1, alpha) * 255);
        buffer.vertex(pose, (float) (x0 - wx), (float) (y0 - wy), (float) (z0 - wz)).color(rgb[0], rgb[1], rgb[2], a)
                .endVertex();
        buffer.vertex(pose, (float) (x0 + wx), (float) (y0 + wy), (float) (z0 + wz)).color(rgb[0], rgb[1], rgb[2], a)
                .endVertex();
        buffer.vertex(pose, (float) (x1 + wx), (float) (y1 + wy), (float) (z1 + wz)).color(rgb[0], rgb[1], rgb[2], 0)
                .endVertex();
        buffer.vertex(pose, (float) (x1 - wx), (float) (y1 - wy), (float) (z1 - wz)).color(rgb[0], rgb[1], rgb[2], 0)
                .endVertex();
    }

    private static void ring(BufferBuilder buffer, Matrix4f pose, double x, double y, double z, double radius,
            double thickness, int[] rgb, float alpha) {
        if (alpha <= 0) {
            return;
        }
        int a = (int) (Math.min(1, alpha) * 255);
        int segments = 48;
        for (int s = 0; s < segments; s++) {
            double t0 = s * Math.PI * 2 / segments;
            double t1 = (s + 1) * Math.PI * 2 / segments;
            double inner = radius - thickness;
            double outer = radius + thickness;
            buffer.vertex(pose, (float) (x + Math.cos(t0) * inner), (float) y, (float) (z + Math.sin(t0) * inner))
                    .color(rgb[0], rgb[1], rgb[2], 0).endVertex();
            buffer.vertex(pose, (float) (x + Math.cos(t0) * outer), (float) y, (float) (z + Math.sin(t0) * outer))
                    .color(rgb[0], rgb[1], rgb[2], a).endVertex();
            buffer.vertex(pose, (float) (x + Math.cos(t1) * outer), (float) y, (float) (z + Math.sin(t1) * outer))
                    .color(rgb[0], rgb[1], rgb[2], a).endVertex();
            buffer.vertex(pose, (float) (x + Math.cos(t1) * inner), (float) y, (float) (z + Math.sin(t1) * inner))
                    .color(rgb[0], rgb[1], rgb[2], 0).endVertex();
        }
    }
}
