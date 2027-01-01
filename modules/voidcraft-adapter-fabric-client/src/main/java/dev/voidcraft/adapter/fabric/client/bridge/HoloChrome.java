package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleAccent;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;

/**
 * The bridge consoles' holographic look: projected-light glass panels with chamfered frames, corner
 * brackets, a faint grid and scanlines, a slow scan sweep, segmented light bars, ring gauges and lit keys.
 *
 * <p>Drawing only. It decides no colour that means anything: a bar's or a ring's state colour still
 * comes from {@code ConsolePalette} through its caller, and every accent is the console's own. What it
 * adds is the light around them. Motion (the scan sweep, the radar beam) stops for a viewer with reduced motion,
 * and nothing here flashes.
 */
public final class HoloChrome {

    /** The base hologram hue, a cool cyan. */
    public static final int CYAN = 0x38E1FF;

    /** Tactical's own hue for its keys: its accent ({@code ConsoleAccent.TACTICAL}) without alpha. */
    public static final int CONSOLE_TACTICAL = ConsoleAccent.TACTICAL.borderArgb() & 0xFFFFFF;

    private static final int GLASS_TOP = 0xEC04101C;
    private static final int GLASS_BOTTOM = 0xF2010810;
    private static final int CHAMFER = 7;
    private static final int GRID = 12;
    private static final long SWEEP_MS = 4200L;

    private HoloChrome() {
    }

