package dev.voidcraft.adapter.fabric.client.match;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.match.MatchResultsLayout;
import dev.voidcraft.client.match.MatchResultsLayout.Rect;
import net.minecraft.client.gui.GuiGraphics;

/** Static results-only glass and light geometry. Nothing drawn here represents sensor or simulation state. */
final class MatchHudChrome {
    static final int CYAN = 0xFF43E4FF;
    static final int VIOLET = 0xFFD06DFF;

    private MatchHudChrome() { }

    static void frame(GuiGraphics graphics, MatchResultsLayout layout, int screenWidth, int screenHeight) {
        graphics.fill(0, 0, screenWidth, screenHeight, 0xFA02040A);
        Rect frame = new Rect(layout.left(), layout.top(), layout.width(), layout.height());
        panel(graphics, frame, CYAN, 14);
        int left = frame.x() + 8;
        int right = frame.right() - 8;
        graphics.fill(left, frame.y() + 32, right, frame.y() + 33, 0x30529BAB);
        graphics.fillGradient(left, layout.footerTop() - 1, right, frame.bottom() - 4, 0x50211546, 0x60040813);
        graphics.fill(left, layout.footerTop() - 1, right, layout.footerTop(), 0x7041B9DA);
        for (int index = 0; index < 3; index++) {
            graphics.fill(right - 16 + index * 5, frame.y() + 8, right - 14 + index * 5, frame.y() + 10,
                    index == 2 ? VIOLET : CYAN);
        }
        // These edge marks are ornament, not fabricated percentages or radar contacts.
        for (int index = 0; index < 5; index++) {
            graphics.fill(frame.x() + 1, frame.y() + 48 + index * 6,
                    frame.x() + 3, frame.y() + 51 + index * 6, 0x6043E4FF);
            graphics.fill(frame.right() - 3, frame.bottom() - 49 - index * 6,
                    frame.right() - 1, frame.bottom() - 46 - index * 6, 0x60D06DFF);
        }
    }

    static void panel(GuiGraphics graphics, Rect rect, int accent) {
        panel(graphics, rect, accent, Math.min(9, rect.height() / 4));
    }

    private static void panel(GuiGraphics graphics, Rect rect, int accent, int cut) {
        for (int row = 0; row < cut; row++) {
            int inset = cut - row;
            graphics.fill(rect.x() + inset, rect.y() + row, rect.right() - inset, rect.y() + row + 1, 0xFF091222);
            graphics.fill(rect.x() + inset, rect.bottom() - row - 1, rect.right() - inset,
                    rect.bottom() - row, 0xFF040812);
        }
        graphics.fillGradient(rect.x(), rect.y() + cut, rect.right(), rect.bottom() - cut,
                0xFF091222, 0xFF040812);
        for (int glow = 3; glow >= 1; glow--) {
            HoloChrome.outline(graphics, rect.x() - glow, rect.y() - glow,
                    rect.width() + 2 * glow, rect.height() + 2 * glow, cut + glow,
                    HoloChrome.argb(glow == 1 ? 0x36 : 0x12, accent));
        }
        HoloChrome.outline(graphics, rect.x(), rect.y(), rect.width(), rect.height(), cut,
                HoloChrome.argb(0xA0, accent));
        graphics.fill(rect.x() + cut + 3, rect.y(), rect.x() + Math.max(cut + 8, rect.width() / 3),
                rect.y() + 1, HoloChrome.argb(0xE0, HoloChrome.hot(accent, 0.4)));
    }

    static void hero(GuiGraphics graphics, Rect rect, boolean wide, int accent) {
        panel(graphics, rect, accent);
        int cx = rect.x() + rect.width() / 2;
        if (wide) {
            int cy = rect.y() + rect.height() / 2 - 6;
            int radius = Math.min(rect.width() / 2 - 18, rect.height() / 2 - 29);
            HoloChrome.ring(graphics, cx, cy, radius + 5, 1, 1000, CYAN);
            HoloChrome.ring(graphics, cx, cy, radius, 2, 1000, accent);
            HoloChrome.outline(graphics, cx - radius + 12, cy - radius + 12, 2 * radius - 24,
                    2 * radius - 24, Math.max(8, radius / 2), HoloChrome.argb(0x32, VIOLET));
            wing(graphics, cx - radius - 5, cy, -1, CYAN);
            wing(graphics, cx + radius + 5, cy, 1, VIOLET);
        } else {
            int badgeWidth = Math.min(rect.width() - 26, 180);
            HoloChrome.outline(graphics, cx - badgeWidth / 2, rect.y() + 3, badgeWidth, rect.height() - 6,
                    11, HoloChrome.argb(0x90, VIOLET));
        }
    }

    private static void wing(GuiGraphics graphics, int x, int y, int direction, int accent) {
        for (int row = 0; row < 3; row++) {
            for (int step = 0; step < 10; step++) {
                int px = x + direction * step;
                int py = y - 10 + step + row * 4;
                graphics.fill(px, py, px + 1, py + 1, HoloChrome.argb(0x90, accent));
            }
        }
    }
}
