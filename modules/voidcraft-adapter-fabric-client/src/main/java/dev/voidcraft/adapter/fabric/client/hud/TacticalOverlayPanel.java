package dev.voidcraft.adapter.fabric.client.hud;

import dev.voidcraft.adapter.fabric.client.sensor.ContactPlotPanel;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.OverlayFrame;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.OverlayListing;
import dev.voidcraft.client.hud.OverlayMark;
import dev.voidcraft.client.hud.OverlayTagStacker;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.lock.LockPalette;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.network.chat.Component;

/**
 * Issue #216: draws one {@link OverlayFrame} of the conformal overlay in 2D over a viewport rectangle.
 *
 * <p>It decides nothing. Which contacts get a mark, what shape, where, how large, what colour and what
 * is attached is {@link TacticalOverlay}'s; this class turns each decided mark into rectangles and
 * text on a {@link Surface}, and stacks the tags so none collide ({@link OverlayTagStacker}). The lock
 * ring is the lock component's own ({@link Surface#lockRing}), so no ring animation exists twice.
 *
 * <p>What each shape looks like, and so what it tells the crew:
 * <ul>
 *   <li><b>Bracket</b> — four corners around the believed position, as far apart as the seat's own
 *       uncertainty. A loose fix is drawn in dots rather than lines, a stale one dashed; the designated
 *       target's corners are doubled and marked with ticks in the selection colour.</li>
 *   <li><b>Strobe</b> — the bearing sector's two edges as dotted lines through the whole view, and no
 *       box.</li>
 *   <li><b>Chevron</b> — an arrowhead on the view's edge pointing the way to turn; solid for a believed
 *       position, hollow for a bearing alone, doubled when the contact is behind.</li>
 *   <li><b>Lead pip</b> — a small diamond where to aim, joined to its bracket by a dotted line.</li>
 * </ul>
 *
 * <p><b>Cost.</b> Every piece of text is built when what it says changes — the listing once per
 * report, a tag when its own values change — and kept in {@link Prepared}; a frame whose tags say what
 * they said last frame builds none. Drawing is O(marks) plus the fixed jamming wash, and the caller
 * draws it in one managed batch.
 */
public final class TacticalOverlayPanel {

    /** One text line's height. */
    public static final int LINE = 10;

    /** The text column's width, at the top right of the view. */
    public static final int TEXT_WIDTH = 270;

    /** Padding around the text column's backing. */
    private static final int PAD = 3;

    private static final int TEXT_BACKING = 0xA0101820;
    private static final int NOISE = 0x90C0D0E0;
    private static final int CHEVRON_ARM = 7;
    private static final int PIP_REACH = 3;
    private static final int SELECTION_TICK = 4;

    /** The largest lock ring drawn around a bracket: 32 segments still read as a ring at this size. */
    static final int MAX_RING_RADIUS = 28;

    /** The lock ring around a chevron. */
    private static final int CHEVRON_RING_RADIUS = 11;

    /** The most contacts the text alternative lists before it says how many more there are. */
    static final int MAX_LISTED = 12;

    private TacticalOverlayPanel() {
    }

    /** What the overlay draws onto: rectangles, text, and the shared lock ring. */
    public interface Surface extends ContactPlotPanel.TextFit {

        /**
         * Fills a rectangle.
         *
         * @param left the left edge
         * @param top the top edge
         * @param right the right edge, exclusive
         * @param bottom the bottom edge, exclusive
         * @param argb the colour
         */
        void fill(int left, int top, int right, int bottom, int argb);

        /**
         * Draws one line of text.
         *
         * @param text the line
         * @param x the left edge
         * @param y the top edge
         * @param argb the colour
         */
        void text(Component text, int x, int y, int argb);

        /**
         * Draws the shared lock component's ring around a point, at a given radius.
         *
         * @param centreX the centre
         * @param centreY the centre
         * @param radius the settled radius
         * @param track the lock
         * @param tick the client tick
         * @param config the viewer's accessibility settings
         */
        void lockRing(int centreX, int centreY, int radius, LockTracker.Track track, long tick,
                AccessibilityConfig config);
    }