    /**
     * @param alpha 0 to 255
     * @param rgb {@code 0xRRGGBB}; any alpha it carries is dropped
     * @return the colour
     */
    public static int argb(int alpha, int rgb) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (rgb & 0xFFFFFF);
    }

    /**
     * Mixes a colour toward white, for the hot core of a light line.
     *
     * @param rgb the colour, {@code 0xRRGGBB}
     * @param toWhite how far toward white, 0 to 1
     * @return the mixed colour
     */
    public static int hot(int rgb, double toWhite) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        r = (int) Math.round(r + (255 - r) * toWhite);
        g = (int) Math.round(g + (255 - g) * toWhite);
        b = (int) Math.round(b + (255 - b) * toWhite);
        return (r << 16) | (g << 8) | b;
    }

    /** Whether a {@link #batch} is being drawn, so that one inside another is part of it. The render thread's. */
    private static boolean batching;

    /**
     * Draws boxes and text as one: outside a batch every single one is sent to the graphics card by itself, and a
     * panel is some two hundred of them (the owner's game of 1 January 2027: 22 ms a frame with the Helm's console
     * open against 12 with it closed). They come out in the order they are drawn in, as they do by themselves.
     *
     * <p>For boxes and text only: what draws at once by itself (a picture, {@code HoloDraw}) would come out under what
     * the batch still holds, unless it flushes first as the ring, the radar and the attitude ball do.
     *
     * @param graphics the surface
     * @param draw draws them
     */
    public static void batch(GuiGraphics graphics, Runnable draw) {
        if (batching) {
            draw.run();
            return;
        }
        batching = true;
        try {
            graphics.drawManaged(draw);
        } finally {
            batching = false;
        }
    }

    private static boolean still() {
        AccessibilityConfig config = AccessibilityHolder.get();
        return config.motionReduced();
    }

    /**
     * A console's whole panel: glow outside it, tinted glass inside, grid and scanlines, the scan sweep, a
     * header band and a chamfered frame with bright corner brackets.
     *
     * @param graphics the surface
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param frameArgb the frame's colour (the console's accent, or the alert pulse)
     */
    public static void panel(GuiGraphics graphics, int x, int y, int width, int height, int frameArgb) {
        panel(graphics, x, y, width, height, frameArgb, false);
    }

    /**
     * {@link #panel(GuiGraphics, int, int, int, int, int)}, its glass opaque when asked: for a display that
     * fills most of the screen, where the world showing through would read as marks on it.
     *
     * @param graphics the surface
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param frameArgb the frame's colour
     * @param opaque whether the glass hides what is behind it
     */
    public static void panel(GuiGraphics graphics, int x, int y, int width, int height, int frameArgb,
            boolean opaque) {
        batch(graphics, () -> {
            int accent = frameArgb & 0xFFFFFF;
            int glassTop = opaque ? 0xFF04101C : GLASS_TOP;
            int glassBottom = opaque ? 0xFF010810 : GLASS_BOTTOM;
            int c = Math.min(CHAMFER, Math.min(width, height) / 4);
            // Light thrown outside the glass.
            for (int i = 1; i <= 4; i++) {
                int alpha = 0x26 >> (i - 1);
                outline(graphics, x - i, y - i, width + 2 * i, height + 2 * i, c + i / 2, argb(alpha, accent));
            }
            // The glass, cut at its corners.
            for (int row = 0; row < c; row++) {
                int inset = c - row;
                graphics.fill(x + inset, y + row, x + width - inset, y + row + 1, glassTop);
                graphics.fill(x + inset, y + height - row - 1, x + width - inset, y + height - row, glassBottom);
            }
            graphics.fillGradient(x, y + c, x + width, y + height - c, glassTop, glassBottom);
            // A faint grid of light, and the scanlines a projection leaves.
            int grid = argb(0x0E, accent);
            for (int gx = x + GRID; gx < x + width - 1; gx += GRID) {
                graphics.fill(gx, y + c, gx + 1, y + height - c, grid);
            }
            for (int gy = y + GRID; gy < y + height - 1; gy += GRID) {
                graphics.fill(x + 2, gy, x + width - 2, gy + 1, grid);
            }
            int scan = argb(0x07, hot(accent, 0.5));
            for (int sy = y + 2; sy < y + height - 2; sy += 3) {
                graphics.fill(x + 2, sy, x + width - 2, sy + 1, scan);
            }
            // The header band: light fading out to the right under the title.
            int bandBottom = y + 20;
            int strips = 24;
            int bandWidth = Math.max(1, width * 3 / 5);
            for (int i = 0; i < strips; i++) {
                int x0 = x + 2 + bandWidth * i / strips;
                int x1 = x + 2 + bandWidth * (i + 1) / strips;
                int alpha = 0x30 * (strips - i) / strips;
                graphics.fillGradient(x0, y + 2, x1, bandBottom, argb(alpha / 3, accent), argb(alpha, accent));
            }
            graphics.fill(x + c + 2, bandBottom, x + c + 2 + bandWidth, bandBottom + 1, argb(0x90, accent));
            graphics.fill(x + c + 2, bandBottom, x + c + 26, bandBottom + 1, argb(0xFF, hot(accent, 0.5)));
            // The sweep: a soft band of light that runs down the glass.
            if (!still() && height > 40) {
                double phase = (System.currentTimeMillis() % SWEEP_MS) / (double) SWEEP_MS;
                int sweepY = y + c + (int) Math.round(phase * (height - 2 * c));
                int trail = Math.min(18, sweepY - y - c);
                if (trail > 0) {
                    graphics.fillGradient(x + 2, sweepY - trail, x + width - 2, sweepY, argb(0, accent),
                            argb(0x10, accent));
                }
                graphics.fill(x + 2, sweepY, x + width - 2, sweepY + 1, argb(0x22, hot(accent, 0.4)));
            }
            // The frame, its chamfers and its bright corners.
            outline(graphics, x, y, width, height, c, argb(0xB0, accent));
            brackets(graphics, x, y, width, height, c, argb(0xFF, hot(accent, 0.35)));
            // Ticks along the bottom edge and a rail on each side: instrument detail.
            int tick = argb(0xA0, accent);
            for (int i = 0; i < 10; i++) {
                int tx = x + width - c - 8 - i * 5;
                graphics.fill(tx, y + height - 5, tx + 1, y + height - 2, tick);
            }
            int rail = argb(0xE0, hot(accent, 0.3));
            int railTop = y + height / 2 - 12;
            graphics.fill(x - 3, railTop, x - 1, railTop + 24, rail);
            graphics.fill(x + width + 1, railTop, x + width + 3, railTop + 24, rail);
        });
    }

    /**
     * A one-pixel chamfered rectangle.
     *
     * @param graphics the surface
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param chamfer how far each corner is cut
     * @param argb its colour
     */
    public static void outline(GuiGraphics graphics, int x, int y, int width, int height, int chamfer, int argb) {
        batch(graphics, () -> {
            int c = Math.max(0, chamfer);
            graphics.fill(x + c, y, x + width - c, y + 1, argb);
            graphics.fill(x + c, y + height - 1, x + width - c, y + height, argb);
            graphics.fill(x, y + c, x + 1, y + height - c, argb);
            graphics.fill(x + width - 1, y + c, x + width, y + height - c, argb);
            for (int i = 1; i < c; i++) {
                graphics.fill(x + c - i, y + i, x + c - i + 1, y + i + 1, argb);
                graphics.fill(x + width - c + i - 1, y + i, x + width - c + i, y + i + 1, argb);
                graphics.fill(x + c - i, y + height - i - 1, x + c - i + 1, y + height - i, argb);
                graphics.fill(x + width - c + i - 1, y + height - i - 1, x + width - c + i, y + height - i, argb);
            }
        });
    }

    private static void brackets(GuiGraphics graphics, int x, int y, int width, int height, int c, int argb) {
        int arm = Math.min(16, Math.max(4, Math.min(width, height) / 5));
        // Along the top and bottom edges from each chamfer, and down and up the sides.
        graphics.fill(x + c, y, x + c + arm, y + 2, argb);
        graphics.fill(x + width - c - arm, y, x + width - c, y + 2, argb);
        graphics.fill(x + c, y + height - 2, x + c + arm, y + height, argb);
        graphics.fill(x + width - c - arm, y + height - 2, x + width - c, y + height, argb);
        graphics.fill(x, y + c, x + 2, y + c + arm, argb);
        graphics.fill(x + width - 2, y + c, x + width, y + c + arm, argb);
        graphics.fill(x, y + height - c - arm, x + 2, y + height - c, argb);
        graphics.fill(x + width - 2, y + height - c - arm, x + width, y + height - c, argb);
        for (int i = 0; i < c; i++) {
            graphics.fill(x + c - i - 1, y + i, x + c - i + 1, y + i + 1, argb);
            graphics.fill(x + width - c + i - 1, y + i, x + width - c + i + 1, y + i + 1, argb);
            graphics.fill(x + c - i - 1, y + height - i - 1, x + c - i + 1, y + height - i, argb);
            graphics.fill(x + width - c + i - 1, y + height - i - 1, x + width - c + i + 1, y + height - i, argb);
        }
    }

    /**
     * A card inside a panel: darker glass, a thin chamfered frame, corner ticks and a label tab.
     *
     * @param graphics the surface
     * @param font the font
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param label the card's label, drawn in its tab, or {@code null} for none
     * @param accentRgb the card's hue
     */
    public static void card(GuiGraphics graphics, Font font, int x, int y, int width, int height, Component label,
            int accentRgb) {
        batch(graphics, () -> {
            int c = 4;
            for (int row = 0; row < c; row++) {
                int inset = c - row;
                graphics.fill(x + inset, y + row, x + width - inset, y + row + 1, argb(0x60, 0x020A12));
                graphics.fill(x + inset, y + height - row - 1, x + width - inset, y + height - row,
                        argb(0x60, 0x020A12));
            }
            graphics.fill(x, y + c, x + width, y + height - c, argb(0x60, 0x020A12));
            graphics.fillGradient(x + 1, y + 1, x + width - 1, y + Math.min(height - 1, 14), argb(0x22, accentRgb),
                    argb(0x00, accentRgb));
            outline(graphics, x, y, width, height, c, argb(0x58, accentRgb));
            int bright = argb(0xE0, hot(accentRgb, 0.3));
            graphics.fill(x + c, y, x + c + 10, y + 1, bright);
            graphics.fill(x + width - c - 10, y + height - 1, x + width - c, y + height, bright);
            graphics.fill(x, y + c, x + 1, y + c + 6, bright);
            graphics.fill(x + width - 1, y + height - c - 6, x + width, y + height - c, bright);
            if (label != null) {
                Component fitted = ConsoleChrome.fit(font, label, width - 14);
                int tabWidth = font.width(fitted) + 8;
                graphics.fill(x + 4, y - 4, x + 4 + tabWidth, y + 6, argb(0xF0, 0x03111C));
                outline(graphics, x + 4, y - 4, tabWidth, 10, 2, argb(0xC0, accentRgb));
                graphics.fill(x + 5, y - 3, x + 7, y + 5, argb(0xFF, hot(accentRgb, 0.3)));
                graphics.pose().pushPose();
                graphics.pose().translate(x + 9, y - 3.0f, 0.0f);
                graphics.pose().scale(0.8f, 0.8f, 1.0f);
                graphics.drawString(font, fitted, 0, 0, argb(0xFF, hot(accentRgb, 0.55)), false);
                graphics.pose().popPose();
            }
        });
    }

    /**
     * A segmented light bar: dim cells for its track, lit cells for its fill, a glow line above the lit
     * part and a bright cap where it ends.
     *
     * @param graphics the surface
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param filledWidth how many pixels are lit
     * @param fillArgb the lit colour
     */
    public static void bar(GuiGraphics graphics, int x, int y, int width, int height, int filledWidth, int fillArgb) {
        batch(graphics, () -> {
            int fill = fillArgb & 0xFFFFFF;
            int cell = 4;
            graphics.fill(x - 1, y - 1, x + width + 1, y + height + 1, argb(0x50, 0x020A12));
            for (int cx = x; cx < x + width; cx += cell) {
                int right = Math.min(x + width, cx + cell - 1);
                boolean lit = cx < x + filledWidth;
                if (lit) {
                    int litRight = Math.min(right, x + filledWidth);
                    graphics.fillGradient(cx, y, litRight, y + height, argb(0xFF, hot(fill, 0.35)), argb(0xD0, fill));
                    if (litRight < right) {
                        graphics.fill(litRight, y, right, y + height, argb(0x1C, fill));
                    }
                } else {
                    graphics.fill(cx, y, right, y + height, argb(0x1C, CYAN));
                }
            }
            if (filledWidth > 0) {
                graphics.fill(x, y - 2, x + filledWidth, y - 1, argb(0x50, fill));
                int capX = Math.min(x + width - 1, x + filledWidth - 1);
                graphics.fill(capX, y - 2, capX + 1, y + height + 2, argb(0xFF, hot(fill, 0.7)));
            }
            graphics.fill(x - 2, y, x - 1, y + height, argb(0x90, CYAN));
            graphics.fill(x + width + 1, y, x + width + 2, y + height, argb(0x90, CYAN));
        });
    }

    /**
     * A ring gauge, drawn as light: a dim track, the filled arc from twelve o'clock clockwise, tick marks
     * every tenth and a hot cap at its end.
     *
     * @param graphics the surface
     * @param cx centre x
     * @param cy centre y
     * @param radius the ring's radius
     * @param thickness the ring's width
     * @param fillPermille how full, in thousandths
     * @param fillArgb the filled arc's colour
     */
    public static void ring(GuiGraphics graphics, int cx, int cy, int radius, int thickness, int fillPermille,
            int fillArgb) {
        graphics.flush();
        Matrix4f pose = graphics.pose().last().pose();
        int fill = fillArgb & 0xFFFFFF;
        double half = thickness / 2.0;
        double start = -Math.PI / 2.0;
        double sweep = 2.0 * Math.PI * Math.max(0, Math.min(1000, fillPermille)) / 1000.0;
        try {
            HoloDraw.normal();
            BufferBuilder buffer = HoloDraw.begin();
            HoloDraw.glow(buffer, pose, cx, cy, radius - thickness, argb(0x50, 0x020A12), argb(0x10, 0x020A12));
            HoloDraw.circle(buffer, pose, cx, cy, radius, half, argb(0x30, CYAN));
            HoloDraw.end();
            HoloDraw.additive();
            buffer = HoloDraw.begin();
            HoloDraw.circle(buffer, pose, cx, cy, radius + half + 2.5, 0.5, argb(0x60, CYAN));
            HoloDraw.circle(buffer, pose, cx, cy, radius - half - 2.5, 0.5, argb(0x40, CYAN));
            for (int i = 0; i < 10; i++) {
                double a = start + 2.0 * Math.PI * i / 10.0;
                double r0 = radius + half + 1.0;
                double r1 = radius + half + 4.0;
                HoloDraw.line(buffer, pose, cx + Math.cos(a) * r0, cy + Math.sin(a) * r0, cx + Math.cos(a) * r1,
                        cy + Math.sin(a) * r1, 0.5, argb(0x90, CYAN));
            }
            if (sweep > 0.0) {
                HoloDraw.arc(buffer, pose, cx, cy, radius, start, start + sweep, half + 1.5, argb(0x40, fill));
                HoloDraw.arc(buffer, pose, cx, cy, radius, start, start + sweep, half, argb(0xE0, fill));
                double end = start + sweep;
                HoloDraw.glow(buffer, pose, cx + Math.cos(end) * radius, cy + Math.sin(end) * radius, half + 3.0,
                        argb(0xFF, hot(fill, 0.6)), argb(0x00, fill));
            }
            HoloDraw.end();
        } finally {
            HoloDraw.restore();
        }
    }

    /**
     * A console key, lit: dim glass when idle, brighter with a glow and a lit edge when hovered or
     * focused, grey and unlit when it cannot be pressed.
     *
     * @param graphics the surface
     * @param font the font
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param label the key's label
     * @param active whether it can be pressed
     * @param hovered whether the pointer or focus is on it
     * @param accentRgb its hue
     */
    public static void key(GuiGraphics graphics, Font font, int x, int y, int width, int height, Component label,
            boolean active, boolean hovered, int accentRgb) {
        batch(graphics, () -> {
            int accent = active ? accentRgb & 0xFFFFFF : 0x5A6B78;
            int c = Math.min(3, Math.min(width, height) / 4);
            if (active && hovered) {
                outline(graphics, x - 1, y - 1, width + 2, height + 2, c + 1, argb(0x50, accent));
            }
            int top = argb(active ? (hovered ? 0x70 : 0x34) : 0x18, accent);
            int bottom = argb(active ? (hovered ? 0x40 : 0x14) : 0x0C, accent);
            for (int row = 0; row < c; row++) {
                int inset = c - row;
                graphics.fill(x + inset, y + row, x + width, y + row + 1, top);
                graphics.fill(x, y + height - row - 1, x + width - inset, y + height - row, bottom);
            }
            graphics.fillGradient(x, y + c, x + width, y + height - c, top, bottom);
            // Cut top-left and bottom-right corners: the key's own silhouette.
            int frame = argb(active ? (hovered ? 0xFF : 0xA8) : 0x50, active && hovered ? hot(accent, 0.4) : accent);
            graphics.fill(x + c, y, x + width, y + 1, frame);
            graphics.fill(x, y + height - 1, x + width - c, y + height, frame);
            graphics.fill(x, y + c, x + 1, y + height, frame);
            graphics.fill(x + width - 1, y, x + width, y + height - c, frame);
            for (int i = 1; i < c; i++) {
                graphics.fill(x + c - i, y + i, x + c - i + 1, y + i + 1, frame);
                graphics.fill(x + width - c + i - 1, y + height - i - 1, x + width - c + i, y + height - i, frame);
            }
            if (active) {
                graphics.fill(x + 1, y + 2, x + 3, y + height - 2, argb(hovered ? 0xFF : 0xB0, hot(accent, 0.3)));
            }
            // Two pixels either side, as vanilla's button: every console's key widths were measured to that inset.
            Component fitted = ConsoleChrome.fit(font, label, width - 4);
            int textColor = active ? argb(0xFF, hovered ? 0xFFFFFF : hot(accent, 0.7)) : argb(0xFF, 0x7F8C96);
            int textX = x + (width - font.width(fitted) + 1) / 2;
            int textY = y + (height - 8) / 2;
            graphics.drawString(font, fitted, textX, textY, textColor, active && hovered);
        });
    }

    /**
     * A status pill: a small lit tag, its colour carrying its state, with a dot of light at its left.
     *
     * @param graphics the surface
     * @param font the font
     * @param x left
     * @param y top
     * @param width the most it may take
     * @param text its text
     * @param colorArgb its colour
     */
    public static void pill(GuiGraphics graphics, Font font, int x, int y, int width, Component text, int colorArgb) {
        batch(graphics, () -> {
            int color = colorArgb & 0xFFFFFF;
            Component fitted = ConsoleChrome.fit(font, text, width - 14);
            int w = Math.min(width, font.width(fitted) + 14);
            graphics.fill(x, y, x + w, y + 11, argb(0x2A, color));
            outline(graphics, x, y, w, 11, 2, argb(0x90, color));
            graphics.fill(x + 3, y + 4, x + 6, y + 7, argb(0xFF, hot(color, 0.5)));
            graphics.drawString(font, fitted, x + 9, y + 2, argb(0xFF, hot(color, 0.35)), false);
        });
    }

    /**
     * Text with a soft halo of its own colour, for a heading.
     *
     * @param graphics the surface
     * @param font the font
     * @param text the text
     * @param x left
     * @param y top
     * @param colorArgb its colour
     */
    public static void glowText(GuiGraphics graphics, Font font, Component text, int x, int y, int colorArgb) {
        batch(graphics, () -> {
            int halo = argb(0x30, colorArgb & 0xFFFFFF);
            graphics.drawString(font, text, x - 1, y, halo, false);
            graphics.drawString(font, text, x + 1, y, halo, false);
            graphics.drawString(font, text, x, y - 1, halo, false);
            graphics.drawString(font, text, x, y + 1, halo, false);
            graphics.drawString(font, text, x, y, colorArgb, false);
        });
    }

    /**
     * A small radar glyph: rings, cross hairs and a beam that turns (it stands still for a viewer with
     * reduced motion). Instrument dressing for a console that scans; it shows no data.
     *
     * @param graphics the surface
     * @param cx centre x
     * @param cy centre y
     * @param radius its radius
     * @param accentRgb its hue
     */
    public static void radar(GuiGraphics graphics, int cx, int cy, int radius, int accentRgb) {
        graphics.flush();
        Matrix4f pose = graphics.pose().last().pose();
        int accent = accentRgb & 0xFFFFFF;
        double angle = still() ? -Math.PI / 4.0 : (System.currentTimeMillis() % 2400L) / 2400.0 * 2.0 * Math.PI;
        try {
            HoloDraw.additive();
            BufferBuilder buffer = HoloDraw.begin();
            HoloDraw.circle(buffer, pose, cx, cy, radius, 0.5, argb(0xA0, accent));
            HoloDraw.circle(buffer, pose, cx, cy, radius * 0.55, 0.4, argb(0x60, accent));
            HoloDraw.line(buffer, pose, cx - radius, cy, cx + radius, cy, 0.3, argb(0x40, accent));
            HoloDraw.line(buffer, pose, cx, cy - radius, cx, cy + radius, 0.3, argb(0x40, accent));
            for (int i = 0; i < 8; i++) {
                double a = angle - i * 0.09;
                HoloDraw.line(buffer, pose, cx, cy, cx + Math.cos(a) * radius, cy + Math.sin(a) * radius, 0.6,
                        argb(0xC0 >> (i / 2), accent), argb(0x60 >> (i / 2), accent));
            }
            HoloDraw.end();
        } finally {
            HoloDraw.restore();
        }
    }

    /**
     * One pip of a row of power pips: a lit cell of light with a hot top edge, or a dim empty cell.
     *
     * @param graphics the surface
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param lit whether it is lit
     * @param litArgb its colour when lit
     */
    public static void pip(GuiGraphics graphics, int x, int y, int width, int height, boolean lit, int litArgb) {
        batch(graphics, () -> {
            int color = litArgb & 0xFFFFFF;
            if (lit) {
                graphics.fill(x - 1, y - 1, x + width + 1, y + height + 1, argb(0x30, color));
                graphics.fillGradient(x, y, x + width, y + height, argb(0xFF, hot(color, 0.3)), argb(0xC0, color));
                graphics.fill(x, y, x + width, y + 1, argb(0xFF, hot(color, 0.7)));
            } else {
                graphics.fill(x, y, x + width, y + height, argb(0x22, CYAN));
                outline(graphics, x, y, width, height, 0, argb(0x40, CYAN));
            }
        });
    }

    /**
     * A group band: a faint wash of light with a lit bar down its left edge and a tick at its right, which
     * groups the readings drawn over it without a frame that would crowd them.
     *
     * @param graphics the surface
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param accentRgb its hue
     */
    public static void band(GuiGraphics graphics, int x, int y, int width, int height, int accentRgb) {
        batch(graphics, () -> {
            int accent = accentRgb & 0xFFFFFF;
            int strips = 12;
            for (int i = 0; i < strips; i++) {
                int x0 = x + width * i / strips;
                int x1 = x + width * (i + 1) / strips;
                graphics.fill(x0, y, x1, y + height, argb(0x1A * (strips - i) / strips + 0x06, accent));
            }
            graphics.fill(x - 3, y, x - 1, y + height, argb(0xE0, hot(accent, 0.3)));
            graphics.fill(x + width - 4, y, x + width, y + 1, argb(0x90, accent));
            graphics.fill(x + width - 1, y, x + width, y + 3, argb(0x90, accent));
        });
    }

    /**
     * A section header strip for a titled block: a lit underline the width of the block that fades out to
     * the right, with a bright head under the title.
     *
     * @param graphics the surface
     * @param x left
     * @param y the underline's row
     * @param width width
     * @param accentRgb its hue
     */
    public static void rule(GuiGraphics graphics, int x, int y, int width, int accentRgb) {
        batch(graphics, () -> {
            int accent = accentRgb & 0xFFFFFF;
            int strips = 16;
            for (int i = 0; i < strips; i++) {
                int x0 = x + width * i / strips;
                int x1 = x + width * (i + 1) / strips;
                graphics.fill(x0, y, x1, y + 1, argb(0xA0 * (strips - i) / strips, accent));
            }
            graphics.fill(x, y, x + 14, y + 1, argb(0xFF, hot(accent, 0.5)));
        });
    }

    /**
     * A heading tape: a compass strip 120 degrees wide centred on the heading, a tick every 5 degrees, a
     * figure every 30, and the heading itself boxed over a marker in the middle.
     *
     * @param graphics the surface
     * @param font the font
     * @param x left
     * @param y top
     * @param width width
     * @param heading the heading, degrees, or NaN when there is none (the tape is drawn empty)
     * @param accentRgb its hue
     */
    public static void headingTape(GuiGraphics graphics, Font font, int x, int y, int width, double heading,
            int accentRgb) {
        batch(graphics, () -> {
            int accent = accentRgb & 0xFFFFFF;
            int height = 20;
            graphics.fillGradient(x, y, x + width, y + height, argb(0x40, 0x020A12), argb(0x20, accent));
            outline(graphics, x, y, width, height, 2, argb(0x80, accent));
            if (Double.isNaN(heading)) {
                return;
            }
            double span = 120.0;
            int centre = x + width / 2;
            int first = (int) Math.ceil((heading - span / 2) / 5.0) * 5;
            for (int deg = first; deg <= heading + span / 2; deg += 5) {
                int px = centre + (int) Math.round((deg - heading) / span * width);
                if (px <= x + 1 || px >= x + width - 1) {
                    continue;
                }
                int mark = Math.floorMod(deg, 360);
                int tall = mark % 30 == 0 ? 6 : mark % 10 == 0 ? 4 : 2;
                graphics.fill(px, y + height - 1 - tall, px + 1, y + height - 1, argb(0xC0, accent));
                if (mark % 30 == 0 && Math.abs(px - centre) > 14) {
                    String figure = Integer.toString(mark);
                    graphics.pose().pushPose();
                    graphics.pose().translate(px - font.width(figure) * 0.35f, y + 3.0f, 0.0f);
                    graphics.pose().scale(0.7f, 0.7f, 1.0f);
                    graphics.drawString(font, figure, 0, 0, argb(0xD0, hot(accent, 0.4)), false);
                    graphics.pose().popPose();
                }
            }
            String now = Integer.toString((int) Math.round(heading) % 360);
            int boxWidth = font.width(now) + 6;
            graphics.fill(centre - boxWidth / 2, y + 1, centre + boxWidth / 2 + 1, y + 11, argb(0xF0, 0x03111C));
            outline(graphics, centre - boxWidth / 2, y + 1, boxWidth + 1, 10, 1, argb(0xFF, hot(accent, 0.4)));
            graphics.drawString(font, now, centre - font.width(now) / 2 + 1, y + 2, argb(0xFF, 0xFFFFFF), false);
            graphics.fill(centre, y + 11, centre + 1, y + height - 1, argb(0xFF, hot(accent, 0.6)));
        });
    }

    /**
     * An attitude ball: the horizon tilted by the roll and lifted by the pitch, a pitch ladder at 10 and 20
     * degrees, and the ship's own fixed symbol in the middle.
     *
     * @param graphics the surface
     * @param cx centre x
     * @param cy centre y
     * @param radius its radius
     * @param pitch pitch, degrees, nose up positive, or NaN when there is none
     * @param roll roll, degrees, or NaN when there is none
     * @param accentRgb its hue
     */
    public static void attitude(GuiGraphics graphics, int cx, int cy, int radius, double pitch, double roll,
            int accentRgb) {
        graphics.flush();
        Matrix4f pose = graphics.pose().last().pose();
        int accent = accentRgb & 0xFFFFFF;
        try {
            HoloDraw.normal();
            BufferBuilder buffer = HoloDraw.begin();
            HoloDraw.glow(buffer, pose, cx, cy, radius, argb(0x70, 0x020A12), argb(0x40, 0x020A12));
            HoloDraw.end();
            HoloDraw.additive();
            buffer = HoloDraw.begin();
            HoloDraw.circle(buffer, pose, cx, cy, radius, 0.6, argb(0xA0, accent));
            if (!Double.isNaN(pitch) && !Double.isNaN(roll)) {
                double r = Math.toRadians(-roll);
                double cos = Math.cos(r);
                double sin = Math.sin(r);
                double scale = radius / 45.0;
                for (int rung = -20; rung <= 20; rung += 10) {
                    double offset = Math.max(-radius * 0.85, Math.min(radius * 0.85, (pitch - rung) * scale));
                    double half = rung == 0 ? Math.sqrt(Math.max(0.0, radius * radius - offset * offset)) * 0.95
                            : radius * 0.3;
                    // A rung is a level line in her frame: rotate it by the roll about the centre.
                    double ax = -half;
                    double bx = half;
                    double ay = offset;
                    double by = offset;
                    HoloDraw.line(buffer, pose, cx + ax * cos - ay * sin, cy + ax * sin + ay * cos,
                            cx + bx * cos - by * sin, cy + bx * sin + by * cos, rung == 0 ? 0.8 : 0.4,
                            argb(rung == 0 ? 0xFF : 0x80, rung == 0 ? hot(accent, 0.3) : accent));
                }
            }
            int symbol = argb(0xFF, 0xFFC860);
            HoloDraw.line(buffer, pose, cx - radius * 0.55, cy, cx - radius * 0.2, cy, 0.7, symbol);
            HoloDraw.line(buffer, pose, cx + radius * 0.2, cy, cx + radius * 0.55, cy, 0.7, symbol);
            HoloDraw.diamond(buffer, pose, cx, cy, 1.6, symbol);
            HoloDraw.end();
        } finally {
            HoloDraw.restore();
        }
    }
}
