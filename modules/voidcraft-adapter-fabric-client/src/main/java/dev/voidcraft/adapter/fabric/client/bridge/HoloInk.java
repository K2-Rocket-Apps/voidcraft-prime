package dev.voidcraft.adapter.fabric.client.bridge;

import net.minecraft.network.chat.Component;

/**
 * What a holo page is drawn with, in the console's units: {@link HoloPen} in the game ({@link #of}), and a recorder in
 * tests, so that where every word of a page lies can be checked without a client.
 */
interface HoloInk {

    /** Which side of a line its place is. */
    enum Align { LEFT, CENTRE, RIGHT }

    /** How large words are, {@link dev.voidcraft.client.tactical.holo.HoloWordSizes}. */
    enum Size { CAPTION, KEY, TEXT, TITLE }

    /** Shapes from here cover what is behind them. */
    void normal();

    /** Shapes from here add light. */
    void additive();

    void line(double ax, double ay, double bx, double by, int rgb, double strength, double width);

    void hair(double ax, double ay, double bx, double by, int rgb, double strength);

    /** An arc, its angles in radians clockwise from the right. */
    void arc(double x, double y, double r, double from, double to, int rgb, double strength, double width);

    void bloom(double x, double y, double r, int rgb, double strength);

    /** A filled convex shape, its corners in order. */
    void polygon(double[] xy, int rgb, double strength);

    void clip(double x, double y, double w, double h);

    void unclip();

    double width(Component text, Size size);

    double height(Size size);

    /** The words, cut short with an ellipsis when they are wider than that. */
    Component fit(Component text, double width, Size size);

    /** Words with their top at {@code y}. */
    void text(Component text, double x, double y, int rgb, Align align, Size size);

    default void ring(double x, double y, double r, int rgb, double strength, double width) {
        arc(x, y, r, 0.0, 2.0 * Math.PI, rgb, strength, width);
    }

    default void rect(double x0, double y0, double x1, double y1, int rgb, double strength) {
        polygon(new double[] {x0, y0, x0, y1, x1, y1, x1, y0}, rgb, strength);
    }

    /** The pen as ink. */
    static HoloInk of(HoloPen pen) {
        return new HoloInk() {
            @Override
            public void normal() {
                pen.normal();
            }

            @Override
            public void additive() {
                pen.additive();
            }

            @Override
            public void line(double ax, double ay, double bx, double by, int rgb, double strength, double width) {
                pen.line(ax, ay, bx, by, rgb, strength, Math.max(pen.px, width));
            }

            @Override
            public void hair(double ax, double ay, double bx, double by, int rgb, double strength) {
                pen.hair(ax, ay, bx, by, rgb, strength);
            }

            @Override
            public void arc(double x, double y, double r, double from, double to, int rgb, double strength,
                    double width) {
                pen.arc(x, y, r, from, to, rgb, strength, Math.max(pen.px, width));
            }

            @Override
            public void bloom(double x, double y, double r, int rgb, double strength) {
                pen.bloom(x, y, r, rgb, strength);
            }

            @Override
            public void polygon(double[] xy, int rgb, double strength) {
                pen.polygon(xy, xy.length / 2, rgb, strength);
            }

            @Override
            public void clip(double x, double y, double w, double h) {
                pen.clip(x, y, w, h);
            }

            @Override
            public void unclip() {
                pen.unclip();
            }

            private double scale(Size size) {
                return switch (size) {
                    case CAPTION -> pen.captionScale;
                    case KEY -> pen.keyScale;
                    case TEXT -> pen.textScale;
                    case TITLE -> pen.titleScale;
                };
            }

            @Override
            public double width(Component text, Size size) {
                return pen.font.width(text) * scale(size);
            }

            @Override
            public double height(Size size) {
                return 8.0 * scale(size);
            }

            @Override
            public Component fit(Component text, double width, Size size) {
                return ConsoleChrome.fit(pen.font, text, Math.max(8, (int) Math.floor(width / scale(size) + 1e-6)));
            }

            @Override
            public void text(Component text, double x, double y, int rgb, Align align, Size size) {
                int side = switch (align) {
                    case LEFT -> HoloPen.LEFT;
                    case CENTRE -> HoloPen.CENTRE;
                    case RIGHT -> HoloPen.RIGHT;
                };
                switch (size) {
                    case CAPTION -> pen.caption(text, x, y, rgb, side);
                    case KEY -> pen.keyFitted(text, x, y, Integer.MAX_VALUE / 8, rgb, side);
                    case TEXT -> pen.text(text, x, y, rgb, side);
                    case TITLE -> pen.title(text, x, y, rgb, side);
                }
            }
        };
    }
}
