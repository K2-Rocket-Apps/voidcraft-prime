package dev.voidcraft.client.bridge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Where everything on the Engineering console goes, decided from the measured width of each label
 * rather than from hard-coded pixel positions.
 *
 * <p>The console used to be one 216-pixel column 350 pixels tall: reactor readouts, two rows of
 * fixed-width reactor buttons, then six rows of shield allocation underneath. At GUI scale 3 on a
 * 1080p screen (360 pixels tall) that barely fit, at scale 4 the bottom rows fell off the screen, and
 * the fixed 60- and 30-pixel buttons cut "Flush Coolant" and "Target −" to "Flush Coola" and "get −".
 * This lays the panel out in two columns — reactor on the left, shield allocation on the right — at
 * {@value #WIDTH} by at most {@value #MAX_HEIGHT} pixels, which fits the smallest GUI a 1.20.1 client
 * can be scaled to (427×240, a 1280×720 window at scale 3), and sizes every button to its own label.
 * Reactor buttons flow onto as many rows as their labels need instead of being squeezed onto two.
 *
 * <p>Everything the console draws has its place here: a key or a line put on the panel by hand is one no test sees
 * landing on another. The POWER and WARP keys share the reactor column's title row, clear of the reactor picker over
 * the other column, and the notes on what is outside the hull and on her dampers get as many lines at the foot as the
 * screen has room for.
 *
 * <p>Pure arithmetic in panel-relative pixels and no Minecraft type, so the "fits, and nothing is
 * clipped" promise is a unit test rather than a screenshot.
 *
 * @param width the panel's width
 * @param height the panel's height
 * @param reactorButtons the reactor command buttons, in the order given, left column
 * @param allocationHeadingY the top of the "Shield Allocation" heading, right column
 * @param allocationRows one row per shield region, in region order
 * @param sidePillsY the top of the ship-wide pills under the allocation rows, right column
 * @param transportersKey the TRANSPORTERS key at the right of the last pill (plan section 13.5)
 * @param selector the reactor picker's keys, on the right column's top row
 * @param powerKey the key to the power page, on the title row
 * @param warpKey the key to the warp panel, right of it
 * @param notesY the top of the first note, at the panel's foot
 * @param noteLines how many notes there is room for, at most as many as were asked for
 */
public record EngineeringConsoleLayout(
        int width,
        int height,
        List<Rect> reactorButtons,
        int allocationHeadingY,
        List<AllocationRow> allocationRows,
        int sidePillsY,
        Rect transportersKey,
        ConsoleSelectorLayout selector,
        Rect powerKey,
        Rect warpKey,
        int notesY,
        int noteLines) {

    /** The gap between the last allocation row and the first ship-wide pill. */
    public static final int SIDE_PILLS_GAP = 6;
    /** From one ship-wide pill to the next. */
    public static final int SIDE_PILL_PITCH = 12;
    /** A pill's height. */
    public static final int PILL_HEIGHT = 11;
    /** The ship-wide pills: the network, emergency power, the ship's condition and her transporters. */
    public static final int SIDE_PILLS = 4;

    /** The panel's width: two columns and their padding. */
    public static final int WIDTH = 390;

    /** The tallest the panel may be, so it fits a 240-pixel GUI with room for its title bar. */
    public static final int MAX_HEIGHT = 232;

    /** Left edge and width of the reactor column. */
    public static final int LEFT_X = ConsoleSpacing.PANEL_PADDING;

    /** Width of the reactor column. */
    public static final int LEFT_WIDTH = 196;

    /** Left edge of the shield-allocation column. */
    public static final int RIGHT_X = LEFT_X + LEFT_WIDTH + 12;

    /** Width of the shield-allocation column. */
    public static final int RIGHT_WIDTH = WIDTH - RIGHT_X - ConsoleSpacing.PANEL_PADDING;

    /** Where the reactor buttons start, below the readouts. */
    public static final int BUTTONS_Y = 136;

    /** The height of a reactor button. */
    public static final int BUTTON_HEIGHT = 17;

    /** The height of an allocation button. */
    public static final int ALLOCATION_BUTTON_HEIGHT = 14;

    /** One allocation row's pitch. */
    public static final int ALLOCATION_ROW_HEIGHT = 16;

    /** The top edge and the height of the POWER and WARP keys. */
    public static final int TITLE_KEY_Y = 5;
    public static final int TITLE_KEY_HEIGHT = 14;

    /** From one note to the next, and the gap above the first. */
    public static final int NOTE_PITCH = 10;
    public static final int NOTES_GAP = 4;

    /** Space a label needs on each side inside its button so it is never cut. */
    public static final int LABEL_PADDING = 6;

    /** The narrowest a button is drawn, whatever its label. */
    public static final int MIN_BUTTON_WIDTH = 32;

    public EngineeringConsoleLayout {
        reactorButtons = List.copyOf(reactorButtons);
        allocationRows = List.copyOf(allocationRows);
    }

    /**
     * Lays the console out.
     *
     * @param reactorLabelWidths the rendered width of each reactor button's label, in pixels
     * @param lowLabelWidth the rendered width of the allocation "Low" label
     * @param highLabelWidth the rendered width of the allocation "High" label
     * @param regions how many shield regions have an allocation row
     * @param transportersLabelWidth the rendered width of the TRANSPORTERS key's longer label
     * @param powerLabelWidth the rendered width of the POWER key's label
     * @param warpLabelWidth the rendered width of the WARP key's label
     * @param notes how many notes there are to show at the foot
     * @param screenHeight the height of the screen the panel must fit, in GUI pixels
     * @return the layout
     */
    public static EngineeringConsoleLayout of(
            List<Integer> reactorLabelWidths, int lowLabelWidth, int highLabelWidth, int regions,
            int transportersLabelWidth, int powerLabelWidth, int warpLabelWidth, int notes, int screenHeight) {
        Objects.requireNonNull(reactorLabelWidths, "reactorLabelWidths");
        if (regions < 0) {
            throw new IllegalArgumentException("regions must not be negative, got " + regions);
        }
        List<Rect> buttons = new ArrayList<>(reactorLabelWidths.size());
        int x = LEFT_X;
        int y = BUTTONS_Y;
        for (int labelWidth : reactorLabelWidths) {
            int width = Math.min(LEFT_WIDTH, buttonWidth(labelWidth));
            if (x > LEFT_X && x + width > LEFT_X + LEFT_WIDTH) {
                x = LEFT_X;
                y += BUTTON_HEIGHT + ConsoleSpacing.GUTTER;
            }
            buttons.add(new Rect(x, y, width, BUTTON_HEIGHT));
            x += width + ConsoleSpacing.GUTTER;
        }
        int leftBottom = buttons.isEmpty() ? BUTTONS_Y : y + BUTTON_HEIGHT;

        int headingY = 30;
        int rowsY = headingY + ConsoleSpacing.ROW_HEIGHT + 4;
        int lowWidth = buttonWidth(lowLabelWidth);
        int highWidth = buttonWidth(highLabelWidth);
        int highX = RIGHT_X + RIGHT_WIDTH - highWidth;
        int lowX = highX - ConsoleSpacing.GUTTER - lowWidth;
        List<AllocationRow> rows = new ArrayList<>(regions);
        for (int region = 0; region < regions; region++) {
            int rowTop = rowsY + region * ALLOCATION_ROW_HEIGHT;
            int buttonY = rowTop + (ALLOCATION_ROW_HEIGHT - ALLOCATION_BUTTON_HEIGHT) / 2;
            rows.add(new AllocationRow(
                    RIGHT_X, rowTop, lowX - RIGHT_X - ConsoleSpacing.GUTTER,
                    new Rect(lowX, buttonY, lowWidth, ALLOCATION_BUTTON_HEIGHT),
                    new Rect(highX, buttonY, highWidth, ALLOCATION_BUTTON_HEIGHT)));
        }
        int sidePillsY = rowsY + regions * ALLOCATION_ROW_HEIGHT + SIDE_PILLS_GAP;
        int transportersY = sidePillsY + (SIDE_PILLS - 1) * SIDE_PILL_PITCH;
        int keyWidth = buttonWidth(transportersLabelWidth);
        Rect transportersKey = new Rect(RIGHT_X + RIGHT_WIDTH - keyWidth, transportersY, keyWidth, PILL_HEIGHT);
        int rightBottom = transportersY + PILL_HEIGHT;
        int bottom = Math.max(leftBottom, rightBottom);
        int notesY = bottom + NOTES_GAP;
        int room = (screenHeight - 2 - ConsoleSpacing.PANEL_PADDING - notesY) / NOTE_PITCH;
        int noteLines = Math.max(0, Math.min(notes, room));
        int height = (noteLines == 0 ? bottom : notesY + noteLines * NOTE_PITCH) + ConsoleSpacing.PANEL_PADDING;

        int warpWidth = buttonWidth(warpLabelWidth);
        int powerWidth = buttonWidth(powerLabelWidth);
        Rect warpKey = new Rect(LEFT_X + LEFT_WIDTH - warpWidth, TITLE_KEY_Y, warpWidth, TITLE_KEY_HEIGHT);
        Rect powerKey = new Rect(warpKey.x() - ConsoleSpacing.GUTTER - powerWidth, TITLE_KEY_Y, powerWidth,
                TITLE_KEY_HEIGHT);
        return new EngineeringConsoleLayout(WIDTH, height, buttons, headingY, rows, sidePillsY, transportersKey,
                ConsoleSelectorLayout.endingAt(RIGHT_X + RIGHT_WIDTH, 6, 16), powerKey, warpKey, notesY, noteLines);
    }

    /** @return how wide the title may be before it reaches the POWER key */
    public int titleWidth() {
        return powerKey.x() - LEFT_X - ConsoleSpacing.GUTTER;
    }

    /**
     * Which notes to show when there is not room for all: the most severe, and of equals the earlier, in the order
     * they were given.
     *
     * @param severities how severe each note is, higher being worse
     * @param room how many may be shown
     * @return the places in the list of the notes to show, ascending
     */
    public static List<Integer> notesShown(List<Integer> severities, int room) {
        List<Integer> places = new ArrayList<>(severities.size());
        for (int place = 0; place < severities.size(); place++) {
            places.add(place);
        }
        places.sort(Comparator.comparing(severities::get, Comparator.reverseOrder()));
        return places.stream().limit(Math.max(0, room)).sorted().toList();
    }

    private static int buttonWidth(int labelWidth) {
        return Math.max(MIN_BUTTON_WIDTH, labelWidth + 2 * LABEL_PADDING);
    }

    /**
     * A rectangle in panel-relative pixels.
     *
     * @param x its left edge
     * @param y its top edge
     * @param width its width
     * @param height its height
     */
    public record Rect(int x, int y, int width, int height) {

        /** @return its right edge, exclusive */
        public int right() {
            return x + width;
        }

        /** @return its bottom edge, exclusive */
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

    /**
     * One shield region's row.
     *
     * @param labelX where its region label starts
     * @param top the row's top edge
     * @param labelWidth how wide the label may be before it reaches the buttons
     * @param low the Low button
     * @param high the High button
     */
    public record AllocationRow(int labelX, int top, int labelWidth, Rect low, Rect high) {
    }
}
