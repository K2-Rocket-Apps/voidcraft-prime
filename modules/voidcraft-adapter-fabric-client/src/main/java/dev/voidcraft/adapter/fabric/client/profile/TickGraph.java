package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.client.profile.TickBoard;
import dev.voidcraft.contract.profile.TickOverview;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Recent ticks, one bar each and the newest at the right: Minecraft's part below, then Valkyrien
 * Skies', then Voidcraft's. When there
 * are more ticks than room, each bar is the worst tick of its group, so that a spike is never averaged away.
 */
final class TickGraph {

    private static final int[] TOPS = {25, 50, 100};

    private TickGraph() {
    }

    /** How many bars a span holds: one a tick, or one a second when the server only tells each second's mean. */
    static int slots(TickBoard board, int seconds) {
        return board.limited() ? seconds : seconds * 20;
    }

    /**
     * What the top of the graph stands for, in milliseconds: the first step that holds all but the slowest twentieth of
     * the ticks. A lone spike is cut off at the top, under its red cap, and does not flatten the rest.
     */
    static int top(List<TickOverview.Tick> ticks) {
        for (int top : TOPS) {
            int above = 0;
            for (TickOverview.Tick tick : ticks) {
                if (tick.wallUs() > top * 1000) {
                    above++;
                }
            }
            if (above * 20 <= ticks.size()) {
                return top;
            }
        }
        return TOPS[TOPS.length - 1];
    }

    /**
     * @param slots how many ticks the whole width holds
     * @param pointer the pointer's place in GUI pixels, or NaN when it is not over the graph
     * @return the tick under the pointer, or {@code null}
     */
    static TickOverview.Tick draw(GuiGraphics g, List<TickOverview.Tick> ticks, int slots, int x, int y, int width,
            int height, double pointer) {
        int top = top(ticks);
        TickInk.fine(g, x, y + height, x + width, y + height + 0.5, TickInk.argb(0x50, 0xCFE4F5));
        // Half a GUI pixel is the finest bar that stays sharp.
        int across = width * 2;
        int tall = height * 2;
        int group = Math.max(1, (slots + across - 1) / across);
        int bars = (slots + group - 1) / group;
        double step = (double) across / bars;
        int gap = step >= 3.0 ? 1 : 0;
        TickOverview.Tick under = null;
        g.pose().pushPose();
        g.pose().translate(x, y, 0.0);
        g.pose().scale(0.5f, 0.5f, 1.0f);
        for (int bar = 0; bar < bars; bar++) {
            int newest = ticks.size() - 1 - bar * group;
            if (newest < 0) {
                break;
            }
            TickOverview.Tick worst = ticks.get(newest);
            for (int i = Math.max(0, newest - group + 1); i < newest; i++) {
                if (ticks.get(i).wallUs() > worst.wallUs()) {
                    worst = ticks.get(i);
                }
            }
            int right = across - (int) Math.round(bar * step);
            int left = across - (int) Math.round((bar + 1) * step) + gap;
            boolean hovered = pointer >= x + (left - gap) / 2.0 && pointer < x + right / 2.0;
            if (hovered) {
                under = worst;
                g.fill(left - gap, 0, right, tall, 0x30FFFFFF);
            }
            bar(g, worst, left, right, tall, top * 1000);
        }
        g.pose().popPose();
        if (top >= TickInk.TICK_MS) {
            limit(g, x, y + height - height * TickInk.TICK_MS / top, width);
        }
        return under;
    }

    private static void bar(GuiGraphics g, TickOverview.Tick tick, int left, int right, int tall, int topUs) {
        int whole = reach(tick.wallUs(), tall, topUs);
        boolean named = tick.minecraftUs() + tick.skiesUs() + tick.voidcraftUs() > 0;
        int minecraft = named ? Math.min(whole, reach(tick.minecraftUs(), tall, topUs)) : 0;
        int skies = named ? Math.min(whole, reach(tick.minecraftUs() + tick.skiesUs(), tall, topUs)) : 0;
        if (minecraft > 0) {
            g.fill(left, tall - minecraft, right, tall, TickInk.argb(0xE0, TickInk.MINECRAFT));
        }
        if (skies > minecraft) {
            g.fill(left, tall - skies, right, tall - minecraft, TickInk.argb(0xE0, TickInk.SKIES));
        }
        if (whole > skies) {
            g.fill(left, tall - whole, right, tall - skies,
                    TickInk.argb(0xE0, named ? TickInk.VOIDCRAFT : TickInk.UNNAMED));
        }
        if (tick.wallUs() > TickInk.TICK_MS * 1000) {
            // A tick that ran over carries a red cap as well as its height.
            g.fill(left, tall - whole, right, Math.min(tall, tall - whole + 2), TickInk.CRITICAL);
        }
    }

    private static int reach(int micros, int tall, int topUs) {
        return Math.min(tall, (int) Math.round((double) micros * tall / topUs));
    }

    /** The whole tick, 50 ms, dashed across the bars. */
    private static void limit(GuiGraphics g, int x, double y, int width) {
        for (int dash = 0; dash < width; dash += 5) {
            TickInk.fine(g, x + dash, y, Math.min(x + width, x + dash + 3), y + 0.5, TickInk.argb(0xB0, 0xFFFFFF));
        }
    }
}
