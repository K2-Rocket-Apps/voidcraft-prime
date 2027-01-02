package dev.voidcraft.client.schematic;

import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Where everything on the Captain's second console goes: the ship on her light table in the middle, the seven status
 * chips at her left, the card at her right, the ten pages along the top and the display's own keys along the foot.
 *
 * <p>It is laid out in the holo consoles' units ({@link HoloLayout}), scaled by {@link #dot}, one dot of their bitmap
 * lettering, so every console in the new look keeps the same proportions at any window size. {@link #display()} gives
 * the same places in GUI pixels, as the first console's own layout type, so both consoles answer the mouse, the
 * keyboard and the gamepad through the same code.
 *
 * @param window the window in units
 * @param gui GUI pixels to one unit
 * @param dot units to one dot of the lettering
 * @param full whether the ship has the whole body: no chips and no card
 * @param title the console's name
 * @param pages the ten pages' tabs, left to right: one a mode, then the Viewer's, then the crew's
 * @param header the strip over the ship: the display's name and the ship's condition
 * @param table where the hologram may draw
 * @param stage where the ship is fitted, inside the table
 * @param chips the seven status chips, top to bottom; none in the full view
 * @param card the mode's card; none in the full view
 * @param drones the drone console's key
 * @param authorize AUTHORIZE INVOLUNTARY TRANSPORT
 * @param foot the key row's plate
 * @param keys the keys along the foot, one a {@link Key}
 */
public record CaptainHoloLayout(HoloLayout window, double gui, double dot, boolean full, Box title, List<Box> pages,
        Box header, Box table, Box stage, List<Box> chips, Optional<Box> card, Box drones, Box authorize, Box foot,
        List<Box> keys) {

    /** The keys along the foot, in order. */
    public enum Key {
        /** The page before this one. */
        PREVIOUS,
        /** The page after this one. */
        NEXT,
        /** Back to the whole ship. */
        OVERVIEW,
        /** Opens or closes the interior cutaway. */
        CUTAWAY,
        /** The cutaway one deck up. */
        DECK_UP,
        /** The cutaway one deck down. */
        DECK_DOWN,
        /** The ship alone, without the chips and the card. */
        FULL_VIEW,
        /** The first Captain's console. */
        CLASSIC
    }

    private static final int PAGES = SystemsDisplayMode.values().length + 2;
    private static final int CHIPS = SystemsDisplayMode.values().length - 1;

    public CaptainHoloLayout {
        Objects.requireNonNull(window, "window");
        pages = List.copyOf(pages);
        chips = List.copyOf(chips);
        keys = List.copyOf(keys);
        Objects.requireNonNull(card, "card");
    }

    /**
     * The layout for a window.
     *
     * @param pixelWidth the framebuffer's width
     * @param pixelHeight its height
     * @param guiScale framebuffer pixels to one GUI pixel
     * @param full whether the ship has the whole body
     * @return where everything goes
     */
    public static CaptainHoloLayout of(int pixelWidth, int pixelHeight, double guiScale, boolean full) {
        HoloLayout window = HoloLayout.of(pixelWidth, pixelHeight, guiScale);
        double k = dot(window);
        int w = window.width();
        int h = window.height();
        int edge = u(k, 5);
        int gap = u(k, 3);
        int bar = u(k, 22);
        Box title = new Box(edge, 0, u(k, 66), bar);

        List<Box> pages = new ArrayList<>();
        int from = title.right() + u(k, 3);
        int across = w - edge - from + gap;
        for (int i = 0; i < PAGES; i++) {
            int left = from + across * i / PAGES;
            pages.add(new Box(left, u(k, 3), from + across * (i + 1) / PAGES - gap - left, bar - u(k, 6)));
        }

        int footHeight = u(k, 24);
        Box foot = new Box(edge, h - footHeight - u(k, 3), w - 2 * edge, footHeight);
        int count = Key.values().length;
        List<Box> keys = new ArrayList<>();
        int inner = foot.w() - 2 * gap + gap;
        for (int i = 0; i < count; i++) {
            int left = foot.x() + gap + inner * i / count;
            keys.add(new Box(left, foot.y() + gap, foot.x() + gap + inner * (i + 1) / count - gap - left,
                    foot.h() - 2 * gap));
        }

        int top = bar + u(k, 3);
        int bottom = foot.y() - gap;
        int cardWidth = Math.max(u(k, 200), Math.min(u(k, 270), (int) Math.round(w * 0.335)));
        Optional<Box> card = full ? Optional.empty()
                : Optional.of(new Box(w - edge - cardWidth, top, cardWidth, bottom - top));
        int right = card.map(c -> c.x() - gap).orElse(w - edge);
        Box header = new Box(edge, top, right - edge, u(k, 15));
        int under = header.bottom() + gap;
        int keyHeight = u(k, 13);
        int last = bottom - keyHeight;
        Box drones = new Box(edge, last, u(k, 92), keyHeight);
        int authorizeWidth = Math.min(u(k, 204), right - drones.right() - 2 * gap);
        Box authorize = new Box(right - authorizeWidth, last, authorizeWidth, keyHeight);

        int ends = last - gap;
        List<Box> chips = new ArrayList<>();
        int chipWidth = u(k, 92);
        if (!full) {
            int chipHeight = Math.min(u(k, 38), (ends - under - (CHIPS - 1) * gap) / CHIPS);
            int y = under + (ends - under - CHIPS * chipHeight - (CHIPS - 1) * gap) / 2;
            for (int i = 0; i < CHIPS; i++) {
                chips.add(new Box(edge, y, chipWidth, chipHeight));
                y += chipHeight + gap;
            }
        }
        // The light goes under the chips, so the table has no hard edge beside them; she is fitted clear of them.
        Box table = new Box(0, header.bottom(), right + (full ? edge : gap), last - header.bottom());
        int stageLeft = full ? edge : edge + chipWidth + gap;
        Box stage = new Box(stageLeft, under, right - stageLeft, ends - under);
        return new CaptainHoloLayout(window, window.unit() / guiScale, k, full, title, pages, header, table, stage,
                chips, card, drones, authorize, foot, keys);
    }

    /** The holo consoles' scale: whole dots where the window has room for them, and never wider than the window. */
    private static double dot(HoloLayout window) {
        double unit = window.unit();
        int w = window.width();
        int h = window.height();
        double possible = Math.min(w * unit / 600, h * unit / 280);
        if (w <= h * 1.12 || possible < 1.34) {
            return Math.min(w / 600.0, h / 325.0);
        }
        double whole = Math.floor(possible + .02);
        return (possible / whole > 1.32 ? possible : whole) / unit;
    }

    private static int u(double dot, double dots) {
        return (int) Math.round(dot * dots);
    }

    /**
     * @param key a key along the foot
     * @return where it is, in units
     */
    public Box key(Key key) {
        return keys.get(key.ordinal());
    }

    /**
     * @param box a place in units
     * @return the same place in GUI pixels
     */
    public Rect gui(Box box) {
        int x = (int) Math.round(box.x() * gui);
        int y = (int) Math.round(box.y() * gui);
        return new Rect(x, y, Math.max(0, (int) Math.round(box.right() * gui) - x),
                Math.max(0, (int) Math.round(box.bottom() * gui) - y));
    }

    /**
     * How large the labels pinned to the ship are written, against the game's own font. They take whole pixels where
     * the lettering around them is two pixels to a dot or more, a little smaller than it, so the longest still fits
     * beside her; on a smaller window they are the lettering's own size.
     *
     * @return the size, 1 for the font's own
     */
    public double labels() {
        double pixels = dot * window.unit();
        return (pixels < 2.0 ? pixels : Math.floor(pixels + 0.02)) * gui / window.unit();
    }

    /** @return the glass a page without the ship stands on: the Viewer's controls and the crew's roster */
    public Box desk() {
        int gap = u(dot, 3);
        int top = header.bottom() + gap;
        return new Box(header.x(), top, header.w(), drones.y() - gap - top);
    }

    /** @return the layout of a page with the ship, in GUI pixels, as the first console's own type */
    public SystemsDisplayLayout display() {
        return display(true);
    }

    /**
     * @param ship whether the page shows the ship, which has the whole table; any other page keeps inside its desk
     * @return the same layout in GUI pixels, as the first console's own type
     */
    public SystemsDisplayLayout display(boolean ship) {
        int edge = u(dot, 5);
        Box desk = desk();
        Box inside = new Box(desk.x() + edge, desk.y() + edge, desk.w() - 2 * edge, desk.h() - 2 * edge);
        List<Rect> tabs = pages.stream().map(this::gui).toList();
        int modes = SystemsDisplayMode.values().length;
        return new SystemsDisplayLayout(gui(new Box(0, 0, window.width(), window.height())),
                gui(new Box(0, 0, window.width(), pages.get(0).bottom())), gui(ship ? table : inside), gui(stage),
                chips.stream().map(this::gui).toList(), card.map(this::gui), tabs.subList(0, modes), tabs.get(modes),
                tabs.get(modes + 1));
    }
}
