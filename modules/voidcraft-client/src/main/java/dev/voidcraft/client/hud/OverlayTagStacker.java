package dev.voidcraft.client.hud;

import java.util.Objects;

/**
 * Stacks the overlay's range tags so none collides with another tag, with any mark, or with the
 * view's own text column, and keeps each inside the view.
 *
 * <p>The approach is Issue #162's overlap audit turned into placement: every tag is a rectangle, and
 * tags are placed in the frame's own priority order, so the designated target's tag moves least and a
 * less important tag is the one pushed aside. Every mark's own footprint ({@link OverlayMark#footprint})
 * and one reserved rectangle are obstacles too, so a tag never sits across a bracket or a chevron. A tag
 * that overlaps anything already there moves down below it; if that runs it off the bottom of the view,
 * it moves up above it instead. The mark's other side is tried the same way, and the tag goes wherever
 * lands it nearer to its mark, its own side winning a tie. Only the tag moves: its mark stays where the
 * contact is believed to be.
 *
 * <p>Widths come from the caller, because only the renderer's font can measure translated text. The
 * stacker itself is pure arithmetic over those widths and allocates nothing.
 */
public final class OverlayTagStacker {

    private OverlayTagStacker() {
    }

    /**
     * Places every tag in a frame, with no reserved rectangle.
     *
     * @param frame the frame whose marks' tag positions are adjusted in place
     * @param widths each mark's tag width in pixels, by index; zero for a mark drawn with no tag
     * @param lineHeight every tag's height, in pixels
     * @param width the view's width in pixels
     * @param height the view's height in pixels
     */
    public static void stack(OverlayFrame frame, int[] widths, int lineHeight, int width, int height) {
        stack(frame, widths, lineHeight, width, height, 0, 0, 0, 0);
    }

    /**
     * Places every tag in a frame. Afterwards every tag's {@link OverlayMark#tagX} is its left edge,
     * whichever way it was anchored.
     *
     * @param frame the frame whose marks' tag positions are adjusted in place
     * @param widths each mark's tag width in pixels, by index; zero for a mark drawn with no tag
     * @param lineHeight every tag's height, in pixels
     * @param width the view's width in pixels
     * @param height the view's height in pixels
     * @param reservedLeft the left edge of a rectangle no tag may cover, such as the text column
     * @param reservedTop its top edge
     * @param reservedRight its right edge, exclusive; equal to its left edge for none
     * @param reservedBottom its bottom edge, exclusive
     */
    public static void stack(OverlayFrame frame, int[] widths, int lineHeight, int width, int height,
            int reservedLeft, int reservedTop, int reservedRight, int reservedBottom) {
        stack(frame, widths, null, lineHeight, width, height, reservedLeft, reservedTop, reservedRight,
                reservedBottom, 0, 0, 0, 0);
    }

    /**
     * Places every tag in a frame, where a tag may be taller than one line — the designated target's card
     * (ADR-0078 D5) — and two rectangles are kept clear: the caller's text or strip, and its range ladder.
     *
     * @param frame the frame whose marks' tag positions are adjusted in place
     * @param widths each mark's tag width in pixels, by index; zero for a mark drawn with no tag
     * @param heights each mark's tag height in pixels, by index, or null for one line each
     * @param lineHeight one line's height, in pixels
     * @param width the view's width in pixels
     * @param height the view's height in pixels
     * @param reservedLeft the first reserved rectangle's left edge
     * @param reservedTop its top edge
     * @param reservedRight its right edge, exclusive; equal to its left edge for none
     * @param reservedBottom its bottom edge, exclusive
     * @param secondLeft the second reserved rectangle's left edge
     * @param secondTop its top edge
     * @param secondRight its right edge, exclusive; equal to its left edge for none
     * @param secondBottom its bottom edge, exclusive
     */
    public static void stack(OverlayFrame frame, int[] widths, int[] heights, int lineHeight, int width,
            int height, int reservedLeft, int reservedTop, int reservedRight, int reservedBottom, int secondLeft,
            int secondTop, int secondRight, int secondBottom) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(widths, "widths");
        if (widths.length < frame.size()) {
            throw new IllegalArgumentException("one width per mark, got " + widths.length + " for " + frame.size());
        }
        if (heights != null && heights.length < frame.size()) {
            throw new IllegalArgumentException("one height per mark, got " + heights.length + " for " + frame.size());
        }
        // The layout's inputs live on the pooled frame, so stacking a frame allocates nothing.
        frame.stackWidths = widths;
        frame.stackHeights = heights;
        frame.stackLineHeight = lineHeight;
        frame.stackHeight = height;
        frame.reservedLeft = reservedLeft;
        frame.reservedTop = reservedTop;
        frame.reservedRight = reservedRight;
        frame.reservedBottom = reservedBottom;
        frame.secondReservedLeft = secondLeft;
        frame.secondReservedTop = secondTop;
        frame.secondReservedRight = secondRight;
        frame.secondReservedBottom = secondBottom;
        for (int index = 0; index < frame.size(); index++) {
            if (widths[index] <= 0) {
                continue;
            }
            OverlayMark mark = frame.mark(index);
            double left = mark.tagRightAligned ? mark.tagX - widths[index] : mark.tagX;
            double x = clamp(left, 0.0, width - widths[index]);
            double wanted = clamp(mark.tagY, 0.0, height - heightOf(frame, index));
            double placed = place(frame, index, x, wanted);
            // The other side of the mark, used when its own side is full, or when the other side is
            // nearer to where the tag belongs.
            double other = mark.tagRightAligned || left < mark.x
                    ? mark.x + mark.footprint() + SIDE_GAP
                    : mark.x - mark.footprint() - SIDE_GAP - widths[index];
            double otherX = clamp(other, 0.0, width - widths[index]);
            double otherPlaced = place(frame, index, otherX, wanted);
            boolean ownFits = fits(frame, index, placed);
            boolean otherFits = fits(frame, index, otherPlaced);
            if (otherFits && (!ownFits || Math.abs(otherPlaced - wanted) < Math.abs(placed - wanted))) {
                x = otherX;
                placed = otherPlaced;
            } else if (!ownFits) {
                // Nowhere free on either side: keep the tag in view, overlapping as little as the crowd
                // allows, rather than dropping it off the glass.
                placed = wanted;
            }
            mark.tagX = x;
            mark.tagY = placed;
        }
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

