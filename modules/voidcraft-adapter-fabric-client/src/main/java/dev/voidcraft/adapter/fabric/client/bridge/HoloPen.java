package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.voidcraft.client.tactical.holo.HoloWordSizes;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;

/**
 * The Tactical holo console's pen (ADR-0135 Amendment 3): light drawn as geometry on the GPU, in the console's own
 * units, with the game's font on whole real pixels.
 *
 * <p>Everything is position-and-colour quads through {@link HoloDraw}, batched until the blending changes or the
 * batch is {@link #flush flushed}. A {@link #line} is a core one real pixel wide over a soft halo; shapes drawn while
 * {@link #additive} add light, and those drawn while {@link #normal} cover what is behind them. Text goes through the
 * game's own text batch, which is drawn when {@link #flushText} is called, so a layer's words always lie over its
 * light. Every colour is faded by {@link #alpha}, so a boot or a fade moves a whole layer together.
 */
final class HoloPen {

    static final int CYAN = 0x4FE3FF;
    static final int INK = 0x9FF3FF;
    static final int AMBER = 0xFFB347;
    static final int RED = 0xFF5464;
    static final int VIOLET = 0xB792FF;
    static final int GREEN = 0x6CFFA8;
    static final int DIM = 0x5E9CB4;
    static final int TEXT = 0xD8F6FF;
    static final int WHITE = 0xFFFFFF;
    static final int GLASS = 0x05101A;

    /** Left, centre and right alignment for {@link #text}. */
    static final int LEFT = 0;
    static final int CENTRE = 1;
    static final int RIGHT = 2;

    final GuiGraphics graphics;
    final Font font;
    /** One real pixel, in the console's units. */
    double px;
    private TacticalCanvas canvas;

    void canvas(TacticalCanvas canvas, double pixels) {
        this.canvas = canvas;
        px = 1.0 / pixels;
    }
    /** The console's units per GUI pixel's worth of scissor: what a clip multiplies by. */
    private final double toGui;
    /** How much of everything is drawn, 0 to 1. */
    double alpha = 1.0;
    /**
     * The words' sizes, each a whole number of real pixels a font pixel and each derived from the layout's own unit, so
     * no word outgrows the boxes laid out for it (ADR-0135 Amendment 3, B7). In units a font pixel:
     *
     * <ul>
     *   <li>{@link #textScale}, data and values: one unit, the size the layout was drawn for;</li>
     *   <li>{@link #captionScale}, captions and headings: half a unit where that is a whole real pixel, rounded to
     *       one, so 8 px at 720 and 16 px at 1080 with the automatic GUI scale;</li>
     *   <li>{@link #keyScale}, a key's label: three quarters of a unit, rounded, so a key's word fits its key;</li>
     *   <li>{@link #titleScale}, the console's wordmark: one and a half units, rounded;</li>
     *   <li>{@link #heroScale}, the page's large figures: two units.</li>
     * </ul>
     */
    final double textScale;
    final double captionScale;
    final double keyScale;
    final double titleScale;
    final double labelScale;
    final double heroScale;

    private BufferBuilder buffer;
    private Matrix4f pose;
    private boolean open;
    private boolean adding = true;
    private int clips;
    private BridgePrograms pass;
    private TacticalHoloFrame frame;

    void program(TacticalHoloFrame owner, BridgePrograms next) {
        if (pass != next) {
            flush();
            pass = next;
            frame = owner;
        }
    }

    /**
     * @param graphics the frame's graphics, whose pose is already scaled to the console's units
     * @param font the game's font
     * @param unit real pixels per unit
     * @param guiScale real pixels per GUI pixel
     */
    HoloPen(GuiGraphics graphics, Font font, double unit, double guiScale) {
        this.graphics = graphics;
        this.font = font;
        this.px = 1.0 / unit;
        this.toGui = unit / guiScale;
        HoloWordSizes sizes = HoloWordSizes.of(unit);
        this.textScale = 1.0;
        this.captionScale = sizes.caption();
        this.keyScale = sizes.key();
        this.titleScale = sizes.title();
        this.labelScale = textScale;
        this.heroScale = 2.0;
    }

