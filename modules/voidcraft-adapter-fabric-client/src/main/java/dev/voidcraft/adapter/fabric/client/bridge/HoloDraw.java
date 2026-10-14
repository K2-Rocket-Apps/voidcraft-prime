package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

/**
 * The Master Systems Display's drawing primitives: flat-coloured quads, batched into one draw per pass,
 * in either ordinary or additive blending.
 *
 * <p>Two kinds. Flat GUI shapes — the backdrop, the chips' gauges, the callouts' leaders — take the GUI's
 * pose and no depth. Marks on the hologram take a point its camera projected, GUI pixel and normalised
 * depth together, and are drawn by {@link HologramRenderer} depth-tested against the hull (ADR-0084), so
 * a mark behind the hull is dimmed where the hull hides it. Both kinds add their light to what is behind
 * them, which is what makes the overlays read as projected light, and is also why their order within a
 * pass does not matter. Panels and text go back to ordinary blending ({@link #normal}).
 */
public final class HoloDraw {

    private HoloDraw() {
    }

    /** Switches to additive blending for the hologram's passes. */
    public static void additive() {
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.disableCull();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
    }

    /**
     * Switches to ordinary blending. Also sets everything else a pass relies on, because the text and
     * fills drawn between passes leave their own render state behind: a pass that trusted it drew its
     * leaders black, or lost every quad the cull test saw from behind.
     */
    public static void normal() {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
    }

