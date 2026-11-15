package dev.voidcraft.client.viewscreen;

import java.util.Objects;

/**
 * How many pixels a viewscreen's picture is rendered at, and how large the tactical overlay drawn into it
 * is laid out (ADR-0083).
 *
 * <p>Issue #215 rendered every picture at 512×288 and drew its overlay at 2 pixels per overlay pixel into a
 * 256×144 layout. A 48×27 wall stretched that picture to six times the width of the screens it was sized
 * for. Now:
 *
 * <ul>
 *   <li><b>The picture scales with the panel</b>: about {@value #PIXELS_PER_TILE} pixels a tile, always
 *       16:9, never smaller than 512×288 — so every panel Issue #215 allowed keeps its look — and never
 *       larger than the selected cap. The default remains {@value #MAX_WIDTH}×{@value #MAX_HEIGHT}; higher
 *       choices are optional and are bounded by the GPU capability and {@value #HARD_MAX_WIDTH}×
 *       {@value #HARD_MAX_HEIGHT}.</li>
 *   <li><b>The overlay scales with the panel</b>: its layout is one of three sizes chosen by the panel's
 *       height ({@link Layout}), and it is drawn at a whole number of pixels per overlay pixel
 *       ({@link #scale}), so the vanilla font stays crisp. A line of header text is a sixteenth of the
 *       picture on a panel up to nine tiles tall — 0.19 m on a three-tile screen, as before — and a
 *       twenty-fourth on the tallest, 1.1 m on a 27-tile wall, readable from across a capital bridge. A
 *       fixed 2× overlay on a 1280×720 picture would have been a fortieth: the tiny text the issue
 *       names.</li>
 *   <li><b>The picture scales with how large the panel looks</b> ({@link #atCoverage}): a panel far away
 *       or small in the window is rendered at fewer pixels — the same layout, a smaller whole-number
 *       scale — because more would not be seen.</li>
 * </ul>
 *
 * @param layout the overlay's layout, fixed for a panel
 * @param scale real pixels per overlay pixel, from {@value #MIN_SCALE} through the layout's
 *     {@link Layout#maxScale()}
 */
public record ViewscreenImage(Layout layout, int scale) {

    /** The pixel density a panel's picture is sized for, per tile across. */
    public static final int PIXELS_PER_TILE = 64;

    /** The widest picture rendered. */
    public static final int MAX_WIDTH = 1280;

    /** The tallest picture rendered. */
    public static final int MAX_HEIGHT = 720;

    /** Largest configurable cap, before the actual GPU limit is applied. */
    public static final int HARD_MAX_WIDTH = 3840;

    /** Largest configurable height. */
    public static final int HARD_MAX_HEIGHT = 2160;

    /** The fewest real pixels per overlay pixel: Issue #215's. */
    public static final int MIN_SCALE = 2;

    /** Issue #215's picture: 512×288, overlay 256×144 at 2×. */
    public static final ViewscreenImage SMALLEST = new ViewscreenImage(Layout.SMALL, MIN_SCALE);

    /** The overlay's three layouts, all 16:9. */
    public enum Layout {
        /** Panels up to nine tiles tall: Issue #215's layout. */
        SMALL(256, 144, 9),
        /** Panels ten to eighteen tiles tall. */
        MEDIUM(320, 180, 18),
        /** Panels nineteen tiles tall and more. */
        LARGE(384, 216, ViewscreenPanel.MAX_HEIGHT);

        private final int width;
        private final int height;
        private final int tallestPanel;

        Layout(int width, int height, int tallestPanel) {
            this.width = width;
            this.height = height;
            this.tallestPanel = tallestPanel;
        }

        /** @return the overlay's logical width */
        public int width() {
            return width;
        }

        /** @return the overlay's logical height */
        public int height() {
            return height;
        }

        /** @return the tallest panel, in tiles, this layout is used for */
        public int tallestPanel() {
            return tallestPanel;
        }

        /** @return the largest whole-number scale within the default cap */
        public int maxScale() {
            return maxScaleWithin(MAX_WIDTH, MAX_HEIGHT);
        }

        /** @return the largest whole-number scale within the supplied cap */
        public int maxScaleWithin(int capWidth, int capHeight) {
            return Math.min(capWidth / width, capHeight / height);
        }

        /**
         * @param heightTiles a panel's height in tiles
         * @return the layout for it
         */
        public static Layout forPanelHeight(int heightTiles) {
            for (Layout layout : values()) {
                if (heightTiles <= layout.tallestPanel) {
                    return layout;
                }
            }
            return LARGE;
        }
    }

    public ViewscreenImage {
        Objects.requireNonNull(layout, "layout");
        if (scale < MIN_SCALE || scale > layout.maxScaleWithin(HARD_MAX_WIDTH, HARD_MAX_HEIGHT)) {
            throw new IllegalArgumentException("scale " + scale + " is outside the supported range for " + layout);
        }
    }

