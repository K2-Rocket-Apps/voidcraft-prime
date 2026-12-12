package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.sensor.ContactPlot;
import dev.voidcraft.client.sensor.ContactPlotLayout;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * Issue #164's tactical plot: a ship-centred, north-up picture of every contact this seat holds,
 * with a legend beside it.
 *
 * <p><b>It draws what the seat knows, not what is there.</b> The only data it is handed is a
 * {@link ContactPlot}, which {@code ContactPlotPresentation} decides from the seat's own {@code
 * ScienceProjection}, and the seat's own {@link LockTracker}, which is fed from the same report. A
 * contact is drawn as the region its disclosed bearing sector and range band span, stippled, and
 * widened further the looser the seat's own fix — never as a crisp point. A stale contact is drawn
 * in the stale colour and fades with age. An unidentified contact is drawn in the unknown-affiliation
 * colour with a question mark, never in a colour that would claim a side. The interference overlay
 * is scattered evenly over the whole plot, because the band names no direction.
 *
 * <p><b>Decoys.</b> Nothing here asks where a contact came from. There is no branch on anything but
 * the disclosed values in a {@link ContactPlot.Contact}, and those are what a decoy imitates, so a
 * decoy is drawn exactly as a ship with the same disclosed values would be.
 *
 * <p><b>Locks.</b> A locked contact is ringed by the one lock component's own ring
 * ({@link Surface#lockRing}, which is {@link LockIndicator#renderRing}), so the plot and the lock
 * row beneath it cannot disagree.
 *
 * <p><b>Cost.</b> Every {@link Component} is built by {@link #prepare} when the plot, the locks or
 * the viewer's settings change and kept on the returned {@link Prepared}; {@link #render} only
 * places them, so a frame costs a bounded number of fills per contact — at most
 * {@link ContactPlotLayout#MAX_ANGULAR_SAMPLES} by {@link ContactPlotLayout#MAX_RADIAL_SAMPLES}
 * stipples plus a marker — and allocates nothing. {@code ContactPlotPanelTest} measures both.
 *
 * <p>Every colour comes from {@link ConsolePalette}; every word is a translation key.
 */
public final class ContactPlotPanel {

    /** The plot's radius in scaled GUI pixels. */
    public static final int RADIUS = 44;

    /** Room around the disc for the compass letters. */
    static final int MARGIN = 9;

    /** The plot square's side. */
    public static final int PLOT_SIZE = 2 * (RADIUS + MARGIN);

    /** One line of text. */
    public static final int LINE = 10;

    /** Where the legend starts, from the panel's left edge. */
    public static final int LEGEND_X = PLOT_SIZE + 6;

    /** The panel's height when the legend is no taller than the plot and its caption. */
    public static final int PLOT_HEIGHT = PLOT_SIZE + LINE;

    /**
     * The most legend lines one page of the panel draws, heading and page line included. A picture
     * with more contacts than fit is split into pages, and every contact is on one of them: nothing a
     * contact discloses is left to the picture alone because the list ran out of room.
     */
    public static final int MAX_LEGEND_LINES = 16;

    /**
     * The widest a legend line may be; a longer one is cut short with an ellipsis rather than overrun.
     * With the plot beside it the panel is 418 scaled pixels, inside the 426 a 1280x720 window has
     * at GUI scale 3.
     */
    public static final int LEGEND_WIDTH = 300;

    /** Opacity of a region's stipple at full fade. */
    static final double STIPPLE_ALPHA = 0.6;

    /** Opacity of a range ring's dots. */
    static final double RING_ALPHA = 0.55;

    /** Opacity of an interference speckle. */
    static final double SPECKLE_ALPHA = 0.8;

    /** How far a text-alternative line is indented under its contact's row. */
    static final int DETAIL_INDENT = 6;

    static final String HEADING_KEY = "voidcraft.plot.heading";
    static final String CAPTION_KEY = "voidcraft.plot.caption";
    static final String NO_CONTACTS_KEY = "voidcraft.plot.no_contacts";
    static final String JAMMED_KEY = "voidcraft.plot.jammed";
    static final String UNKNOWN_KEY = "voidcraft.plot.unknown";
    static final String PAGE_KEY = "voidcraft.plot.page";
    static final String FACTS_KEY = "voidcraft.plot.facts";
    public static final String FACT_SEPARATOR_KEY = "voidcraft.plot.fact_separator";
    static final String FACTS_MORE_KEY = "voidcraft.plot.facts_more";
    static final String COMPACT_ROW_KEY = "voidcraft.plot.row.compact";
    static final String COMPACT_MORE_KEY = "voidcraft.plot.compact_more";

    /** The widest a compact legend line may be (ADR-0094): a short line beside the plot, nothing under it. */
    public static final int COMPACT_WIDTH = 150;

    private ContactPlotPanel() {
    }

    /** How wide text is, and how to cut it to a width: what {@link #prepare} needs to fit the legend. */
    public interface TextFit {

        /**
         * The width a line of text would take.
         *
         * @param text the line
         * @return its width in scaled pixels
         */
        int width(Component text);

        /**
         * The line cut short with an ellipsis so it fits, or the line itself when it already does.
         *
         * @param text the line
         * @param maxWidth the room
         * @return a line no wider than {@code maxWidth}
         */
        Component clip(Component text, int maxWidth);
    }

    /** What the panel draws onto: a filled rectangle, a line of text, and the shared lock ring. */
    public interface Surface extends TextFit {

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
         * Draws the shared lock component's ring around a point.
         *
         * @param centreX the centre
         * @param centreY the centre
         * @param track the lock
         * @param tick the client tick
         * @param config the viewer's accessibility settings
         */
        void lockRing(int centreX, int centreY, LockTracker.Track track, long tick, AccessibilityConfig config);
    }

    /**
     * Everything the panel draws that is not arithmetic, built once per change of its inputs.
     *
     * <p>Kept by the caller and handed back to {@link #prepare}, which returns it unchanged while
     * its plot, the lock readouts it was worded from, and the text-alternative setting still hold.
     */
    public static final class Prepared {

        private final ContactPlot plot;
        private final boolean textAlternatives;
        private final Object[] readouts;
        private final Component[] labels;
        private final int[] labelWidths;
        private final int[] order;
        private final Component[] rows;
        private final Component[] details;
        private final Component heading;
        private final Component caption;
        private final Component empty;
        private final Component jam;
        private final Component[] compass;
        private final Component[][] facts;
        private final int[] pageStarts;
        private final int[] pageOf;
        private final Component[] pageLines;
        private final Component[] compactRows;
        private final boolean[] compactListed;
        private final Component compactMore;

        private Prepared(
                ContactPlot plot,
                boolean textAlternatives,
                Object[] readouts,
                Component[] labels,
                int[] labelWidths,
                int[] order,
                Component[] rows,
                Component[] details,
                Component heading,
                Component caption,
                Component empty,
                Component jam,
                Component[] compass,
                Component[][] facts,
                int[] pageStarts,
                int[] pageOf,
                Component[] pageLines,
                Component[] compactRows,
                boolean[] compactListed,
                Component compactMore) {
            this.plot = plot;
            this.textAlternatives = textAlternatives;
            this.readouts = readouts;
            this.labels = labels;
            this.labelWidths = labelWidths;
            this.order = order;
            this.rows = rows;
            this.details = details;
            this.heading = heading;
            this.caption = caption;
            this.empty = empty;
            this.jam = jam;
            this.compass = compass;
            this.facts = facts;
            this.pageStarts = pageStarts;
            this.pageOf = pageOf;
            this.pageLines = pageLines;
            this.compactRows = compactRows;
            this.compactListed = compactListed;
            this.compactMore = compactMore;
        }

        /**
         * How many pages the legend takes.
         *
         * @return at least one
         */
        public int pages() {
            return pageStarts.length;
        }

        /**
         * The lines of every other disclosed fact for one contact, wrapped to the legend's width.
         *
         * @param index the contact, in plot order
         * @return the lines, none when the contact discloses nothing beyond what the plot draws
         */
        public List<Component> facts(int index) {
            return List.of(facts[index]);
        }

        /**
         * The plot these were built from.
         *
         * @return the plot
         */
        public ContactPlot plot() {
            return plot;
        }

        /**
         * The legend's main line for one contact.
         *
         * @param index the contact, in plot order
         * @return its line
         */
        public Component row(int index) {
            return rows[index];
        }

        /**
         * The text-alternative line for one contact: its position, fix and lock in words, so nothing
         * on the plot is carried by the picture alone.
         *
         * @param index the contact, in plot order
         * @return the line, empty when the viewer has text alternatives off
         */
        public Optional<Component> detail(int index) {
            return textAlternatives ? Optional.of(details[index]) : Optional.empty();
        }

        /**
         * Which contact the legend lists at a position: locked contacts first, then the freshest,
         * each group in the report's own order.
         *
         * @param position the legend position, 0-based
         * @return the contact's index in plot order
         */
        public int listed(int position) {
            return order[position];
        }

        /**
         * The label drawn beside one contact's marker on the plot.
         *
         * @param index the contact
         * @return its label
         */
        public Component label(int index) {
            return labels[index];
        }

        /**
         * The interference line, when the suite reports any.
         *
         * @return the line, empty when the band is {@code NONE}
         */
        public Optional<Component> jam() {
            return Optional.ofNullable(jam);
        }

        private boolean stillFits(ContactPlot current, LockTracker locks, AccessibilityConfig config) {
            if (current != plot || config.textAlternatives() != textAlternatives || locks.size() != readouts.length) {
                return false;
            }
            for (int index = 0; index < readouts.length; index++) {
                if (locks.track(index).readout() != readouts[index]) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * The text for one plot, reusing the previous one when nothing it was built from changed.
     *
     * @param previous what the caller kept from the last frame, or null
     * @param plot the plot to draw
     * @param locks the seat's own locks
     * @param config the viewer's accessibility settings
     * @param fit how the viewer's font measures and cuts text
     * @param pageHint what the page line tells the viewer to press for the next page
     * @return the prepared text
     */
    public static Prepared prepare(
            Prepared previous,
            ContactPlot plot,
            LockTracker locks,
            AccessibilityConfig config,
            TextFit fit,
            Component pageHint) {
        Objects.requireNonNull(pageHint, "pageHint");
        Objects.requireNonNull(fit, "fit");
        Objects.requireNonNull(plot, "plot");
        Objects.requireNonNull(locks, "locks");
        Objects.requireNonNull(config, "config");
        if (previous != null && previous.stillFits(plot, locks, config)) {
            return previous;
        }
        Object[] readouts = new Object[locks.size()];
        for (int index = 0; index < readouts.length; index++) {
            readouts[index] = locks.track(index).readout();
        }
        List<ContactPlot.Contact> contacts = plot.contacts();
        Component[] labels = new Component[contacts.size()];
        int[] labelWidths = new int[contacts.size()];
        Component[] rows = new Component[contacts.size()];
        Component[] details = new Component[contacts.size()];
        Component[][] facts = new Component[contacts.size()][];
        for (int index = 0; index < contacts.size(); index++) {
            ContactPlot.Contact contact = contacts.get(index);
            labels[index] = labelOf(contact);
            labelWidths[index] = fit.width(labels[index]);
            rows[index] = fit.clip(cued(rowOf(contact, labels[index]), ContactPlotLayout.stateOf(contact), config),
                    LEGEND_WIDTH);
            details[index] = fit.clip(detailOf(contact, trackFor(locks, contact)), LEGEND_WIDTH - DETAIL_INDENT);
            facts[index] = factLinesOf(contact, fit);
        }
        int[] order = legendOrder(contacts, locks);
        Component jam = null;
        if (plot.jamming().active()) {
            jam = cued(Component.translatable(JAMMED_KEY,
                    Component.translatable(keyOf("voidcraft.ewar.band", plot.jamming().band().name()))),
                    ContactPlotLayout.jammingStateOf(plot.jamming().band()), config);
        }
        Component[] compass = {
            Component.translatable("voidcraft.plot.north"),
            Component.translatable("voidcraft.plot.east"),
            Component.translatable("voidcraft.plot.south"),
            Component.translatable("voidcraft.plot.west")
        };
        int[] pageStarts = pagesOf(order, facts, jam != null, config.textAlternatives());
        int[] pageOf = new int[contacts.size()];
        for (int page = 0; page < pageStarts.length; page++) {
            int end = page + 1 < pageStarts.length ? pageStarts[page + 1] : order.length;
            for (int position = pageStarts[page]; position < end; position++) {
                pageOf[order[position]] = page;
            }
        }
        Component[] pageLines = new Component[pageStarts.length];
        for (int page = 0; page < pageStarts.length; page++) {
            pageLines[page] = fit.clip(Component.translatable(PAGE_KEY, page + 1, pageStarts.length, pageHint),
                    LEGEND_WIDTH);
        }
        if (jam != null) {
            jam = fit.clip(jam, LEGEND_WIDTH);
        }
        // ADR-0094's compact legend: one short line for each of the first few contacts in legend order.
        Component[] compactRows = new Component[contacts.size()];
        boolean[] compactListed = new boolean[contacts.size()];
        for (int position = 0; position < order.length; position++) {
            int index = order[position];
            compactListed[index] = position < HudLayout.COMPACT_CONTACTS;
            ContactPlot.Contact contact = contacts.get(index);
            compactRows[index] = fit.clip(cued(Component.translatable(COMPACT_ROW_KEY, labels[index],
                    relationWord(contact), rangeOf(contact), lockWord(trackFor(locks, contact))),
                    ContactPlotLayout.stateOf(contact), config), COMPACT_WIDTH);
        }
        Component compactMore = order.length > HudLayout.COMPACT_CONTACTS
                ? Component.translatable(COMPACT_MORE_KEY, order.length - HudLayout.COMPACT_CONTACTS)
                : null;
        return new Prepared(plot, config.textAlternatives(), readouts, labels, labelWidths, order, rows, details,
                Component.translatable(HEADING_KEY, contacts.size()),
                Component.translatable(CAPTION_KEY),
                Component.translatable(NO_CONTACTS_KEY),
                jam,
                compass,
                facts,
                pageStarts,
                pageOf,
                pageLines,
                compactRows,
                compactListed,
                compactMore);
    }

    /**
     * The order the legend lists contacts in: locked first, because a lock is what the crew is
     * acting on, then live, fading, stale and lost, each group keeping the report's own order. The
     * key is the seat's own lock and the contact's own lifecycle state, both of which it was told.
     */
    static int[] legendOrder(List<ContactPlot.Contact> contacts, LockTracker locks) {
        int[] order = new int[contacts.size()];
        int next = 0;
        for (int pass = -1; pass < ContactPlot.Freshness.values().length; pass++) {
            for (int index = 0; index < contacts.size(); index++) {
                ContactPlot.Contact contact = contacts.get(index);
                boolean locked = trackFor(locks, contact) != null;
                if (pass == -1 ? locked : !locked && contact.freshness().ordinal() == pass) {
                    order[next++] = index;
                }
            }
        }
        return order;
    }

    /**
     * Where each legend page starts, as a position in legend order. A contact takes its row, its fact
     * line when it has one, and its text-alternative line when the viewer asked for them, and a page
     * holds as many whole contacts as fit under the heading, any interference line and the page line.
     */
    static int[] pagesOf(int[] order, Component[][] facts, boolean jammed, boolean textAlternatives) {
        int whole = MAX_LEGEND_LINES - 1 - (jammed ? 1 : 0);
        int total = 0;
        for (int index : order) {
            total += 1 + facts[index].length + (textAlternatives ? 1 : 0);
        }
        if (total <= whole) {
            // Everything fits on one page, which draws no page line, so that line's room is not held back.
            return new int[] {0};
        }
        int room = whole - 1;
        int[] starts = new int[Math.max(1, order.length)];
        int pages = 1;
        int used = 0;
        for (int position = 0; position < order.length; position++) {
            int cost = 1 + facts[order[position]].length + (textAlternatives ? 1 : 0);
            if (used + cost > room && used > 0) {
                starts[pages++] = position;
                used = 0;
            }
            used += cost;
        }
        return Arrays.copyOf(starts, pages);
    }

    /**
     * Draws the plot and its legend.
     *
     * @param surface what to draw on
     * @param x the panel's left edge
     * @param y the panel's top edge
     * @param prepared the text, from {@link #prepare}
     * @param locks the seat's own locks, the same tracker {@code prepared} was worded from
     * @param tick the client tick
     * @param config the viewer's accessibility settings
     * @param page which legend page to show, taken modulo the page count so any count cycles
     * @return the height the panel used
     */
    public static int render(
            Surface surface,
            int x,
            int y,
            Prepared prepared,
            LockTracker locks,
            long tick,
            AccessibilityConfig config,
            int page) {
        return render(surface, x, y, prepared, locks, tick, config, page, false);
    }

    /**
     * Draws the plot and its legend, whole or compact (ADR-0094).
     *
     * @param surface what to draw on
     * @param x the panel's left edge
     * @param y the panel's top edge
     * @param prepared the text, from {@link #prepare}
     * @param locks the seat's own locks, the same tracker {@code prepared} was worded from
     * @param tick the client tick
     * @param config the viewer's accessibility settings
     * @param page which legend page to show, when not compact
     * @param compact true for the HUD's compact legend: one short line for each of the first
     *     {@link HudLayout#COMPACT_CONTACTS} contacts, and how many more there are
     * @return the height the panel used
     */
    public static int render(
            Surface surface,
            int x,
            int y,
            Prepared prepared,
            LockTracker locks,
            long tick,
            AccessibilityConfig config,
            int page,
            boolean compact) {
        return render(surface, x, y, prepared, locks, tick, config, page, compact, false);
    }

    /**
     * Draws the legend, and the plot unless the caller draws its own picture in the plot's square: the HUD's
     * miniature holotank (Issue #505), which places the same contacts from the same report.
     *
     * @param plotElsewhere whether the plot's square is the caller's
     * @return the height the panel used
     */
    public static int render(
            Surface surface,
            int x,
            int y,
            Prepared prepared,
            LockTracker locks,
            long tick,
            AccessibilityConfig config,
            int page,
            boolean compact,
            boolean plotElsewhere) {
        int shown = Math.floorMod(page, prepared.pages());
        if (plotElsewhere) {
            int legendHeight = compact
                    ? drawCompactLegend(surface, x + LEGEND_X, y, prepared, config)
                    : drawLegend(surface, x + LEGEND_X, y, prepared, config, shown);
            return Math.max(PLOT_SIZE, legendHeight);
        }
        ContactPlot plot = prepared.plot;
        int centreX = x + MARGIN + RADIUS;
        int centreY = y + MARGIN + RADIUS;
        surface.fill(x, y, x + PLOT_SIZE, y + PLOT_SIZE, ConsolePalette.BACKGROUND);
        drawGrid(surface, x, y, centreX, centreY, prepared, config);
        drawJamming(surface, centreX, centreY, plot.jamming(), tick, config);
        List<ContactPlot.Contact> contacts = plot.contacts();
        int shownPage = Math.floorMod(page, prepared.pages());
        for (int index = 0; index < contacts.size(); index++) {
            ContactPlot.Contact contact = contacts.get(index);
            if (contact.drawn()) {
                // Only the contacts on the legend page being read carry their label on the plot: a label
                // then always matches a line beside it, and a crowded sky is not buried in names.
                boolean listed = compact ? prepared.compactListed[index] : prepared.pageOf[index] == shownPage;
                Component label = listed ? prepared.labels[index] : null;
                drawContact(surface, x, centreX, centreY, contact, label, prepared.labelWidths[index], locks, tick,
                        config);
            }
        }
        surface.text(prepared.caption, x + 2, y + PLOT_SIZE + 1, ConsolePalette.TEXT_UNIT);
        int legendHeight = compact
                ? drawCompactLegend(surface, x + LEGEND_X, y, prepared, config)
                : drawLegend(surface, x + LEGEND_X, y, prepared, config, shownPage);
        return Math.max(PLOT_HEIGHT, legendHeight);
    }

    private static void drawGrid(
            Surface surface, int x, int y, int centreX, int centreY, Prepared prepared, AccessibilityConfig config) {
        int ring = ContactPlotLayout.withAlpha(ConsolePalette.TEXT_UNIT, RING_ALPHA);
        for (int band = 1; band <= ContactPlotLayout.RANGE_RINGS; band++) {
            double fraction = band / (double) ContactPlotLayout.RANGE_RINGS;
            for (int dot = 0; dot < ContactPlotLayout.RING_DOTS; dot++) {
                double bearing = dot * 360.0 / ContactPlotLayout.RING_DOTS;
                int px = centreX + ContactPlotLayout.offsetX(bearing, fraction, RADIUS);
                int py = centreY + ContactPlotLayout.offsetY(bearing, fraction, RADIUS);
                surface.fill(px, py, px + 1, py + 1, ring);
            }
        }
        // The two axes, dotted, so north-south and east-west are never confused with a ring.
        for (int step = -RADIUS; step <= RADIUS; step += 4) {
            surface.fill(centreX + step, centreY, centreX + step + 1, centreY + 1, ring);
            surface.fill(centreX, centreY + step, centreX + 1, centreY + step + 1, ring);
        }
        // North is the one the crew reads first, so it alone is drawn bright.
        surface.text(prepared.compass[0], centreX - 2, y, ConsolePalette.TEXT_PRIMARY);
        surface.text(prepared.compass[1], x + PLOT_SIZE - MARGIN + 3, centreY - 4, ConsolePalette.TEXT_INFO);
        surface.text(prepared.compass[2], centreX - 2, y + PLOT_SIZE - MARGIN + 1, ConsolePalette.TEXT_INFO);
        surface.text(prepared.compass[3], x + 1, centreY - 4, ConsolePalette.TEXT_INFO);
        // The observer's own ship at the centre. It has no heading on this plot: the report does not
        // carry one, and north-up is the only frame the disclosed bearing is in.
        int ship = ConsolePalette.stateArgb(ConsoleState.SELECTED, config);
        surface.fill(centreX - 1, centreY - 1, centreX + 2, centreY + 2, ship);
    }

    private static void drawJamming(
            Surface surface, int centreX, int centreY, ContactPlot.Jamming jamming, long tick,
            AccessibilityConfig config) {
        if (!jamming.active()) {
            return;
        }
        int colour = ContactPlotLayout.withAlpha(
                ConsolePalette.stateArgb(ContactPlotLayout.jammingStateOf(jamming.band()), config), SPECKLE_ALPHA);
        long seed = ContactPlotLayout.speckleSeed(tick, config);
        for (int index = 0; index < jamming.speckles(); index++) {
            int px = centreX + ContactPlotLayout.speckleX(index, seed, RADIUS);
            int py = centreY + ContactPlotLayout.speckleY(index, seed, RADIUS);
            surface.fill(px, py, px + 1, py + 1, colour);
        }
    }

    private static void drawContact(
            Surface surface,
            int left,
            int centreX,
            int centreY,
            ContactPlot.Contact contact,
            Component label,
            int labelWidth,
            LockTracker locks,
            long tick,
            AccessibilityConfig config) {
        int base = ContactPlotLayout.colourOf(contact, config);
        int stipple = ContactPlotLayout.withAlpha(base, STIPPLE_ALPHA * contact.fade());
        int edge = ContactPlotLayout.withAlpha(base, contact.fade());
        int angular = ContactPlotLayout.angularSamples(contact, RADIUS);
        int radial = ContactPlotLayout.radialSamples(contact, RADIUS);
        for (int a = 0; a < angular; a++) {
            double bearing = ContactPlotLayout.sampleBearing(contact, a, angular);
            for (int r = 0; r < radial; r++) {
                dot(surface, centreX, centreY, bearing, ContactPlotLayout.sampleRange(contact, r, radial), stipple);
            }
        }
        // The region's own edges are the contact's mark: there is no box or dot inside it, because
        // anything drawn at one point of the region would claim a position finer than was disclosed.
        double inner = ContactPlotLayout.outlineInner(contact);
        double outer = ContactPlotLayout.anchorRange(contact);
        boolean open = ContactPlotLayout.openBeyondRim(contact);
        int arcPoints = angular + 1;
        for (int index = 0; index < arcPoints; index++) {
            double bearing = ContactPlotLayout.outlineBearing(contact, index, arcPoints);
            if (!open) {
                dot(surface, centreX, centreY, bearing, outer, edge);
            }
            if (inner > 0.0) {
                dot(surface, centreX, centreY, bearing, inner, edge);
            }
        }
        if (ContactPlotLayout.hasRadialEdges(contact)) {
            int edgePoints = radial + 1;
            for (int index = 0; index <= edgePoints; index++) {
                double range = inner + (outer - inner) * index / edgePoints;
                dot(surface, centreX, centreY, ContactPlotLayout.outlineBearingFrom(contact), range, edge);
                dot(surface, centreX, centreY, ContactPlotLayout.outlineBearingTo(contact), range, edge);
            }
        }
        if (open) {
            // The outermost band means at least this far, not up to the rim: ticks point outward past it.
            for (int index = 0; index < arcPoints; index += Math.max(1, arcPoints / 3)) {
                double bearing = ContactPlotLayout.outlineBearing(contact, index, arcPoints);
                for (int step = 1; step <= ContactPlotLayout.OPEN_TICK_PIXELS; step++) {
                    dot(surface, centreX, centreY, bearing, 1.0 + step / (double) RADIUS, edge);
                }
            }
        }
        if (contact.placement() == ContactPlot.Placement.RANGE_ONLY) {
            // A ring of range with no bearing has no one place to hang a label, so it is only listed.
            return;
        }
        double bearing = ContactPlotLayout.anchorBearing(contact);
        int ax = centreX + ContactPlotLayout.offsetX(bearing, outer, RADIUS);
        int ay = centreY + ContactPlotLayout.offsetY(bearing, outer, RADIUS);
        for (int index = 0; index < locks.size(); index++) {
            LockTracker.Track track = locks.track(index);
            if (track.readout().contact().equals(contact.token())) {
                surface.lockRing(ax, ay, track, tick, config);
                break;
            }
        }
        if (label == null) {
            return;
        }
        // The label sits beside the anchor, on whichever side keeps it inside the plot's own square.
        int labelX = ax + 3;
        if (labelX + labelWidth > left + PLOT_SIZE) {
            labelX = ax - 3 - labelWidth;
        }
        surface.text(label, Math.max(left, labelX), ay - 4, edge);
    }

    private static void dot(Surface surface, int centreX, int centreY, double bearing, double range, int argb) {
        int px = centreX + ContactPlotLayout.offsetX(bearing, range, RADIUS);
        int py = centreY + ContactPlotLayout.offsetY(bearing, range, RADIUS);
        surface.fill(px, py, px + 1, py + 1, argb);
    }

    private static int drawCompactLegend(
            Surface surface, int x, int y, Prepared prepared, AccessibilityConfig config) {
        int line = 0;
        surface.text(prepared.heading, x, y, ConsolePalette.TEXT_INFO);
        line++;
        ContactPlot plot = prepared.plot;
        if (prepared.jam != null) {
            int colour = ConsolePalette.stateArgb(ContactPlotLayout.jammingStateOf(plot.jamming().band()), config);
            surface.text(prepared.jam, x, y + line * LINE, colour);
            line++;
        }
        List<ContactPlot.Contact> contacts = plot.contacts();
        if (contacts.isEmpty()) {
            surface.text(prepared.empty, x, y + line * LINE, ConsolePalette.TEXT_UNIT);
            return (line + 1) * LINE;
        }
        int listed = Math.min(prepared.order.length, HudLayout.COMPACT_CONTACTS);
        for (int position = 0; position < listed; position++) {
            int index = prepared.order[position];
            surface.text(prepared.compactRows[index], x, y + line * LINE,
                    ContactPlotLayout.colourOf(contacts.get(index), config));
            line++;
        }
        if (prepared.compactMore != null) {
            surface.text(prepared.compactMore, x, y + line * LINE, ConsolePalette.TEXT_UNIT);
            line++;
        }
        return line * LINE;
    }

    /** A contact's disclosed relation as one word, or UNKNOWN when none is disclosed or it is off scale. */
    private static Component relationWord(ContactPlot.Contact contact) {
        ContactPlot.Identification identification = contact.identification();
        Optional<IffRelation> relation = identification.relationBucket()
                .flatMap(index -> IffRelation.of(new DisclosedValue.Bucket(index,
                        identification.relationBucketCount())));
        if (relation.isEmpty()) {
            return Component.translatable("voidcraft.overlay.relation.unknown");
        }
        return Component.translatable(switch (relation.orElseThrow()) {
            case HOSTILE -> "voidcraft.overlay.relation.hostile";
            case SUSPECT -> "voidcraft.overlay.relation.suspect";
            case NEUTRAL -> "voidcraft.overlay.relation.neutral";
            case FRIENDLY -> "voidcraft.overlay.relation.friendly";
        });
    }

    private static Component lockWord(LockTracker.Track track) {
        return track == null
                ? Component.translatable("voidcraft.plot.lock.none")
                : Component.translatable(track.readout().stateKey());
    }

    private static int drawLegend(
            Surface surface, int x, int y, Prepared prepared, AccessibilityConfig config, int page) {
        int line = 0;
        surface.text(prepared.heading, x, y, ConsolePalette.TEXT_INFO);
        line++;
        ContactPlot plot = prepared.plot;
        if (prepared.jam != null) {
            int colour = ConsolePalette.stateArgb(ContactPlotLayout.jammingStateOf(plot.jamming().band()), config);
            surface.text(prepared.jam, x, y + line * LINE, colour);
            line++;
        }
        List<ContactPlot.Contact> contacts = plot.contacts();
        if (contacts.isEmpty()) {
            surface.text(prepared.empty, x, y + line * LINE, ConsolePalette.TEXT_UNIT);
            return (line + 1) * LINE;
        }
        int end = page + 1 < prepared.pageStarts.length ? prepared.pageStarts[page + 1] : prepared.order.length;
        for (int position = prepared.pageStarts[page]; position < end; position++) {
            int index = prepared.order[position];
            int colour = ContactPlotLayout.colourOf(contacts.get(index), config);
            surface.text(prepared.rows[index], x, y + line * LINE, colour);
            line++;
            Component[] factLines = prepared.facts[index];
            for (int fact = 0; fact < factLines.length; fact++) {
                surface.text(factLines[fact], x + DETAIL_INDENT, y + line * LINE, ConsolePalette.TEXT_UNIT);
                line++;
            }
            if (prepared.textAlternatives) {
                surface.text(prepared.details[index], x + DETAIL_INDENT, y + line * LINE, ConsolePalette.TEXT_INFO);
                line++;
            }
        }
        if (prepared.pageStarts.length > 1) {
            surface.text(prepared.pageLines[page], x, y + line * LINE, ConsolePalette.TEXT_UNIT);
            line++;
        }
        return line * LINE;
    }

    /**
     * The most lines one contact's facts wrap to. A deep analysis can disclose dozens of entries
     * (sixteen subsystems, their health and their cells); past this many lines the last one ends in an
     * ellipsis and the Science console, which lists every fact, is where the rest are read.
     */
    public static final int MAX_FACT_LINES = 4;

    /**
     * Every other disclosed fact, one translated word per field and the value exactly as it was
     * disclosed: a bucket as its index out of its count, an exact value as the number, a vector as its
     * three components. Nothing is converted into a unit or a guess. The facts wrap across lines at the
     * legend's width, in the report's order, up to {@link #MAX_FACT_LINES}.
     */
    private static Component[] factLinesOf(ContactPlot.Contact contact, TextFit fit) {
        List<DisclosedField> facts = contact.facts();
        if (facts.isEmpty()) {
            return new Component[0];
        }
        int width = LEGEND_WIDTH - DETAIL_INDENT;
        List<Component> lines = new ArrayList<>();
        MutableComponent line = Component.empty();
        boolean lineEmpty = true;
        for (DisclosedField entry : facts) {
            Component fact = factOf(entry);
            MutableComponent candidate = line.copy();
            if (!lineEmpty) {
                candidate.append(Component.translatable(FACT_SEPARATOR_KEY));
            }
            candidate.append(fact);
            if (lineEmpty || fit.width(candidate) <= width) {
                line = candidate;
                lineEmpty = false;
                continue;
            }
            lines.add(line);
            line = Component.empty().append(fact);
        }
        lines.add(line);
        int kept = Math.min(lines.size(), MAX_FACT_LINES);
        Component[] out = new Component[kept];
        for (int index = 0; index < kept; index++) {
            Component text = Component.translatable(FACTS_KEY, lines.get(index));
            if (index == kept - 1 && lines.size() > kept) {
                // Some facts did not fit: an ellipsis says so rather than the line ending as if complete.
                text = Component.translatable(FACTS_MORE_KEY, lines.get(index));
            }
            out[index] = fit.clip(text, width);
        }
        return out;
    }

    /**
     * One disclosed fact in words: a translated name for the field and the value exactly as it was
     * disclosed. Shared with the Science console, so both surfaces word a fact the same way.
     *
     * @param fact the fact
     * @return its text
     */
    public static Component factOf(DisclosedField fact) {
        String key = keyOf("voidcraft.plot.fact", fact.field().name());
        DisclosedValue value = fact.value();
        if (value instanceof DisclosedValue.Existence) {
            return Component.translatable(keyOf("voidcraft.plot.fact_present", fact.field().name()));
        }
        if (fact.field() == KnowledgeField.MOTION_STATE && value instanceof DisclosedValue.Bucket bucket) {
            return Component.translatable(bucket.index() == 0
                    ? "voidcraft.tactical.target.motion.holding"
                    : "voidcraft.tactical.target.motion.under_way");
        }
        if (fact.field() == KnowledgeField.COMBAT_STATUS && value instanceof DisclosedValue.Bucket bucket) {
            // Issue #312: one bit, worded as what it means rather than as a band.
            return Component.translatable(bucket.index() == 0
                    ? "voidcraft.plot.fact.combat_status.in" : "voidcraft.plot.fact.combat_status.out");
        }
        Object shown;
        if (value instanceof DisclosedValue.Bucket bucket) {
            shown = Component.translatable("voidcraft.tactical.band", bucket.index() + 1, bucket.bucketCount());
        } else if (value instanceof DisclosedValue.Exact exact) {
            shown = exact.value();
        } else if (value instanceof DisclosedValue.Vector vector) {
            shown = Component.translatable("voidcraft.plot.vector", vector.x(), vector.y(), vector.z());
        } else {
            // DisclosedValue is sealed to the four shapes above; a fifth must be worded deliberately.
            throw new IllegalArgumentException(String.valueOf(value));
        }
        return Component.translatable(key, shown);
    }

    private static Component labelOf(ContactPlot.Contact contact) {
        return contact.identification().identified()
                ? Component.translatable("voidcraft.plot.label", contact.token().value())
                : Component.translatable("voidcraft.plot.label.unidentified", contact.token().value());
    }

    private static Component rowOf(ContactPlot.Contact contact, Component label) {
        ContactPlot.Identification identification = contact.identification();
        Component identity = identification.identified()
                ? Component.translatable("voidcraft.plot.identity.relation",
                        identification.relationBucket().get() + 1, identification.relationBucketCount())
                : Component.translatable("voidcraft.plot.identity.unidentified");
        Optional<ScanTier> next = contact.nextTier();
        Component scan;
        if (!contact.scanKnown()) {
            // The report carried no progress for this contact: what another scan would buy is unknown.
            scan = Component.translatable("voidcraft.plot.scan.unknown", tierWord(contact.tier()));
        } else if (next.isPresent()) {
            scan = Component.translatable("voidcraft.plot.scan.next", tierWord(contact.tier()),
                    tierWord(next.get()), contact.progressPermille() / 10);
        } else {
            scan = Component.translatable("voidcraft.tactical.target.scan_max", tierWord(contact.tier()));
        }
        Component freshness = Component.translatable(
                keyOf("voidcraft.plot.fresh", contact.freshness().name()), seconds(contact.ageTicks()));
        return Component.translatable("voidcraft.plot.row", label, identity, scan, freshness,
                contact.confidencePermille() / 10);
    }

    private static Component detailOf(ContactPlot.Contact contact, LockTracker.Track track) {
        Component fix = contact.uncertaintyBandCount() == ScanProgressProjection.DEFAULT_UNCERTAINTY_BANDS
                ? Component.translatable(
                        keyOf("voidcraft.tactical.uncertainty", Integer.toString(contact.uncertaintyBand())))
                : Component.translatable("voidcraft.tactical.band",
                        contact.uncertaintyBand() + 1, contact.uncertaintyBandCount());
        Component lock = track == null
                ? Component.translatable("voidcraft.plot.lock.none")
                : Component.translatable("voidcraft.plot.lock", Component.translatable(track.readout().stateKey()));
        if (!contact.drawn()) {
            return Component.translatable("voidcraft.plot.detail.unplotted", fix, lock);
        }
        return Component.translatable("voidcraft.plot.detail", bearingOf(contact), rangeOf(contact), fix, lock);
    }

    private static Component bearingOf(ContactPlot.Contact contact) {
        if (contact.placement() == ContactPlot.Placement.RANGE_ONLY) {
            return Component.translatable(UNKNOWN_KEY);
        }
        // Rounded outward, so the words never state a sector narrower than the one disclosed.
        return Component.translatable("voidcraft.tactical.target.bearing_sector",
                (long) Math.floor(contact.bearingFromDegrees()), (long) Math.ceil(contact.bearingToDegrees()));
    }

    /**
     * The range band as the bucket it came from. A band's edges are exact multiples of one over its
     * bucket count, so the count and index come back exactly; nothing finer is recovered because
     * nothing finer was sent.
     */
    private static Component rangeOf(ContactPlot.Contact contact) {
        if (contact.placement() == ContactPlot.Placement.BEARING_ONLY) {
            return Component.translatable(UNKNOWN_KEY);
        }
        long count = Math.round(1.0 / (contact.rangeTo() - contact.rangeFrom()));
        long index = Math.round(contact.rangeFrom() * count);
        // The outermost band is open-ended: the server clamps range to its scale before bucketing.
        return Component.translatable(ContactPlotLayout.openBeyondRim(contact)
                ? "voidcraft.plot.range_open"
                : "voidcraft.tactical.band", index + 1, count);
    }

    private static Component cued(Component text, ConsoleState state, AccessibilityConfig config) {
        if (!config.textAlternatives() || state == ConsoleState.NORMAL) {
            return text;
        }
        Component cue = Component.translatable(ConsolePalette.cueKey(state));
        return Component.translatable("voidcraft.plot.cued", cue, text);
    }

    private static LockTracker.Track trackFor(LockTracker locks, ContactPlot.Contact contact) {
        for (int index = 0; index < locks.size(); index++) {
            LockTracker.Track track = locks.track(index);
            if (track.readout().contact().equals(contact.token())) {
                return track;
            }
        }
        return null;
    }

    private static Component tierWord(ScanTier tier) {
        return Component.translatable(keyOf("voidcraft.tactical.tier", tier.name()));
    }

    private static long seconds(int ticks) {
        return Math.round(ticks / 20.0);
    }

    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }
}
