package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.client.profile.OverlayUnits;
import dev.voidcraft.client.profile.SystemFamily;
import dev.voidcraft.client.profile.TickBoard;
import dev.voidcraft.model.profile.TickWork;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The colours, number formats and small marks that the overlay, its editor and the dashboard share.
 *
 * <p>Two hues name whose time it is, everywhere: green is Minecraft's, blue is Voidcraft's. They were chosen with a
 * colour-blindness check against the dark glass. Amber and red only ever mean that the tick is running out. Text is
 * never drawn in a hue that names something; the mark beside it carries that.
 */
final class TickInk {

    static final int MINECRAFT = 0x3FAE6A;
    static final int VOIDCRAFT = 0x2F9FE0;
    /** Time the server did not say whose it is (a viewer without access). */
    static final int UNNAMED = 0x8B9AA8;

    static final int TEXT = 0xFFF2F6FA;
    static final int SOFT = 0xFFBCC8D3;
    static final int DIM = 0xFF9DABB9;
    static final int WARNING = 0xFFF5BD55;
    static final int CRITICAL = 0xFFFF7566;
    static final int GLASS = 0x0A131D;

    /** One server tick at 20 ticks a second. */
    static final double TICK_MS = 50.0;

    private TickInk() {
    }

    static Font font() {
        return Minecraft.getInstance().font;
    }

    static Component tr(String key, Object... args) {
        return Component.translatable("voidcraft.tps." + key, args);
    }

    static Component literal(String text) {
        return Component.literal(text);
    }

    static Component name(TickWork work) {
        return tr("work." + work.name().toLowerCase(Locale.ROOT));
    }

    static Component name(SystemFamily family) {
        return tr("family." + family.name().toLowerCase(Locale.ROOT));
    }

    static Component name(TickBoard.Line line) {
        return line.work() == null ? name(line.family()) : name(line.work());
    }

    static Component ship(int id, String name) {
        return name.isBlank() ? tr("ship", id) : Component.literal(name);
    }

    static int argb(int alpha, int rgb) {
        return Math.max(0, Math.min(255, alpha)) << 24 | rgb & 0xFFFFFF;
    }

    /** A system's or a ship's time: always two decimals, so that the points of a column line up. */
    static String ms(double value) {
        return String.format(Locale.ROOT, value >= 99.995 ? "%.0f" : "%.2f", Math.max(0.0, value));
    }

    /** A time as large as a whole tick. */
    static String whole(double value) {
        return String.format(Locale.ROOT, value >= 99.95 ? "%.0f" : "%.1f", Math.max(0.0, value));
    }

    static String share(double milliseconds) {
        double percent = Math.max(0.0, milliseconds) * 100.0 / TICK_MS;
        return String.format(Locale.ROOT, percent >= 99.95 ? "%.0f%%" : "%.1f%%", percent);
    }

    static String rate(double ticksPerSecond) {
        return String.format(Locale.ROOT, "%.1f", ticksPerSecond);
    }

    static int rateInk(double ticksPerSecond) {
        return ticksPerSecond >= 19.0 ? TEXT : ticksPerSecond >= 15.0 ? WARNING : CRITICAL;
    }

    static int timeInk(double milliseconds) {
        return milliseconds <= 40.0 ? TEXT : milliseconds <= TICK_MS ? WARNING : CRITICAL;
    }

    static void text(GuiGraphics g, Component line, int x, int y, int width, int ink, boolean shadow) {
        g.drawString(font(), fit(line, width), x, y, ink, shadow);
    }

    static void text(GuiGraphics g, String line, int x, int y, int ink, boolean shadow) {
        g.drawString(font(), line, x, y, ink, shadow);
    }

    static void right(GuiGraphics g, String line, int right, int y, int ink, boolean shadow) {
        g.drawString(font(), line, right - font().width(line), y, ink, shadow);
    }

