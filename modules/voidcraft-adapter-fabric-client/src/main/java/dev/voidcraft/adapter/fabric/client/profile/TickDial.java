package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.profile.TickBoard;
import dev.voidcraft.contract.profile.TickSummary;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * One server tick as one turn of a dial: 50 ms all the way round, from twelve o'clock. Minecraft's arc comes first,
 * then Valkyrien Skies', then Voidcraft's, and the dark rest of the ring is time nobody needed. The needle stands where
 * the tick ends. Once a tick takes longer than 50 ms the whole turn is that tick, and a red mark shows where the 50 ms
 * were up.
 */
final class TickDial {

    /** One part of the tick. A part without a hue is the time left over, or the time that is too much. */
    record Part(Component name, Component about, double ms, int hue, int ink) { }

    private TickDial() {
    }

    /** The tick's parts in the order the dial stacks them; empty while only the whole is known. */
    static List<Part> parts(TickBoard.Budget spent) {
        double voidcraft = spent.voidcraftMs() + spent.otherMs();
        if (spent.minecraftMs() + spent.skiesMs() + voidcraft <= 0.0) {
            return List.of();
        }
        boolean over = spent.totalMs() > TickInk.TICK_MS;
        return List.of(
                new Part(TickInk.tr("minecraft"), TickInk.tr("dash.minecraft_tip"), spent.minecraftMs(),
                        TickInk.MINECRAFT, TickInk.TEXT),
                new Part(TickInk.tr("skies"), TickInk.tr("dash.skies_tip"), spent.skiesMs(), TickInk.SKIES,
                        TickInk.TEXT),
                new Part(TickInk.tr("voidcraft"), TickInk.tr("dash.voidcraft_tip"), voidcraft, TickInk.VOIDCRAFT,
                        TickInk.TEXT),
                over ? new Part(TickInk.tr("over"), TickInk.tr("dash.over_tip"), spent.totalMs() - TickInk.TICK_MS, -1,
                        TickInk.CRITICAL)
                        : new Part(TickInk.tr("free"), TickInk.tr("dash.free_tip"), spent.freeMs(), -1, TickInk.SOFT));
    }

    /**
     * @param outer the ring's outside, in pixels; its marks reach four further
     * @param inner the ring's inside
     * @param bare whether there is no glass behind it, so that it has to bring its own
     */
    static void draw(GuiGraphics g, TickBoard.Budget spent, double x, double y, double outer, double inner,
            boolean bare) {
        double whole = Math.max(TickInk.TICK_MS, spent.totalMs());
        double pixel = 1.0 / (2.0 * Math.PI * outer);
        if (bare) {
            TickShapes.arc(g, x, y, 0.0, outer + 5.0, 0.0, 1.0, 0xA0081420);
        }
        TickShapes.arc(g, x, y, inner, outer, 0.0, 1.0, TickInk.argb(0x16, 0xFFFFFF));
        if (outer >= 30.0) {
            TickShapes.arc(g, x, y, inner - 2.5, inner - 2.0, 0.0, 1.0, TickInk.argb(0x38, TickInk.LIGHT));
        }
        for (int i = 0; i < 50; i++) {
            boolean ten = i % 10 == 0;
            TickShapes.spoke(g, x, y, outer + 1.5, outer + (ten ? 4.0 : 2.5), i / 50.0, 0.5,
                    TickInk.argb(ten ? 0xD0 : 0x58, TickInk.LIGHT));
        }
        List<Part> parts = parts(spent);
        double at = 0.0;
        if (parts.isEmpty()) {
            at = spent.totalMs() / whole;
            TickShapes.arc(g, x, y, inner, outer, 0.0, at, TickInk.argb(0xFF, TickInk.UNNAMED));
        }
        for (Part part : parts) {
            if (part.hue() < 0) {
                break;
            }
            double end = at + part.ms() / whole;
            if (end - at > pixel * 0.5) {
                double from = at + pixel * 0.3;
                double to = Math.max(from + pixel * 0.4, end - pixel * 0.3);
                // Its own light outside the ring, then the arc, then a hot rim.
                TickShapes.arc(g, x, y, inner - 1.0, outer + 1.2, from, to, TickInk.argb(0x38, part.hue()));
                TickShapes.arc(g, x, y, inner, outer, from, to, TickInk.argb(0xFF, part.hue()));
                TickShapes.arc(g, x, y, outer - 1.0, outer, from, to,
                        TickInk.argb(0xC0, HoloChrome.hot(part.hue(), 0.6)));
            }
            at = end;
        }
        TickShapes.spoke(g, x, y, inner - 2.0, outer + 2.0, at, 1.2, 0xFFFFFFFF);
        if (spent.totalMs() > TickInk.TICK_MS) {
            TickShapes.spoke(g, x, y, inner - 3.0, outer + 4.0, TickInk.TICK_MS / whole, 1.2, TickInk.CRITICAL);
        }
    }

    /** The tick as far as it is known: a viewer without access is told only how long it was. */
    static TickBoard.Budget spent(TickBoard board, TickSummary summary) {
        return board.budget().orElseGet(() -> {
            double total = summary.latest() / 1000.0;
            return new TickBoard.Budget(0.0, 0.0, 0.0, 0.0, total, Math.max(0.0, TickInk.TICK_MS - total));
        });
    }

    /** The server's speed in the middle of the dial. Whole while it is healthy, to a tenth once it is not. */
    static void speed(GuiGraphics g, double ticksPerSecond, double x, double y, float size, int unitInk,
            boolean shadow) {
        boolean healthy = ticksPerSecond >= 19.5;
        String text = healthy ? Long.toString(Math.round(ticksPerSecond)) : TickInk.rate(ticksPerSecond);
        float large = healthy ? size : Math.round(size * 1.3f) / 2.0f;
        double middle = y - size / 2.0 - 1.0;
        TickInk.sized(g, text, x - (TickInk.font().width(text) - 1) * large / 2.0, middle - 3.5 * large, large,
                TickInk.rateInk(ticksPerSecond), shadow);
        String unit = TickInk.tr("tps").getString();
        TickInk.sized(g, unit, x - (TickInk.font().width(unit) - 1) / 2.0, y + 4.25 * size - 2.0, 1.0f, unitInk,
                shadow);
    }
}