    /** Words at a key's size, cut short with an ellipsis when they would run past a width. */
    void keyFitted(Component text, double x, double y, int width, int rgb, int align) {
        text(ConsoleChrome.fit(font, text, Math.max(8, (int) Math.floor(width / keyScale))), x, y, rgb, align,
                (float) keyScale);
    }

    /** @return how tall a line of words is at a key's size, units */
    double keyHeight() {
        return 8.0 * keyScale;
    }

    /** Words at the caption size: a heading, a hint, a footer. */
    void caption(Component text, double x, double y, int rgb, int align) {
        text(text, x, y, rgb, align, (float) captionScale);
    }

    /** Words at the caption size, cut short with an ellipsis when they would run past a width. */
    void captionFitted(Component text, double x, double y, int width, int rgb, int align) {
        text(ConsoleChrome.fit(font, text, Math.max(8, (int) Math.floor(width / captionScale))), x, y, rgb, align,
                (float) captionScale);
    }

    /** @return how wide words are at the caption size, units */
    int captionWidth(Component text) {
        return (int) Math.ceil(font.width(text) * captionScale);
    }

    /** @return how tall a line of words is at the caption size, units */
    double captionHeight() {
        return 8.0 * captionScale;
    }

    /** Words at the label size. */
    void label(Component text, double x, double y, int rgb, int align) {
        text(text, x, y, rgb, align, (float) labelScale);
    }

    /** Words at the label size, cut short with an ellipsis when they would run past a width. */
    void labelFitted(Component text, double x, double y, int width, int rgb, int align) {
        text(ConsoleChrome.fit(font, text, Math.max(8, (int) Math.floor(width / labelScale))), x, y, rgb, align,
                (float) labelScale);
    }

    /** @return how wide words are at the label size, units */
    int labelWidth(Component text) {
        return (int) Math.ceil(font.width(text) * labelScale);
    }

    /** @return how tall a line of words is at the label size, units */
    double labelHeight() {
        return 8.0 * labelScale;
    }

    /** Words at the wordmark's size. */
    void title(Component text, double x, double y, int rgb, int align) {
        text(text, x, y, rgb, align, (float) titleScale);
    }

    /** @return how wide words are at the wordmark's size, units */
    int titleWidth(Component text) {
        return (int) Math.ceil(font.width(text) * titleScale);
    }

    /** @return how tall a line of words is at the wordmark's size, units */
    double titleHeight() {
        return 8.0 * titleScale;
    }

    /** Words at the hero size. */
    void hero(Component text, double x, double y, int rgb, int align) {
        text(text, x, y, rgb, align, (float) heroScale);
    }

    /** @return how wide words are at the hero size, units */
    int heroWidth(Component text) {
        return (int) Math.ceil(font.width(text) * heroScale);
    }

    private boolean customPass() {
        return pass != null && (adding || pass == BridgePrograms.FIELD
                || pass == BridgePrograms.HULL || pass == BridgePrograms.PARTS);
    }

    /** Shapes drawn from here add light. */
    void additive() {
        mode(true);
    }

    /** Shapes drawn from here cover what is behind them. */
    void normal() {
        mode(false);
    }

    private void mode(boolean add) {
        if (open && adding == add) {
            return;
        }
        flush();
        if (add) {
            HoloDraw.additive();
        } else {
            HoloDraw.normal();
        }
        buffer = HoloDraw.begin();
        pose = graphics.pose().last().pose();
        adding = add;
        open = true;
    }

    /**
     * Draws what is batched and puts the GUI's blending back.
     *
     * <p>The blending and the shader are set again here, at the draw, and not only when the batch was opened: words
     * and fills drawn since leave the text shader and their own blending behind, and a batch drawn through those
     * comes out black.
     */
    void flush() {
        if (open) {
            if (adding) {
                HoloDraw.additive();
            } else {
                HoloDraw.normal();
            }
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            if (customPass()) {
                pass.bind(frame);
            }
            HoloDraw.end();
            if (customPass()) {
                RenderSystem.setShader(net.minecraft.client.renderer.GameRenderer::getPositionColorShader);
            }
            HoloDraw.restore();
            open = false;
        }
    }

    /** Draws the batched light, then the batched words over it. */
    void flushText() {
        flush();
        graphics.flush();
    }

