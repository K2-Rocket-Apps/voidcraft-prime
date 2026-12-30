package dev.voidcraft.client.warp;

import dev.voidcraft.client.bridge.EngineeringConsoleLayout.Rect;
import java.util.ArrayList;
import java.util.List;

/**
 * Where everything on the warp drive's panel goes, in panel-relative pixels. Pure arithmetic, so that it fits the
 * smallest screen (427 by 240) and that nothing lies on anything else are tests, not screenshots.
 *
 * @param height the panel's height
 * @param back the key back to the console
 * @param scanner the key to the warp scanner's screen, beside it
 * @param chase the key to the chase's page, beside that
 * @param survey the key to what her instruments read ahead, beside that
 * @param drives one tile for each drive, in {@code Warp.Kind} order
 * @param factors the nine factor keys, the lowest first
 * @param gauges the three gauges: field, coil heat, the lane run
 * @param checks where the checks are listed
 * @param emergency the emergency override's box
 * @param hold the hold-to-authorise key inside it
 * @param orders the order keys along the foot
 */
public record WarpPanelLayout(int height, Rect back, Rect scanner, Rect chase, Rect survey, List<Rect> drives,
        List<Rect> factors, List<Rect> gauges, Rect checks, Rect emergency, Rect hold, List<Rect> orders) {

    /** The panel's width. */
    public static final int WIDTH = 400;
    /** The least and the most height the panel takes: what is over the least goes to the checks. */
    public static final int LEAST_HEIGHT = 236;
    public static final int MOST_HEIGHT = 272;
    /** How many factors there are. */
    public static final int FACTORS = 9;
    /** Room left of the factor keys for their name. */
    public static final int FACTOR_LABEL = 92;
    /** From the panel's edge to what is on it. */
    public static final int EDGE = 9;
    private static final int GAP = 4;
    private static final int DRIVES_Y = 27;
    private static final int DRIVE_HIGH = 34;
    private static final int FACTOR_HIGH = 17;
    private static final int EMERGENCY_HIGH = 43;
    private static final int ORDER_HIGH = 17;
    private static final int HOLD_WIDE = 128;
    private static final int GAUGES_WIDE = 196;
    private static final int SCANNER_WIDE = 84;
    private static final int CHASE_WIDE = 70;
    private static final int SURVEY_WIDE = 76;

    public WarpPanelLayout {
        drives = List.copyOf(drives);
        factors = List.copyOf(factors);
        gauges = List.copyOf(gauges);
        orders = List.copyOf(orders);
    }

    /**
     * @param screenHeight the height of the screen, in GUI pixels
     * @param driveCount how many drives there are
     * @param orderCount how many orders this console may give
     * @return the layout
     */
    public static WarpPanelLayout of(int screenHeight, int driveCount, int orderCount) {
        int height = Math.max(LEAST_HEIGHT, Math.min(MOST_HEIGHT, screenHeight - 8));
        int inner = WIDTH - 2 * EDGE;
        List<Rect> drives = row(EDGE, DRIVES_Y, inner, DRIVE_HIGH, driveCount);
        int factorY = DRIVES_Y + DRIVE_HIGH + GAP;
        List<Rect> factors = row(EDGE + FACTOR_LABEL, factorY, inner - FACTOR_LABEL, FACTOR_HIGH, FACTORS);
        int orderY = height - EDGE - ORDER_HIGH;
        List<Rect> orders = row(EDGE, orderY, inner, ORDER_HIGH, orderCount);
        int emergencyY = orderY - GAP - EMERGENCY_HIGH;
        Rect emergency = new Rect(EDGE, emergencyY, inner, EMERGENCY_HIGH);
        Rect hold = new Rect(EDGE + inner - 6 - HOLD_WIDE, emergencyY + EMERGENCY_HIGH - 24, HOLD_WIDE, 18);
        int middle = factorY + FACTOR_HIGH + GAP + 24;
        int room = emergencyY - GAP - middle;
        List<Rect> gauges = row(EDGE, middle, GAUGES_WIDE, room, 3);
        Rect checks = new Rect(EDGE + GAUGES_WIDE + GAP, middle, inner - GAUGES_WIDE - GAP, room);
        Rect back = new Rect(WIDTH - EDGE - 44, 6, 44, 15);
        Rect scanner = new Rect(back.x() - GAP - SCANNER_WIDE, 6, SCANNER_WIDE, 15);
        Rect chase = new Rect(scanner.x() - GAP - CHASE_WIDE, 6, CHASE_WIDE, 15);
        Rect survey = new Rect(chase.x() - GAP - SURVEY_WIDE, 6, SURVEY_WIDE, 15);
        return new WarpPanelLayout(height, back, scanner, chase, survey, drives, factors, gauges, checks, emergency,
                hold, orders);
    }

    /** @return the top of the two lines that say what she is doing, between the factors and the gauges */
    public int wordsY() {
        return factors.get(0).bottom() + GAP;
    }

    private static List<Rect> row(int x, int y, int width, int height, int count) {
        List<Rect> row = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            // Each edge rounded from the whole, so the row ends exactly where it should.
            int from = x + (width + GAP) * i / count;
            int to = x + (width + GAP) * (i + 1) / count - GAP;
            row.add(new Rect(from, y, to - from, height));
        }
        return row;
    }
}
