package dev.voidcraft.adapter.fabric.client.profile;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;

/**
 * The shapes a box cannot make: soft-edged arcs, slanted glass and light that fades along its length. They go into the
 * same buffer as {@link GuiGraphics#fill}, so they come out in the order they are drawn in, among boxes and text.
 * Draw them inside a {@code HoloChrome.batch}.
 */
final class TickShapes {

    /** How far an arc's edge fades out, so that it does not show steps. */
    private static final double FEATHER = 0.4;

    private TickShapes() {
    }

    /** A four-cornered shape with a colour at each corner, its corners given in order round it. */
    static void quad(GuiGraphics g, double x0, double y0, int c0, double x1, double y1, int c1, double x2, double y2,
            int c2, double x3, double y3, int c3) {
        Matrix4f pose = g.pose().last().pose();
        VertexConsumer buffer = g.bufferSource().getBuffer(RenderType.gui());
        double turn = x0 * y1 - x1 * y0 + x1 * y2 - x2 * y1 + x2 * y3 - x3 * y2 + x3 * y0 - x0 * y3;
        // The interface draws only what faces the viewer, which is the way round a box goes.
        if (turn <= 0.0) {
            vertex(buffer, pose, x0, y0, c0);
            vertex(buffer, pose, x1, y1, c1);
            vertex(buffer, pose, x2, y2, c2);
            vertex(buffer, pose, x3, y3, c3);
        } else {
            vertex(buffer, pose, x3, y3, c3);
            vertex(buffer, pose, x2, y2, c2);
            vertex(buffer, pose, x1, y1, c1);
            vertex(buffer, pose, x0, y0, c0);
        }
    }

    private static void vertex(VertexConsumer buffer, Matrix4f pose, double x, double y, int argb) {
        buffer.vertex(pose, (float) x, (float) y, 0.0f).color(argb >> 16 & 0xFF, argb >> 8 & 0xFF, argb & 0xFF,
                argb >>> 24).endVertex();
    }

    static void box(GuiGraphics g, double left, double top, double right, double bottom, int argb) {
        quad(g, left, top, argb, left, bottom, argb, right, bottom, argb, right, top, argb);
    }

    /** A box whose colour runs from its top to its bottom. */
    static void down(GuiGraphics g, double left, double top, double right, double bottom, int from, int to) {
        quad(g, left, top, from, left, bottom, to, right, bottom, to, right, top, from);
    }

    /** A box whose colour runs from its left to its right. */
    static void across(GuiGraphics g, double left, double top, double right, double bottom, int from, int to) {
        quad(g, left, top, from, left, bottom, from, right, bottom, to, right, top, to);
    }

    /** Light thrown from a short edge onto a longer one below it. */
    static void lens(GuiGraphics g, double fromLeft, double fromRight, double top, double left, double right,
            double bottom, int from, int to) {
        quad(g, fromLeft, top, from, left, bottom, to, right, bottom, to, fromRight, top, from);
    }

    static void line(GuiGraphics g, double ax, double ay, double bx, double by, double width, int argb) {
        double length = Math.hypot(bx - ax, by - ay);
        if (length < 1.0e-6) {
            return;
        }
        double nx = -(by - ay) / length * width / 2.0;
        double ny = (bx - ax) / length * width / 2.0;
        quad(g, ax + nx, ay + ny, argb, bx + nx, by + ny, argb, bx - nx, by - ny, argb, ax - nx, ay - ny, argb);
    }

    /**
     * Part of a ring, clockwise from twelve o'clock.
     *
     * @param from where it starts, in turns
     * @param to where it ends, in turns
     */
    static void arc(GuiGraphics g, double x, double y, double inner, double outer, double from, double to, int argb) {
        if (to <= from) {
            return;
        }
        int steps = Math.max(1, (int) Math.ceil((to - from) * Math.max(24.0, outer * 2.6)));
        int clear = argb & 0xFFFFFF;
        double soft = Math.min(FEATHER, (outer - inner) / 2.0);
        for (int i = 0; i < steps; i++) {
            double a = (from + (to - from) * i / steps) * 2.0 * Math.PI;
            double b = (from + (to - from) * (i + 1) / steps) * 2.0 * Math.PI;
            band(g, x, y, a, b, inner + soft / 2.0, argb, outer - soft / 2.0, argb);
            band(g, x, y, a, b, inner - soft / 2.0, clear, inner + soft / 2.0, argb);
            band(g, x, y, a, b, outer - soft / 2.0, argb, outer + soft / 2.0, clear);
        }
    }

