package dev.voidcraft.client.viewscreen;

import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Where the main viewer's controls go in a rectangle (ADR-0078 D8): the reusable panel's layout, shared
 * by the viewscreen console, the Captain's Viewer page and any console page that adopts the panel later.
 *
 * <p>The six hull views are a compass rose seen from above with the bow up — FWD above the ship, AFT
 * below, PORT to her left and STBD to her right, UP and DOWN on the left column and CHASE on the right
 * — around a small ship outline, so the key for "behind us" is behind the ship. Tracking, zoom and reset
 * are a row under the rose. When the rectangle has room, a live preview of the main viewer sits beside
 * the controls (a wide rectangle) or above them (a tall one); otherwise it is dropped before any key is.
 *
 * <p>Every rectangle is inside the area, no two keys overlap, the preview keeps the picture's 16:9, and
 * no key is shorter than {@link #MIN_KEY_HEIGHT} ({@code ViewerPanelLayoutTest} sweeps every size).
 *
 * @param area the panel's rectangle
 * @param title the line naming what the screens show
 * @param preview the live preview, when there is room
 * @param keys every key's rectangle
 * @param ship the outline in the middle of the rose
 * @param footer the line under the controls: the hovered key's reason, or the shortcuts
 */
public record ViewerPanelLayout(Rect area, Rect title, Optional<Rect> preview, Map<ViewerControl, Rect> keys,
        Rect ship, Rect footer) {

    /** One text line. */
    public static final int LINE = 10;

    /** A key's height where there is room. */
    public static final int KEY_HEIGHT = 20;

    /** The shortest a key is drawn. */
    public static final int MIN_KEY_HEIGHT = 14;

    /** A key's width in the rose where there is room. */
    public static final int KEY_WIDTH = 58;

    /** The space between keys. */
    public static final int GAP = 3;

    /** Padding inside the area. */
    public static final int PAD = 6;

    /** The narrowest preview drawn: anything smaller is not worth a render target's pixels. */
    public static final int MIN_PREVIEW_WIDTH = 128;

    public ViewerPanelLayout {
        Objects.requireNonNull(area, "area");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(preview, "preview");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(footer, "footer");
        keys = Map.copyOf(keys);
    }

    /**
     * The layout for a rectangle.
     *
     * @param x its left edge
     * @param y its top edge
     * @param width its width
     * @param height its height
     * @param withPreview whether to offer a preview at all
     * @return where everything goes
     */
    public static ViewerPanelLayout of(int x, int y, int width, int height, boolean withPreview) {
        Rect area = new Rect(x, y, Math.max(1, width), Math.max(1, height));
        int innerX = x + PAD;
        int innerY = y + PAD;
        int innerW = Math.max(1, width - 2 * PAD);
        int innerH = Math.max(1, height - 2 * PAD);
        Rect title = new Rect(innerX, innerY, innerW, LINE);
        Rect footer = new Rect(innerX, innerY + Math.max(LINE, innerH - LINE), innerW, LINE);
        int bodyTop = title.bottom() + 4;
        int bodyBottom = footer.y() - 4;
        int bodyHeight = Math.max(1, bodyBottom - bodyTop);

        int keyWidth = Math.max(24, Math.min(KEY_WIDTH, (innerW - 2 * GAP) / 3));
        int keyHeight = Math.max(MIN_KEY_HEIGHT, Math.min(KEY_HEIGHT, (bodyHeight - 4 * GAP - 4) / 5));
        int controlsWidth = 3 * keyWidth + 2 * GAP;
        int controlsHeight = 5 * keyHeight + 4 * GAP + 4;

        Optional<Rect> preview = Optional.empty();
        int controlsX = innerX + (innerW - controlsWidth) / 2;
        int controlsY = bodyTop + Math.max(0, (bodyHeight - controlsHeight) / 2);
        if (withPreview) {
            int sideWidth = innerW - controlsWidth - 2 * PAD;
            int sideHeight = Math.min(bodyHeight, sideWidth * 9 / 16);
            int stackedHeight = bodyHeight - controlsHeight - PAD;
            int stackedWidth = Math.min(innerW, stackedHeight * 16 / 9);
            if (sideWidth >= MIN_PREVIEW_WIDTH && sideHeight * 16 / 9 >= MIN_PREVIEW_WIDTH) {
                int previewWidth = sideHeight * 16 / 9;
                int previewHeight = previewWidth * 9 / 16;
                preview = Optional.of(new Rect(innerX, bodyTop + (bodyHeight - previewHeight) / 2, previewWidth,
                        previewHeight));
                controlsX = innerX + innerW - controlsWidth;
            } else if (stackedWidth >= MIN_PREVIEW_WIDTH) {
                int previewHeight = stackedWidth * 9 / 16;
                preview = Optional.of(new Rect(innerX + (innerW - stackedWidth) / 2, bodyTop, stackedWidth,
                        previewHeight));
                controlsY = bodyTop + previewHeight + PAD;
            }
        }

        Map<ViewerControl, Rect> keys = new EnumMap<>(ViewerControl.class);
        int column0 = controlsX;
        int column1 = controlsX + keyWidth + GAP;
        int column2 = controlsX + 2 * (keyWidth + GAP);
        int row0 = controlsY;
        int row1 = row0 + keyHeight + GAP;
        int row2 = row1 + keyHeight + GAP;
        int row3 = row2 + keyHeight + GAP + 4;
        int row4 = row3 + keyHeight + GAP;
        keys.put(ViewerControl.UP, new Rect(column0, row0, keyWidth, keyHeight));
        keys.put(ViewerControl.FWD, new Rect(column1, row0, keyWidth, keyHeight));
        keys.put(ViewerControl.CHASE, new Rect(column2, row0, keyWidth, keyHeight));
        keys.put(ViewerControl.PORT, new Rect(column0, row1, keyWidth, keyHeight));
        keys.put(ViewerControl.STBD, new Rect(column2, row1, keyWidth, keyHeight));
        keys.put(ViewerControl.DOWN, new Rect(column0, row2, keyWidth, keyHeight));
        keys.put(ViewerControl.AFT, new Rect(column1, row2, keyWidth, keyHeight));
        keys.put(ViewerControl.TRACK, new Rect(column0, row3, 2 * keyWidth + GAP, keyHeight));
        keys.put(ViewerControl.RESET, new Rect(column2, row3, keyWidth, keyHeight));
        int half = (controlsWidth - GAP) / 2;
        keys.put(ViewerControl.ZOOM_OUT, new Rect(column0, row4, half, keyHeight));
        keys.put(ViewerControl.ZOOM_IN, new Rect(column0 + half + GAP, row4, controlsWidth - half - GAP, keyHeight));
        Rect ship = new Rect(column1, row1, keyWidth, keyHeight);
        return new ViewerPanelLayout(area, title, preview, keys, ship, footer);
    }

    /**
     * The area a console page gives the viewer panel: the page less a small margin. The Captain's Viewer
     * page is the Master Systems Display's viewport.
     *
     * @param page the page
     * @return the panel's area
     */
    public static Rect pageArea(Rect page) {
        Objects.requireNonNull(page, "page");
        return new Rect(page.x() + 4, page.y() + 2, Math.max(1, page.width() - 8), Math.max(1, page.height() - 4));
    }

    /** The viewscreen console's heading strip, above its panel: its title and FULL VIEW key. */
    public static final int CONSOLE_HEADING = 18;

    /**
     * Where the viewscreen console's whole window sits on a GUI of a given size: as wide as the screen
     * allows up to 460, as tall up to 250, centred across and set a little high so the ship-alert strip
     * fits under it. Its viewer panel is {@link #ofConsole}.
     *
     * @param guiWidth the GUI's scaled width
     * @param guiHeight the GUI's scaled height
     * @return the console's window
     */
    public static Rect consoleWindow(int guiWidth, int guiHeight) {
        int width = Math.max(200, Math.min(460, guiWidth - 16));
        int height = Math.max(150, Math.min(250, guiHeight - 60));
        // AbstractContainerScreen centres its image across; the console sets its own top.
        return new Rect((guiWidth - width) / 2, Math.max(4, (guiHeight - height - 44) / 2), width, height);
    }

    /**
     * The viewscreen console's viewer panel: its window below the heading strip.
     *
     * @param guiWidth the GUI's scaled width
     * @param guiHeight the GUI's scaled height
     * @return the panel's layout, with a preview where there is room
     */
    public static ViewerPanelLayout ofConsole(int guiWidth, int guiHeight) {
        Rect window = consoleWindow(guiWidth, guiHeight);
        return of(window.x(), window.y() + CONSOLE_HEADING, window.width(), window.height() - CONSOLE_HEADING, true);
    }

    /**
     * The key under a point.
     *
     * @param px a GUI x
     * @param py a GUI y
     * @return the key, empty when the point is on none
     */
    public Optional<ViewerControl> keyAt(double px, double py) {
        for (Map.Entry<ViewerControl, Rect> entry : keys.entrySet()) {
            if (entry.getValue().contains(px, py)) {
                return Optional.of(entry.getKey());
            }
        }
        return Optional.empty();
    }

    /**
     * The smallest rectangle the controls need at full size, for a host sizing its page.
     *
     * @return width then height, padding included
     */
    public static int[] preferredControlsSize() {
        return new int[] {3 * KEY_WIDTH + 2 * GAP + 2 * PAD,
            5 * KEY_HEIGHT + 4 * GAP + 4 + 2 * LINE + 8 + 2 * PAD};
    }
}
