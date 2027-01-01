package dev.voidcraft.client.tactical.holo;

/**
 * Where the Tactical holo console puts everything (ADR-0135 Amendment 3), for one window.
 *
 * <p>The console covers the whole window. It is laid out in its own units: one unit is a whole number of real
 * pixels, chosen so the space is at least {@link #MIN_WIDTH} by {@link #MIN_HEIGHT} units, in which the game's font
 * is eight units tall. A 1280 by 720 window at GUI scale 2 is 640 by 360 units; 1920 by 1080 at the automatic scale
 * is the same at three pixels a unit; 960 by 540 is 960 by 540 units at one. A window smaller than the minimum is
 * laid out at the minimum and drawn smaller.
 *
 * @param unit real pixels per unit; a whole number, or a fraction under 1 for a window below the minimum
 * @param width the space's width, units
 * @param height the space's height, units
 */
public record HoloLayout(double unit, int width, int height) {

    /** The narrowest space the console is laid out in. */
    public static final int MIN_WIDTH = 640;

    /** The shortest space the console is laid out in. */
    public static final int MIN_HEIGHT = 360;

    /** The title bar's height. */
    public static final int BAR = 22;

    /** The command bar's height: one row of keys over the answer line. */
    public static final int COMMANDS = 44;

    /** The gap between panels and at the window's edge. */
    public static final int GAP = 6;

    /** A rectangle, in units. */
    public record Box(int x, int y, int w, int h) {

        /** @return the right edge */
        public int right() {
            return x + w;
        }

        /** @return the bottom edge */
        public int bottom() {
            return y + h;
        }

        /**
         * @param px a point
         * @param py a point
         * @return whether it is inside
         */
        public boolean holds(double px, double py) {
            return px >= x && px < x + w && py >= y && py < y + h;
        }

        /**
         * @param other another box
         * @return whether the two share any area
         */
        public boolean overlaps(Box other) {
            return x < other.right() && other.x < right() && y < other.bottom() && other.y < bottom();
        }

        /**
         * @param inset how far in from every edge
         * @return the box inside this one
         */
        public Box inset(int inset) {
            return new Box(x + inset, y + inset, Math.max(0, w - 2 * inset), Math.max(0, h - 2 * inset));
        }
    }

    /**
     * Lays the console out for a window.
     *
     * @param pixelWidth the window's width, real pixels
     * @param pixelHeight the window's height
     * @param guiScale the game's GUI scale, real pixels per GUI pixel
     * @return the layout
     */
    public static HoloLayout of(int pixelWidth, int pixelHeight, double guiScale) {
        if (pixelWidth < 1 || pixelHeight < 1 || !(guiScale > 0.0)) {
            throw new IllegalArgumentException("a window has a size and a scale");
        }
        int unit = (int) Math.max(1, Math.round(guiScale));
        while (unit > 1 && (pixelWidth / unit < MIN_WIDTH || pixelHeight / unit < MIN_HEIGHT)) {
            unit--;
        }
        if (pixelWidth < MIN_WIDTH || pixelHeight < MIN_HEIGHT) {
            double shrink = Math.min(pixelWidth / (double) MIN_WIDTH, pixelHeight / (double) MIN_HEIGHT);
            return new HoloLayout(shrink, (int) Math.ceil(pixelWidth / shrink), (int) Math.ceil(pixelHeight / shrink));
        }
        return new HoloLayout(unit, pixelWidth / unit, pixelHeight / unit);
    }

    /** @return the title bar */
    public Box bar() {
        return new Box(0, 0, width, BAR);
    }

    /** @return the command bar along the foot */
    public Box commands() {
        return new Box(GAP, height - COMMANDS - GAP, width - 2 * GAP, COMMANDS);
    }

    /** @return everything between the two bars */
    public Box body() {
        int top = BAR + GAP;
        return new Box(GAP, top, width - 2 * GAP, height - top - COMMANDS - 2 * GAP);
    }

    /** @return the side columns' width: a fifth of the space, between 124 and 220 units */
    public int column() {
        return Math.max(124, Math.min(220, width / 5));
    }

    /** @return the left column */
    public Box left() {
        Box body = body();
        return new Box(body.x(), body.y(), column(), body.h());
    }

    /** @return the right column */
    public Box right() {
        Box body = body();
        return new Box(body.right() - column(), body.y(), column(), body.h());
    }

    /** @return the centre, between the two columns */
    public Box centre() {
        Box body = body();
        int x = body.x() + column() + GAP;
        return new Box(x, body.y(), body.right() - column() - GAP - x, body.h());
    }

    /**
     * @return the hero's share of a two-panel page: the table beside a bounded action rail
     */
    public Box hero() {
        Box body = body();
        int rail = Math.max(224, Math.min(290, body.w() * 38 / 100));
        return new Box(body.x(), body.y(), body.w() - GAP - rail, body.h());
    }

    /** @return what is beside the hero */
    public Box beside() {
        Box body = body();
        Box hero = hero();
        return new Box(hero.right() + GAP, body.y(), body.right() - hero.right() - GAP, body.h());
    }

    /**
     * @param index the tab, 0 up
     * @param count how many tabs there are
     * @return that tab, at the right end of the title bar
     */
    public Box tab(int index, int count) {
        int tabWidth = Math.max(54, Math.min(84, (width - 250) / count));
        int x = width - GAP - (count - index) * (tabWidth + 2) + 2;
        return new Box(x, 3, tabWidth, BAR - 6);
    }

    /**
     * @param index the key, 0 up
     * @param count how many keys share the command row
     * @return that key
     */
    public Box command(int index, int count) {
        Box row = commands();
        int inner = row.w() - 8;
        int keyWidth = (inner - (count - 1) * 3) / count;
        return new Box(row.x() + 4 + index * (keyWidth + 3), row.y() + 4, keyWidth, 20);
    }
}
