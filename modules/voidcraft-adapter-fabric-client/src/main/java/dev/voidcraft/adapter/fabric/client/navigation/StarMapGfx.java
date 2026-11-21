package dev.voidcraft.adapter.fabric.client.navigation;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

/**
 * The star map's drawing primitives (ADR-0169 D7): smooth geometry on the GPU in place of one-pixel fills.
 *
 * <p>Everything is position-and-colour quads batched into one draw a call, with per-vertex alpha, so a glow is a
 * radial fade, a line has a real width and soft edges, and a planet is a lit disc with a dark side. {@link #glow},
 * {@link #softLine} and {@link #arc} add light ({@link #additive}); {@link #disc} and {@link #fill} cover what is
 * behind them. Every call restores the GUI's blend state when it is done.
 */
final class StarMapGfx {

    private StarMapGfx() {
    }

    private static Matrix4f pose(GuiGraphics graphics) {
        return graphics.pose().last().pose();
    }

    private static BufferBuilder begin(boolean additive) {
        graphics();
        RenderSystem.enableBlend();
        if (additive) {
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        } else {
            RenderSystem.defaultBlendFunc();
        }
        RenderSystem.disableCull();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        return buffer;
    }

    private static void graphics() {
        BufferBuilder open = Tesselator.getInstance().getBuilder();
        if (open.building()) {
            open.discard();
        }
    }

    private static void end() {
        BufferBuilder.RenderedBuffer rendered = Tesselator.getInstance().getBuilder().endOrDiscardIfEmpty();
        if (rendered != null) {
            BufferUploader.drawWithShader(rendered);
        }
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
    }