    /** The gap between a mark and a tag moved to its other side, in pixels. */
    private static final double SIDE_GAP = 3.0;

    /** The nearest free place in one column: below the wanted place, else above it; outside the view if none. */
    private static double place(OverlayFrame frame, int index, double x, double wanted) {
        double placed = settle(frame, index, x, wanted, true);
        return fits(frame, index, placed) ? placed : settle(frame, index, x, wanted, false);
    }

    /** One tag's height: its own when the caller gave heights, one line otherwise. */
    private static int heightOf(OverlayFrame frame, int index) {
        return frame.stackHeights == null ? frame.stackLineHeight : frame.stackHeights[index];
    }

    /*
     * Everything a tag must not cover is numbered for the tag being placed at index: the tags already
     * placed (0 to index - 1), then every mark's footprint, then the reserved rectangle. Looking an
     * obstacle up allocates nothing.
     */

    private static boolean fits(OverlayFrame frame, int index, double top) {
        return top >= 0.0 && top + heightOf(frame, index) <= frame.stackHeight;
    }

    /**
     * Moves one tag past every obstacle it overlaps, in one direction, until it overlaps none. Each
     * move goes strictly past the obstacle it hit, so no obstacle is hit twice and the loop ends.
     *
     * @return the free top edge, or one outside the view when the tag ran off it
     */
    private static double settle(OverlayFrame frame, int index, double x, double y, boolean downwards) {
        double placed = y;
        int obstacles = index + frame.size() + 2;
        for (int pass = 0; pass <= obstacles; pass++) {
            int hit = firstOverlap(frame, index, x, placed, obstacles);
            if (hit < 0) {
                return placed;
            }
            placed = downwards ? bottom(frame, hit, index) : top(frame, hit, index) - heightOf(frame, index);
            if (!fits(frame, index, placed)) {
                return placed;
            }
        }
        return -1.0;
    }

    private static int firstOverlap(OverlayFrame frame, int index, double x, double y, int obstacles) {
        for (int obstacle = 0; obstacle < obstacles; obstacle++) {
            if (obstacle < index && frame.stackWidths[obstacle] <= 0) {
                continue;
            }
            double left = left(frame, obstacle, index);
            double top = top(frame, obstacle, index);
            if (overlaps(x, y, frame.stackWidths[index], heightOf(frame, index), left, top,
                    right(frame, obstacle, index) - left, bottom(frame, obstacle, index) - top)) {
                return obstacle;
            }
        }
        return -1;
    }

    private static double left(OverlayFrame frame, int obstacle, int index) {
        if (obstacle < index) {
            return frame.mark(obstacle).tagX;
        }
        int mark = obstacle - index;
        if (mark < frame.size()) {
            return frame.mark(mark).x - frame.mark(mark).footprint();
        }
        return mark == frame.size() ? frame.reservedLeft : frame.secondReservedLeft;
    }

    private static double right(OverlayFrame frame, int obstacle, int index) {
        if (obstacle < index) {
            return frame.mark(obstacle).tagX + frame.stackWidths[obstacle];
        }
        int mark = obstacle - index;
        if (mark < frame.size()) {
            return frame.mark(mark).x + frame.mark(mark).footprint();
        }
        return mark == frame.size() ? frame.reservedRight : frame.secondReservedRight;
    }

    private static double top(OverlayFrame frame, int obstacle, int index) {
        if (obstacle < index) {
            return frame.mark(obstacle).tagY;
        }
        int mark = obstacle - index;
        if (mark < frame.size()) {
            return frame.mark(mark).y - frame.mark(mark).footprint();
        }
        return mark == frame.size() ? frame.reservedTop : frame.secondReservedTop;
    }

    private static double bottom(OverlayFrame frame, int obstacle, int index) {
        if (obstacle < index) {
            return frame.mark(obstacle).tagY + heightOf(frame, obstacle);
        }
        int mark = obstacle - index;
        if (mark < frame.size()) {
            return frame.mark(mark).y + frame.mark(mark).footprint();
        }
        return mark == frame.size() ? frame.reservedBottom : frame.secondReservedBottom;
    }
}