    /**
     * Clips everything drawn until {@link #unclip} to a rectangle.
     *
     * @param x the rectangle, units
     * @param y the rectangle
     * @param w the rectangle
     * @param h the rectangle
     */
    void clip(double x, double y, double w, double h) {
        flushText();
        if (canvas == null) {
            graphics.enableScissor((int) Math.floor(x * toGui), (int) Math.floor(y * toGui),
                    (int) Math.ceil((x + w) * toGui), (int) Math.ceil((y + h) * toGui));
        } else {
            canvas.clip(x, y, w, h);
        }
        clips++;
    }

    /** Ends the innermost {@link #clip}. */
    void unclip() {
        if (clips > 0) {
            flushText();
            popClip();
        }
    }

    private void popClip() {
        if (canvas == null) {
            graphics.disableScissor();
        } else {
            canvas.unclip();
        }
        clips--;
    }

    /**
     * Moves everything drawn from here by an offset, until it is moved back.
     *
     * @param dx how far across, units
     * @param dy how far down
     */
    void shift(double dx, double dy) {
        flush();
        graphics.pose().translate(dx, dy, 0.0);
    }

    /** Ends every clip still open: what a frame that threw half way calls so the next frame starts clean. */
    void reset() {
        flush();
        while (clips > 0) {
            popClip();
        }
    }

    int colour(int rgb, double strength) {
        return HoloDraw.argb(Math.max(0.0, Math.min(1.0, strength * alpha)), rgb);
    }

    private BufferBuilder batch() {
        if (!open) {
            mode(adding);
        }
        return buffer;
    }

    /** A line of light: a core over a soft halo. */
    void line(double ax, double ay, double bx, double by, int rgb, double strength, double width) {
        BufferBuilder b = batch();
        HoloDraw.line(b, pose, ax, ay, bx, by, width * 2.0, colour(rgb, strength * 0.16));
        HoloDraw.line(b, pose, ax, ay, bx, by, width * 0.5, colour(rgb, strength));
    }

    /** A line of light one real pixel wide. */
    void line(double ax, double ay, double bx, double by, int rgb, double strength) {
        line(ax, ay, bx, by, rgb, strength, Math.max(px, 0.7));
    }

    /** A thin line with no halo: ticks, grids, secondary rules. */
    void hair(double ax, double ay, double bx, double by, int rgb, double strength) {
        HoloDraw.line(batch(), pose, ax, ay, bx, by, Math.max(px, 0.5) * 0.5, colour(rgb, strength));
    }

    /** A line broken into dashes that drift along it. */
    void dashed(double ax, double ay, double bx, double by, int rgb, double strength, double dash, double phase) {
        double dx = bx - ax;
        double dy = by - ay;
        double length = Math.hypot(dx, dy);
        if (length < 0.5) {
            return;
        }
        double period = dash * 1.7;
        double start = -(((phase % period) + period) % period);
        for (double at = start; at < length; at += period) {
            double from = Math.max(0.0, at);
            double to = Math.min(length, at + dash);
            if (to > from) {
                line(ax + dx * from / length, ay + dy * from / length, ax + dx * to / length, ay + dy * to / length,
                        rgb, strength);
            }
        }
    }

    /** An arc of light, angles in radians clockwise from the right. */
    void arc(double cx, double cy, double r, double from, double to, int rgb, double strength, double width) {
        if (r <= 0.0) {
            return;
        }
        BufferBuilder b = batch();
        HoloDraw.arc(b, pose, cx, cy, r, from, to, width * 2.0, colour(rgb, strength * 0.16));
        HoloDraw.arc(b, pose, cx, cy, r, from, to, width * 0.5, colour(rgb, strength));
    }

    /** A whole ring of light. */
    void ring(double cx, double cy, double r, int rgb, double strength, double width) {
        arc(cx, cy, r, 0.0, 2.0 * Math.PI, rgb, strength, width);
    }

    /** A soft round glow with no edge. */
    void bloom(double x, double y, double r, int rgb, double strength) {
        if (r > 0.0) {
            HoloDraw.glow(batch(), pose, x, y, r, colour(rgb, strength), colour(rgb, 0.0));
        }
    }

