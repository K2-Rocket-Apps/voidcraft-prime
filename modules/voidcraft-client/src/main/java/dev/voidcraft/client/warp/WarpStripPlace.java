package dev.voidcraft.client.warp;

/**
 * Where the warp strip goes at the top of the screen: the contact picture has the left corner and the ship's alerts the
 * right one (ADR-0094), and on a small window the two of them leave little between them. All in GUI pixels.
 */
public final class WarpStripPlace {

    /** Kept free between the strip and what stands beside it. */
    public static final int GAP = 6;

    /** What {@link #left} answers when the top of the screen has no room: the strip goes under the alerts. */
    public static final int NO_ROOM = -1;

    private WarpStripPlace() {
    }

    /** What is drawn at the top of the screen, its frame included. */
    public record Box(int left, int top, int right, int bottom) {

        /** Nothing is drawn. */
        public static final Box NOTHING = new Box(0, 0, 0, 0);
    }

    /**
     * Where another panel at the top of the screen stands clear of the strip.
     *
     * @param strip the strip as it was last drawn, {@link Box#NOTHING} when it was not
     * @param panel the panel where it wants to be
     * @return the panel's top edge
     */
    public static int clearOf(Box strip, Box panel) {
        boolean apart = strip.right() <= panel.left() || strip.left() >= panel.right()
                || strip.bottom() <= panel.top() || strip.top() >= panel.bottom();
        return apart ? panel.top() : strip.bottom() + GAP;
    }

    /** The two corner readouts are rooted at the top. The strip may be under them. */
    public static int orbitTop(Box entry, Box picture, Box alerts, Box strip) {
        int top = Math.max(clearOf(picture, entry), clearOf(alerts, entry));
        return clearOf(strip, new Box(entry.left(), top, entry.right(), top + entry.bottom() - entry.top()));
    }

    /**
     * The strip's left edge.
     *
     * @param screen the screen's width
     * @param width the strip's width, its frame included
     * @param pictureRight where the contact picture ends, 0 when it is not drawn
     * @param alertsLeft where the alerts begin, the screen's width when none are drawn
     * @return the left edge, or {@link #NO_ROOM}
     */
    public static int left(int screen, int width, int pictureRight, int alertsLeft) {
        int least = pictureRight > 0 ? pictureRight + GAP : 0;
        int most = (alertsLeft < screen ? alertsLeft - GAP : screen) - width;
        return most < least ? NO_ROOM : Math.max(least, Math.min(most, (screen - width) / 2));
    }
}
