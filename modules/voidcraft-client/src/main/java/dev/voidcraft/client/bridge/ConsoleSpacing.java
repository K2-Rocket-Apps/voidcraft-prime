package dev.voidcraft.client.bridge;

/**
 * The grid every bridge console panel lays its rows out on, named rather than repeated as magic
 * numbers in each screen.
 *
 * <p>The values match what {@code EngineeringConsoleScreen} and {@code HelmConsoleScreen} already
 * drew before this module existed, so migrating onto it is a rename, not a relayout: this issue
 * changes how the bridge looks by removing duplication and colour-blindness gaps, not by moving
 * anything a player has already seen.
 */
public final class ConsoleSpacing {

    /** Left/top inset from the panel border to its first row of content. */
    public static final int PANEL_PADDING = 10;

    /** Vertical distance between one text row and the next. */
    public static final int ROW_HEIGHT = 12;

    /** Horizontal gap between two pieces of content on the same row. */
    public static final int GUTTER = 4;

    /** Extra vertical space before a new section (after the header, before the bars). */
    public static final int SECTION_GAP = 14;

    /** Height of a bar/gauge's filled track. */
    public static final int BAR_HEIGHT = 6;

    /** Thickness of the panel's border and accent frame. */
    public static final int BORDER_THICKNESS = 2;

    /**
     * Vertical distance between rows on a dense console (Issue #162's Tactical console), which has
     * to fit nine sections on one screen at the smallest scaled GUI a 1080p display auto-selects.
     * One pixel of air above an eight-pixel font plus its descender.
     */
    public static final int COMPACT_ROW_HEIGHT = 10;

    /** Inset from a dense console's border to its content. */
    public static final int COMPACT_PADDING = 6;

    /** Height of a section heading row on a dense console, tall enough for a small inline button. */
    public static final int HEADING_ROW_HEIGHT = 12;

    private ConsoleSpacing() {
    }
}