    private static void band(GuiGraphics g, double x, double y, double a, double b, double near, int nearArgb,
            double far, int farArgb) {
        double sa = Math.sin(a);
        double ca = -Math.cos(a);
        double sb = Math.sin(b);
        double cb = -Math.cos(b);
        quad(g, x + sa * near, y + ca * near, nearArgb, x + sa * far, y + ca * far, farArgb, x + sb * far, y + cb * far,
                farArgb, x + sb * near, y + cb * near, nearArgb);
    }

    /** A line across a ring, pointing at its centre. */
    static void spoke(GuiGraphics g, double x, double y, double inner, double outer, double turns, double width,
            int argb) {
        double a = turns * 2.0 * Math.PI;
        line(g, x + Math.sin(a) * inner, y - Math.cos(a) * inner, x + Math.sin(a) * outer, y - Math.cos(a) * outer,
                width, argb);
    }

    /** Dark glass, a little lighter at the top, with its top left and bottom right corners cut like a console's. */
    static void glass(GuiGraphics g, double x, double y, double width, double height, double cut, int alpha,
            int edgeAlpha) {
        double right = x + width;
        double bottom = y + height;
        if (alpha > 0) {
            int top = TickInk.argb(alpha, 0x0D2131);
            int low = TickInk.argb(Math.min(255, alpha + alpha / 12), 0x07121C);
            int upper = mix(top, low, cut / height);
            int lower = mix(top, low, 1.0 - cut / height);
            quad(g, x + cut, y, top, x, y + cut, upper, right, y + cut, upper, right, y, top);
            down(g, x, y + cut, right, bottom - cut, upper, lower);
            quad(g, x, bottom - cut, lower, x, bottom, low, right - cut, bottom, low, right, bottom - cut, lower);
        }
        if (edgeAlpha > 0) {
            int edge = TickInk.argb(edgeAlpha, TickInk.LIGHT);
            line(g, x + cut, y + 0.25, right, y + 0.25, 0.5, edge);
            line(g, right - 0.25, y, right - 0.25, bottom - cut, 0.5, edge);
            line(g, right, bottom - cut, right - cut, bottom, 0.6, edge);
            line(g, right - cut, bottom - 0.25, x, bottom - 0.25, 0.5, edge);
            line(g, x + 0.25, bottom, x + 0.25, y + cut, 0.5, edge);
            line(g, x, y + cut, x + cut, y, 0.6, edge);
            int bright = TickInk.argb(Math.min(255, edgeAlpha * 2), TickInk.LIGHT);
            line(g, x, y + cut, x + cut, y, 1.0, bright);
            line(g, right, bottom - cut, right - cut, bottom, 1.0, bright);
        }
    }

    private static int mix(int a, int b, double t) {
        int out = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int from = a >>> shift & 0xFF;
            int to = b >>> shift & 0xFF;
            out |= (int) Math.round(from + (to - from) * t) << shift;
        }
        return out;
    }

    /** The light line under a row: how its time compares with the costliest of the same list. */
    static void meter(GuiGraphics g, double x, double y, double width, double fraction, int rgb) {
        box(g, x, y, x + width, y + 0.5, TickInk.argb(0x1A, 0xFFFFFF));
        double reach = width * Math.max(0.0, Math.min(1.0, fraction));
        if (reach >= 1.0) {
            across(g, x, y, x + reach, y + 1.0, TickInk.argb(0x38, rgb), TickInk.argb(0xFF, rgb));
            box(g, x + reach - 1.0, y - 0.5, x + reach, y + 1.5,
                    TickInk.argb(0xFF, HoloChrome.hot(rgb, 0.7)));
        }
    }
}
