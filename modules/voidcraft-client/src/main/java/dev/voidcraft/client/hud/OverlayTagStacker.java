package dev.voidcraft.client.hud;

import java.util.Objects;

/**
 * Stacks the overlay's range tags so no two collide, and keeps each inside the view.
 *
 * <p>The approach is Issue #162's overlap audit turned into placement: every tag is a rectangle, and
 * tags are placed in the frame's own priority order, so the designated target's tag never moves and
 * a less important tag is the one pushed aside. A tag that overlaps one already placed moves down
 * below it; if that runs it off the bottom of the view, it moves up above instead. Only the tag moves:
 * its mark stays where the contact is believed to be.
 *
 * <p>Widths come from the caller, because only the renderer's font can measure translated text. The
 * stacker itself is pure arithmetic over those widths and allocates nothing.
 */
public final class OverlayTagStacker {

    private OverlayTagStacker() {
    }

    /**
     * Places every tag in a frame.
     *
     * @param frame the frame whose marks' tag positions are adjusted in place
     * @param widths each mark's tag width in pixels, by index; zero for a mark drawn with no tag
     * @param lineHeight every tag's height, in pixels
     * @param width the view's width in pixels
     * @param height the view's height in pixels
     */
    public static void stack(OverlayFrame frame, int[] widths, int lineHeight, int width, int height) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(widths, "widths");
        if (widths.length < frame.size()) {
            throw new IllegalArgumentException("one width per mark, got " + widths.length + " for " + frame.size());
        }
        for (int index = 0; index < frame.size(); index++) {
            if (widths[index] <= 0) {
                continue;
            }
            OverlayMark mark = frame.mark(index);
            double x = clamp(mark.tagX, 0.0, width - widths[index]);
            double wanted = clamp(mark.tagY, 0.0, height - lineHeight);
            double placed = settle(frame, widths, index, x, wanted, lineHeight, height, true);
            if (placed + lineHeight > height) {
                placed = settle(frame, widths, index, x, wanted, lineHeight, height, false);
                if (placed < 0.0) {
                    // Nowhere free in either direction: keep the tag in view, overlapping as little as
                    // the crowd allows, rather than dropping it off the glass.
                    placed = clamp(wanted, 0.0, height - lineHeight);
                }
            }
            mark.tagX = x;
            mark.tagY = placed;
        }
    }

    /**
     * Moves one tag past every earlier tag it overlaps, in one direction, until it overlaps none. Each
     * pass moves strictly past the tag it hit, so at most {@code index} passes can succeed.
     */
    private static double settle(OverlayFrame frame, int[] widths, int index, double x, double y, int lineHeight,
            int height, boolean downwards) {
        double placed = y;
        for (int pass = 0; pass <= index; pass++) {
            int hit = firstOverlap(frame, widths, index, x, placed, lineHeight);
            if (hit < 0) {
                return placed;
            }
            double other = frame.mark(hit).tagY;
            placed = downwards ? other + lineHeight : other - lineHeight;
            if (placed < 0.0 || placed + lineHeight > height) {
                return placed;
            }
        }
        return firstOverlap(frame, widths, index, x, placed, lineHeight) < 0 ? placed : (downwards ? height : -1.0);
    }

    private static int firstOverlap(OverlayFrame frame, int[] widths, int index, double x, double y, int lineHeight) {
        for (int earlier = 0; earlier < index; earlier++) {
            if (widths[earlier] <= 0) {
                continue;
            }
            OverlayMark other = frame.mark(earlier);
            if (overlaps(x, y, widths[index], lineHeight, other.tagX, other.tagY, widths[earlier], lineHeight)) {
                return earlier;
            }
        }
        return -1;
    }

    /**
     * Whether two rectangles share any area. Touching edges do not count.
     *
     * @return true when they overlap
     */
    static boolean overlaps(double ax, double ay, double aw, double ah, double bx, double by, double bw, double bh) {
        return ax < bx + bw && bx < ax + aw && ay < by + bh && by < ay + ah;
    }

    private static double clamp(double value, double low, double high) {
        return Math.max(low, Math.min(Math.max(low, high), value));
    }
}
