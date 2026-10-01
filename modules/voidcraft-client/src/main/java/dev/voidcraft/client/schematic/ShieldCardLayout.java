package dev.voidcraft.client.schematic;

/**
 * How the Shields card fits its plan and a row for every face into the card's height.
 *
 * <p>The card used to draw the plan at its full size and then one 13-pixel bar per face until it
 * ran out of room, so on an ordinary GUI a hull with six faces showed four of them and the plan's
 * dorsal and ventral rings had no row at all. The rows are what a Captain reads, so they are
 * guaranteed first: the plan shrinks to make room for them, then the rows go compact, and only a
 * card too short even for compact rows draws no plan.
 *
 * @param rosetteRadius the plan's radius in pixels; zero when there is no room to draw it
 * @param rowHeight the height of one face's row
 */
public record ShieldCardLayout(int rosetteRadius, int rowHeight) {

    /** A face row with its label above a bar, as every other card draws a bar. */
    public static final int FULL_ROW = 13;

    /** A face row whose bar sits right under its label. */
    public static final int COMPACT_ROW = 10;

    /** The largest plan drawn. */
    public static final int MAX_RADIUS = 28;

    /** The smallest plan worth drawing. */
    public static final int MIN_RADIUS = 10;

    /** The section heading above the rows, and the gap after them. */
    public static final int HEADING = 12 + 4;

    /** The plan's own height beyond its diameter: the gap above it and the labels under it. */
    public static final int PLAN_MARGIN = 4 + 8 + 10;

    /**
     * Plans the card.
     *
     * @param available the pixels between the top of the plan and the bottom of the card
     * @param width the card's inner width
     * @param faces how many face rows there are
     * @return the layout
     */
    public static ShieldCardLayout plan(int available, int width, int faces) {
        int widest = Math.max(0, Math.min(MAX_RADIUS, width / 2 - 8));
        for (int row : new int[] {FULL_ROW, COMPACT_ROW}) {
            int rows = HEADING + faces * row;
            int room = (available - rows - PLAN_MARGIN) / 2;
            int radius = Math.min(widest, room);
            if (radius >= MIN_RADIUS) {
                return new ShieldCardLayout(radius, row);
            }
        }
        return new ShieldCardLayout(0, available >= HEADING + faces * FULL_ROW ? FULL_ROW : COMPACT_ROW);
    }

    /**
     * The height the rows take.
     *
     * @param faces how many face rows there are
     * @return pixels
     */
    public int rowsHeight(int faces) {
        return HEADING + faces * rowHeight;
    }

    /** @return the height the plan takes, zero when it is not drawn */
    public int planHeight() {
        return rosetteRadius == 0 ? 0 : 2 * rosetteRadius + PLAN_MARGIN;
    }

    /** The least gap between the dorsal and ventral labels when they share a row. */
    public static final int LABEL_GAP = 6;

    /**
     * Where the plan's dorsal and ventral labels go.
     *
     * @param dorsalX the dorsal label's left edge
     * @param ventralX the ventral label's left edge
     * @param ventralRow 0 when the ventral label shares the dorsal's row, 1 when it goes under it
     */
    public record Labels(int dorsalX, int ventralX, int ventralRow) {
    }

    /**
     * Places the plan's dorsal and ventral labels: dorsal at the card's left edge, ventral at its right,
     * the ventral one a row lower only if the card is too narrow for both side by side.
     *
     * @param left the card's inner left edge
     * @param width its inner width
     * @param dorsalWidth the dorsal label's width, 0 when there is none
     * @param ventralWidth the ventral label's width, 0 when there is none
     * @return where they go
     */
    public static Labels labels(int left, int width, int dorsalWidth, int ventralWidth) {
        int ventralX = left + Math.max(0, width - ventralWidth);
        boolean share = dorsalWidth == 0 || ventralWidth == 0 || dorsalWidth + LABEL_GAP + ventralWidth <= width;
        return new Labels(left, ventralX, share ? 0 : 1);
    }
}
