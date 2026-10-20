package dev.voidcraft.adapter.fabric.client.seat.holo;

import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.voidcraft.adapter.fabric.client.bridge.HoloDraw;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;

/**
 * The seated HUD's pen (ADR-0131 Amendment 1): light drawn the way a projection is, additive, a crisp one-pixel core
 * over a soft halo, and text at a whole multiple of the font's own pixels, so nothing on the HUD is blurred.
 *
 * <p>Coordinates are the GUI's pixels. One real pixel is {@link #px} of them, so a line is one real pixel wide at
 * every GUI scale. Text is drawn at {@link #textScale} of a GUI pixel: the font's 8-pixel glyphs land on whole real
 * pixels, 8 of them at up to 1,000 rows and a multiple above that.
 *
 * <p>A pass is begun once for all its lines ({@link #begin}), drawn as one batch ({@link #end}), and text is drawn
 * after it with ordinary blending. Every colour is faded by the pass's {@link #alpha}, so the boot and the shutdown
 * fade everything together.
 */
final class HudInk {

    /** The HUD's ink: cyan-white light, its glow, and the palette's warning and state colours. */
    static final int INK = 0x9FF3FF;
    static final int GLOW = 0x2BD8FF;
    static final int TEXT = 0xD8F6FF;
    static final int DIM = 0x5E9CB4;
    static final int AMBER = 0xFFB347;
    static final int RED = 0xFF4D5E;
    static final int GREEN = 0x6CFFA8;

    final GuiGraphics graphics;
    final Font font;
    final int width;
    final int height;
    /** One real pixel, in GUI pixels. */
    final double px;
    /** The font's scale: its pixels on whole real pixels. */
    final float textScale;
    /** A text line's height, GUI pixels. */
    final double line;
    /** How much of everything is drawn, 0 to 1. */
    double alpha = 1.0;
    private BufferBuilder buffer;
    private Matrix4f pose;

    HudInk(GuiGraphics graphics, Font font, Window window) {
        this.graphics = graphics;
        this.font = font;
        this.width = graphics.guiWidth();
        this.height = graphics.guiHeight();
        double guiScale = window.getGuiScale();
        this.px = 1.0 / guiScale;
        // The text grows with the window's height, but the panels are fractions of its width: a narrow window
        // (4:3, 5:4) is sized as if it were 16:9 at its width, so words still fit their columns.
        int rows = Math.min(window.getHeight(), window.getWidth() * 9 / 16);
        int multiple = Math.max(1, rows / 1000 + (rows >= 1000 ? 1 : 0));
        this.textScale = (float) (multiple / guiScale);
        this.line = 10.0 * textScale;
    }

    /** Starts a batch of additive lines. */
    void begin() {
        HoloDraw.additive();
        buffer = HoloDraw.begin();
        pose = graphics.pose().last().pose();
    }

    /** Draws the batch and puts back the GUI's blending for text. */
    void end() {
        HoloDraw.end();
        HoloDraw.restore();
    }

    int colour(int rgb, double strength) {
        return HoloDraw.argb(Math.max(0.0, Math.min(1.0, strength * alpha)), rgb);
    }

    /** A line of light: a one-pixel core and a soft halo either side. */
    void line(double ax, double ay, double bx, double by, int rgb, double strength) {
        HoloDraw.line(buffer, pose, ax, ay, bx, by, 2.5 * px, colour(rgb, strength * 0.14));
        HoloDraw.line(buffer, pose, ax, ay, bx, by, 0.5 * px, colour(rgb, strength));
    }

    /**
     * A wide soft glow along a line, with no core: the second pass under an outline that makes it read as lit from
     * within rather than drawn (ADR-0134 Amendment 1).
     */
    void glow(double ax, double ay, double bx, double by, int rgb, double strength) {
        HoloDraw.line(buffer, pose, ax, ay, bx, by, 6.0 * px, colour(rgb, strength * 0.06));
    }

    /** A soft round bloom with no core: the projector's emitter light. */
    void bloom(double x, double y, double r, int rgb, double strength) {
        HoloDraw.glow(buffer, pose, x, y, r, colour(rgb, strength), colour(rgb, 0.0));
    }

    /** A thin line with no halo: ticks, grid, secondary rules. */
    void hair(double ax, double ay, double bx, double by, int rgb, double strength) {
        HoloDraw.line(buffer, pose, ax, ay, bx, by, 0.5 * px, colour(rgb, strength));
    }

