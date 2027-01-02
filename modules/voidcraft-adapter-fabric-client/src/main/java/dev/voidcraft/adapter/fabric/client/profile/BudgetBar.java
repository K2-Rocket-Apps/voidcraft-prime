package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.client.profile.TickBoard;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * One tick as one bar: Minecraft's part, Voidcraft's part, and what is left of the 50 ms. A tick that runs over fills the
 * bar, and a mark shows where the 50 ms ended.
 */
final class BudgetBar {

    private BudgetBar() {
    }

    /** The bar alone, for the overlay. */
    static void thin(GuiGraphics g, TickBoard.Budget spent, int x, int y, int width, int height) {
        bar(g, spent, x, y, width, height);
    }

    /** The bar with each part's name and time printed inside it wherever they fit, for the dashboard. */
    static void tall(GuiGraphics g, TickBoard.Budget spent, int x, int y, int width, int height) {
        double[] ends = bar(g, spent, x, y, width, height);
        double voidcraft = spent.voidcraftMs() + spent.otherMs();
        if (spent.minecraftMs() + voidcraft <= 0.0) {
            return;
        }
        inside(g, TickInk.tr("minecraft"), spent.minecraftMs(), x, ends[0], y, height, 0xFF06130B);
        inside(g, TickInk.tr("voidcraft"), voidcraft, ends[0] + 1, ends[1], y, height, 0xFF04121D);
        if (spent.totalMs() <= TickInk.TICK_MS) {
            inside(g, TickInk.tr("free"), spent.freeMs(), ends[1] + 1, x + width, y, height, TickInk.SOFT);
        }
    }

    private static void inside(GuiGraphics g, Component name, double milliseconds, double left, double right, int y,
            int height, int ink) {
        String time = TickInk.ms(milliseconds) + " ms";
        int room = (int) (right - left) - 10;
        int nameWidth = TickInk.font().width(name);
        int timeWidth = TickInk.font().width(time);
        int top = y + (height - 8) / 2;
        if (room >= nameWidth + 6 + timeWidth) {
            TickInk.text(g, name, (int) left + 5, top, nameWidth, ink, false);
            TickInk.text(g, time, (int) left + 5 + nameWidth + 6, top, ink, false);
        } else if (room >= timeWidth) {
            TickInk.text(g, time, (int) left + 5, top, ink, false);
        }
    }

    /** @return where Minecraft's part and Voidcraft's part end */
    private static double[] bar(GuiGraphics g, TickBoard.Budget spent, int x, int y, int width, int height) {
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
        return new double[] {first, second};
    }
}
