package dev.voidcraft.client.orientation;

import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Where the orientation dialog draws: a compass rose around the block, the sentence under it, and
 * Close.
 *
 * <p>The rose is the same shape as the main viewer's hull keys, seen from above with the bow up.
 * South (bow, forward) sits above the block, north (stern) below it, east (port, the helmsman's
 * left) to its left and west (starboard) to its right. Up (dorsal) and down (ventral) take the
 * corners beside bow and stern, and only when that block can face them. Every rectangle is inside
 * the panel, and no key shares a pixel with the block, the sentence, or another key
 * ({@code OrientationLayoutTest}).
 *
 * <p>The panel is 312 by 224, which still fits Minecraft's smallest GUI, 320 by 240.
 */
public final class OrientationLayout {

    /** The panel's width. */
    public static final int WIDTH = 312;

    /** Inset from the panel border to its content. */
    public static final int PAD = 8;

    /** The gap between two keys, and between a key and the block. */
    public static final int GAP = 4;

    /** A side key's width: wide enough for "Starboard". */
    public static final int SIDE_W = 88;

    /** The block's well, and the bow and stern keys, which share its width. */
    public static final int CENTER_W = 112;

    /** Bow and stern, tall enough for a name and the word under it. */
    public static final int TOP_H = 26;

    /** The block's well. */
    public static final int MID_H = 72;

    /** Port and starboard, beside the well. */
    public static final int SIDE_H = 28;

    /** Pixels kept clear either side of a key's label. */
    public static final int LABEL_PAD = 4;

    /** The sentence under the rose: three lines of the default font. */
    public static final int MEANING_H = 28;

    /** Close, at the foot of the panel. */
    public static final int CLOSE_W = 64;

    /** Close's height. */
    public static final int CLOSE_H = 16;

    /** Where the rose starts, under the title and the hint. */
    public static final int ROSE_TOP = 32;

    /** How wide the title may be before the block's name. */
    public static final int TITLE_W = 128;

    private final int height;
    private final Rect title;
    private final Rect blockName;
    private final Rect subtitle;
    private final Rect preview;
    private final Map<Rose, Rect> slots;
    private final Set<Rose> offered;
    private final Rect meaning;
    private final Rect footer;
    private final Rect close;

    private OrientationLayout(int height, Rect title, Rect blockName, Rect subtitle, Rect preview,
            Map<Rose, Rect> slots, Set<Rose> offered, Rect meaning, Rect footer, Rect close) {
        this.height = height;
        this.title = title;
        this.blockName = blockName;
        this.subtitle = subtitle;
        this.preview = preview;
        this.slots = Map.copyOf(slots);
        this.offered = Set.copyOf(offered);
        this.meaning = meaning;
        this.footer = footer;
        this.close = close;
    }

    /**
     * The dialog for one block's allowed sides.
     *
     * @param offered the sides the block can face
     * @return the layout; a side the block cannot face has no key
     */
    public static OrientationLayout of(Set<Rose> offered) {
        Objects.requireNonNull(offered, "offered");
        int col0 = PAD;
        int col1 = PAD + SIDE_W + GAP;
        int col2 = col1 + CENTER_W + GAP;
        int row0 = ROSE_TOP;
        int row1 = row0 + TOP_H + GAP;
        int row2 = row1 + MID_H + GAP;
        int sideY = row1 + (MID_H - SIDE_H) / 2;
        Map<Rose, Rect> slots = new EnumMap<>(Rose.class);
        slots.put(Rose.UP, new Rect(col0, row0, SIDE_W, TOP_H));
        slots.put(Rose.SOUTH, new Rect(col1, row0, CENTER_W, TOP_H));
        slots.put(Rose.EAST, new Rect(col0, sideY, SIDE_W, SIDE_H));
        slots.put(Rose.WEST, new Rect(col2, sideY, SIDE_W, SIDE_H));
        slots.put(Rose.DOWN, new Rect(col0, row2, SIDE_W, TOP_H));
        slots.put(Rose.NORTH, new Rect(col1, row2, CENTER_W, TOP_H));
        Rect preview = new Rect(col1, row1, CENTER_W, MID_H);
        Rect title = new Rect(PAD, PAD, TITLE_W, 9);
        Rect blockName = new Rect(PAD + TITLE_W + GAP, PAD, WIDTH - PAD - (PAD + TITLE_W + GAP), 9);
        Rect subtitle = new Rect(PAD, 19, WIDTH - 2 * PAD, 9);
        int meaningY = row2 + TOP_H + GAP;
        Rect meaning = new Rect(PAD, meaningY, WIDTH - 2 * PAD, MEANING_H);
        Rect close = new Rect(WIDTH - PAD - CLOSE_W, meaning.bottom() + GAP, CLOSE_W, CLOSE_H);
        Rect footer = new Rect(PAD, close.y() + 4, close.x() - GAP - PAD, 9);
        EnumSet<Rose> shown = EnumSet.noneOf(Rose.class);
        shown.addAll(offered);
        return new OrientationLayout(close.bottom() + PAD, title, blockName, subtitle, preview, slots, shown,
                meaning, footer, close);
    }