    /** A filled rectangle. */
    void rect(double x0, double y0, double x1, double y1, int rgb, double strength) {
        HoloDraw.quad(batch(), pose, x0, y0, x1, y1, colour(rgb, strength));
    }

    /** One band of a plate. The two horizontal edges carry independent colour and coverage. */
    void band(double x0, double x1, double y, int top, double x2, double x3, double bottomY, int bottom) {
        BufferBuilder b = batch();
        HoloDraw.vertex(b, pose, x0, y, top);
        HoloDraw.vertex(b, pose, x1, y, top);
        HoloDraw.vertex(b, pose, x3, bottomY, bottom);
        HoloDraw.vertex(b, pose, x2, bottomY, bottom);
    }

    /** Fade from the line segment to its parallel outer edge. */
    void feather(double ax, double ay, double bx, double by, double dx, double dy, int inner, int outer) {
        BufferBuilder b = batch();
        HoloDraw.vertex(b, pose, ax, ay, inner);
        HoloDraw.vertex(b, pose, bx, by, inner);
        HoloDraw.vertex(b, pose, bx + dx, by + dy, outer);
        HoloDraw.vertex(b, pose, ax + dx, ay + dy, outer);
    }

    /** A filled quadrilateral, corners in order. */
    void quad(double ax, double ay, double bx, double by, double cx, double cy, double dx, double dy, int rgb,
            double strength) {
        BufferBuilder b = batch();
        int argb = colour(rgb, strength);
        HoloDraw.vertex(b, pose, ax, ay, argb);
        HoloDraw.vertex(b, pose, bx, by, argb);
        HoloDraw.vertex(b, pose, cx, cy, argb);
        HoloDraw.vertex(b, pose, dx, dy, argb);
    }

    /**
     * A filled convex polygon.
     *
     * @param xy its corners in order, {@code x0, y0, x1, y1, ...}
     * @param count how many corners
     */
    void polygon(double[] xy, int count, int rgb, double strength) {
        BufferBuilder b = batch();
        int argb = colour(rgb, strength);
        for (int i = 1; i + 1 < count; i++) {
            HoloDraw.vertex(b, pose, xy[0], xy[1], argb);
            HoloDraw.vertex(b, pose, xy[i * 2], xy[i * 2 + 1], argb);
            HoloDraw.vertex(b, pose, xy[i * 2 + 2], xy[i * 2 + 3], argb);
            HoloDraw.vertex(b, pose, xy[i * 2 + 2], xy[i * 2 + 3], argb);
        }
    }

    /** A closed outline through the corners. */
    void outline(double[] xy, int count, int rgb, double strength, double width) {
        for (int i = 0; i < count; i++) {
            int j = (i + 1) % count;
            line(xy[i * 2], xy[i * 2 + 1], xy[j * 2], xy[j * 2 + 1], rgb, strength, width);
        }
    }

    /**
     * Words, in the game's font.
     *
     * @param text the words
     * @param x where: the left, middle or right of the line, by {@code align}
     * @param y the top of the line
     * @param rgb the colour
     * @param align {@link #LEFT}, {@link #CENTRE} or {@link #RIGHT}
     * @param scale how many times the font's own size, a whole number
     */
    void text(Component text, double x, double y, int rgb, int align, int scale) {
        text(text, x, y, rgb, align, (float) (scale * textScale));
    }

    /**
     * Words at a scale that lands each of the font's pixels on a whole number of real pixels: what a key's hint or a
     * fine caption is drawn at.
     *
     * @return whether the window is large enough to draw them crisply at all
     */
    boolean fine(Component text, double x, double y, int rgb, int align) {
        double scale = fineScale();
        if (scale <= 0.0) {
            return false;
        }
        text(text, x, y, rgb, align, (float) scale);
        return true;
    }

    /** @return the height of {@link #fine} words in units, or zero where they are not drawn */
    double fineHeight() {
        return 8.0 * fineScale();
    }

    /**
     * @return the fine words' scale (key hints, the own-ship ring's face names): a caption's, the smallest size that
     *     stays readable; half a caption made them specks at 1080p
     */
    private double fineScale() {
        return captionScale;
    }

    /** @return how tall a line of words is, units */
    double lineHeight() {
        return 8.0 * textScale;
    }

