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
