package dev.voidcraft.client.viewscreen;

import java.util.Objects;

/**
 * Independent 16:9 picture pixels and logical tactical layout. Native picture sizes need not be an
 * integer multiple of the layout: e.g. 1920x1080 over 256x144 is 7.5x. The orthographic overlay uses
 * the same viewport/aspect as the world pass; font geometry keeps its physical share of the panel.
 */
public record ViewscreenImage(Layout layout, int width, int height) {

    private static final int[] RUNGS = {512, 768, 1280, 1920, 2560, 3840};

    /** The pixel density a panel's picture is sized for, per tile across. */
    public static final int PIXELS_PER_TILE = 64;

    /** Default (Medium) picture width; higher selected profiles use independent caps. */
    public static final int MAX_WIDTH = 1280;

    /** Default (Medium) picture height. */
    public static final int MAX_HEIGHT = 720;

    /** Largest configurable cap, before the actual GPU limit is applied. */
    public static final int HARD_MAX_WIDTH = 3840;

    /** Largest configurable height. */
    public static final int HARD_MAX_HEIGHT = 2160;

    /** Minimum whole scale for legacy intrinsic-density callers; coverage sizing is independent. */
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
        if (width < 512 || width > HARD_MAX_WIDTH || height < 288 || height > HARD_MAX_HEIGHT
                || width * 9 != height * 16) {
            throw new IllegalArgumentException("invalid 16:9 picture dimensions");
        }
    }

    /** Legacy intrinsic-density picture, retained for callers that have no coverage measurement. */
    public ViewscreenImage(Layout layout, int scale) {
        this(layout, layout.width() * scale, layout.height() * scale);
        if (scale < MIN_SCALE) {
            throw new IllegalArgumentException("legacy picture scale is below two");
        }
    }

    /** Real pixels per logical overlay pixel; can be fractional. */
    public double scale() {
        return width / (double) layout.width();
    }

    /**
     * Chooses the smallest preset rung covering framebuffer demand, clamped to the selected cap.
     * Tile density never limits a large/full-window picture. Layout stays tied to physical panel height.
     * Invalid/unavailable demand uses the cheapest rung rather than allocating the cap speculatively.
     */
    public static ViewscreenImage forCoverage(int widthTiles, int heightTiles, int capWidth, int capHeight,
            double pixels) {
        if (widthTiles < 1 || heightTiles < 1 || capWidth < 512 || capWidth > HARD_MAX_WIDTH
                || capWidth * 9 != capHeight * 16) {
            throw new IllegalArgumentException("invalid panel or cap");
        }
        double demand = Double.isFinite(pixels) ? Math.max(0, pixels) : 0;
        int chosen = capWidth;
        for (int rung : RUNGS) {
            if (rung >= demand) {
                chosen = Math.min(capWidth, rung);
                break;
            }
        }
        return new ViewscreenImage(Layout.forPanelHeight(heightTiles), chosen, chosen / 16 * 9);
    }

    /** Converts a GUI rectangle to equivalent 16:9 framebuffer demand, applying selected coverage once. */
    public static double guiCoverage(int width, int height, double guiScale, int coveragePercent) {
        return Math.max(width, height * 16.0 / 9.0) * guiScale * coveragePercent / 100.0;
    }

    /** Largest preset width that fits a hardware limit, or zero if even the minimum is unsupported. */
    public static int supportedWidth(int limit) {
        int supported = 0;
        for (int rung : RUNGS) {
            if (rung <= limit) supported = rung;
        }
        return supported;
    }

    /** Keeps the overlay layout while reducing to an actually available target. */
    public ViewscreenImage within(int capWidth, int capHeight) {
        int chosen = Math.min(width, Math.min(capWidth, capHeight * 16 / 9)) / 16 * 16;
        return new ViewscreenImage(layout, chosen, chosen / 16 * 9);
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
        return new ViewscreenImage(layout, clampScale(layout, wanted, (int) scale()));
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