    void rect(double x0, double y0, double x1, double y1, int rgb, double strength) {
        HoloDraw.quad(buffer, pose, x0, y0, x1, y1, colour(rgb, strength));
    }

    void arc(double cx, double cy, double r, double from, double to, int rgb, double strength) {
        HoloDraw.arc(buffer, pose, cx, cy, r, from, to, 2.0 * px, colour(rgb, strength * 0.16));
        HoloDraw.arc(buffer, pose, cx, cy, r, from, to, 0.5 * px, colour(rgb, strength));
    }

    /** An ellipse of light, drawn as a ring of short segments. */
    void ellipse(double cx, double cy, double rx, double ry, int rgb, double strength) {
        int steps = 48;
        double px = cx + rx;
        double py = cy;
        for (int i = 1; i <= steps; i++) {
            double a = i * Math.PI * 2.0 / steps;
            double nx = cx + Math.cos(a) * rx;
            double ny = cy + Math.sin(a) * ry;
            line(px, py, nx, ny, rgb, strength);
            px = nx;
            py = ny;
        }
    }

    void dot(double x, double y, double r, int rgb, double strength) {
        HoloDraw.glow(buffer, pose, x, y, r * 3.0, colour(rgb, strength * 0.35), colour(rgb, 0.0));
        HoloDraw.diamond(buffer, pose, x, y, r, colour(rgb, strength));
    }

    /**
     * A panel's frame traced into being: its chamfered outline drawn round from the top-left corner, {@code traced}
     * of the way, and its four corner brackets brighter.
     */
    void frame(double x0, double y0, double x1, double y1, double chamfer, double traced, double brackets, int rgb) {
        double[][] corners = {{x0 + chamfer, y0}, {x1, y0}, {x1, y1 - chamfer}, {x1 - chamfer, y1}, {x0, y1},
            {x0, y0 + chamfer}};
        double total = 0.0;
        for (int i = 0; i < corners.length; i++) {
            double[] a = corners[i];
            double[] b = corners[(i + 1) % corners.length];
            total += Math.hypot(b[0] - a[0], b[1] - a[1]);
        }
        double left = total * Math.max(0.0, Math.min(1.0, traced));
        for (int i = 0; i < corners.length && left > 0.0; i++) {
            double[] a = corners[i];
            double[] b = corners[(i + 1) % corners.length];
            double length = Math.hypot(b[0] - a[0], b[1] - a[1]);
            double part = Math.min(1.0, left / length);
            hair(a[0], a[1], a[0] + (b[0] - a[0]) * part, a[1] + (b[1] - a[1]) * part, rgb, 0.38);
            left -= length;
        }
        if (brackets > 0.0) {
            double arm = Math.min(x1 - x0, y1 - y0) * 0.14;
            line(x0 + chamfer, y0, x0 + chamfer + arm, y0, rgb, brackets);
            line(x0, y0 + chamfer, x0, y0 + chamfer + arm, rgb, brackets);
            line(x0 + chamfer, y0, x0, y0 + chamfer, rgb, brackets);
            line(x1, y1 - chamfer, x1, y1 - chamfer - arm, rgb, brackets);
            line(x1 - chamfer, y1, x1 - chamfer - arm, y1, rgb, brackets);
            line(x1, y1 - chamfer, x1 - chamfer, y1, rgb, brackets);
        }
    }

