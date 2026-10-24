package dev.voidcraft.client.bridge;

import java.util.OptionalInt;

/**
 * Where a holographic dropdown's open list goes (ADR-0136): one row the key's size for each choice, under the key, or
 * over it when the list would run off the bottom of the screen and fits above.
 *
 * @param x the key's left edge
 * @param y the key's top edge
 * @param width the key's width, and every row's
 * @param rowHeight the key's height, and every row's
 * @param count how many choices
 * @param upward whether the list opens over the key rather than under it
 */
public record HoloDropdownLayout(int x, int y, int width, int rowHeight, int count, boolean upward) {

    public HoloDropdownLayout {
        if (width <= 0 || rowHeight <= 0 || count < 0) {
            throw new IllegalArgumentException("a dropdown needs a size and no fewer than no choices");
        }
    }

    /**
     * The list for a key, opening down unless the screen's bottom edge is in the way and the top is not.
     *
     * @param x the key's left edge
     * @param y the key's top edge
     * @param width the key's width
     * @param rowHeight the key's height
     * @param count how many choices
     * @param screenHeight the screen's height
     * @return the layout
     */
    public static HoloDropdownLayout of(int x, int y, int width, int rowHeight, int count, int screenHeight) {
        int list = count * rowHeight;
        boolean upward = y + rowHeight + list > screenHeight && y - list >= 0;
        return new HoloDropdownLayout(x, y, width, rowHeight, count, upward);
    }

    /**
     * @param index a choice
     * @return the top edge of its row
     */
    public int rowTop(int index) {
        return upward ? y - (count - index) * rowHeight : y + (index + 1) * rowHeight;
    }

    /** @return the list's top edge */
    public int top() {
        return rowTop(0);
    }

    /** @return the list's bottom edge, exclusive */
    public int bottom() {
        return rowTop(count - 1) + rowHeight;
    }

    /**
     * @param mouseX the pointer's x
     * @param mouseY the pointer's y
     * @return the choice under the pointer, if it is over the list
     */
    public OptionalInt rowAt(double mouseX, double mouseY) {
        if (count == 0 || mouseX < x || mouseX >= x + width || mouseY < top() || mouseY >= bottom()) {
            return OptionalInt.empty();
        }
        return OptionalInt.of((int) Math.floor((mouseY - top()) / rowHeight));
    }
}
