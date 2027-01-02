package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.client.profile.TickBoard;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * One tick as one bar: Minecraft's part, Voidcraft's part, and what is left of the 50 ms. A tick that runs over fills the
 * bar, and a mark shows where the 50 ms ended.
 */
final class BudgetBar {

    private static final int GAP = 14;

    private BudgetBar() {
    }

    /** What each part of the bar is, in one line: as much as fits, Minecraft and Voidcraft first. */
    static void legend(GuiGraphics g, TickBoard.Budget spent, int x, int y, int width) {
        double voidcraft = spent.voidcraftMs() + spent.otherMs();
        if (spent.minecraftMs() + voidcraft <= 0.0) {
            return;
        }
        boolean over = spent.totalMs() > TickInk.TICK_MS;
        Component[] names = {TickInk.tr("minecraft"), TickInk.tr("voidcraft"), TickInk.tr(over ? "over" : "free")};
        double[] times = {spent.minecraftMs(), voidcraft, over ? spent.totalMs() - TickInk.TICK_MS : spent.freeMs()};
        int[] hues = {TickInk.MINECRAFT, TickInk.VOIDCRAFT, -1};
        boolean shares = true;
        for (int pass = 0; pass < 2; pass++) {
            int whole = -GAP;
            for (int i = 0; i < names.length; i++) {
                whole += GAP + entry(null, names[i], times[i], hues[i], shares, 0, 0, 0);
            }
            if (whole > width) {
                shares = false;
            }
        }
        int at = x;
        for (int i = 0; i < names.length; i++) {
            int wide = entry(null, names[i], times[i], hues[i], shares, 0, 0, 0);
            if (at + wide > x + width) {
                break;
            }
            entry(g, names[i], times[i], hues[i], shares, at, y, over && i == 2 ? TickInk.CRITICAL : TickInk.TEXT);
            at += wide + GAP;
        }
    }

    /** One part of the legend. Without graphics it only measures. */
    private static int entry(GuiGraphics g, Component name, double milliseconds, int hue, boolean share, int x, int y,
            int ink) {
        var font = TickInk.font();
        int at = hue >= 0 ? 9 : 0;
        String time = TickInk.whole(milliseconds);
        String percent = share ? Math.round(milliseconds * 100.0 / TickInk.TICK_MS) + "%" : "";
        if (g != null) {
            if (hue >= 0) {
                TickInk.swatch(g, x, y + 1, hue);
            }
            TickInk.text(g, name, x + at, y, font.width(name), TickInk.SOFT, false);
        }
        at += font.width(name) + 5;
        if (g != null) {
            TickInk.text(g, time, x + at, y, ink, false);
        }
        at += font.width(time) + 2;
        if (g != null) {
            TickInk.text(g, "ms", x + at, y, TickInk.DIM, false);
        }
        at += font.width("ms");
        if (share) {
            at += 5;
            if (g != null) {
                TickInk.text(g, percent, x + at, y, TickInk.DIM, false);
            }
            at += font.width(percent);
        }
        return at;
    }

    static void draw(GuiGraphics g, TickBoard.Budget spent, int x, int y, int width, int height) {
        double voidcraft = spent.voidcraftMs() + spent.otherMs();
        double named = spent.minecraftMs() + voidcraft;
        double whole = Math.max(TickInk.TICK_MS, Math.max(spent.totalMs(), named));
        TickInk.fine(g, x, y, x + width, y + height, TickInk.argb(0x1E, 0xFFFFFF));
        double first = x + width * spent.minecraftMs() / whole;
        double second = first + width * voidcraft / whole;
        if (named <= 0.0) {
            TickInk.fine(g, x, y, x + width * spent.totalMs() / whole, y + height,
                    TickInk.argb(0xFF, TickInk.UNNAMED));
        } else {
            TickInk.fine(g, x, y, Math.max(x + 0.5, first - 0.5), y + height, TickInk.argb(0xFF, TickInk.MINECRAFT));
            if (second - first >= 0.5) {
                TickInk.fine(g, first + 0.5, y, second, y + height, TickInk.argb(0xFF, TickInk.VOIDCRAFT));
            }
        }
        if (spent.totalMs() > TickInk.TICK_MS) {
            double end = x + width * TickInk.TICK_MS / whole;
            TickInk.fine(g, end, y - 2, end + 1, y + height + 2, TickInk.CRITICAL);
        }
    }
}