    private void text(Component text, double x, double y, int rgb, int align, float scale) {
        double width = font.width(text) * scale;
        double left = align == CENTRE ? x - width / 2.0 : align == RIGHT ? x - width : x;
        int argb = colour(rgb, 1.0);
        if ((argb >>> 24) < 8) {
            return;
        }
        // The game draws words at once, so the light batched before them is drawn first: what is called first is
        // under what is called after it.
        flush();
        graphics.pose().pushPose();
        graphics.pose().translate(snap(left), snap(y), 0.0);
        graphics.pose().scale(scale, scale, 1.0f);
        graphics.drawString(font, text, 0, 0, argb, false);
        graphics.pose().popPose();
    }

    /** @return a place moved onto the nearest real pixel, so pixel-font words stay crisp */
    private double snap(double units) {
        return Math.round(units / px) * px;
    }

    /**
     * A rectangle whose four corners have their own strength, drawn covering: a vignette's edge, a shadow.
     */
    void shade(double x0, double y0, double x1, double y1, int rgb, double topLeft, double topRight,
            double bottomRight, double bottomLeft) {
        BufferBuilder b = batch();
        HoloDraw.vertex(b, pose, x0, y0, colour(rgb, topLeft));
        HoloDraw.vertex(b, pose, x0, y1, colour(rgb, bottomLeft));
        HoloDraw.vertex(b, pose, x1, y1, colour(rgb, bottomRight));
        HoloDraw.vertex(b, pose, x1, y0, colour(rgb, topRight));
    }

    /** Words at the font's own size. */
    void text(Component text, double x, double y, int rgb, int align) {
        text(text, x, y, rgb, align, 1);
    }

    /** Words cut short with an ellipsis when they would run past a width. */
    void fitted(Component text, double x, double y, int width, int rgb, int align) {
        text(ConsoleChrome.fit(font, text, Math.max(8, (int) Math.floor(width / textScale))), x, y, rgb, align, 1);
    }

    /** @return how wide the words are, units */
    int width(Component text) {
        return (int) Math.ceil(font.width(text) * textScale);
    }

    /**
     * A glass panel: a dark chamfered sheet, a thin frame and bright corners.
     *
     * @param title the panel's heading, or null
     */
    void panel(double x, double y, double w, double h, Component title, int rgb) {
        double c = 6.0;
        normal();
        double[] sheet = {x + c, y, x + w, y, x + w, y + h - c, x + w - c, y + h, x, y + h, x, y + c};
        polygon(sheet, 6, GLASS, 0.8);
        additive();
        for (int i = 0; i < 6; i++) {
            int j = (i + 1) % 6;
            hair(sheet[i * 2], sheet[i * 2 + 1], sheet[j * 2], sheet[j * 2 + 1], rgb, 0.35);
        }
        double t = 9.0;
        line(x + c, y, x + c + t, y, rgb, 1.0);
        line(x, y + c, x, y + c + t, rgb, 1.0);
        line(x, y + c, x + c, y, rgb, 1.0);
        line(x + w, y, x + w - t, y, rgb, 1.0);
        line(x + w, y, x + w, y + t, rgb, 1.0);
        line(x + w, y + h - c, x + w - c, y + h, rgb, 1.0);
        line(x + w, y + h - c, x + w, y + h - c - t, rgb, 1.0);
        line(x + w - c, y + h, x + w - c - t, y + h, rgb, 1.0);
        line(x, y + h, x + t, y + h, rgb, 1.0);
        line(x, y + h, x, y + h - t, rgb, 1.0);
        if (title != null) {
            caption(title, x + 10, y + 5, rgb, LEFT);
        }
    }

    /** A segmented bar: lit cells for the value, dim ones for the rest. */
    void bar(double x, double y, double w, double h, double value, int rgb, int cells) {
        additive();
        double cell = (w - (cells - 1)) / cells;
        int lit = (int) Math.round(Math.max(0.0, Math.min(1.0, value)) * cells);
        if (value > 0.0 && lit == 0) {
            lit = 1;
        }
        for (int i = 0; i < cells; i++) {
            double left = x + i * (cell + 1.0);
            rect(left, y, left + cell, y + h, rgb, i < lit ? 0.9 : 0.13);
        }
    }
}
