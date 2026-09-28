package dev.voidcraft.client.hangar;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Where everything on a hangar console's panel goes (ADR-0076), from the widths of what it has to
 * show, measured by the caller in the client's own font.
 *
 * <p>The panel is one column: the title, the bay's live state, the server's status lines, and one
 * full-width button per action under them. It is as wide as its widest line or button label needs,
 * within {@link #MIN_WIDTH}..{@link #MAX_WIDTH}, so a label is never cut and the panel fits the
 * smallest GUI a client can be scaled to (427 by 240).
 *
 * @param width the panel's width
 * @param height the panel's height
 * @param titleY the title's baseline row, from the panel's top
 * @param stateY the live state line's row
 * @param lineYs each status line's row
 * @param buttons each action button, in order, relative to the panel's top-left corner
 */
public record HangarPanelLayout(int width, int height, int titleY, int stateY, List<Integer> lineYs,
        List<Rect> buttons) {

    /** The narrowest panel. */
    public static final int MIN_WIDTH = 220;
    /** The widest panel: inside the smallest scaled GUI with a margin. */
    public static final int MAX_WIDTH = 420;
    /** The tallest panel: the smallest scaled GUI's height. */
    public static final int MAX_HEIGHT = 240;
    /** Space between the panel's edge and anything on it. */
    public static final int PADDING = 8;
    /** A text row's height. */
    public static final int LINE_HEIGHT = 11;
    /** A button's height. */
    public static final int BUTTON_HEIGHT = 18;
    /** Space between two buttons. */
    public static final int BUTTON_GAP = 4;
    /** Space either side of a button's label. */
    public static final int LABEL_PADDING = 6;
    /** The most actions a panel lays out. */
    public static final int MAX_BUTTONS = 4;
    /** The most status lines a panel lays out. */
    public static final int MAX_LINES = 6;

    public HangarPanelLayout {
        lineYs = List.copyOf(lineYs);
        buttons = List.copyOf(buttons);
    }

    /**
     * Lays a panel out.
     *
     * @param titleWidth the title's width in pixels
     * @param lineWidths each status line's width in pixels, at most {@value #MAX_LINES}
     * @param labelWidths each action button's label width in pixels, at most {@value #MAX_BUTTONS}
     * @return the layout
     */
    public static HangarPanelLayout of(int titleWidth, List<Integer> lineWidths, List<Integer> labelWidths) {
        Objects.requireNonNull(lineWidths, "lineWidths");
        Objects.requireNonNull(labelWidths, "labelWidths");
        if (lineWidths.size() > MAX_LINES || labelWidths.size() > MAX_BUTTONS) {
            throw new IllegalArgumentException("a hangar panel shows at most " + MAX_LINES + " lines and "
                    + MAX_BUTTONS + " buttons");
        }
        int content = titleWidth;
        for (int line : lineWidths) {
            content = Math.max(content, line);
        }
        for (int label : labelWidths) {
            content = Math.max(content, label + 2 * LABEL_PADDING);
        }
        int width = Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, content + 2 * PADDING));
        int y = PADDING;
        int titleY = y;
        y += LINE_HEIGHT + 2;
        int stateY = y;
        y += LINE_HEIGHT + 4;
        List<Integer> lineYs = new ArrayList<>();
        for (int i = 0; i < lineWidths.size(); i++) {
            lineYs.add(y);
            y += LINE_HEIGHT;
        }
        y += 6;
        List<Rect> buttons = new ArrayList<>();
        for (int i = 0; i < labelWidths.size(); i++) {
            buttons.add(new Rect(PADDING, y, width - 2 * PADDING, BUTTON_HEIGHT));
            y += BUTTON_HEIGHT + BUTTON_GAP;
        }
        int height = y - (labelWidths.isEmpty() ? 0 : BUTTON_GAP) + PADDING;
        return new HangarPanelLayout(width, height, titleY, stateY, lineYs, buttons);
    }

    /** @return the room a text row has, from the left padding to the right padding */
    public int textWidth() {
        return width - 2 * PADDING;
    }

    /**
     * A rectangle on the panel.
     *
     * @param x its left edge
     * @param y its top edge
     * @param width its width
     * @param height its height
     */
    public record Rect(int x, int y, int width, int height) {

        /** @return one past its right edge */
        public int right() {
            return x + width;
        }

        /** @return one past its bottom edge */
        public int bottom() {
            return y + height;
        }

        /**
         * @param other another rectangle
         * @return whether the two share any pixel
         */
        public boolean overlaps(Rect other) {
            return x < other.right() && other.x < right() && y < other.bottom() && other.y < bottom();
        }
    }
}
