package dev.voidcraft.adapter.fabric.client.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.lock.LockCueSink;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.sensor.ContactPlot;
import dev.voidcraft.client.sensor.ContactPlotLayout;
import dev.voidcraft.client.sensor.ContactPlotPresentation;
import dev.voidcraft.client.sensor.PlotFixtures;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.client.sensor.ScienceHudPresentation.LockRow;
import dev.voidcraft.contract.sensor.ContactPayloadCodec;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.FieldDisclosure;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.station.CommandDomain;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.LiteralContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #164: what the tactical plot actually draws, through a recording surface \u2014 the decoy and
 * jamming rules as rendered output rather than as decisions, the text-alternative path, the shared
 * lock ring, and the per-frame cost.
 */
class ContactPlotPanelTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();
    private static final AccessibilityConfig NO_TEXT = new AccessibilityConfig(false, false, false, 1.0, false, false);
    private static final AccessibilityConfig COLOUR_SAFE =
            new AccessibilityConfig(false, false, false, 1.0, true, true);
    private static final JsonObject LANG = lang();
    private static final int GLYPH = 6;

    /** Everything the panel drew, in order. */
    private static final class Recorder implements ContactPlotPanel.Surface {

        final List<String> fills = new ArrayList<>();
        final List<Drawn> texts = new ArrayList<>();
        final List<String> rings = new ArrayList<>();

        @Override
        public void fill(int left, int top, int right, int bottom, int argb) {
            fills.add(left + "," + top + "," + right + "," + bottom + "#" + Integer.toHexString(argb));
        }

        @Override
        public void text(Component text, int x, int y, int argb) {
            texts.add(new Drawn(resolve(text), keysOf(text), x, y, argb));
        }

        @Override
        public void lockRing(int centreX, int centreY, LockTracker.Track track, long tick, AccessibilityConfig config) {
            rings.add(centreX + "," + centreY + " " + track.readout().contact().value());
        }

        @Override
        public int width(Component text) {
            return resolve(text).length() * GLYPH;
        }

        @Override
        public Component clip(Component text, int maxWidth) {
            return text;
        }

        List<String> resolved() {
            return texts.stream().map(Drawn::text).toList();
        }

        boolean drewKey(String key) {
            return texts.stream().anyMatch(text -> text.keys().contains(key));
        }
    }

    /** A surface that only counts, so measuring a frame's allocation measures the panel's and nothing else. */
    private static final class Counter implements ContactPlotPanel.Surface {

        long fills;
        long texts;
        long rings;

        @Override
        public void fill(int left, int top, int right, int bottom, int argb) {
            fills++;
        }

        @Override
        public void text(Component text, int x, int y, int argb) {
            texts++;
        }

        @Override
        public void lockRing(int centreX, int centreY, LockTracker.Track track, long tick, AccessibilityConfig config) {
            rings++;
        }

        @Override
        public int width(Component text) {
            return 0;
        }

        @Override
        public Component clip(Component text, int maxWidth) {
            return text;
        }
    }

    private record Drawn(String text, List<String> keys, int x, int y, int argb) {
    }

    /** What the tests' page line names as the key to press; the real one is a live key-bind component. */
    private static final Component HINT = Component.literal("]");

    private static Recorder draw(ScienceProjection report, LockTracker locks, AccessibilityConfig config, long tick) {
        return draw(report, locks, config, tick, 0);
    }

    private static Recorder draw(
            ScienceProjection report, LockTracker locks, AccessibilityConfig config, long tick, int page) {
        ContactPlot plot = ScienceHudPresentation.plotOf(report);
        Recorder recorder = new Recorder();
        ContactPlotPanel.Prepared prepared = ContactPlotPanel.prepare(null, plot, locks, config, recorder, HINT);
        ContactPlotPanel.render(recorder, 0, 0, prepared, locks, tick, config, page);
        return recorder;
    }

    private static Recorder draw(ScienceProjection report, AccessibilityConfig config) {
        return draw(report, noLocks(), config, 0L);
    }

    private static LockTracker noLocks() {
        return new LockTracker(LockCueSink.NONE);
    }

    private static LockTracker lockOn(long token, LockState state) {
        LockTracker locks = new LockTracker(LockCueSink.NONE);
        locks.accept(List.of(new LockRow(new ContactToken(token), state, LockCause.SUSTAINED, 700, 1000,
                InterferenceBand.NONE)), 0L);
        return locks;
    }

    @Test
    @DisplayName("an empty sky draws the plot, its compass and caption, and says no contacts are held")
    void zeroContacts() {
        Recorder recorder = draw(PlotFixtures.report(), DEFAULTS);

        assertTrue(recorder.drewKey("voidcraft.plot.no_contacts"));
        for (String key : List.of("voidcraft.plot.north", "voidcraft.plot.east", "voidcraft.plot.south",
                "voidcraft.plot.west", "voidcraft.plot.caption")) {
            assertTrue(recorder.drewKey(key), key);
        }
        assertTrue(recorder.resolved().contains("Contacts held: 0"));
        assertEquals(List.of(), recorder.rings);
    }

    @Test
    @DisplayName("an unidentified contact is labelled and listed as unidentified, in the unknown colour")
    void unidentifiedRendersAsUnidentified() {
        Recorder recorder = draw(PlotFixtures.report(PlotFixtures.basic(4L, 1, 2)), NO_TEXT);

        int unknown = ConsolePalette.stateArgb(ConsoleState.UNKNOWN_AFFILIATION, NO_TEXT);
        Drawn row = recorder.texts.stream().filter(text -> text.keys().contains("voidcraft.plot.row")).findFirst()
                .orElseThrow();
        assertEquals("4?  unidentified  basic \u2192 classified 45%  live 1s  90%", row.text());
        assertEquals(unknown, row.argb());
        assertTrue(recorder.resolved().contains("4?"), "the marker's own label carries the question mark");
    }

    @Test
    @DisplayName("an identified contact shows its relation as the bucket it is, not as a side")
    void anIdentifiedContactShowsItsBucket() {
        Recorder recorder = draw(PlotFixtures.report(PlotFixtures.classified(6L, 4, 4, 2)), NO_TEXT);

        assertTrue(recorder.resolved().contains("6  IFF 3/4  classified \u2192 analysed 45%  live 1s  80%"),
                recorder.resolved().toString());
        assertFalse(recorder.drewKey("voidcraft.plot.identity.unidentified"));
    }

    @Test
    @DisplayName("a stale contact is drawn in the stale colour, says STALE, and carries the stale cue")
    void aStaleContactIsDistinct() {
        ContactProjection stale = PlotFixtures.aged(PlotFixtures.basic(2L, 0, 0), ContactState.STALE, 160);
        Recorder recorder = draw(PlotFixtures.report(stale), DEFAULTS);

        Drawn row = recorder.texts.stream().filter(text -> text.keys().contains("voidcraft.plot.row")).findFirst()
                .orElseThrow();
        assertEquals("~ 2?  unidentified  basic \u2192 classified 45%  STALE 8s  90%", row.text());
        assertEquals(ConsolePalette.stateArgb(ConsoleState.STALE, DEFAULTS), row.argb());
        String marker = "#" + Integer.toHexString(ContactPlotLayout.withAlpha(
                ConsolePalette.stateArgb(ConsoleState.STALE, DEFAULTS), ContactPlotPresentation.fadeOf(160)));
        assertTrue(recorder.fills.stream().anyMatch(fill -> fill.endsWith(marker)),
                "the marker is drawn in the stale colour, faded by its age");
    }

    @Test
    @DisplayName("the text-alternative path words everything the picture shows")
    void textAlternativesWordThePicture() {
        Recorder recorder = draw(PlotFixtures.report(InterferenceBand.SEVERE, PlotFixtures.classified(6L, 4, 9, 2),
                PlotFixtures.unscanned(8L)), lockOn(6L, LockState.LOCKED), DEFAULTS, 0L);

        List<String> lines = recorder.resolved();
        assertTrue(lines.contains("brg 90\u00b0\u2013113\u00b0  rng 10/16  fix close  lock locked"),
                lines.toString());
        assertTrue(lines.contains("no position  fix vague  no lock"), lines.toString());
        assertTrue(lines.contains("!! Jamming severe \u2014 whole picture degraded, source unknown"), lines.toString());
        assertTrue(lines.contains("? 8?  unidentified  unscanned \u2192 basic 45%  fading 3s  20%"), lines.toString());
    }

    @Test
    @DisplayName("with text alternatives off there are no detail lines and no cues")
    void noTextAlternatives() {
        Recorder recorder = draw(PlotFixtures.report(InterferenceBand.LIGHT, PlotFixtures.basic(4L, 1, 2)), NO_TEXT);

        assertFalse(recorder.drewKey("voidcraft.plot.detail"));
        assertFalse(recorder.drewKey("voidcraft.plot.cued"));
        assertTrue(recorder.drewKey("voidcraft.plot.jammed"), "the jamming line itself is not an alternative");
    }

    @Test
    @DisplayName("a locked contact is ringed by the shared lock component, at its marker, and no other is")
    void lockRingReusesTheComponent() {
        ScienceProjection report = PlotFixtures.report(PlotFixtures.basic(4L, 1, 2), PlotFixtures.basic(5L, 3, 0));
        Recorder recorder = draw(report, lockOn(4L, LockState.LOCKED), DEFAULTS, 0L);

        ContactPlot.Contact contact = ScienceHudPresentation.plotOf(report).contacts().get(0);
        int centre = ContactPlotPanel.MARGIN + ContactPlotPanel.RADIUS;
        int x = centre + ContactPlotLayout.offsetX(ContactPlotLayout.anchorBearing(contact),
                ContactPlotLayout.anchorRange(contact), ContactPlotPanel.RADIUS);
        int y = centre + ContactPlotLayout.offsetY(ContactPlotLayout.anchorBearing(contact),
                ContactPlotLayout.anchorRange(contact), ContactPlotPanel.RADIUS);
        assertEquals(List.of(x + "," + y + " 4"), recorder.rings);
    }

    @Test
    @DisplayName("a decoy is drawn exactly as a ship with the same disclosed values: every fill, every word")
    void aDecoyIsDrawnExactlyAsAShip() {
        ContactProjection ship = PlotFixtures.classified(3L, 6, 11, 2);
        // The handles are chosen so no other number on the plot could contain them.
        Recorder alone = draw(PlotFixtures.report(PlotFixtures.retokened(ship, 7_771L)), DEFAULTS);
        Recorder twinAlone = draw(PlotFixtures.report(PlotFixtures.retokened(ship, 5_553L)), DEFAULTS);
        assertEquals(alone.fills, twinAlone.fills);
        assertEquals(alone.resolved().stream().map(line -> line.replace("7771", "#")).toList(),
                twinAlone.resolved().stream().map(line -> line.replace("5553", "#")).toList());
    }

    @Test
    @DisplayName("the jamming overlay draws the same noise whatever the report's contacts are")
    void theOverlayDisclosesNothing() {
        ScienceProjection hidesAShip = PlotFixtures.report(InterferenceBand.SEVERE, PlotFixtures.basic(1L, 0, 0));
        ScienceProjection hidesNothing = PlotFixtures.report(InterferenceBand.SEVERE);
        String speckle = Integer.toHexString(ContactPlotLayout.withAlpha(
                ConsolePalette.stateArgb(ConsoleState.CRITICAL, DEFAULTS), ContactPlotPanel.SPECKLE_ALPHA));

        List<String> a = draw(hidesAShip, noLocks(), DEFAULTS, 12L).fills.stream()
                .filter(fill -> fill.endsWith("#" + speckle)).toList();
        List<String> b = draw(hidesNothing, noLocks(), DEFAULTS, 12L).fills.stream()
                .filter(fill -> fill.endsWith("#" + speckle)).toList();
        assertEquals(ContactPlot.Jamming.of(InterferenceBand.SEVERE).speckles(), a.size());
        assertEquals(a, b);
        assertTrue(draw(PlotFixtures.report(), noLocks(), DEFAULTS, 12L).fills.stream()
                .noneMatch(fill -> fill.endsWith("#" + speckle)), "an unjammed plot has no noise");
    }

    @Test
    @DisplayName("the colour-safe palette reaches every state the plot draws")
    void colourSafePaletteIsHonoured() {
        ContactProjection stale = PlotFixtures.aged(PlotFixtures.basic(2L, 0, 0), ContactState.STALE, 0);
        Recorder recorder = draw(PlotFixtures.report(InterferenceBand.LIGHT, PlotFixtures.basic(1L, 2, 2), stale),
                COLOUR_SAFE);
        Set<Integer> colours = new TreeSet<>();
        recorder.texts.forEach(text -> colours.add(text.argb()));
        assertTrue(colours.contains(ConsolePalette.stateArgb(ConsoleState.UNKNOWN_AFFILIATION, COLOUR_SAFE)));
        assertTrue(colours.contains(ConsolePalette.stateArgb(ConsoleState.STALE, COLOUR_SAFE)));
        assertTrue(colours.contains(ConsolePalette.stateArgb(ConsoleState.WARNING, COLOUR_SAFE)));
    }

    @Test
    @DisplayName("every key the plot draws has an English string")
    void everyDrawnKeyHasAString() {
        List<Recorder> recorders = List.of(
                draw(PlotFixtures.report(), DEFAULTS),
                draw(PlotFixtures.report(InterferenceBand.MODERATE, PlotFixtures.basic(1L, 0, 0),
                        PlotFixtures.classified(2L, 3, 3, 1), PlotFixtures.unscanned(3L),
                        PlotFixtures.aged(PlotFixtures.basic(4L, 1, 1), ContactState.STALE, 200),
                        PlotFixtures.aged(PlotFixtures.basic(5L, 1, 1), ContactState.LOST, 400)),
                        lockOn(1L, LockState.DEGRADED), DEFAULTS, 0L),
                draw(manyContacts(40), DEFAULTS));
        Set<String> missing = new TreeSet<>();
        for (Recorder recorder : recorders) {
            recorder.texts.forEach(text -> text.keys().stream().filter(key -> !LANG.has(key)).forEach(missing::add));
        }
        assertTrue(missing.isEmpty(), "plot keys with no string: " + missing);
    }

    @Test
    @DisplayName("a legend with more contacts than a page holds is paged, and every contact is on a page")
    void theLegendPagesEveryContact() {
        ScienceProjection report = manyContacts(40);
        ContactPlot plot = ScienceHudPresentation.plotOf(report);
        ContactPlotPanel.Prepared prepared =
                ContactPlotPanel.prepare(null, plot, noLocks(), DEFAULTS, new Recorder(), HINT);
        int pages = prepared.pages();
        assertTrue(pages > 1, "forty contacts with text alternatives do not fit one page");

        List<String> labels = new ArrayList<>();
        for (int page = 0; page < pages; page++) {
            Recorder recorder = draw(report, noLocks(), DEFAULTS, 0L, page);
            List<Drawn> legend = recorder.texts.stream().filter(text -> text.x() >= ContactPlotPanel.LEGEND_X).toList();
            assertTrue(legend.size() <= ContactPlotPanel.MAX_LEGEND_LINES,
                    "page " + page + " drew " + legend.size() + " legend lines");
            assertTrue(recorder.resolved().contains("Page " + (page + 1) + "/" + pages + " \u2014 ] for next"),
                    recorder.resolved().toString());
            recorder.texts.stream().filter(text -> text.keys().contains("voidcraft.plot.row"))
                    .forEach(text -> labels.add(text.text().replaceFirst("^\\? ", "").split(" ")[0]));
        }
        assertEquals(40, labels.size(), "every contact is listed once across the pages: " + labels);
        assertEquals(40, new TreeSet<>(labels).size());
        assertEquals(draw(report, noLocks(), DEFAULTS, 0L, 0).resolved(),
                draw(report, noLocks(), DEFAULTS, 0L, pages).resolved(), "the page counter wraps round");
    }

    @Test
    @DisplayName("ADR-0094: the compact HUD legend is the heading, one short line for four contacts, and +N more")
    void theCompactLegendIsShort() {
        ScienceProjection report = manyContacts(40);
        ContactPlot plot = ScienceHudPresentation.plotOf(report);
        Recorder recorder = new Recorder();
        ContactPlotPanel.Prepared prepared = ContactPlotPanel.prepare(null, plot, noLocks(), NO_TEXT, recorder, HINT);
        int height = ContactPlotPanel.render(recorder, 0, 0, prepared, noLocks(), 0L, NO_TEXT, 0, true);
        List<Drawn> legend = recorder.texts.stream().filter(text -> text.x() >= ContactPlotPanel.LEGEND_X).toList();
        assertEquals(1 + HudLayout.COMPACT_CONTACTS + 1, legend.size(), "heading, four rows, +N more: "
                + legend.stream().map(Drawn::text).toList());
        assertEquals(HudLayout.COMPACT_CONTACTS,
                legend.stream().filter(text -> text.keys().contains("voidcraft.plot.row.compact")).count());
        assertTrue(recorder.resolved().contains("+36 more"), recorder.resolved().toString());
        assertTrue(legend.stream().noneMatch(text -> text.keys().contains("voidcraft.plot.row")
                || text.keys().contains("voidcraft.plot.facts")), "no full rows and no fact lines");
        assertEquals(ContactPlotPanel.PLOT_HEIGHT, height, "no taller than the plot and its caption");
        long labelled = recorder.texts.stream().filter(text -> text.x() < ContactPlotPanel.LEGEND_X
                && (text.keys().contains("voidcraft.plot.label")
                        || text.keys().contains("voidcraft.plot.label.unidentified"))).count();
        assertTrue(labelled <= HudLayout.COMPACT_CONTACTS, "only the listed contacts are labelled: " + labelled);
    }

    @Test
    @DisplayName("only the contacts on the legend page being read are labelled on the plot")
    void labelsFollowTheLegendPage() {
        ScienceProjection report = manyContacts(40);
        for (int page = 0; page < 2; page++) {
            Recorder recorder = draw(report, noLocks(), DEFAULTS, 0L, page);
            Set<String> listed = new TreeSet<>();
            recorder.texts.stream().filter(text -> text.keys().contains("voidcraft.plot.row"))
                    .forEach(text -> listed.add(text.text().replaceFirst("^\\? ", "").split(" ")[0]));
            Set<String> labelled = new TreeSet<>();
            recorder.texts.stream().filter(text -> text.x() < ContactPlotPanel.LEGEND_X
                            && (text.keys().contains("voidcraft.plot.label")
                                    || text.keys().contains("voidcraft.plot.label.unidentified")))
                    .forEach(text -> labelled.add(text.text()));
            assertEquals(listed, labelled, "page " + page);
        }
    }

    @Test
    @DisplayName("a single page draws no page line")
    void aSinglePageHasNoPageLine() {
        assertFalse(draw(PlotFixtures.report(PlotFixtures.basic(1L, 0, 0)), DEFAULTS).drewKey("voidcraft.plot.page"));
    }

    @Test
    @DisplayName("every other disclosed fact is on the contact's fact line, worded, at the resolution disclosed")
    void factsAreListed() {
        Recorder recorder = draw(PlotFixtures.report(PlotFixtures.basic(4L, 1, 2)), NO_TEXT);

        assertTrue(recorder.resolved().contains("size 2/4 \u00b7 moving"), recorder.resolved().toString());
        assertFalse(draw(PlotFixtures.report(PlotFixtures.classified(6L, 4, 4, 2)), NO_TEXT)
                .drewKey("voidcraft.plot.facts"), "a contact disclosing nothing beyond the plot has no fact line");
    }

    @Test
    @DisplayName("a deep analysis's facts wrap across lines, and past the cap the last line says more were cut")
    void deepFactsWrapAndSayWhenCut() {
        List<DisclosedField> fields = new ArrayList<>(List.of(
                new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT),
                new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(3, 16)),
                new DisclosedField(KnowledgeField.RANGE_BAND, new DisclosedValue.Bucket(3, 16)),
                new DisclosedField(KnowledgeField.SIZE_BAND, new DisclosedValue.Bucket(3, 16)),
                new DisclosedField(KnowledgeField.SHIELD_FREQUENCY_EXACT, new DisclosedValue.Exact(937L)),
                new DisclosedField(KnowledgeField.CREW_COUNT, new DisclosedValue.Exact(12L))));
        for (int index = 0; index < 16; index++) {
            fields.add(new DisclosedField(KnowledgeField.SUBSYSTEM_INVENTORY, new DisclosedValue.Exact(index)));
        }
        ContactProjection deep = new ContactProjection(new ContactToken(4L), ContactState.TRACKED, ScanTier.DEEP,
                new dev.voidcraft.model.sensor.Confidence(1000), 0, dev.voidcraft.model.sensor.Provenance.OWN_SENSORS,
                EnumSet.allOf(CommandDomain.class), fields);
        ContactPlot plot = ScienceHudPresentation.plotOf(PlotFixtures.report(deep));
        Recorder recorder = new Recorder();
        ContactPlotPanel.Prepared prepared =
                ContactPlotPanel.prepare(null, plot, noLocks(), NO_TEXT, recorder, HINT);
        List<String> lines = prepared.facts(0).stream().map(ContactPlotPanelTest::resolve).toList();

        assertTrue(lines.size() > 1, "eighteen facts do not fit one line: " + lines);
        assertTrue(lines.size() <= ContactPlotPanel.MAX_FACT_LINES, lines.toString());
        for (String line : lines) {
            assertTrue(line.length() * GLYPH <= ContactPlotPanel.LEGEND_WIDTH, "too wide: " + line);
        }
        assertTrue(lines.get(0).startsWith("size 4/16 \u00b7 freq 937 \u00b7 crew 12"), lines.toString());
        String all = String.join(" ", lines);
        assertTrue(all.contains("subsystem 0"), "the wrapped lines reach the deep facts: " + lines);
        if (lines.size() == ContactPlotPanel.MAX_FACT_LINES && !all.contains("subsystem 15")) {
            assertTrue(lines.get(lines.size() - 1).endsWith("\u2026"), "a cut list says so: " + lines);
        }
    }

    @Test
    @DisplayName("contacts that fit one page draw one page, without holding back room for a page line")
    void aLegendThatFitsIsOnePage() {
        // Five basic contacts at three lines each (row, facts, words) are fifteen lines: under the heading,
        // exactly the sixteen a page holds.
        ScienceProjection report = PlotFixtures.report(PlotFixtures.basic(1L, 0, 0), PlotFixtures.basic(2L, 1, 0),
                PlotFixtures.basic(3L, 2, 0), PlotFixtures.basic(4L, 3, 0), PlotFixtures.basic(5L, 0, 1));
        ContactPlotPanel.Prepared prepared = ContactPlotPanel.prepare(null, ScienceHudPresentation.plotOf(report),
                noLocks(), DEFAULTS, new Recorder(), HINT);
        assertEquals(1, prepared.pages());
    }

    @Test
    @DisplayName("every fact any tier can disclose, to any role, in any legal shape, has an English string")
    void everyFactHasAString() {
        Set<String> missing = new TreeSet<>();
        for (ScanTier tier : ScanTier.values()) {
            Set<KnowledgeField> disclosed =
                    DisclosureMatrix.INSTANCE.disclosedAt(tier, EnumSet.allOf(CommandDomain.class));
            // Every field, including the four the plot draws as geometry: the Science console words
            // each disclosed fact through factOf, so none of them may reach a player as a raw key.
            for (KnowledgeField field : disclosed) {
                FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field);
                DisclosedValue value = switch (row.precisionAt(tier)) {
                    case EXISTENCE -> DisclosedValue.Existence.PRESENT;
                    case COARSE -> new DisclosedValue.Bucket(0, row.coarseScale());
                    case BANDED -> row.bandedScale() >= 2
                            ? new DisclosedValue.Bucket(0, row.bandedScale())
                            : new DisclosedValue.Vector(0L, 0L, 0L, row.vectorQuantum());
                    case EXACT -> row.vectorQuantum() >= 1
                            ? new DisclosedValue.Vector(0L, 0L, 0L, 1)
                            : new DisclosedValue.Exact(3L);
                    case ABSENT -> throw new IllegalStateException("never disclosed");
                };
                for (String key : keysOf(ContactPlotPanel.factOf(new DisclosedField(field, value)))) {
                    if (!LANG.has(key)) {
                        missing.add(tier + " " + field + ": " + key);
                    }
                }
            }
        }
        assertTrue(missing.isEmpty(), "facts with no string: " + missing);
    }

    @Test
    @DisplayName("prepared text is reused while nothing it was built from changes")
    void preparedTextIsReused() {
        ContactPlot plot = ScienceHudPresentation.plotOf(PlotFixtures.report(PlotFixtures.basic(1L, 0, 0)));
        LockTracker locks = lockOn(1L, LockState.LOCKED);
        ContactPlotPanel.Prepared first = ContactPlotPanel.prepare(null, plot, locks, DEFAULTS, new Counter(), HINT);

        assertSame(first, ContactPlotPanel.prepare(first, plot, locks, DEFAULTS, new Counter(), HINT));
        assertTrue(first != ContactPlotPanel.prepare(first, plot, locks, NO_TEXT, new Counter(), HINT),
                "a changed setting rewords");
        locks.accept(List.of(new LockRow(new ContactToken(1L), LockState.DEGRADED, LockCause.INTERFERENCE, 300, 1000,
                InterferenceBand.MODERATE)), 1L);
        assertTrue(first != ContactPlotPanel.prepare(first, plot, locks, DEFAULTS, new Counter(), HINT),
                "a changed lock rewords");
    }

    @Test
    @DisplayName("a frame at the contact ceiling costs a bounded number of draws per contact and allocates nothing")
    void aFrameIsBoundedAndAllocationFree() {
        int contacts = ContactPayloadCodec.MAXIMUM_CONTACTS;
        ScienceProjection report = manyContacts(contacts);
        ContactPlot plot = ScienceHudPresentation.plotOf(
                new ScienceProjection(report.knowledge(), report.progress(), report.solution(), report.locks(),
                        InterferenceBand.SEVERE, report.pointDefense()));
        LockTracker locks = new LockTracker(LockCueSink.NONE);
        List<LockRow> rows = new ArrayList<>();
        for (int index = 0; index < 16; index++) {
            rows.add(new LockRow(new ContactToken(index + 1L), LockState.LOCKED, LockCause.SUSTAINED, 700, 1000,
                    InterferenceBand.SEVERE));
        }
        locks.accept(rows, 0L);
        ContactPlotPanel.Prepared prepared = ContactPlotPanel.prepare(null, plot, locks, DEFAULTS, new Counter(), HINT);
        Counter counter = new Counter();
        ContactPlotPanel.render(counter, 0, 0, prepared, locks, 0L, DEFAULTS, 0);

        long grid = ContactPlotLayout.RANGE_RINGS * (long) ContactPlotLayout.RING_DOTS + 2L * (2 * 44 / 4 + 1) + 2;
        long arc = ContactPlotLayout.MAX_ANGULAR_SAMPLES + 1L;
        long edge = ContactPlotLayout.MAX_RADIAL_SAMPLES + 2L;
        long perContact = (long) ContactPlotLayout.MAX_ANGULAR_SAMPLES * ContactPlotLayout.MAX_RADIAL_SAMPLES
                + 2 * arc + 2 * edge + 4L * ContactPlotLayout.OPEN_TICK_PIXELS;
        long ceiling = grid + ContactPlot.Jamming.maximumSpeckles() + contacts * perContact;
        assertTrue(counter.fills <= ceiling, counter.fills + " fills against a ceiling of " + ceiling);
        // Text is what costs the engine allocation per call, so its count must not grow with the sky: the
        // compass and caption, one legend page, and a label only for each contact on that page.
        assertTrue(counter.texts <= 5 + 2 * ContactPlotPanel.MAX_LEGEND_LINES,
                counter.texts + " texts for " + contacts + " contacts");
        assertEquals(16, counter.rings, "one ring per lock, never more");

        Assumptions.assumeTrue(ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation needs HotSpot's ThreadMXBean");
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(threads.isThreadAllocatedMemorySupported() && threads.isThreadAllocatedMemoryEnabled());
        for (int frame = 0; frame < 2_000; frame++) {
            ContactPlotPanel.render(counter, 0, 0, prepared, locks, frame, DEFAULTS, frame);
        }
        long before = threads.getCurrentThreadAllocatedBytes();
        for (int frame = 0; frame < 2_000; frame++) {
            ContactPlotPanel.render(counter, 0, 0, prepared, locks, frame, DEFAULTS, frame);
            ContactPlotPanel.prepare(prepared, plot, locks, DEFAULTS, counter, HINT);
        }
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        assertTrue(allocated < 64 * 1024, "2,000 frames at the ceiling allocated " + allocated + " bytes");
    }

    @Test
    @DisplayName("an identified contact is drawn in the information colour, never the friendly one")
    void identifiedIsNotFriendly() {
        for (AccessibilityConfig config : List.of(DEFAULTS, COLOUR_SAFE)) {
            Recorder recorder = draw(PlotFixtures.report(PlotFixtures.classified(6L, 4, 4, 2)), noLocks(), config, 0L);
            Drawn row = recorder.texts.stream().filter(text -> text.keys().contains("voidcraft.plot.row")).findFirst()
                    .orElseThrow();
            assertEquals(ConsolePalette.TEXT_INFO, row.argb());
            String friendly = "#" + Integer.toHexString(ConsolePalette.stateArgb(ConsoleState.FRIENDLY, config));
            assertTrue(recorder.fills.stream().noneMatch(fill -> fill.endsWith(friendly)),
                    "nothing on the plot is painted the friendly colour");
        }
    }

    @Test
    @DisplayName("a contact whose progress the report did not carry says its scan outlook is unknown, not max")
    void missingProgressIsUnknown() {
        ContactProjection contact = PlotFixtures.basic(4L, 1, 1);
        ScienceProjection report = new ScienceProjection(new KnowledgeProjection(1L, List.of(contact)), List.of(),
                Optional.empty(), List.of(), InterferenceBand.NONE, Optional.empty());
        Recorder recorder = draw(report, NO_TEXT);

        assertTrue(recorder.resolved().contains("4?  unidentified  basic, next UNKNOWN  live 1s  90%"),
                recorder.resolved().toString());
        assertFalse(recorder.drewKey("voidcraft.tactical.target.scan_max"));
    }

    @Test
    @DisplayName("the outermost range band reads as open-ended and is drawn with ticks past the rim")
    void theOuterBandIsOpen() {
        Recorder recorder = draw(PlotFixtures.report(PlotFixtures.classified(6L, 4, 15, 2)), DEFAULTS);

        assertTrue(recorder.resolved().contains("brg 90°–113°  rng 16/16+  fix close  no lock"),
                recorder.resolved().toString());
        int centre = ContactPlotPanel.MARGIN + ContactPlotPanel.RADIUS;
        int beyond = (ContactPlotPanel.RADIUS + 1) * (ContactPlotPanel.RADIUS + 1);
        int within = (ContactPlotPanel.RADIUS + 5) * (ContactPlotPanel.RADIUS + 5);
        assertTrue(recorder.fills.stream().anyMatch(fill -> {
            String[] edges = fill.substring(0, fill.indexOf('#')).split(",");
            int dx = Integer.parseInt(edges[0]) - centre;
            int dy = Integer.parseInt(edges[1]) - centre;
            return dx * dx + dy * dy > beyond && dx * dx + dy * dy < within;
        }), "an open band reaches past the rim");
    }

    @Test
    @DisplayName("the legend lists locked contacts first, then the freshest, whatever order the report used")
    void theLegendListsWhatMattersFirst() {
        ScienceProjection report = PlotFixtures.report(
                PlotFixtures.aged(PlotFixtures.basic(1L, 0, 0), ContactState.STALE, 150),
                PlotFixtures.basic(2L, 1, 1),
                PlotFixtures.aged(PlotFixtures.basic(3L, 2, 2), ContactState.DEGRADED, 50),
                PlotFixtures.basic(4L, 3, 3));
        Recorder recorder = draw(report, lockOn(4L, LockState.LOCKED), NO_TEXT, 0L);

        List<String> rows = recorder.texts.stream().filter(text -> text.keys().contains("voidcraft.plot.row"))
                .map(text -> text.text().substring(0, 2)).toList();
        assertEquals(List.of("4?", "2?", "3?", "1?"), rows);
    }

    @Test
    @DisplayName("a label near the east rim turns inward instead of running into the legend")
    void labelsStayInsideThePlot() {
        Recorder recorder = draw(PlotFixtures.report(PlotFixtures.classified(1234L, 4, 15, 2)), DEFAULTS);

        Drawn label = recorder.texts.stream().filter(text -> text.keys().equals(List.of("voidcraft.plot.label")))
                .findFirst().orElseThrow();
        assertTrue(label.x() + label.text().length() * GLYPH <= ContactPlotPanel.PLOT_SIZE,
                "label ends at " + (label.x() + label.text().length() * GLYPH));
    }

    @Test
    @DisplayName("a vague fix in a sector touching north is stippled on both sides of it")
    void aSectorAcrossNorthWraps() {
        ContactProjection vague = PlotFixtures.contact(5L, ContactState.DEGRADED, ScanTier.BASIC, 0, 100,
                PlotFixtures.basic(5L, 0, 1).fields());
        ContactPlot.Contact entry = ScienceHudPresentation.plotOf(PlotFixtures.report(vague)).contacts().get(0);
        int angular = ContactPlotLayout.angularSamples(entry, ContactPlotPanel.RADIUS);
        boolean west = false;
        boolean east = false;
        for (int index = 0; index < angular; index++) {
            double bearing = ContactPlotLayout.sampleBearing(entry, index, angular);
            west |= ContactPlotLayout.offsetX(bearing, 0.4, ContactPlotPanel.RADIUS) < 0;
            east |= ContactPlotLayout.offsetX(bearing, 0.4, ContactPlotPanel.RADIUS) > 0;
        }
        assertTrue(west && east, "a vague fix in the north-east quadrant spills west of north");
    }

    private static ScienceProjection manyContacts(int count) {
        ContactProjection[] contacts = new ContactProjection[count];
        for (int index = 0; index < count; index++) {
            contacts[index] = index % 2 == 0
                    ? PlotFixtures.basic(index + 1L, index % 4, (index / 4) % 4)
                    : PlotFixtures.classified(index + 1L, index % 16, (index / 16) % 16, index % 4);
        }
        return PlotFixtures.report(contacts);
    }

    private static JsonObject lang() {
        try (InputStream stream = ContactPlotPanelTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        } catch (IOException unreadable) {
            throw new AssertionError(unreadable);
        }
    }

    /** The English a component reads as, with its arguments substituted. */
    private static String resolve(Component component) {
        StringBuilder out = new StringBuilder();
        if (component.getContents() instanceof TranslatableContents translatable) {
            String pattern = LANG.has(translatable.getKey())
                    ? LANG.get(translatable.getKey()).getAsString()
                    : translatable.getKey();
            Object[] args = translatable.getArgs();
            int next = 0;
            for (int index = 0; index < pattern.length(); index++) {
                char c = pattern.charAt(index);
                if (c == '%' && index + 1 < pattern.length()) {
                    char kind = pattern.charAt(index + 1);
                    if (kind == 's' && next < args.length) {
                        Object arg = args[next++];
                        out.append(arg instanceof Component nested ? resolve(nested) : String.valueOf(arg));
                        index++;
                        continue;
                    }
                    if (kind == '%') {
                        out.append('%');
                        index++;
                        continue;
                    }
                }
                out.append(c);
            }
        } else if (component.getContents() instanceof LiteralContents literal) {
            out.append(literal.text());
        }
        for (Component sibling : component.getSiblings()) {
            out.append(resolve(sibling));
        }
        return out.toString();
    }

    private static List<String> keysOf(Component component) {
        List<String> keys = new ArrayList<>();
        if (component.getContents() instanceof TranslatableContents translatable) {
            keys.add(translatable.getKey());
            for (Object arg : translatable.getArgs()) {
                if (arg instanceof Component nested) {
                    keys.addAll(keysOf(nested));
                }
            }
        }
        for (Component sibling : component.getSiblings()) {
            keys.addAll(keysOf(sibling));
        }
        return keys;
    }
}
