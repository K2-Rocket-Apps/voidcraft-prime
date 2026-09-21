package dev.voidcraft.client.bridge;

/**
 * The one bar-fill maths every bridge console gauge shares, so a filled width and a banded colour
 * are computed once rather than once per screen. {@code EngineeringConsoleScreen} drew its own
 * heat bar this way inline before this module existed; {@code HelmConsoleScreen} had no bar at
 * all, drawing only text, which is exactly the inconsistency Issue #148 removes.
 */
public final class ConsoleBar {

    private ConsoleBar() {
    }

    /**
     * How many of {@code width} pixels a fill should occupy.
     *
     * @param width the bar's full width in pixels, non-negative
     * @param fillPermille how full the bar is, in thousandths; clamped to {@code [0, 1000]} so a
     *     reading that overshoots its own ceiling still draws a full bar rather than overflowing it
     * @return the filled width in pixels, in {@code [0, width]}
     */
    public static int filledWidth(int width, int fillPermille) {
        if (width < 0) {
            throw new IllegalArgumentException("width must be non-negative, got " + width);
        }
        int clamped = Math.max(0, Math.min(1000, fillPermille));
        return width * clamped / 1000;
    }

    /**
     * Which {@link ConsoleState} a fill level bands into, so a gauge's colour and its colour-safe
     * cue always agree on where the line is.
     *
     * @param fillPermille how full the bar is, in thousandths
     * @param warningPermille the fill level at and above which the bar reads as {@link
     *     ConsoleState#WARNING}
     * @param criticalPermille the fill level at and above which the bar reads as {@link
     *     ConsoleState#CRITICAL}; must be at least {@code warningPermille}
     * @return {@link ConsoleState#NORMAL}, {@link ConsoleState#WARNING}, or {@link
     *     ConsoleState#CRITICAL}
     */
    public static ConsoleState stateFor(int fillPermille, int warningPermille, int criticalPermille) {
        if (criticalPermille < warningPermille) {
            throw new IllegalArgumentException(
                    "criticalPermille must be at least warningPermille, got "
                            + criticalPermille + " < " + warningPermille);
        }
        if (fillPermille >= criticalPermille) {
            return ConsoleState.CRITICAL;
        }
        if (fillPermille >= warningPermille) {
            return ConsoleState.WARNING;
        }
        return ConsoleState.NORMAL;
    }
}