    /**
     * Every piece of text the overlay draws, built when it changes and kept between frames.
     */
    public static final class Prepared {

        private final OverlayContacts contacts;
        private final boolean textAlternatives;
        private final Component caption;
        private final Component none;
        private final Component jammed;
        private final List<Component> listing;
        /** The heading and one line per contact held: what the listing would be with room for all. */
        private final int listingTotal;
        private final Component[] tags = new Component[OverlayFrame.DRAW_CAP];
        private final long[] tagKeys = new long[OverlayFrame.DRAW_CAP];
        private final ContactToken[] tagTokens = new ContactToken[OverlayFrame.DRAW_CAP];
        private final int[] tagWidths = new int[OverlayFrame.DRAW_CAP];
        private Component hidden;
        private int hiddenCount = -1;
        private Component more;
        private int moreCount = -1;

        private Prepared(OverlayContacts contacts, boolean textAlternatives, Surface surface) {
            this.contacts = contacts;
            this.textAlternatives = textAlternatives;
            this.caption = surface.clip(Component.translatable(OverlayKeys.CAPTION), TEXT_WIDTH);
            this.none = Component.translatable(OverlayKeys.NONE);
            InterferenceBand band = contacts.jamming().band();
            this.jammed = band == InterferenceBand.NONE ? Component.empty() : surface.clip(
                    Component.translatable(OverlayKeys.JAMMED,
                            Component.translatable("voidcraft.ewar.band." + band.name().toLowerCase(Locale.ROOT))),
                    TEXT_WIDTH);
            this.listing = textAlternatives ? listingOf(contacts, surface) : List.of();
            this.listingTotal = textAlternatives ? contacts.contacts().size() + 1 : 0;
        }

        /** @return how many lines the text alternative has, heading included; zero when it is off */
        public int listingLines() {
            return listing.size();
        }
    }

    /**
     * Keeps a previous {@link Prepared} while it still says the right thing, or builds a new one.
     *
     * @param previous what the last frame used, or null
     * @param contacts the decoded report
     * @param config the viewer's accessibility settings
     * @param surface what text is measured with
     * @return text for this frame
     */
    public static Prepared prepare(Prepared previous, OverlayContacts contacts, AccessibilityConfig config,
            Surface surface) {
        Objects.requireNonNull(contacts, "contacts");
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(surface, "surface");
        if (previous != null && previous.contacts == contacts
                && previous.textAlternatives == config.textAlternatives()) {
            return previous;
        }
        return new Prepared(contacts, config.textAlternatives(), surface);
    }

    /**
     * Draws one frame.
     *
     * @param surface what to draw onto
     * @param left the viewport's left edge
     * @param top the viewport's top edge
     * @param width the viewport's width, the same the frame's view was built with
     * @param height the viewport's height
     * @param frame the decided marks
     * @param prepared the text, from {@link #prepare}
     * @param locks this seat's own lock tracker, for the rings
     * @param tick the client tick
     * @param config the viewer's accessibility settings
     */
    public static void render(Surface surface, int left, int top, int width, int height, OverlayFrame frame,
            Prepared prepared, LockTracker locks, long tick, AccessibilityConfig config) {
        drawNoise(surface, left, top, width, height, frame);
        // The text column goes down first, so every mark is drawn over it rather than under its backing,
        // and its rectangle is kept free of tags.
        int columnBottom = drawText(surface, left, top, width, height, frame, prepared, config);
        drawMarks(surface, left, top, frame, locks, tick, config);
        drawTags(surface, left, top, width, height, frame, prepared, columnLeft(width) - PAD, columnBottom);
    }