    private static void v(BufferBuilder buffer, Matrix4f pose, double x, double y, int argb) {
        buffer.vertex(pose, (float) x, (float) y, 0.0f)
                .color((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF, (argb >>> 24) & 0xFF).endVertex();
    }

    /** A colour at an alpha from 0 to 1. */
    static int argb(int rgb, double alpha) {
        int a = (int) Math.round(Math.max(0, Math.min(1, alpha)) * 255);
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    /** Mixes two colours, {@code t} of the way from {@code a} to {@code b}. */
    static int mix(int a, int b, double t) {
        double k = Math.max(0, Math.min(1, t));
        int r = (int) (((a >> 16) & 0xFF) * (1 - k) + ((b >> 16) & 0xFF) * k);
        int g = (int) (((a >> 8) & 0xFF) * (1 - k) + ((b >> 8) & 0xFF) * k);
        int bl = (int) ((a & 0xFF) * (1 - k) + (b & 0xFF) * k);
        return (r << 16) | (g << 8) | bl;
    }

    /** A radial glow: {@code rgb} at {@code alpha} in the centre, fading to nothing at {@code radius}. */
    static void glow(GuiGraphics graphics, double cx, double cy, double radius, int rgb, double alpha) {
        if (radius <= 0.5) {
            return;
        }
        BufferBuilder buffer = begin(true);
        Matrix4f pose = pose(graphics);
        int segments = segments(radius);
        int centre = argb(rgb, alpha);
        int edge = argb(rgb, 0);
        for (int i = 0; i < segments; i++) {
            double a0 = 2 * Math.PI * i / segments;
            double a1 = 2 * Math.PI * (i + 1) / segments;
            v(buffer, pose, cx, cy, centre);
            v(buffer, pose, cx, cy, centre);
            v(buffer, pose, cx + Math.cos(a1) * radius, cy + Math.sin(a1) * radius, edge);
            v(buffer, pose, cx + Math.cos(a0) * radius, cy + Math.sin(a0) * radius, edge);
        }
        end();
    }

    /**
     * A lit sphere seen from above: {@code lit} on the side facing {@code (lightX, lightY)}, falling to {@code dark}
     * across the terminator, with a thin bright rim of {@code rim} when it is not zero.
     */
    static void disc(GuiGraphics graphics, double cx, double cy, double radius, int lit, int dark, double lightX,
            double lightY, int rim) {
        double length = Math.hypot(lightX, lightY);
        double lx = length == 0 ? 0 : lightX / length;
        double ly = length == 0 ? 0 : lightY / length;
        BufferBuilder buffer = begin(false);
        Matrix4f pose = pose(graphics);
        int segments = segments(radius);
        int core = 0xFF000000 | mix(dark, lit, length == 0 ? 1 : 0.55);
        for (int i = 0; i < segments; i++) {
            double a0 = 2 * Math.PI * i / segments;
            double a1 = 2 * Math.PI * (i + 1) / segments;
            v(buffer, pose, cx, cy, core);
            v(buffer, pose, cx, cy, core);
            v(buffer, pose, cx + Math.cos(a1) * radius, cy + Math.sin(a1) * radius, shade(lit, dark, lx, ly, a1,
                    length == 0));
            v(buffer, pose, cx + Math.cos(a0) * radius, cy + Math.sin(a0) * radius, shade(lit, dark, lx, ly, a0,
                    length == 0));
        }
        end();
        if (rim != 0) {
            arc(graphics, cx, cy, radius + 0.6, 1.4, 0, 2 * Math.PI, rim, 0.55);
        }
    }

    private static int shade(int lit, int dark, double lx, double ly, double angle, boolean flat) {
        double facing = flat ? 1 : 0.5 + 0.5 * (Math.cos(angle) * lx + Math.sin(angle) * ly);
        return 0xFF000000 | mix(dark, lit, Math.pow(facing, 0.7));
    }

    /** A ring or arc of real width, from {@code from} to {@code to} radians, soft at both edges. */
    static void arc(GuiGraphics graphics, double cx, double cy, double radius, double width, double from, double to,
            int rgb, double alpha) {
        ellipse(graphics, cx, cy, radius, 1.0, width, from, to, rgb, alpha);
    }

    /** {@link #arc} squashed vertically by {@code yScale}: a ring on a tilted plane. */
    static void ellipse(GuiGraphics graphics, double cx, double cy, double radius, double yScale, double width,
            double from, double to, int rgb, double alpha) {
        if (radius <= 0.5) {
            return;
        }
        BufferBuilder buffer = begin(true);
        Matrix4f pose = pose(graphics);
        int segments = Math.max(6, (int) (segments(radius) * Math.abs(to - from) / (2 * Math.PI)));
        double inner = radius - width / 2;
        double outer = radius + width / 2;
        int solid = argb(rgb, alpha);
        int clear = argb(rgb, 0);
        for (int i = 0; i < segments; i++) {
            double a0 = from + (to - from) * i / segments;
            double a1 = from + (to - from) * (i + 1) / segments;
            // Two bands, out from the middle each way, so the ring fades at both edges.
            band(buffer, pose, cx, cy, a0, a1, inner - 0.8, radius, clear, solid, yScale);
            band(buffer, pose, cx, cy, a0, a1, radius, outer + 0.8, solid, clear, yScale);
        }
        end();
    }

    private static void band(BufferBuilder buffer, Matrix4f pose, double cx, double cy, double a0, double a1,
            double r0, double r1, int c0, int c1, double yScale) {
        v(buffer, pose, cx + Math.cos(a0) * r0, cy + Math.sin(a0) * r0 * yScale, c0);
        v(buffer, pose, cx + Math.cos(a1) * r0, cy + Math.sin(a1) * r0 * yScale, c0);
        v(buffer, pose, cx + Math.cos(a1) * r1, cy + Math.sin(a1) * r1 * yScale, c1);
        v(buffer, pose, cx + Math.cos(a0) * r1, cy + Math.sin(a0) * r1 * yScale, c1);
    }

    /** A line of real width with soft edges, its alpha going from {@code alpha0} to {@code alpha1}. */
    static void softLine(GuiGraphics graphics, double x0, double y0, double x1, double y1, double width, int rgb,
            double alpha0, double alpha1) {
        double dx = x1 - x0;
        double dy = y1 - y0;
        double length = Math.hypot(dx, dy);
        if (length < 0.5) {
            return;
        }
        double nx = -dy / length * (width / 2 + 0.8);
        double ny = dx / length * (width / 2 + 0.8);
        BufferBuilder buffer = begin(true);
        Matrix4f pose = pose(graphics);
        int a = argb(rgb, alpha0);
        int b = argb(rgb, alpha1);
        int clearA = argb(rgb, 0);
        int clearB = argb(rgb, 0);
        v(buffer, pose, x0 + nx, y0 + ny, clearA);
        v(buffer, pose, x1 + nx, y1 + ny, clearB);
        v(buffer, pose, x1, y1, b);
        v(buffer, pose, x0, y0, a);
        v(buffer, pose, x0, y0, a);
        v(buffer, pose, x1, y1, b);
        v(buffer, pose, x1 - nx, y1 - ny, clearB);
        v(buffer, pose, x0 - nx, y0 - ny, clearA);
        end();
    }

    /** A filled triangle, for arrowheads and the ship's chevron. */
    static void triangle(GuiGraphics graphics, double x0, double y0, double x1, double y1, double x2, double y2,
            int argb) {
        BufferBuilder buffer = begin(false);
        Matrix4f pose = pose(graphics);
        v(buffer, pose, x0, y0, argb);
        v(buffer, pose, x1, y1, argb);
        v(buffer, pose, x2, y2, argb);
        v(buffer, pose, x2, y2, argb);
        end();
    }

    /** A vertical gradient rectangle with four corner colours, ordinary blending. */
    static void fill(GuiGraphics graphics, double x0, double y0, double x1, double y1, int topArgb, int bottomArgb) {
        BufferBuilder buffer = begin(false);
        Matrix4f pose = pose(graphics);
        v(buffer, pose, x0, y0, topArgb);
        v(buffer, pose, x0, y1, bottomArgb);
        v(buffer, pose, x1, y1, bottomArgb);
        v(buffer, pose, x1, y0, topArgb);
        end();
    }

    /** A wedge of light from the centre, bright on its leading edge and fading over {@code span} radians. */
    static void wedge(GuiGraphics graphics, double cx, double cy, double radius, double lead, double span, int rgb,
            double alpha) {
        BufferBuilder buffer = begin(true);
        Matrix4f pose = pose(graphics);
        int steps = 24;
        for (int i = 0; i < steps; i++) {
            double a0 = lead - span * i / steps;
            double a1 = lead - span * (i + 1) / steps;
            double k0 = 1 - (double) i / steps;
            double k1 = 1 - (double) (i + 1) / steps;
            v(buffer, pose, cx, cy, argb(rgb, alpha * k0 * 0.6));
            v(buffer, pose, cx, cy, argb(rgb, alpha * k1 * 0.6));
            v(buffer, pose, cx + Math.cos(a1) * radius, cy + Math.sin(a1) * radius, argb(rgb, alpha * k1 * k1 * 0.2));
            v(buffer, pose, cx + Math.cos(a0) * radius, cy + Math.sin(a0) * radius, argb(rgb, alpha * k0 * k0 * 0.2));
        }
        end();
    }

    private static int segments(double radius) {
        return (int) Math.max(16, Math.min(160, radius * 1.2));
    }
}