    /**
     * Whether a click on a side may be sent.
     *
     * <p>While placing, the side the block would already face is a real choice: it is how the block
     * gets placed that way. On a block that is already down, that side does nothing, because the
     * block faces it.
     *
     * @param placing whether the dialog is open before the block is placed
     * @param current whether this side is the one the server last named
     * @return true when the key takes a click
     */
    public static boolean accepts(boolean placing, boolean current) {
        return placing || !current;
    }

    /**
     * The two lines of a side's name. {@code Bow (forward)} is {@code Bow} over {@code forward};
     * a name with no parenthesis, such as {@code North}, is one line.
     *
     * @param sideLabel the side's full name
     * @return the line on the key, then the smaller line under it (empty when there is none)
     */
    public static String[] cardLines(String sideLabel) {
        String label = sideLabel == null ? "" : sideLabel;
        int open = label.lastIndexOf(" (");
        if (open > 0 && label.endsWith(")")) {
            return new String[] {label.substring(0, open), label.substring(open + 2, label.length() - 1)};
        }
        return new String[] {label, ""};
    }

    /** @return the panel's height */
    public int height() {
        return height;
    }

    /** @return the title */
    public Rect title() {
        return title;
    }

    /** @return the block's name, to the right of the title */
    public Rect blockName() {
        return blockName;
    }

    /** @return the hint under the title */
    public Rect subtitle() {
        return subtitle;
    }

    /** @return the block's well */
    public Rect preview() {
        return preview;
    }

    /**
     * The key for one offered side.
     *
     * @param side the side
     * @return its key, or empty when this block cannot face that way
     */
    public Optional<Rect> key(Rose side) {
        return offered.contains(side) ? Optional.of(slots.get(side)) : Optional.empty();
    }

    /** @return a key for every side this block can face */
    public Map<Rose, Rect> keys() {
        Map<Rose, Rect> shown = new EnumMap<>(Rose.class);
        for (Rose side : offered) {
            shown.put(side, slots.get(side));
        }
        return shown;
    }

    /** @return the sentence under the rose */
    public Rect meaning() {
        return meaning;
    }

    /** @return the axes hint, to the left of Close */
    public Rect footer() {
        return footer;
    }

    /** @return Close */
    public Rect close() {
        return close;
    }

    /**
     * The arrow drawn in the well, from its centre toward this side's key, stopping inside the well.
     *
     * @param side the side the arrow indicates
     * @return the arrow, in panel pixels; a point when the side has no slot
     */
    public Arrow arrowToward(Rose side) {
        Rect slot = slots.get(side);
        int cx = preview.x() + preview.width() / 2;
        int cy = preview.y() + preview.height() / 2;
        if (slot == null) {
            return new Arrow(cx, cy, cx, cy);
        }
        double dx = slot.x() + slot.width() / 2.0 - cx;
        double dy = slot.y() + slot.height() / 2.0 - cy;
        double len = Math.hypot(dx, dy);
        if (len < 1) {
            return new Arrow(cx, cy, cx, cy);
        }
        double reach = Math.min(len, Math.min(preview.width(), preview.height()) / 2.0 - 10);
        int x1 = cx + (int) Math.round(dx / len * reach);
        int y1 = cy + (int) Math.round(dy / len * reach);
        return new Arrow(cx, cy, x1, y1);
    }

    /**
     * An arrow inside the well.
     *
     * @param x0 its tail
     * @param y0 its tail
     * @param x1 its head
     * @param y1 its head
     */
    public record Arrow(int x0, int y0, int x1, int y1) {
    }
}
