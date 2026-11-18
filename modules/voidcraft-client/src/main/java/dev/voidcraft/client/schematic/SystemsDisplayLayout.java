package dev.voidcraft.client.schematic;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Where everything on the Master Systems Display goes, for one GUI size.
 *
 * <p>The hologram is the display: the {@link #viewport} it may draw in is the whole panel between the
 * title bar and the tabs, and the {@link #stage} it is fitted to is everything the status chips on
 * the left and the mode card on the right leave free. Chips and card float over the viewport's
 * edges, so a bubble or a sensor ring wider than the stage runs under them rather than being cut.
 *
 * <p>Every rectangle is inside the panel, and the panel inside the screen, at every GUI size down to
 * a few pixels: the card and then the chips are dropped before anything would overlap, the tabs
 * share the panel's width however narrow it is, and the stage is never empty — a projection fitted
 * to an empty panel is exactly what used to crash the client. The panel also leaves
 * {@link #STRIP_RESERVE} pixels under itself wherever the screen is tall enough, so the bridge's
 * ship-alert strip, which is drawn outside every console, has room for its header and a row.
 *
 * @param panel the display's panel
 * @param titleBar the strip along its top holding the title, the mode's name and the condition
 * @param viewport where the hologram may draw
 * @param stage where the hologram is fitted
 * @param chips the status chips down the left, one per mode after the overview, empty when dropped
 * @param card the mode card on the right, when it is shown
 * @param tabs the mode tabs along the bottom, one per mode
 * @param viewerTab the Viewer page's tab, after the modes' (ADR-0078 D8)
 * @param crewTab the crew page's tab, after the Viewer's
 */
public record SystemsDisplayLayout(Rect panel, Rect titleBar, Rect viewport, Rect stage, List<Rect> chips,
        Optional<Rect> card, List<Rect> tabs, Rect viewerTab, Rect crewTab) {

    /** The title bar's height. */
    public static final int TITLE_BAR = 20;

    /** The tab row's height. */
    public static final int TAB_ROW = 15;

    /** Room left under the panel for the ship-alert strip: a gap, its header, one row and "+n more". */
    public static final int STRIP_RESERVE = 41;

    /** The widest and tallest the panel grows. */
    public static final int MAX_WIDTH = 760;
    public static final int MAX_HEIGHT = 430;

    /** The panel is never made shorter than this to leave room for the strip. */
    public static final int MIN_HEIGHT_FOR_STRIP = 170;

    /** Below these panel widths the card, and then the chips, are dropped. */
    public static final int CARD_MIN_PANEL_WIDTH = 400;
    public static final int CHIPS_MIN_PANEL_WIDTH = 280;

    /** The shortest a chip is drawn; below it the chips are dropped. */
    public static final int MIN_CHIP_HEIGHT = 20;

    private static final int MARGIN = 6;
    private static final int GAP = 3;

    public SystemsDisplayLayout {
        chips = List.copyOf(chips);
        tabs = List.copyOf(tabs);
        Objects.requireNonNull(card, "card");
        Objects.requireNonNull(viewerTab, "viewerTab");
    }

    /**
     * A rectangle in GUI pixels.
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
         * @param px a GUI x
         * @param py a GUI y
         * @return whether the point is inside
         */
        public boolean contains(double px, double py) {
            return px >= x && px < right() && py >= y && py < bottom();
        }

        /**
         * @param other another rectangle
         * @return whether the two share any pixel
         */
        public boolean overlaps(Rect other) {
            return x < other.right() && other.x < right() && y < other.bottom() && other.y < bottom();
        }

        /**
         * @param other another rectangle
         * @return whether this one lies wholly inside it
         */
        public boolean within(Rect other) {
            return x >= other.x && y >= other.y && right() <= other.right() && bottom() <= other.bottom();
        }
    }

    /**
     * The layout for a GUI.
     *
     * @param guiWidth the scaled screen width
     * @param guiHeight the scaled screen height
     * @return where everything goes
     */
    public static SystemsDisplayLayout of(int guiWidth, int guiHeight) {
        int screenWidth = Math.max(1, guiWidth);
        int screenHeight = Math.max(1, guiHeight);
        int width = Math.max(1, Math.min(MAX_WIDTH, screenWidth - 8));
        int withStrip = Math.min(MAX_HEIGHT, screenHeight - 6 - STRIP_RESERVE);
        int height = withStrip >= MIN_HEIGHT_FOR_STRIP ? withStrip : Math.min(MAX_HEIGHT, screenHeight - 6);
        height = Math.max(1, Math.min(height, screenHeight));
        boolean reserve = withStrip >= MIN_HEIGHT_FOR_STRIP;
        int left = Math.max(0, (screenWidth - width) / 2);
        int top = Math.max(0, (screenHeight - height - (reserve ? STRIP_RESERVE : 0)) / 2);
        Rect panel = new Rect(left, top, width, height);

        int barHeight = Math.min(TITLE_BAR, height);
        Rect titleBar = new Rect(left, top, width, barHeight);
        int tabHeight = Math.min(TAB_ROW, Math.max(0, height - barHeight));
        int tabTop = top + height - tabHeight - (height - barHeight - tabHeight >= 3 ? 3 : 0);
        List<Rect> all = tabs(left, tabTop, width, tabHeight);
        List<Rect> tabs = all.subList(0, SystemsDisplayMode.values().length);
        Rect viewerTab = all.get(all.size() - 2);
        Rect crewTab = all.get(all.size() - 1);

        int viewTop = top + barHeight;
        int viewHeight = Math.max(1, tabTop - 1 - viewTop);
        int viewLeft = left + Math.min(1, width - 1);
        Rect viewport = new Rect(viewLeft, Math.min(viewTop, top + height - 1), Math.max(1, width - 2), viewHeight);
        viewport = clampInto(viewport, panel);

        int inner = viewport.height() - 2 * GAP;
        Optional<Rect> card = Optional.empty();
        if (width >= CARD_MIN_PANEL_WIDTH && inner > 40) {
            int cardWidth = Math.max(140, Math.min(196, width * 10 / 42));
            card = Optional.of(
                    new Rect(left + width - MARGIN - cardWidth, viewport.y() + GAP, cardWidth, inner));
        }
        List<Rect> chips = new ArrayList<>();
        int chipCount = SystemsDisplayMode.values().length - 1;
        int chipHeight = Math.min(40, (inner - (chipCount - 1) * GAP) / chipCount);
        if (width >= CHIPS_MIN_PANEL_WIDTH && chipHeight >= MIN_CHIP_HEIGHT) {
            int chipWidth = Math.max(80, Math.min(112, width * 10 / 64));
            int used = chipCount * chipHeight + (chipCount - 1) * GAP;
            int y = viewport.y() + GAP + Math.max(0, (inner - used) / 2);
            for (int index = 0; index < chipCount; index++) {
                chips.add(new Rect(left + MARGIN, y, chipWidth, chipHeight));
                y += chipHeight + GAP;
            }
        }
        int stageLeft = chips.isEmpty() ? viewport.x() + GAP : chips.get(0).right() + GAP;
        int stageRight = card.map(c -> c.x() - GAP).orElse(viewport.right() - GAP);
        if (stageRight - stageLeft < 8) {
            stageLeft = viewport.x();
            stageRight = viewport.right();
        }
        Rect stage = clampInto(new Rect(stageLeft, viewport.y() + 1, Math.max(1, stageRight - stageLeft),
                Math.max(1, viewport.height() - 2)), viewport);
        return new SystemsDisplayLayout(panel, titleBar, viewport, stage, chips, card, tabs, viewerTab, crewTab);
    }

    /** Every tab: one per mode, then the Viewer page's, then the crew page's. */
    private static List<Rect> tabs(int left, int top, int width, int height) {
        int count = SystemsDisplayMode.values().length + 2;
        int margin = width >= count * 12 + 2 * MARGIN ? MARGIN : 0;
        int total = width - 2 * margin;
        List<Rect> tabs = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            int from = left + margin + total * index / count;
            int to = left + margin + total * (index + 1) / count;
            // One pixel between neighbours where there is a pixel to spare.
            int gap = to - from > 2 ? 1 : 0;
            tabs.add(new Rect(from, top, Math.max(0, to - from - gap), height));
        }
        return tabs;
    }

    private static Rect clampInto(Rect rect, Rect bounds) {
        int x = Math.max(bounds.x(), Math.min(rect.x(), bounds.right() - 1));
        int y = Math.max(bounds.y(), Math.min(rect.y(), bounds.bottom() - 1));
        int right = Math.max(x + 1, Math.min(rect.right(), bounds.right()));
        int bottom = Math.max(y + 1, Math.min(rect.bottom(), bounds.bottom()));
        return new Rect(x, y, right - x, bottom - y);
    }
}
