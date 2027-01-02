package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.client.profile.OverlayUnits;
import dev.voidcraft.client.profile.SystemFamily;
import dev.voidcraft.client.profile.TickBoard;
import dev.voidcraft.model.profile.TickWork;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The colours, number formats and small marks that the overlay, its editor and the dashboard share.
 *
 * <p>Three hues name whose time it is, everywhere: green is Minecraft's, pink is Valkyrien Skies', blue is Voidcraft's.
 * They were chosen with a colour-blindness check against the dark glass. Amber and red only ever mean that the tick is
 * running out. Text is never drawn in a hue that names something; the mark beside it carries that.
 */
final class TickInk {

    static final int MINECRAFT = 0x3FAE6A;
    static final int SKIES = 0xCF6AB0;
    static final int VOIDCRAFT = 0x2F9FE0;
    /** Time the server did not say whose it is (a viewer without access). */
    static final int UNNAMED = 0x8B9AA8;

    static final int TEXT = 0xFFF2F6FA;
    static final int SOFT = 0xFFBCC8D3;
    static final int DIM = 0xFF9DABB9;
    static final int WARNING = 0xFFF5BD55;
    static final int CRITICAL = 0xFFFF7566;
    /** The light the glass is edged and the pictures are drawn with. */
    static final int LIGHT = 0x7FD4FF;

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

    /** A family's name where there is little room for it. */
    static Component brief(SystemFamily family) {
        return tr("brief." + family.name().toLowerCase(Locale.ROOT));
    }

    static Component name(TickBoard.Line line) {
        return line.work() == null ? name(line.family()) : name(line.work());
    }

    /**
     * How many ships with work {@code lines} leaves out. A ship that has left fades out of the list for a few seconds
     * and is no longer among those counted, so she takes nobody's place.
     */
    static int unlisted(TickBoard board, List<TickBoard.ShipLine> lines) {
        Set<Integer> here = new HashSet<>();
        board.overview().ifPresent(overview -> overview.ships().forEach(ship -> here.add(ship.id())));
        int listed = 0;
        for (TickBoard.ShipLine line : lines) {
            if (here.contains(line.id())) {
                listed++;
            }
        }
        return Math.max(0, board.shipCount() - listed);
    }

    /** The ships a list leaves out. */
    static Component moreShips(int count) {
        return count == 1 ? tr("one_more_ship") : tr("more_ships", count);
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

    /** The part of the 20 ticks a second that a time takes up. */
    static String part(double milliseconds) {
        double part = TickBoard.tpsPart(Math.max(0.0, milliseconds));
        return String.format(Locale.ROOT, part >= 9.995 ? "%.1f" : "%.2f", part);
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
    private static final int SHARE = 30;

    /** How much room {@link #value} takes. */
    static int valueWidth(OverlayUnits units) {
        return switch (units) {
            case MS -> 30;
            case SHARE -> SHARE;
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

    /** Whose time the next name is: a small upright of the hue. */
    static void swatch(GuiGraphics g, int x, int y, int rgb) {
        g.fill(x, y, x + 2, y + 7, argb(0xFF, rgb));
    }

    /** The mark of a system that is kept on the overlay. */
    static void pin(GuiGraphics g, double x, double y, int argb) {
        fine(g, x + 1, y, x + 4, y + 1, argb);
        fine(g, x + 1.5, y + 1, x + 3.5, y + 3, argb);
        fine(g, x + 0.5, y + 3, x + 4.5, y + 4, argb);
        fine(g, x + 2, y + 4, x + 3, y + 6.5, argb);
    }
}
