package dev.voidcraft.adapter.fabric.client.projectile;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * Draws each live Nullstar: a 6-tick white-violet flash with bloom halo, and an expanding horizontal
 * shockwave ring band plus a faint dome shell, sized by {@link NullstarRingMath}. Additive blend,
 * no depth writes, {@code AFTER_TRANSLUCENT}, bounded quads.
 */
public final class NullstarRenderer {

    private static final int SEGMENTS = 72;
    private static final int DOME_STACKS = 6;

    private NullstarRenderer() {
    }

    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(NullstarRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        var live = NullstarFxState.snapshot();
        if (live.isEmpty()) {
            return;
        }
        Vec3 cam = context.camera().getPosition();
        long now = NullstarFxState.tick();
        double partial = Math.max(0.0, Math.min(1.0, context.tickDelta()));
        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            Matrix4f pose = poses.last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            try {
                for (NullstarFxState.Fx fx : live) {
                    double age = fx.age(now, partial);
                    Vector3d c = new Vector3d(fx.x - cam.x, fx.y - cam.y, fx.z - cam.z);
                    flash(buffer, pose, c, age, fx, context);
                    double r = NullstarRingMath.radius(fx.grade, age, fx.serverRadius, fx.endedAt >= 0, fx.finalRadius);
                    double a = NullstarRingMath.alpha(fx.grade, age, fx.endedAt);
                    if (r > 0.05 && a > 0) {
                        ring(buffer, pose, c, r, a);
                        dome(buffer, pose, c, r * 0.92, a * 0.25);
                    }
                }
            } finally {
                tesselator.end();
            }
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    private static void flash(BufferBuilder b, Matrix4f pose, Vector3d c, double age, NullstarFxState.Fx fx,
            WorldRenderContext context) {
        double fa = NullstarRingMath.flashAlpha(age);
        if (fa <= 0) {
            return;
        }
        double size = switch (fx.grade) {
            case LIGHT -> 4.0;
            case STANDARD -> 7.0;
            case CAPITAL -> 10.0;
            // ADR-0174: the two larger rounds flash wider, as the capital round did before it was reduced.
            case SUPERCAPITAL -> 14.0;
            case STRATEGIC -> 18.0;
        };
        var rot = context.camera().rotation();
        org.joml.Vector3f left = new org.joml.Vector3f(1, 0, 0).rotate(rot);
        org.joml.Vector3f up = new org.joml.Vector3f(0, 1, 0).rotate(rot);
        billboard(b, pose, c, left, up, size * 0.5, 1f, 1f, 1f, (float) fa);
        billboard(b, pose, c, left, up, size * 1.6, 0.7f, 0.5f, 1f, (float) (fa * 0.5));
        billboard(b, pose, c, left, up, size * 3.0, 0.5f, 0.3f, 1f, (float) (fa * 0.2));
    }

    private static void billboard(BufferBuilder b, Matrix4f pose, Vector3d c, org.joml.Vector3f l,
            org.joml.Vector3f u, double h, float r, float g, float bl, float a) {
        v(b, pose, c.x - (l.x + u.x) * h, c.y - (l.y + u.y) * h, c.z - (l.z + u.z) * h, r, g, bl, a);
        v(b, pose, c.x - (l.x - u.x) * h, c.y - (l.y - u.y) * h, c.z - (l.z - u.z) * h, r, g, bl, a);
        v(b, pose, c.x + (l.x + u.x) * h, c.y + (l.y + u.y) * h, c.z + (l.z + u.z) * h, r, g, bl, a);
        v(b, pose, c.x + (l.x - u.x) * h, c.y + (l.y - u.y) * h, c.z + (l.z - u.z) * h, r, g, bl, a);
    }

    private static void ring(BufferBuilder b, Matrix4f pose, Vector3d c, double r, double alpha) {
        double band = Math.max(0.6, r * 0.08);
        double inner = Math.max(0.0, r - band);
        float a = (float) (0.75 * alpha);
        for (int i = 0; i < SEGMENTS; i++) {
            double t0 = 2 * Math.PI * i / SEGMENTS;
            double t1 = 2 * Math.PI * (i + 1) / SEGMENTS;
            double c0 = Math.cos(t0);
            double s0 = Math.sin(t0);
            double c1 = Math.cos(t1);
            double s1 = Math.sin(t1);
            // Flat band at the epicentre's height.
            v(b, pose, c.x + c0 * inner, c.y + 0.2, c.z + s0 * inner, 0.6f, 0.4f, 1f, 0f);
            v(b, pose, c.x + c0 * r, c.y + 0.2, c.z + s0 * r, 0.9f, 0.85f, 1f, a);
            v(b, pose, c.x + c1 * r, c.y + 0.2, c.z + s1 * r, 0.9f, 0.85f, 1f, a);
            v(b, pose, c.x + c1 * inner, c.y + 0.2, c.z + s1 * inner, 0.6f, 0.4f, 1f, 0f);
            // Short vertical wall at the front.
            double h = Math.max(0.8, r * 0.06);
            v(b, pose, c.x + c0 * r, c.y - h, c.z + s0 * r, 0.5f, 0.35f, 1f, 0f);
            v(b, pose, c.x + c0 * r, c.y + 0.2, c.z + s0 * r, 0.8f, 0.7f, 1f, a);
            v(b, pose, c.x + c1 * r, c.y + 0.2, c.z + s1 * r, 0.8f, 0.7f, 1f, a);
            v(b, pose, c.x + c1 * r, c.y - h, c.z + s1 * r, 0.5f, 0.35f, 1f, 0f);
            v(b, pose, c.x + c0 * r, c.y + 0.2, c.z + s0 * r, 0.8f, 0.7f, 1f, a);
            v(b, pose, c.x + c0 * r, c.y + h, c.z + s0 * r, 0.5f, 0.35f, 1f, 0f);
            v(b, pose, c.x + c1 * r, c.y + h, c.z + s1 * r, 0.5f, 0.35f, 1f, 0f);
            v(b, pose, c.x + c1 * r, c.y + 0.2, c.z + s1 * r, 0.8f, 0.7f, 1f, a);
        }
    }

    private static void dome(BufferBuilder b, Matrix4f pose, Vector3d c, double r, double alpha) {
        float a = (float) alpha;
        int seg = SEGMENTS / 2;
        for (int j = 0; j < DOME_STACKS; j++) {
            double p0 = (Math.PI / 2) * j / DOME_STACKS;
            double p1 = (Math.PI / 2) * (j + 1) / DOME_STACKS;
            for (int i = 0; i < seg; i++) {
                double t0 = 2 * Math.PI * i / seg;
                double t1 = 2 * Math.PI * (i + 1) / seg;
                float a0 = a * (float) (1.0 - (double) j / DOME_STACKS);
                float a1 = a * (float) (1.0 - (double) (j + 1) / DOME_STACKS);
                dv(b, pose, c, r, p0, t0, a0);
                dv(b, pose, c, r, p1, t0, a1);
                dv(b, pose, c, r, p1, t1, a1);
                dv(b, pose, c, r, p0, t1, a0);
            }
        }
    }

    private static void dv(BufferBuilder b, Matrix4f pose, Vector3d c, double r, double phi, double theta, float a) {
        double ring = Math.cos(phi) * r;
        v(b, pose, c.x + Math.cos(theta) * ring, c.y + Math.sin(phi) * r, c.z + Math.sin(theta) * ring,
                0.65f, 0.5f, 1f, a);
    }

    private static void v(BufferBuilder b, Matrix4f pose, double x, double y, double z, float r, float g,
            float bl, float a) {
        b.vertex(pose, (float) x, (float) y, (float) z).color(r, g, bl, a).endVertex();
    }
}
