package dev.voidcraft.client.menu;

/**
 * A rectangle in GUI pixels, the unit every Voidcraft screen layout is decided in: left and top edges, a width and a
 * height. Pure arithmetic, so "nothing overlaps and nothing leaves the panel" is a unit test rather than a screenshot.
 *
 * @param x the left edge
 * @param y the top edge
 * @param width the width, never negative
 * @param height the height, never negative
 */
public record Box(int x, int y, int width, int height) {

    public Box {
        if (width < 0 || height < 0) {
            throw new IllegalArgumentException("a box has no negative size: " + width + "x" + height);
        }
    }

    /** @return the right edge, exclusive */
    public int right() {
        return x + width;
    }

    /** @return the bottom edge, exclusive */
    public int bottom() {
        return y + height;
    }

    /**
     * @param other another box
     * @return whether the two share a pixel
     */
    public boolean overlaps(Box other) {
        return width > 0 && height > 0 && other.width > 0 && other.height > 0 && x < other.right()
                && right() > other.x && y < other.bottom() && bottom() > other.y;
    }

    /**
     * @param other another box
     * @param gap the pixels that must lie between them
     * @return whether the two come within {@code gap} pixels of each other
     */
    public boolean crowds(Box other, int gap) {
        return new Box(x - gap, y - gap, width + 2 * gap, height + 2 * gap).overlaps(other);
    }

    /**
     * @param other another box
     * @return whether every pixel of {@code other} lies in this one
     */
    public boolean contains(Box other) {
        return other.x >= x && other.y >= y && other.right() <= right() && other.bottom() <= bottom();
    }

    /**
     * @param px a point's x
     * @param py a point's y
     * @return whether the point lies in this box
     */
    public boolean contains(double px, double py) {
        return px >= x && px < right() && py >= y && py < bottom();
    }
}