    /** @return the picture's width in pixels */
    public int width() {
        return layout.width * scale;
    }

    /** @return the picture's height in pixels */
    public int height() {
        return layout.height * scale;
    }

    /** @return the overlay's logical width */
    public int overlayWidth() {
        return layout.width;
    }

    /** @return the overlay's logical height */
    public int overlayHeight() {
        return layout.height;
    }

    /**
     * The picture for a panel: about {@value #PIXELS_PER_TILE} pixels a tile along whichever of its sides
     * needs more of a 16:9 picture, within the layout's scales.
     *
     * @param widthTiles the panel's width, tiles
     * @param heightTiles the panel's height, tiles
     * @return the picture
     */
    public static ViewscreenImage forPanel(int widthTiles, int heightTiles) {
        return forPanel(widthTiles, heightTiles, MAX_WIDTH, MAX_HEIGHT, PIXELS_PER_TILE);
    }

    /** Sizes a panel within a selected 16:9 cap, using a smaller logical layout when necessary. */
    public static ViewscreenImage forPanel(int widthTiles, int heightTiles, int capWidth, int capHeight,
            int pixelsPerTile) {
        if (widthTiles < 1 || heightTiles < 1 || capWidth < 512 || capHeight < 288
                || capWidth > HARD_MAX_WIDTH || capHeight > HARD_MAX_HEIGHT || capWidth * 9 != capHeight * 16
                || pixelsPerTile < 1 || pixelsPerTile > 80) {
            throw new IllegalArgumentException("invalid panel size, resolution cap or density");
        }
        Layout layout = Layout.forPanelHeight(heightTiles);
        while (layout.maxScaleWithin(capWidth, capHeight) < MIN_SCALE) {
            layout = layout == Layout.LARGE ? Layout.MEDIUM : Layout.SMALL;
        }
        double needed = Math.max((double) pixelsPerTile * widthTiles,
                (double) pixelsPerTile * heightTiles * 16.0 / 9.0);
        int ceiling = layout.maxScaleWithin(capWidth, capHeight);
        return new ViewscreenImage(layout, clampScale(layout, (int) Math.ceil(needed / layout.width - 1.0e-9),
                ceiling));
    }

    /**
     * The picture a panel needs as it is being seen: its own layout at the smallest scale whose width
     * covers {@code pixels}, never above this picture's scale.
     *
     * @param pixels how many picture pixels across the panel covers in the window ({@link #coverage})
     * @return the picture to render
     */
    public ViewscreenImage atCoverage(double pixels) {
        if (!Double.isFinite(pixels)) {
            return this;
        }
        int wanted = (int) Math.ceil(Math.max(0.0, pixels) / layout.width - 1.0e-9);
        return new ViewscreenImage(layout, clampScale(layout, wanted, scale));
    }

    /**
     * How many pixels across a 16:9 picture must have for a panel seen from a distance to show no fewer
     * picture pixels than window pixels, along either of its sides.
     *
     * <p>A side of {@code s} metres at {@code d} metres spans {@code 2·atan(s/2d)} of the view, and the
     * window's pixels are spread over its field of view; the picture is stretched to the panel, so its
     * height is converted to the width of a 16:9 picture. The distance is the panel's nearest point, so a
     * large panel seen from near one edge is over- rather than under-counted.
     *
     * @param panelWidthMetres the panel's width
     * @param panelHeightMetres the panel's height
     * @param distanceMetres the viewer's distance from the panel's nearest point
     * @param windowWidth the window's width, pixels
     * @param windowHeight the window's height, pixels
     * @param verticalFovDegrees the viewer's vertical field of view
     * @return picture pixels across, at least zero
     */
    public static double coverage(double panelWidthMetres, double panelHeightMetres, double distanceMetres,
            int windowWidth, int windowHeight, double verticalFovDegrees) {
        if (windowWidth <= 0 || windowHeight <= 0 || !(verticalFovDegrees > 0.0) || verticalFovDegrees >= 180.0) {
            return Double.POSITIVE_INFINITY;
        }
        double distance = Math.max(0.05, distanceMetres);
        double verticalFov = Math.toRadians(verticalFovDegrees);
        double horizontalFov = 2.0 * Math.atan(Math.tan(verticalFov / 2.0) * windowWidth / windowHeight);
        double across = windowWidth * 2.0 * Math.atan(panelWidthMetres / (2.0 * distance)) / horizontalFov;
        double up = windowHeight * 2.0 * Math.atan(panelHeightMetres / (2.0 * distance)) / verticalFov;
        return Math.max(0.0, Math.max(across, up * 16.0 / 9.0));
    }

    private static int clampScale(Layout layout, int wanted, int ceiling) {
        int supported = layout.maxScaleWithin(HARD_MAX_WIDTH, HARD_MAX_HEIGHT);
        return Math.max(MIN_SCALE, Math.min(Math.min(ceiling, supported), wanted));
    }
}
