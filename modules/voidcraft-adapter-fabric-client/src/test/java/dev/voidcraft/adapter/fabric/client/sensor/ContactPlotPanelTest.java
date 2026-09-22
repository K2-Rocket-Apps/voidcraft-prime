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
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #164: what the tactical plot actually draws, through a recording surface — the decoy and
 * jamming rules as rendered output rather than as decisions, the text-alternative path, the shared
 * lock ring, and the per-frame cost.
 */
class ContactPlotPanelTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();
    private static final AccessibilityConfig NO_TEXT = new AccessibilityConfig(false, false, false, 1.0, false, false);
    private static final AccessibilityConfig COLOUR_SAFE =
            new AccessibilityConfig(false, false, false, 1.0, true, true);
    private static final JsonObject LANG = lang();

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
    }

    private record Drawn(String text, List<String> keys, int x, int y, int argb) {
    }

    private static Recorder draw(ScienceProjection report, LockTracker locks, AccessibilityConfig config, long tick) {
        ContactPlot plot = ScienceHudPresentation.plotOf(report);
        ContactPlotPanel.Prepared prepared = ContactPlotPanel.prepare(null, plot, locks, config);
        Recorder recorder = new Recorder();
        ContactPlotPanel.render(recorder, 0, 0, prepared, locks, tick, config);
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
        assertEquals("4?  unidentified  basic → classified 45%  live 1s", row.text());
        assertEquals(unknown, row.argb());
        assertTrue(recorder.resolved().contains("4?"), "the marker's own label carries the question mark");
    }

    @Test
    @DisplayName("an identified contact shows its relation as the bucket it is, not as a side")
    void anIdentifiedContactShowsItsBucket() {
        Recorder recorder = draw(PlotFixtures.report(PlotFixtures.classified(6L, 4, 4, 2)), NO_TEXT);

        assertTrue(recorder.resolved().contains("6  IFF 3/4  classified → analysed 45%  live 1s"),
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
        assertEquals("~ 2?  unidentified  basic → classified 45%  STALE 8s", row.text());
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
        assertTrue(lines.contains("brg 90°–113°  rng 10/16  fix close  conf 80%  lock locked"),
                lines.toString());
        assertTrue(lines.contains("no position  fix vague  conf 20%  no lock"), lines.toString());
        assertTrue(lines.contains("!! Jamming severe — whole picture degraded, source unknown"), lines.toString());
        assertTrue(lines.contains("? 8?  unidentified  unscanned → basic 45%  fading 3s"), lines.toString());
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
        int x = centre + ContactPlotLayout.offsetX(ContactPlotLayout.markerBearing(contact),
                ContactPlotLayout.markerRange(contact), ContactPlotPanel.RADIUS);
        int y = centre + ContactPlotLayout.offsetY(ContactPlotLayout.markerBearing(contact),
                ContactPlotLayout.markerRange(contact), ContactPlotPanel.RADIUS);
        assertEquals(List.of(x + "," + y + " 4"), recorder.rings);
    }

    @Test
    @DisplayName("a decoy is drawn exactly as a ship with the same disclosed values: every fill, every word")
    void aDecoyIsDrawnExactlyAsAShip() {
        ContactProjection ship = PlotFixtures.classified(3L, 6, 11, 2);
        ContactProjection decoy = PlotFixtures.retokened(ship, 3L);
        // Two sessions, one looking at a ship and one at the decoy imitating it, under the same
        // observer-local token: the client cannot draw them differently.
        Recorder asShip = draw(PlotFixtures.report(InterferenceBand.LIGHT, ship), lockOn(3L, LockState.ACQUIRING),
                DEFAULTS, 40L);
        Recorder asDecoy = draw(PlotFixtures.report(InterferenceBand.LIGHT, decoy), lockOn(3L, LockState.ACQUIRING),
                DEFAULTS, 40L);
        assertEquals(asShip.fills, asDecoy.fills);
        assertEquals(asShip.texts, asDecoy.texts);
        assertEquals(asShip.rings, asDecoy.rings);

        // And side by side under two tokens, the two contacts' own drawing is the same shape and colour.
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
    @DisplayName("a legend with more contacts than lines lists what fits and counts the rest")
    void theLegendOverflowsHonestly() {
        Recorder recorder = draw(manyContacts(40), DEFAULTS);

        long rows = recorder.texts.stream().filter(text -> text.keys().contains("voidcraft.plot.row")).count();
        assertEquals(ContactPlotPanel.legendShown(40, false, true), rows);
        long shown = rows;
        assertTrue(recorder.resolved().contains("+" + (40 - shown) + " more"), recorder.resolved().toString());
        assertTrue(recorder.texts.stream().allMatch(text -> text.y() < ContactPlotPanel.MAX_LEGEND_LINES
                * ContactPlotPanel.LINE || text.x() < ContactPlotPanel.LEGEND_X));
    }

    @Test
    @DisplayName("prepared text is reused while nothing it was built from changes")
    void preparedTextIsReused() {
        ContactPlot plot = ScienceHudPresentation.plotOf(PlotFixtures.report(PlotFixtures.basic(1L, 0, 0)));
        LockTracker locks = lockOn(1L, LockState.LOCKED);
        ContactPlotPanel.Prepared first = ContactPlotPanel.prepare(null, plot, locks, DEFAULTS);

        assertSame(first, ContactPlotPanel.prepare(first, plot, locks, DEFAULTS));
        assertTrue(first != ContactPlotPanel.prepare(first, plot, locks, NO_TEXT), "a changed setting rewords");
        locks.accept(List.of(new LockRow(new ContactToken(1L), LockState.DEGRADED, LockCause.INTERFERENCE, 300, 1000,
                InterferenceBand.MODERATE)), 1L);
        assertTrue(first != ContactPlotPanel.prepare(first, plot, locks, DEFAULTS), "a changed lock rewords");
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
        ContactPlotPanel.Prepared prepared = ContactPlotPanel.prepare(null, plot, locks, DEFAULTS);
        Counter counter = new Counter();
        ContactPlotPanel.render(counter, 0, 0, prepared, locks, 0L, DEFAULTS);

        long grid = ContactPlotLayout.RANGE_RINGS * (long) ContactPlotLayout.RING_DOTS + 2L * (2 * 44 / 3 + 1) + 2;
        long perContact = (long) ContactPlotLayout.MAX_ANGULAR_SAMPLES * ContactPlotLayout.MAX_RADIAL_SAMPLES + 4;
        long ceiling = grid + ContactPlot.Jamming.maximumSpeckles() + contacts * perContact;
        assertTrue(counter.fills <= ceiling, counter.fills + " fills against a ceiling of " + ceiling);
        assertTrue(counter.texts <= 6 + contacts + ContactPlotPanel.MAX_LEGEND_LINES, counter.texts + " texts");
        assertEquals(16, counter.rings, "one ring per lock, never more");

        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        for (int frame = 0; frame < 2_000; frame++) {
            ContactPlotPanel.render(counter, 0, 0, prepared, locks, frame, DEFAULTS);
        }
        long before = threads.getCurrentThreadAllocatedBytes();
        for (int frame = 0; frame < 2_000; frame++) {
            ContactPlotPanel.render(counter, 0, 0, prepared, locks, frame, DEFAULTS);
            ContactPlotPanel.prepare(prepared, plot, locks, DEFAULTS);
        }
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        assertTrue(allocated < 64 * 1024, "2,000 frames at the ceiling allocated " + allocated + " bytes");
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
        } else {
            out.append(component.getString());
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
        return keys;
    }
}
