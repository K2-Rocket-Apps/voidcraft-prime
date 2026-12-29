package dev.voidcraft.client.warp;

import dev.voidcraft.client.bridge.EngineeringConsoleLayout.Rect;
import java.util.ArrayList;
import java.util.List;

/**
 * Where everything on the warp scanner's screen goes, in panel-relative pixels, and where a field stands on its scope.
 * Pure arithmetic, so that it fits the smallest screen (427 by 240), that a field is drawn the way it lies and that the
 * scope's grid bends without folding are tests, not screenshots.
 *
 * @param back the key back to the warp panel
 * @param scope the round scope's square
 * @param rows the list's rows, the first at the top
 * @param card what is read of the chosen field or wake
 * @param intercept the INTERCEPT key
 * @param answer the three lines that say what came of the last INTERCEPT
 */
public record WarpScanLayout(Rect back, Rect scope, List<Rect> rows, Rect card, Rect intercept, Rect answer) {

    /** The panel's size: the same on every screen, for the least of them has just room for it. */
    public static final int WIDTH = 400;
    public static final int HEIGHT = 236;
    /** How many fields and wakes the list shows at once; it scrolls past that. */
    public static final int ROWS = 5;
    /** From the panel's edge to what is on it. */
    public static final int EDGE = 9;
    private static final int GAP = 4;
    private static final int TOP = 28;
    private static final int ROW_HIGH = 13;
    private static final int KEY_HIGH = 18;
    private static final int ANSWER_HIGH = 30;
    /** How near a field its pull on the grid is felt, in scope radii, and the most of the way in it draws a line. */
    private static final double PULL_REACH = 0.34;
    private static final double PULL_MOST = 0.78;

    public WarpScanLayout {
        rows = List.copyOf(rows);
    }

    /** @return the layout */
    public static WarpScanLayout of() {
        int bottom = HEIGHT - EDGE;
        int side = bottom - TOP;
        int x = EDGE + side + GAP + 2;
        int wide = WIDTH - EDGE - x;
        List<Rect> rows = new ArrayList<>(ROWS);
        for (int i = 0; i < ROWS; i++) {
            rows.add(new Rect(x, TOP + i * (ROW_HIGH + 1), wide, ROW_HIGH));
        }
        Rect answer = new Rect(x, bottom - ANSWER_HIGH, wide, ANSWER_HIGH);
        Rect intercept = new Rect(x, answer.y() - 2 - KEY_HIGH, wide, KEY_HIGH);
        int cardY = rows.get(ROWS - 1).bottom() + GAP;
        return new WarpScanLayout(new Rect(WIDTH - EDGE - 44, 6, 44, 15), new Rect(EDGE, TOP, side, side), rows,
                new Rect(x, cardY, wide, intercept.y() - GAP - cardY), intercept, answer);
    }

    /**
     * How far out on the scope a range is drawn. Near fields are given more room than far ones, so two ships close by
     * are told apart on a scanner that reads 60 km.
     *
     * @param range how far, metres
     * @param reach how far the scanner reads, metres
     * @return 0 at the middle to 1 at the rim
     */
    public static double out(double range, double reach) {
        return reach <= 0 ? 0 : Math.sqrt(Math.max(0, Math.min(1, range / reach)));
    }

    /**
     * Where a field stands on the scope: north up, east right.
     *
     * @param bearingDegrees 0 north, 90 east
     * @param range how far, metres
     * @param reach how far the scanner reads, metres
     * @return right and down of the middle, in scope radii
     */
    public static double[] place(double bearingDegrees, double range, double reach) {
        double turn = Math.toRadians(bearingDegrees);
        double out = out(range, reach);
        return new double[] {Math.sin(turn) * out, -Math.cos(turn) * out};
    }

    /**
     * The scope's grid, drawn in toward every forming field as the field draws space in. One field after another, each
     * moving a point only along the line to itself and never past a point nearer to it, so the grid never folds.
     *
     * @param at the point, in scope radii; moved in place
     * @param wells the fields: right, down and pull (0 to 1) of each
     * @return how hard the point was drawn in, 0 to 1
     */
    public static double bend(double[] at, List<double[]> wells) {
        double most = 0;
        for (double[] well : wells) {
            double dx = well[0] - at[0];
            double dy = well[1] - at[1];
            double near = Math.exp(-(dx * dx + dy * dy) / (PULL_REACH * PULL_REACH));
            double pull = PULL_MOST * Math.max(0, Math.min(1, well[2])) * near;
            at[0] += dx * pull;
            at[1] += dy * pull;
            most = Math.max(most, pull / PULL_MOST);
        }
        return most;
    }

    /**
     * @param first the first row shown
     * @param size how many fields and wakes there are
     * @return the nearest place the list may stand at
     */
    public static int scrolled(int first, int size) {
        return Math.max(0, Math.min(first, size - ROWS));
    }
}