    /**
     * Draws one frame without the text column: the compact form a viewscreen's picture carries, whose
     * caller draws its own status strip across the top of the view. Tags keep clear of that strip.
     *
     * @param surface what to draw onto
     * @param left the viewport's left edge
     * @param top the viewport's top edge
     * @param width the viewport's width, the same the frame's view was built with
     * @param height the viewport's height
     * @param frame the decided marks
     * @param prepared the text, from {@link #prepare}
     * @param locks the lock tracker the rings are drawn from
     * @param tick the client tick
     * @param config the viewer's accessibility settings
     * @param reservedTop how many pixels at the top of the view the caller's strip occupies
     */
    public static void renderCompact(Surface surface, int left, int top, int width, int height, OverlayFrame frame,
            Prepared prepared, LockTracker locks, long tick, AccessibilityConfig config, int reservedTop) {
        drawNoise(surface, left, top, width, height, frame);
        drawMarks(surface, left, top, frame, locks, tick, config);
        drawTags(surface, left, top, width, height, frame, prepared, 0, Math.max(0, reservedTop));
    }

    private static void drawMarks(Surface surface, int left, int top, OverlayFrame frame, LockTracker locks,
            long tick, AccessibilityConfig config) {
        for (int index = 0; index < frame.size(); index++) {
            OverlayMark mark = frame.mark(index);
            int colour = LockPalette.scaleAlpha(mark.argb(), mark.opacity());
            switch (mark.kind()) {
                case BRACKET -> drawBracket(surface, left, top, mark, colour, config);
                case STROBE -> drawStrobe(surface, left, top, mark, colour);
                case CHEVRON -> drawChevron(surface, left, top, mark, colour, config);
                default -> throw new IllegalStateException("unhandled mark kind " + mark.kind());
            }
            if (mark.pip()) {
                drawPip(surface, left, top, mark, colour);
            }
            if (mark.lockOrNull() != null && mark.lockOrNull() != LockState.UNLOCKED) {
                LockTracker.Track track = trackOf(locks, mark.token());
                if (track != null) {
                    // Around a bracket, just outside it; never so large that 32 segments stop reading as a ring.
                    int radius = mark.kind() == OverlayMark.Kind.BRACKET
                            ? Math.min(MAX_RING_RADIUS, (int) Math.round(mark.halfSize()) + 5)
                            : CHEVRON_RING_RADIUS;
                    surface.lockRing(left + (int) Math.round(mark.x()), top + (int) Math.round(mark.y()), radius,
                            track, tick, config);
                }
            }
        }
    }

    /** Where the text column starts, relative to the viewport. */
    private static int columnLeft(int width) {
        return Math.max(0, width - TEXT_WIDTH - PAD);
    }

    // ------------------------------------------------------------------------------------------ marks

