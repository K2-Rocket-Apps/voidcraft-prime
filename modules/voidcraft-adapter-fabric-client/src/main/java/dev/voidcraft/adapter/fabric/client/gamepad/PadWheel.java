package dev.voidcraft.adapter.fabric.client.gamepad;

import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** What all three wheels look like: eight keys round a hub, which open, light and follow the stick. */
final class PadWheel {

    /** One of the eight keys. An icon of null is an empty place. */
    record Key(PadIcon icon, Component name) {
    }

    static final int KEYS = 8;
    private static final double POINTS_AT = .45;
    private static final int[] DOTS = {0xFFFFCC5E, 0xFF2F6F82};

    private final double[] lit = new double[KEYS];
    private final String prompt;
    private double open;
    private double angle;
    private double push;
    private long last;

    /** A wheel that follows either stick. */
    PadWheel() {
        this("voidcraft.pad.wheel.point");
    }

    /** @param prompt what its middle says while nothing is chosen */
    PadWheel(String prompt) {
        this.prompt = prompt;
    }

    void reset() {
        open = 0;
        push = 0;
        last = 0;
        java.util.Arrays.fill(lit, 0);
    }

    /**
     * Follows the stick that is pushed further.
     *
     * @return the key it points at, or the one chosen before while it points nowhere
     */
    int point(double lx, double ly, double rx, double ry, int chosen) {
        boolean right = Math.hypot(rx, ry) > Math.hypot(lx, ly);
        return point(right ? rx : lx, right ? ry : ly, chosen);
    }

    int point(double x, double y, int chosen) {
        push = Math.min(1, Math.hypot(x, y));
        if (push < POINTS_AT) {
            return chosen;
        }
        angle = Math.atan2(x, -y);
        return Math.floorMod((int) Math.round(angle * 4 / Math.PI), KEYS);
    }

    /**
     * Draws it in the middle of the screen.
     *
     * @param keys its eight keys, the first at the top, then clockwise
     * @param chosen the key that is chosen, or -1
     * @param title what this page is
     * @param page which page this is, and {@code pages} how many there are
     * @param foot what the buttons do
     * @param hold how far a hold has come, 0 to 1
     */
    void draw(GuiGraphics g, Font font, List<Key> keys, int chosen, Component title, int page, int pages,
            Component foot, double hold) {
        int width = g.guiWidth();
        int height = g.guiHeight();
        g.pose().pushPose();
        g.pose().translate(0, 0, 300);
        g.fill(0, 0, width, height, (int) (0x70 * open) << 24 | 0x01080F);
        paint(g, font, keys, chosen, title, page, pages, hold, width / 2.0, height / 2.0,
                Math.min(Math.min(height, width) * .42, 168));
        PadArt.hints(g, font, foot, width, height);
        g.pose().popPose();
    }

    /** The wheel alone, where it is wanted. */
    void paint(GuiGraphics g, Font font, List<Key> keys, int chosen, Component title, int page, int pages,
            double hold, double x, double y, double radius) {
        long now = System.nanoTime();
        double dt = last == 0 ? 0 : Math.min(.1, (now - last) / 1e9);
        last = now;
        open += (1 - open) * (1 - Math.exp(-dt * 16));
        for (int i = 0; i < KEYS; i++) {
            lit[i] += ((i == chosen ? 1 : 0) - lit[i]) * (1 - Math.exp(-dt * 24));
        }
        PadArt.wheel(g, x, y, radius, open, lit, angle, push, hold);
        if (open > .35) {
            double grown = .72 + .28 * open;
            for (int i = 0; i < KEYS; i++) {
                Key key = keys.get(i);
                if (key.icon() == null) {
                    continue;
                }
                double a = i * Math.PI / 4;
                double r = radius * grown * (.675 + .02 * lit[i]);
                double cx = x + Math.sin(a) * r;
                double cy = y - Math.cos(a) * r;
                PadArt.icon(g, key.icon(), cx, cy - radius * .075, radius * (.20 + .03 * lit[i]),
                        i == chosen ? 0xFFFFFFFF : 0xFFB9ECFA);
                PadArt.words(g, font, key.name(), cx, cy + radius * .105, radius * .40, radius > 130 ? .75 : .6,
                        i == chosen ? 0xFFFFFFFF : PadArt.SOFT);
            }
            double hub = radius * .385 * grown;
            PadArt.words(g, font, title, x, y - hub * .58, hub * 1.3, .75, PadArt.ACCENT);
            Component name = chosen >= 0 && keys.get(chosen).icon() != null ? keys.get(chosen).name()
                    : Component.translatable(prompt);
            PadArt.words(g, font, name, x, y, hub * 1.75, radius > 130 ? 1 : .8, chosen >= 0 ? PadArt.GOLD
                    : PadArt.FAINT);
            for (int i = 0; pages > 1 && i < pages; i++) {
                int dx = (int) (x - pages * 3.5 + i * 7);
                int dy = (int) (y + hub * .58);
                g.fill(dx + 1, dy, dx + 5, dy + 3, DOTS[i == page ? 0 : 1]);
            }
        }
    }
}