    /** Restores the state a GUI screen expects after the display has drawn. */
    public static void restore() {
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        if (buffer.building()) {
            // A pass that threw half way leaves the shared builder open; close it and drop what it held
            // so the next draw anywhere in the client starts clean.
            buffer.discard();
        }
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    public static BufferBuilder begin() {
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        return buffer;
    }

    /** Draws what was built since {@link #begin}; a pass that built nothing issues no draw at all. */
    public static void end() {
        BufferBuilder.RenderedBuffer rendered = Tesselator.getInstance().getBuilder().endOrDiscardIfEmpty();
        if (rendered != null) {
            BufferUploader.drawWithShader(rendered);
        }
    }

    public static void vertex(BufferBuilder buffer, Matrix4f pose, double x, double y, int argb) {
        buffer.vertex(pose, (float) x, (float) y, 0.0f)
                .color((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF, (argb >>> 24) & 0xFF)
                .endVertex();
    }

    public static void quad(BufferBuilder buffer, Matrix4f pose, double x0, double y0, double x1, double y1, int argb) {
        vertex(buffer, pose, x0, y0, argb);
        vertex(buffer, pose, x0, y1, argb);
        vertex(buffer, pose, x1, y1, argb);
        vertex(buffer, pose, x1, y0, argb);
    }

    public static void diamond(BufferBuilder buffer, Matrix4f pose, double x, double y, double r, int argb) {
        vertex(buffer, pose, x, y - r, argb);
        vertex(buffer, pose, x - r, y, argb);
        vertex(buffer, pose, x, y + r, argb);
        vertex(buffer, pose, x + r, y, argb);
    }

    public static void line(BufferBuilder buffer, Matrix4f pose, double ax, double ay, double bx, double by,
            double halfWidth, int argb) {
        line(buffer, pose, ax, ay, bx, by, halfWidth, argb, argb);
    }

    /** A line whose colour runs from one end's to the other's. */
    public static void line(BufferBuilder buffer, Matrix4f pose, double ax, double ay, double bx, double by,
            double halfWidth, int fromArgb, int toArgb) {
        double dx = bx - ax;
        double dy = by - ay;
        double length = Math.hypot(dx, dy);
        if (length < 1.0e-6) {
            return;
        }
        double nx = -dy / length * halfWidth;
        double ny = dx / length * halfWidth;
        vertex(buffer, pose, ax + nx, ay + ny, fromArgb);
        vertex(buffer, pose, bx + nx, by + ny, toArgb);
        vertex(buffer, pose, bx - nx, by - ny, toArgb);
        vertex(buffer, pose, ax - nx, ay - ny, fromArgb);
    }

    /** A screen-space arc from one angle to another, radians, clockwise on screen as they grow. */
    public static void arc(BufferBuilder buffer, Matrix4f pose, double x, double y, double r, double from, double to,
            double halfWidth, int argb) {
        int steps = Math.max(2, (int) Math.ceil(Math.abs(to - from) / 0.2));
        for (int i = 0; i < steps; i++) {
            double a0 = from + (to - from) * i / steps;
            double a1 = from + (to - from) * (i + 1) / steps;
            double c0 = Math.cos(a0);
            double s0 = Math.sin(a0);
            double c1 = Math.cos(a1);
            double s1 = Math.sin(a1);
            vertex(buffer, pose, x + c0 * (r - halfWidth), y + s0 * (r - halfWidth), argb);
            vertex(buffer, pose, x + c0 * (r + halfWidth), y + s0 * (r + halfWidth), argb);
            vertex(buffer, pose, x + c1 * (r + halfWidth), y + s1 * (r + halfWidth), argb);
            vertex(buffer, pose, x + c1 * (r - halfWidth), y + s1 * (r - halfWidth), argb);
        }
    }

    public static void circle(BufferBuilder buffer, Matrix4f pose, double x, double y, double r, double halfWidth,
            int argb) {
        arc(buffer, pose, x, y, r, 0.0, 2.0 * Math.PI, halfWidth, argb);
    }

    /** A soft round glow: its centre's colour fading to its edge's. */
    public static void glow(BufferBuilder buffer, Matrix4f pose, double x, double y, double r, int centreArgb,
            int edgeArgb) {
        int steps = 16;
        for (int i = 0; i < steps; i++) {
            double a0 = 2.0 * Math.PI * i / steps;
            double a1 = 2.0 * Math.PI * (i + 1) / steps;
            vertex(buffer, pose, x, y, centreArgb);
            vertex(buffer, pose, x, y, centreArgb);
            vertex(buffer, pose, x + Math.cos(a0) * r, y + Math.sin(a0) * r, edgeArgb);
            vertex(buffer, pose, x + Math.cos(a1) * r, y + Math.sin(a1) * r, edgeArgb);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // The same shapes placed in the hologram's depth (ADR-0084): each vertex is a GUI pixel and the
    // normalised depth the hologram's camera gave the point, drawn with that camera's overlay projection
    // so it is depth-tested against the hull. A shape the size of a mark takes one depth, its centre's; a
    // line takes each end's, so it passes behind the hull exactly where the hull is in front of it.

    /** Starts a batch of marks in the hologram's depth. */
    public static BufferBuilder beginDepth() {
        return begin();
    }

    public static void vertex(BufferBuilder buffer, double x, double y, double z, int argb) {
        buffer.vertex(x, y, z)
                .color((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF, (argb >>> 24) & 0xFF)
                .endVertex();
    }

    /** A point projected by the hologram's camera: GUI x, GUI y and depth. */
    public static void vertex(BufferBuilder buffer, double[] at, int argb) {
        vertex(buffer, at[0], at[1], at[2], argb);
    }

    public static void quad(BufferBuilder buffer, double x0, double y0, double x1, double y1, double z, int argb) {
        vertex(buffer, x0, y0, z, argb);
        vertex(buffer, x0, y1, z, argb);
        vertex(buffer, x1, y1, z, argb);
        vertex(buffer, x1, y0, z, argb);
    }

    public static void diamond(BufferBuilder buffer, double[] at, double r, int argb) {
        vertex(buffer, at[0], at[1] - r, at[2], argb);
        vertex(buffer, at[0] - r, at[1], at[2], argb);
        vertex(buffer, at[0], at[1] + r, at[2], argb);
        vertex(buffer, at[0] + r, at[1], at[2], argb);
    }

    public static void diamond(BufferBuilder buffer, double x, double y, double z, double r, int argb) {
        vertex(buffer, x, y - r, z, argb);
        vertex(buffer, x - r, y, z, argb);
        vertex(buffer, x, y + r, z, argb);
        vertex(buffer, x + r, y, z, argb);
    }

    public static void line(BufferBuilder buffer, double[] a, double[] b, double halfWidth, int argb) {
        line(buffer, a, b, halfWidth, argb, argb);
    }

    /** A line between two projected points, its colour running from one end's to the other's. */
    public static void line(BufferBuilder buffer, double[] a, double[] b, double halfWidth, int fromArgb, int toArgb) {
        line(buffer, a[0], a[1], a[2], b[0], b[1], b[2], halfWidth, fromArgb, toArgb);
    }

    public static void line(BufferBuilder buffer, double ax, double ay, double az, double bx, double by, double bz,
            double halfWidth, int fromArgb, int toArgb) {
        double dx = bx - ax;
        double dy = by - ay;
        double length = Math.hypot(dx, dy);
        if (length < 1.0e-6) {
            return;
        }
        double nx = -dy / length * halfWidth;
        double ny = dx / length * halfWidth;
        vertex(buffer, ax + nx, ay + ny, az, fromArgb);
        vertex(buffer, bx + nx, by + ny, bz, toArgb);
        vertex(buffer, bx - nx, by - ny, bz, toArgb);
        vertex(buffer, ax - nx, ay - ny, az, fromArgb);
    }

    public static void arc(BufferBuilder buffer, double[] at, double r, double from, double to, double halfWidth,
            int argb) {
        int steps = Math.max(2, (int) Math.ceil(Math.abs(to - from) / 0.2));
        for (int i = 0; i < steps; i++) {
            double a0 = from + (to - from) * i / steps;
            double a1 = from + (to - from) * (i + 1) / steps;
            double c0 = Math.cos(a0);
            double s0 = Math.sin(a0);
            double c1 = Math.cos(a1);
            double s1 = Math.sin(a1);
            vertex(buffer, at[0] + c0 * (r - halfWidth), at[1] + s0 * (r - halfWidth), at[2], argb);
            vertex(buffer, at[0] + c0 * (r + halfWidth), at[1] + s0 * (r + halfWidth), at[2], argb);
            vertex(buffer, at[0] + c1 * (r + halfWidth), at[1] + s1 * (r + halfWidth), at[2], argb);
            vertex(buffer, at[0] + c1 * (r - halfWidth), at[1] + s1 * (r - halfWidth), at[2], argb);
        }
    }

    public static void circle(BufferBuilder buffer, double[] at, double r, double halfWidth, int argb) {
        arc(buffer, at, r, 0.0, 2.0 * Math.PI, halfWidth, argb);
    }

    public static void glow(BufferBuilder buffer, double[] at, double r, int centreArgb, int edgeArgb) {
        glow(buffer, at[0], at[1], at[2], r, centreArgb, edgeArgb);
    }

    public static void glow(BufferBuilder buffer, double x, double y, double z, double r, int centreArgb,
            int edgeArgb) {
        int steps = 16;
        for (int i = 0; i < steps; i++) {
            double a0 = 2.0 * Math.PI * i / steps;
            double a1 = 2.0 * Math.PI * (i + 1) / steps;
            vertex(buffer, x, y, z, centreArgb);
            vertex(buffer, x, y, z, centreArgb);
            vertex(buffer, x + Math.cos(a0) * r, y + Math.sin(a0) * r, z, edgeArgb);
            vertex(buffer, x + Math.cos(a1) * r, y + Math.sin(a1) * r, z, edgeArgb);
        }
    }

    /**
     * A colour with its alpha scaled.
     *
     * @param argb the colour
     * @param factor what to multiply its alpha by
     * @return the colour, its alpha scaled and clamped
     */
    public static int fade(int argb, double factor) {
        int alpha = (int) Math.round(((argb >>> 24) & 0xFF) * Math.max(0.0, Math.min(1.0, factor)));
        return (alpha << 24) | (argb & 0xFFFFFF);
    }

    /**
     * A colour from an RGB and an alpha.
     *
     * @param alpha from 0 to 1
     * @param rgb {@code 0xRRGGBB}
     * @return the colour
     */
    public static int argb(double alpha, int rgb) {
        int a = (int) Math.round(Math.max(0.0, Math.min(1.0, alpha)) * 255.0);
        return (a << 24) | (rgb & 0xFFFFFF);
    }
}
