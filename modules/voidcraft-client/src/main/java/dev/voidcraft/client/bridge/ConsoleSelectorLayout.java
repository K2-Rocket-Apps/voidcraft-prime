package dev.voidcraft.client.bridge;

import java.util.Objects;

/**
 * Where an Engineering or Science console puts its selection keys (Issue #272, ADR-0071): previous,
 * next, and apply-to-all, right-aligned on one row, with the selection's own label to their left.
 *
 * <p>The selection itself is the server's ({@code ConsoleSelection}); these keys only ask it to move,
 * and the label reads what the console's synced status says it now is.
 *
 * @param previous the previous-reactor or previous-array key
 * @param next the next key
 * @param applyAll the apply-to-all switch
 */
public record ConsoleSelectorLayout(
        EngineeringConsoleLayout.Rect previous,
        EngineeringConsoleLayout.Rect next,
        EngineeringConsoleLayout.Rect applyAll) {

    /** Width of the previous and next keys: one arrow glyph and the button's inset. */
    public static final int KEY_WIDTH = 14;

    /** Width of the apply-to-all switch: room for its longer label, {@code All: off}. */
    public static final int APPLY_ALL_WIDTH = 42;

    /** The gap between keys. */
    public static final int GAP = 2;

    /** The whole row of keys. */
    public static final int WIDTH = 2 * KEY_WIDTH + APPLY_ALL_WIDTH + 2 * GAP;

    public ConsoleSelectorLayout {
        Objects.requireNonNull(previous, "previous");
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(applyAll, "applyAll");
    }

    /**
     * The keys, ending at one right edge.
     *
     * @param right the row's right edge, exclusive
     * @param y the keys' top edge
     * @param height the keys' height
     * @return the layout
     */
    public static ConsoleSelectorLayout endingAt(int right, int y, int height) {
        EngineeringConsoleLayout.Rect all = new EngineeringConsoleLayout.Rect(right - APPLY_ALL_WIDTH, y,
                APPLY_ALL_WIDTH, height);
        EngineeringConsoleLayout.Rect next = new EngineeringConsoleLayout.Rect(all.x() - GAP - KEY_WIDTH, y,
                KEY_WIDTH, height);
        EngineeringConsoleLayout.Rect previous = new EngineeringConsoleLayout.Rect(next.x() - GAP - KEY_WIDTH, y,
                KEY_WIDTH, height);
        return new ConsoleSelectorLayout(previous, next, all);
    }

    /** @return the row's left edge: the label must end before it */
    public int left() {
        return previous.x();
    }
}