    /** Text at another size, its top left at {@code x, y}. */
    static void sized(GuiGraphics g, String line, double x, double y, float size, int ink, boolean shadow) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0.0);
        g.pose().scale(size, size, 1.0f);
        g.drawString(font(), line, 0, 0, ink, shadow);
        g.pose().popPose();
    }

    static Component fit(Component line, int width) {
        if (font().width(line) <= width) {
            return line;
        }
        String dots = "\u2026";
        return Component.literal(font().plainSubstrByWidth(line.getString(),
                Math.max(0, width - font().width(dots))).stripTrailing() + dots);
    }

    /** How wide a column of shares is, and where a column of times beside it ends. */
    private static final int SHARE = 36;

    /** How much room {@link #value} takes. */
    static int valueWidth(OverlayUnits units) {
        return switch (units) {
            case MS -> 30;
            case SHARE -> SHARE - 4;
            case BOTH -> 30 + SHARE;
        };
    }

    /** A row's time, its share of the tick, or both, ending at {@code right}. The heading carries the unit. */
    static void value(GuiGraphics g, double milliseconds, OverlayUnits units, int right, int y, int ink,
            boolean shadow) {
        if (units != OverlayUnits.MS) {
            right(g, share(milliseconds).replace("%", ""), right, y, units == OverlayUnits.BOTH ? SOFT : ink, shadow);
        }
        if (units != OverlayUnits.SHARE) {
            right(g, ms(milliseconds), units == OverlayUnits.BOTH ? right - SHARE : right, y, ink, shadow);
        }
    }

    /** A rectangle on a grid twice as fine as the screen's GUI pixels. */
    static void fine(GuiGraphics g, double left, double top, double right, double bottom, int argb) {
        g.pose().pushPose();
        g.pose().scale(0.5f, 0.5f, 1.0f);
        g.fill((int) Math.round(left * 2), (int) Math.round(top * 2), (int) Math.round(right * 2),
                (int) Math.round(bottom * 2), argb);
        g.pose().popPose();
    }

    /** The bar behind a row: how its time compares with the costliest row of the same list. */
    static void measure(GuiGraphics g, double x, double y, double width, double height, double fraction) {
        double reach = width * Math.max(0.0, Math.min(1.0, fraction));
        if (reach >= 0.5) {
            fine(g, x, y, x + reach, y + height, argb(0x58, VOIDCRAFT));
            fine(g, x, y, x + 1, y + height, argb(0xFF, VOIDCRAFT));
        }
    }

    /** Dark glass with its four corners taken off, and a hairline round it. */
    static void glass(GuiGraphics g, int x, int y, int width, int height, int alpha, int edgeAlpha) {
        int fill = argb(alpha, GLASS);
        if (alpha > 0) {
            g.fill(x + 1, y, x + width - 1, y + 1, fill);
            g.fill(x, y + 1, x + width, y + height - 1, fill);
            g.fill(x + 1, y + height - 1, x + width - 1, y + height, fill);
        }
        if (edgeAlpha > 0) {
            int edge = argb(edgeAlpha, 0xCFE4F5);
            fine(g, x + 1, y, x + width - 1, y + 0.5, edge);
            fine(g, x + 1, y + height - 0.5, x + width - 1, y + height, edge);
            fine(g, x, y + 1, x + 0.5, y + height - 1, edge);
            fine(g, x + width - 0.5, y + 1, x + width, y + height - 1, edge);
        }
    }

    /** Whose time the next name is: a small square of the hue. */
    static void swatch(GuiGraphics g, int x, int y, int rgb) {
        g.fill(x, y, x + 5, y + 5, argb(0xFF, rgb));
    }

    /** The mark of a system that is kept on the overlay. */
    static void pin(GuiGraphics g, double x, double y, int argb) {
        fine(g, x + 1, y, x + 4, y + 1, argb);
        fine(g, x + 1.5, y + 1, x + 3.5, y + 3, argb);
        fine(g, x + 0.5, y + 3, x + 4.5, y + 4, argb);
        fine(g, x + 2, y + 4, x + 3, y + 6.5, argb);
    }
}