    /**
     * A pane of canopy glass seen turned toward the eye: its outer edge shorter than its inner one by {@code rise} at
     * top and bottom, its outline traced into being from the inner top corner, brackets on its four corners and a
     * faint fill. The rectangle {@code x0..x1, y0..y1} is the outer edge's height; the inner edge reaches
     * {@code rise} beyond it, so content laid out in the rectangle stays inside the pane.
     */
    void pane(double x0, double y0, double x1, double y1, double rise, boolean outerLeft, double traced,
            double brackets, double fill, int rgb) {
        double topLeft = outerLeft ? y0 : y0 - rise;
        double topRight = outerLeft ? y0 - rise : y0;
        double bottomLeft = outerLeft ? y1 : y1 + rise;
        double bottomRight = outerLeft ? y1 + rise : y1;
        double[][] corners = outerLeft
                ? new double[][] {{x1, topRight}, {x1, bottomRight}, {x0, bottomLeft}, {x0, topLeft}}
                : new double[][] {{x0, topLeft}, {x1, topRight}, {x1, bottomRight}, {x0, bottomLeft}};
        if (fill > 0.0) {
            int slices = 24;
            for (int i = 0; i < slices; i++) {
                double t0 = i / (double) slices;
                double t1 = (i + 1) / (double) slices;
                double mid = (t0 + t1) / 2.0;
                double top = topLeft + (topRight - topLeft) * mid;
                double bottom = bottomLeft + (bottomRight - bottomLeft) * mid;
                rect(x0 + (x1 - x0) * t0, top, x0 + (x1 - x0) * t1, bottom, GLOW, fill);
            }
        }
        double total = 0.0;
        for (int i = 0; i < corners.length; i++) {
            double[] a = corners[i];
            double[] b = corners[(i + 1) % corners.length];
            total += Math.hypot(b[0] - a[0], b[1] - a[1]);
        }
        double left = total * Math.max(0.0, Math.min(1.0, traced));
        for (int i = 0; i < corners.length && left > 0.0; i++) {
            double[] a = corners[i];
            double[] b = corners[(i + 1) % corners.length];
            double length = Math.hypot(b[0] - a[0], b[1] - a[1]);
            double part = Math.min(1.0, left / length);
            hair(a[0], a[1], a[0] + (b[0] - a[0]) * part, a[1] + (b[1] - a[1]) * part, rgb, 0.32);
            left -= length;
        }
        if (brackets > 0.0) {
            double arm = Math.min(x1 - x0, y1 - y0) * 0.12;
            for (int i = 0; i < corners.length; i++) {
                double[] at = corners[i];
                for (double[] to : new double[][] {corners[(i + 1) % corners.length],
                    corners[(i + corners.length - 1) % corners.length]}) {
                    double length = Math.hypot(to[0] - at[0], to[1] - at[1]);
                    double part = Math.min(1.0, arm / length);
                    line(at[0], at[1], at[0] + (to[0] - at[0]) * part, at[1] + (to[1] - at[1]) * part, rgb,
                            brackets);
                }
            }
        }
    }

    /** A thin bar: a dim track and a bright fill, {@code fill} of the way. */
    void bar(double x, double y, double w, double fill, int rgb) {
        hair(x, y, x + w, y, rgb, 0.22);
        rect(x, y - px, x + w * Math.max(0.0, Math.min(1.0, fill)), y + px, rgb, 0.85);
    }

    /** A segmented gauge: {@code segments} cells, {@code lit} of them bright. */
    void segments(double x, double y, double w, double h, int segments, int lit, int rgb) {
        double gap = 1.5 * px;
        double cell = (w - gap * (segments - 1)) / segments;
        for (int i = 0; i < segments; i++) {
            double cx = x + i * (cell + gap);
            rect(cx, y, cx + cell, y + h, rgb, i < lit ? 0.75 : 0.12);
        }
    }

    // ------------------------------------------------------------------ text, after the line pass

    double textWidth(Component text) {
        return font.width(text) * textScale;
    }

    void text(Component text, double x, double y, int rgb, double strength) {
        if (alpha * strength <= 0.02) {
            return;
        }
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0.0f);
        graphics.pose().scale(textScale, textScale, 1.0f);
        graphics.drawString(font, text, 0, 0, colour(rgb, strength), false);
        graphics.pose().popPose();
    }

    void textRight(Component text, double right, double y, int rgb, double strength) {
        text(text, right - textWidth(text), y, rgb, strength);
    }

    void textCentred(Component text, double centre, double y, int rgb, double strength) {
        text(text, centre - textWidth(text) / 2.0, y, rgb, strength);
    }

    /** Larger text, twice the font's pixels: a headline value. */
    void headline(Component text, double x, double y, int rgb, double strength) {
        if (alpha * strength <= 0.02) {
            return;
        }
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0.0f);
        graphics.pose().scale(textScale * 2.0f, textScale * 2.0f, 1.0f);
        graphics.drawString(font, text, 0, 0, colour(rgb, strength), false);
        graphics.pose().popPose();
    }

    double headlineWidth(Component text) {
        return font.width(text) * textScale * 2.0;
    }
}