    private static void drawBracket(Surface surface, int left, int top, OverlayMark mark, int colour,
            AccessibilityConfig config) {
        int cx = left + (int) Math.round(mark.x());
        int cy = top + (int) Math.round(mark.y());
        int half = Math.max(1, (int) Math.round(mark.halfSize()));
        int arm = Math.max(3, half / 2);
        // A loose fix is drawn in dots, a stale one dashed: the box says how much to trust it.
        // A bracket seen through something solid is broken as a stale one is, as well as faint: it says
        // where the contact is believed to be, not that it is in sight.
        boolean broken = mark.dashed() || mark.occluded();
        int on = mark.fuzzy() ? 1 : broken ? 2 : arm + 1;
        int off = mark.fuzzy() ? (broken ? 3 : 1) : broken ? 2 : 0;
        boolean selected = mark.emphasis() == OverlayMark.Emphasis.SELECTED;
        int thickness = selected ? 2 : 1;
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                int cornerX = cx + sx * half;
                int cornerY = cy + sy * half;
                horizontal(surface, cornerX, cornerX - sx * arm, cornerY, thickness, sy, on, off, colour);
                vertical(surface, cornerX, cornerY, cornerY - sy * arm, thickness, sx, on, off, colour);
            }
        }
        if (selected) {
            int tick = LockPalette.scaleAlpha(ConsolePalette.stateArgb(ConsoleState.SELECTED, config), mark.opacity());
            int reach = half + 3;
            surface.fill(cx - 1, cy - reach - SELECTION_TICK, cx + 1, cy - reach, tick);
            surface.fill(cx - 1, cy + reach, cx + 1, cy + reach + SELECTION_TICK, tick);
            surface.fill(cx - reach - SELECTION_TICK, cy - 1, cx - reach, cy + 1, tick);
            surface.fill(cx + reach, cy - 1, cx + reach + SELECTION_TICK, cy + 1, tick);
        }
    }

    /** A horizontal run of a corner, from {@code fromX} towards {@code toX}, thickened inwards. */
    private static void horizontal(Surface surface, int fromX, int toX, int y, int thickness, int outward, int on,
            int off, int colour) {
        int step = toX >= fromX ? 1 : -1;
        int length = Math.abs(toX - fromX) + 1;
        int top = outward < 0 ? y : y - thickness + 1;
        for (int along = 0; along < length; along++) {
            if (along % (on + off) >= on) {
                continue;
            }
            int x = fromX + along * step;
            surface.fill(x, top, x + 1, top + thickness, colour);
        }
    }

    /** A vertical run of a corner, from {@code fromY} towards {@code toY}, thickened inwards. */
    private static void vertical(Surface surface, int x, int fromY, int toY, int thickness, int outward, int on,
            int off, int colour) {
        int step = toY >= fromY ? 1 : -1;
        int length = Math.abs(toY - fromY) + 1;
        int leftEdge = outward < 0 ? x : x - thickness + 1;
        for (int along = 0; along < length; along++) {
            if (along % (on + off) >= on) {
                continue;
            }
            int y = fromY + along * step;
            surface.fill(leftEdge, y, leftEdge + thickness, y + 1, colour);
        }
    }

    private static void drawStrobe(Surface surface, int left, int top, OverlayMark mark, int colour) {
        // Dotted, and more sparsely for a stale bearing: a strobe says "somewhere along here".
        int spacing = mark.dashed() ? 6 : 3;
        if (mark.fromEdgeVisible()) {
            dotted(surface, left + mark.fromX1(), top + mark.fromY1(), left + mark.fromX2(), top + mark.fromY2(),
                    spacing, colour);
        }
        if (mark.toEdgeVisible()) {
            dotted(surface, left + mark.toX1(), top + mark.toY1(), left + mark.toX2(), top + mark.toY2(),
                    spacing, colour);
        }
    }

    private static void drawChevron(Surface surface, int left, int top, OverlayMark mark, int colour,
            AccessibilityConfig config) {
        double tipX = left + mark.x();
        double tipY = top + mark.y();
        double angle = mark.chevronAngle();
        drawArrowhead(surface, tipX, tipY, angle, mark.chevronPositional(), colour);
        if (mark.emphasis() == OverlayMark.Emphasis.SELECTED) {
            // The designated target off the edge of the view: framed in the selection colour, as its
            // bracket's ticks would be, so it is found at a glance among the other chevrons.
            int frame = LockPalette.scaleAlpha(ConsolePalette.stateArgb(ConsoleState.SELECTED, config), mark.opacity());
            int cx = (int) Math.round(tipX - Math.cos(angle) * CHEVRON_ARM / 2.0);
            int cy = (int) Math.round(tipY - Math.sin(angle) * CHEVRON_ARM / 2.0);
            int reach = (int) OverlayMark.CHEVRON_FOOTPRINT;
            surface.fill(cx - reach, cy - reach, cx + reach, cy - reach + 1, frame);
            surface.fill(cx - reach, cy + reach - 1, cx + reach, cy + reach, frame);
            surface.fill(cx - reach, cy - reach, cx - reach + 1, cy + reach, frame);
            surface.fill(cx + reach - 1, cy - reach, cx + reach, cy + reach, frame);
        }
        if (mark.chevronBehind()) {
            // Doubled: the contact is behind the eye, not merely beside the view.
            drawArrowhead(surface, tipX - Math.cos(angle) * 5.0, tipY - Math.sin(angle) * 5.0, angle,
                    mark.chevronPositional(), colour);
        }
    }

    private static void drawArrowhead(Surface surface, double tipX, double tipY, double angle, boolean solid,
            int colour) {
        double spread = Math.toRadians(150.0);
        if (solid) {
            // Filled: arms at several spreads close the head.
            for (int degrees = 140; degrees <= 160; degrees += 4) {
                arm(surface, tipX, tipY, angle + Math.toRadians(degrees), colour);
                arm(surface, tipX, tipY, angle - Math.toRadians(degrees), colour);
            }
            return;
        }
        arm(surface, tipX, tipY, angle + spread, colour);
        arm(surface, tipX, tipY, angle - spread, colour);
    }

    private static void arm(Surface surface, double tipX, double tipY, double direction, int colour) {
        for (int along = 0; along <= CHEVRON_ARM; along++) {
            int x = (int) Math.round(tipX + Math.cos(direction) * along);
            int y = (int) Math.round(tipY + Math.sin(direction) * along);
            surface.fill(x, y, x + 1, y + 1, colour);
        }
    }

    private static void drawPip(Surface surface, int left, int top, OverlayMark mark, int colour) {
        int px = left + (int) Math.round(mark.pipX());
        int py = top + (int) Math.round(mark.pipY());
        for (int step = 0; step <= PIP_REACH; step++) {
            int across = PIP_REACH - step;
            surface.fill(px - across, py - step, px - across + 1, py - step + 1, colour);
            surface.fill(px + across, py - step, px + across + 1, py - step + 1, colour);
            surface.fill(px - across, py + step, px - across + 1, py + step + 1, colour);
            surface.fill(px + across, py + step, px + across + 1, py + step + 1, colour);
        }
        surface.fill(px, py, px + 1, py + 1, colour);
        if (mark.kind() == OverlayMark.Kind.BRACKET) {
            dotted(surface, left + mark.x(), top + mark.y(), px, py, 4, LockPalette.scaleAlpha(colour, 0.6));
        }
    }

    private static void dotted(Surface surface, double x1, double y1, double x2, double y2, int spacing, int colour) {
        double length = Math.hypot(x2 - x1, y2 - y1);
        int dots = (int) Math.floor(length / spacing);
        for (int dot = 0; dot <= dots; dot++) {
            double through = dots == 0 ? 0.0 : dot / (double) dots;
            int x = (int) Math.round(x1 + (x2 - x1) * through);
            int y = (int) Math.round(y1 + (y2 - y1) * through);
            surface.fill(x, y, x + 1, y + 1, colour);
        }
    }

    private static void drawNoise(Surface surface, int left, int top, int width, int height, OverlayFrame frame) {
        for (int index = 0; index < frame.speckles(); index++) {
            int x = left + TacticalOverlay.speckle(frame.noiseSeed(), index, 0, width);
            int y = top + TacticalOverlay.speckle(frame.noiseSeed(), index, 1, height);
            surface.fill(x, y, x + 2, y + 1, NOISE);
        }
    }

    private static LockTracker.Track trackOf(LockTracker locks, ContactToken token) {
        for (int index = 0; index < locks.size(); index++) {
            LockTracker.Track track = locks.track(index);
            if (track.readout().contact().equals(token)) {
                return track;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------- text

    private static void drawTags(Surface surface, int left, int top, int width, int height, OverlayFrame frame,
            Prepared prepared, int columnLeft, int columnBottom) {
        for (int index = 0; index < frame.size(); index++) {
            OverlayMark mark = frame.mark(index);
            long key = tagKey(mark);
            if (prepared.tags[index] == null || prepared.tagKeys[index] != key
                    || !mark.token().equals(prepared.tagTokens[index])) {
                prepared.tags[index] = tagOf(mark);
                prepared.tagKeys[index] = key;
                prepared.tagTokens[index] = mark.token();
                prepared.tagWidths[index] = surface.width(prepared.tags[index]);
            }
        }
        OverlayTagStacker.stack(frame, prepared.tagWidths, LINE, width, height, columnLeft, 0, width, columnBottom);
        for (int index = 0; index < frame.size(); index++) {
            OverlayMark mark = frame.mark(index);
            if (mark.occluded() && mark.emphasis() != OverlayMark.Emphasis.SELECTED) {
                // Behind the hull, only the designated target keeps its words; the rest would be labels
                // floating over bulkheads.
                continue;
            }
            int colour = LockPalette.scaleAlpha(mark.argb(), Math.max(0.5, mark.opacity()));
            surface.text(prepared.tags[index], left + (int) Math.round(mark.tagX()),
                    top + (int) Math.round(mark.tagY()), colour);
        }
    }

    /**
     * Everything a tag says, folded into one number, so an unchanged tag is recognised without building
     * its text: the relation, the selection, the range as it would be worded, and the closing rate.
     */
    static long tagKey(OverlayMark mark) {
        IffRelation relation = mark.relationOrNull();
        long key = relation == null ? 7 : relation.ordinal();
        key = key * 2 + (mark.emphasis() == OverlayMark.Emphasis.SELECTED ? 1 : 0);
        key = key * 3 + mark.range().ordinal();
        long range = switch (mark.range()) {
            case METRES -> OverlayKeys.shownMetres(mark.rangeMetres());
            case BAND -> mark.rangeBucket() * 64L + mark.rangeBucketCount();
            case NONE -> 0L;
        };
        key = key * 4_000_000_000L + range;
        key = key * 2 + (mark.closing() ? 1 : 0);
        return key * 100_003L + (mark.closing() ? Math.round(mark.closingMetresPerSecond()) : 0L);
    }

    static Component tagOf(OverlayMark mark) {
        Component label = Component.translatable(
                mark.emphasis() == OverlayMark.Emphasis.SELECTED
                        ? OverlayKeys.TAG_LABEL_SELECTED
                        : OverlayKeys.TAG_LABEL,
                mark.token().value());
        Component relation = Component.translatable(OverlayKeys.relationKey(mark.relationOrNull()));
        Component range = switch (mark.range()) {
            case METRES -> Component.translatable(OverlayKeys.tagRangeKey(mark.rangeMetres()),
                    OverlayKeys.rangeValue(mark.rangeMetres()));
            case BAND -> Component.translatable(OverlayKeys.TAG_RANGE_BAND, mark.rangeBucket() + 1,
                    mark.rangeBucketCount());
            case NONE -> Component.empty();
        };
        Component closing = mark.closing()
                ? Component.translatable(OverlayKeys.closingKey(mark.closingMetresPerSecond()),
                        OverlayKeys.closingMagnitude(mark.closingMetresPerSecond()))
                : Component.empty();
        return Component.translatable(OverlayKeys.TAG, label, relation, range, closing);
    }

    /**
     * The text column at the top right: the caption, the jamming line, the hidden count, and the text
     * alternative, over a translucent backing.
     *
     * @return the column's bottom edge, relative to the viewport, which no tag may cross into
     */
    private static int drawText(Surface surface, int left, int top, int width, int height, OverlayFrame frame,
            Prepared prepared, AccessibilityConfig config) {
        int columnLeft = left + columnLeft(width);
        int y = top + PAD;
        int lines = 1 + (frame.interference() != InterferenceBand.NONE ? 1 : 0) + (frame.hidden() > 0 ? 1 : 0)
                + (prepared.contacts.contacts().isEmpty() ? 1 : 0);
        int room = Math.max(0, (height - 2 * PAD) / LINE - lines);
        int listed = Math.min(prepared.listing.size(), room);
        boolean more = listed < prepared.listingTotal;
        if (more && listed == room) {
            // The last line that fits says how many more there are instead of listing one of them.
            listed = Math.max(0, listed - 1);
        }
        int drawnLines = lines + listed + (more ? 1 : 0);
        surface.fill(columnLeft - PAD, y - PAD, columnLeft + TEXT_WIDTH + PAD, y + drawnLines * LINE + PAD,
                TEXT_BACKING);
        surface.text(prepared.caption, columnLeft, y, ConsolePalette.TEXT_INFO);
        y += LINE;
        if (frame.interference() != InterferenceBand.NONE) {
            surface.text(prepared.jammed, columnLeft, y, ConsolePalette.stateArgb(ConsoleState.WARNING, config));
            y += LINE;
        }
        if (frame.hidden() > 0) {
            if (prepared.hiddenCount != frame.hidden()) {
                prepared.hidden = Component.translatable(OverlayKeys.HIDDEN, frame.hidden());
                prepared.hiddenCount = frame.hidden();
            }
            surface.text(prepared.hidden, columnLeft, y, ConsolePalette.TEXT_PRIMARY);
            y += LINE;
        }
        if (prepared.contacts.contacts().isEmpty()) {
            surface.text(prepared.none, columnLeft, y, ConsolePalette.TEXT_PRIMARY);
            y += LINE;
        }
        for (int line = 0; line < listed; line++) {
            surface.text(prepared.listing.get(line), columnLeft, y, line == 0 ? ConsolePalette.TEXT_INFO
                    : ConsolePalette.TEXT_PRIMARY);
            y += LINE;
        }
        if (more) {
            if (prepared.moreCount != prepared.listingTotal - listed) {
                prepared.moreCount = prepared.listingTotal - listed;
                prepared.more = Component.translatable(OverlayKeys.LISTING_MORE, prepared.moreCount);
            }
            surface.text(prepared.more, columnLeft, y, ConsolePalette.TEXT_INFO);
            y += LINE;
        }
        return y - top + PAD;
    }

    /**
     * The text alternative: a heading and one line per contact, up to {@link #MAX_LISTED} contacts, every
     * one a translation key, each cut to the column. Past that, or past the room the view has, the last
     * line says how many more there are; the Tactical plot's legend pages every contact.
     */
    private static List<Component> listingOf(OverlayContacts contacts, Surface surface) {
        List<OverlayListing.Line> lines = OverlayListing.linesOf(contacts);
        List<Component> listing = new ArrayList<>(lines.size() + 1);
        listing.add(surface.clip(Component.translatable(OverlayKeys.LISTING_HEADING, lines.size()), TEXT_WIDTH));
        for (OverlayListing.Line line : lines) {
            if (listing.size() > MAX_LISTED) {
                break;
            }
            Component bearing = line.bearing()
                    ? Component.translatable(OverlayKeys.LISTING_BEARING, line.bearingFromDegrees(),
                            line.bearingToDegrees())
                    : Component.translatable(OverlayKeys.LISTING_NO_BEARING);
            Component range = line.ranged()
                    ? Component.translatable(OverlayKeys.LISTING_RANGE, line.rangeBucket() + 1, line.rangeBucketCount())
                    : Component.translatable(OverlayKeys.LISTING_NO_RANGE);
            Component lock = line.lock()
                    .map(state -> (Component) Component.translatable(
                            "voidcraft.lock.state." + state.name().toLowerCase(Locale.ROOT)))
                    .orElse(Component.translatable("voidcraft.plot.lock.none"));
            Component entry = Component.translatable(OverlayKeys.LISTING_LINE,
                    line.selected() ? Component.translatable(OverlayKeys.LISTING_SELECTED) : Component.empty(),
                    Component.translatable(OverlayKeys.LABEL, line.token().value()),
                    Component.translatable(line.relationKey()),
                    Component.translatable(line.shapeKey()),
                    bearing,
                    range,
                    lock,
                    Component.translatable(line.stateKey()));
            listing.add(surface.clip(entry, TEXT_WIDTH));
        }
        return listing;
    }
}
