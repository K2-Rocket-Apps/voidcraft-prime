package dev.voidcraft.adapter.fabric.client.hud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.OverlayFixtures;
import dev.voidcraft.client.hud.OverlayFrame;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.OverlayMark;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.lock.LockCueSink;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.sensor.ContactPlot;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.sensor.ContactPayloadCodec;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.LiteralContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #216: what the overlay renderer actually draws, through a recording surface — every shape, the
 * shared lock ring, stacked tags, the text alternative, the jamming wash, a decoy drawn exactly as a
 * ship, and the per-frame cost.
 */
class TacticalOverlayPanelTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();
    private static final AccessibilityConfig NO_TEXT = new AccessibilityConfig(false, false, false, 1.0, false, false);
    private static final JsonObject LANG = lang();
    private static final int GLYPH = 6;
    private static final double ROUND_SPEED = 300.0;

    /** Everything the renderer drew, in order. */
    private static final class Recorder implements TacticalOverlayPanel.Surface {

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
        public void lockRing(int centreX, int centreY, int radius, LockTracker.Track track, long tick,
                AccessibilityConfig config) {
            rings.add(centreX + "," + centreY + " r" + radius + " " + track.readout().contact().value());
        }

        @Override
        public int width(Component text) {
            return resolve(text).length() * GLYPH;
        }

        @Override
        public Component clip(Component text, int maxWidth) {
            return text;
        }

        boolean drewKey(String key) {
            return texts.stream().anyMatch(text -> text.keys().contains(key));
        }

        List<Drawn> tags() {
            return texts.stream().filter(text -> text.keys().contains(OverlayKeys.TAG)).toList();
        }
    }

    /** A surface that only counts, so measuring a frame's allocation measures the renderer's and nothing else. */
    private static final class Counter implements TacticalOverlayPanel.Surface {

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
        public void lockRing(int centreX, int centreY, int radius, LockTracker.Track track, long tick,
                AccessibilityConfig config) {
            rings++;
        }

        @Override
        public int width(Component text) {
            return 60;
        }

        @Override
        public Component clip(Component text, int maxWidth) {
            return text;
        }
    }

    private record Drawn(String text, List<String> keys, int x, int y, int argb) {
    }

    private static LockTracker locksOf(ScienceProjection report) {
        LockTracker locks = new LockTracker(LockCueSink.NONE);
        locks.accept(ScienceHudPresentation.lockRowsOf(report), 0L);
        for (long tick = 1; tick < 200; tick++) {
            locks.advance(tick, DEFAULTS);
        }
        return locks;
    }

    private static Recorder draw(ScienceProjection report, AccessibilityConfig config) {
        return draw(OverlayFixtures.north(), report, config);
    }

    private static Recorder draw(ViewPose pose, ScienceProjection report, AccessibilityConfig config) {
        return draw(pose, report, config, TacticalOverlay.LineOfSight.CLEAR);
    }

    private static Recorder draw(ViewPose pose, ScienceProjection report, AccessibilityConfig config,
            TacticalOverlay.LineOfSight sight) {
        return draw(pose, report, config, sight, 0);
    }

    private static Recorder draw(ViewPose pose, ScienceProjection report, AccessibilityConfig config,
            TacticalOverlay.LineOfSight sight, int reservedBottom) {
        OverlayContacts contacts = OverlayContacts.of(report);
        OverlayFrame frame = new OverlayFrame();
        TacticalOverlay.compute(pose, contacts, config, ROUND_SPEED, 0L, 0, sight, frame);
        Recorder recorder = new Recorder();
        TacticalOverlayPanel.Prepared prepared = TacticalOverlayPanel.prepare(null, contacts, config, recorder);
        TacticalOverlayPanel.render(recorder, 0, 0, pose.width(), pose.height(), frame, prepared, locksOf(report), 0L,
                config, reservedBottom);
        return recorder;
    }

    @Test
    @DisplayName("an empty sky draws the caption and says no contacts are held")
    void anEmptySky() {
        Recorder recorder = draw(OverlayFixtures.report().build(), DEFAULTS);
        assertTrue(recorder.drewKey(OverlayKeys.CAPTION));
        assertTrue(recorder.drewKey(OverlayKeys.NONE));
        assertTrue(recorder.tags().isEmpty());
        assertTrue(recorder.rings.isEmpty());
    }

    @Test
    @DisplayName("a locked contact is ringed by the lock component's own ring, around its bracket")
    void aLockIsRingedByTheSharedRing() {
        ScienceProjection report = OverlayFixtures.report()
                .with(OverlayFixtures.hostileAt(1, 0, 0, -600), OverlayFixtures.hostileAt(2, 60, 0, -600))
                .lock(1, LockState.LOCKED, 1000).build();
        Recorder recorder = draw(report, DEFAULTS);
        OverlayMark bracket = OverlayFixtures.markOf(
                TacticalOverlay.marksOf(OverlayFixtures.north(), report, DEFAULTS, OptionalDouble.empty()), 1);
        assertEquals(List.of(Math.round(bracket.x()) + "," + Math.round(bracket.y()) + " r"
                + (Math.round(bracket.halfSize()) + 5) + " 1"), recorder.rings, "one ring, on the locked contact only");
    }

    @Test
    @DisplayName("every tag names its contact and says its relation in words, so nothing is told by colour alone")
    void tagsCarryTheRelationInWords() {
        ScienceProjection report = OverlayFixtures.report()
                .with(OverlayFixtures.hostileAt(1, -40, 0, -600),
                        OverlayFixtures.contact(2).bearing(0, 16).position(40, 0, -600).build(),
                        OverlayFixtures.bearingOnly(3, 0))
                .select(1).build();
        List<Drawn> tags = draw(report, DEFAULTS).tags();
        assertEquals(3, tags.size());
        // Legible without a legend: the number marked as a number, the relation spelled out, the range
        // with its unit, and a range band said as a band.
        assertTrue(tags.get(0).text().startsWith("> #1 HOSTILE"), tags.get(0).text());
        assertTrue(tags.get(0).text().contains("600 m"), tags.get(0).text());
        assertTrue(tags.stream().anyMatch(tag -> tag.text().startsWith("#2 UNKNOWN")), tags.toString());
        assertTrue(tags.stream().anyMatch(tag -> tag.text().startsWith("#3 UNKNOWN")
                        && tag.text().contains("range band 2 of 4")),
                "a bearing-only contact's tag gives the band, never a number inside it: " + tags);
    }

    @Test
    @DisplayName("a crowd's tags are stacked: no two overlap, and all stay on the view")
    void crowdedTagsDoNotOverlap() {
        List<ContactProjection> crowd = new ArrayList<>();
        for (int index = 0; index < OverlayFrame.DRAW_CAP; index++) {
            crowd.add(OverlayFixtures.hostileAt(index + 1, index * 0.5, 0, -1500));
        }
        Recorder recorder = draw(OverlayFixtures.report().with(crowd.toArray(ContactProjection[]::new)).build(),
                DEFAULTS);
        List<Drawn> tags = recorder.tags();
        assertEquals(OverlayFrame.DRAW_CAP, tags.size());
        for (Drawn tag : tags) {
            int tagWidth = tag.text().length() * GLYPH;
            for (Drawn other : recorder.texts) {
                if (other == tag || other.keys().contains(OverlayKeys.TAG)) {
                    continue;
                }
                int otherWidth = other.text().length() * GLYPH;
                boolean overlap = tag.x() < other.x() + otherWidth && other.x() < tag.x() + tagWidth
                        && tag.y() < other.y() + TacticalOverlayPanel.LINE
                        && other.y() < tag.y() + TacticalOverlayPanel.LINE;
                assertFalse(overlap, tag + " lies on the text column's " + other);
            }
        }
        for (int a = 0; a < tags.size(); a++) {
            Drawn first = tags.get(a);
            int firstWidth = first.text().length() * GLYPH;
            assertTrue(first.x() >= 0 && first.x() + firstWidth <= OverlayFixtures.WIDTH, "clipped: " + first);
            assertTrue(first.y() >= 0 && first.y() + TacticalOverlayPanel.LINE <= OverlayFixtures.HEIGHT,
                    "clipped: " + first);
            for (int b = a + 1; b < tags.size(); b++) {
                Drawn second = tags.get(b);
                int secondWidth = second.text().length() * GLYPH;
                boolean overlap = first.x() < second.x() + secondWidth && second.x() < first.x() + firstWidth
                        && first.y() < second.y() + TacticalOverlayPanel.LINE
                        && second.y() < first.y() + TacticalOverlayPanel.LINE;
                assertFalse(overlap, first + " overlaps " + second);
            }
        }
    }

    @Test
    @DisplayName("the text alternative lists every contact when on, and is gone when off")
    void theTextAlternativeFollowsTheSetting() {
        ScienceProjection report = OverlayFixtures.report()
                .with(OverlayFixtures.hostileAt(1, 0, 0, -600), OverlayFixtures.bearingOnly(2, 2))
                .lock(1, LockState.ACQUIRING, 300).build();
        Recorder on = draw(report, DEFAULTS);
        assertTrue(on.drewKey(OverlayKeys.LISTING_HEADING));
        List<Drawn> lines = on.texts.stream().filter(text -> text.keys().contains(OverlayKeys.LISTING_LINE)).toList();
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).text().contains("HOSTILE box") && lines.get(0).text().contains("acquiring"),
                lines.get(0).text());
        assertTrue(lines.get(1).text().contains("strobe 180–270°") && lines.get(1).text().contains("rng 2/4"),
                lines.get(1).text());
        Recorder off = draw(report, NO_TEXT);
        assertFalse(off.drewKey(OverlayKeys.LISTING_HEADING));
        assertFalse(off.drewKey(OverlayKeys.LISTING_LINE));
    }

    @Test
    @DisplayName("a designated contact off the edge of the view is framed in the selection colour")
    void aSelectedChevronIsFramed() {
        String selection = "#" + Integer.toHexString(dev.voidcraft.client.bridge.ConsolePalette.stateArgb(
                dev.voidcraft.client.bridge.ConsoleState.SELECTED, DEFAULTS));
        ScienceProjection behind = OverlayFixtures.report().with(OverlayFixtures.hostileAt(1, 0, 0, 900)).select(1)
                .build();
        assertTrue(draw(behind, DEFAULTS).fills.stream().anyMatch(fill -> fill.endsWith(selection)),
                "the selected chevron is framed");
        ScienceProjection undesignated = OverlayFixtures.report().with(OverlayFixtures.hostileAt(1, 0, 0, 900))
                .build();
        assertTrue(draw(undesignated, DEFAULTS).fills.stream().noneMatch(fill -> fill.endsWith(selection)),
                "an undesignated chevron is not");
    }

    @Test
    @DisplayName("ADR-0078: through the hull a mark keeps its faint bracket and ring and draws no tag, card or ladder")
    void throughTheHullNoWords() {
        // The Tactical View from a bridge: the designated, locked contact lies behind the hull, where the main
        // viewscreen shows it with its own tag. A second, in plain sight, is worded as ever.
        ScienceProjection report = OverlayFixtures.report()
                .with(OverlayFixtures.hostileAt(1, 0, 0, -110), OverlayFixtures.hostileAt(2, 200, 0, -600))
                .lock(1, LockState.LOCKED, 1000).select(1).build();
        Recorder hidden = draw(OverlayFixtures.north(), report, DEFAULTS, (x, y, z) -> x < 100.0);
        List<Drawn> tags = hidden.tags();
        assertEquals(1, tags.size(), "only the contact in plain sight is tagged: " + tags);
        assertTrue(tags.get(0).text().startsWith("#2 "), tags.get(0).text());
        assertFalse(hidden.texts.stream().anyMatch(text -> text.text().startsWith("> #1")),
                "no card for the target behind the hull");
        assertFalse(hidden.texts.stream().anyMatch(text -> text.keys().stream()
                .anyMatch(key -> key.startsWith("voidcraft.overlay.card.lock"))), "and no card lock line");
        assertEquals(1, hidden.rings.size(), "the lock ring stays, faint, where the target is believed to be");
        assertTrue(hidden.drewKey(OverlayKeys.LADDER), "the contact in plain sight is still ticked");

        Recorder allHidden = draw(OverlayFixtures.north(), report, DEFAULTS, (x, y, z) -> true);
        assertTrue(allHidden.tags().isEmpty(), "nothing seen directly, no tags: " + allHidden.tags());
        assertFalse(allHidden.drewKey(OverlayKeys.LADDER),
                "and no ladder, which would lie over the main viewscreen's own");
        assertEquals(1, allHidden.rings.size());

        Recorder clear = draw(OverlayFixtures.north(), report, DEFAULTS, TacticalOverlay.LineOfSight.CLEAR);
        assertEquals(2, clear.tags().size(), "in plain sight both are worded, the target as its card");
        assertTrue(clear.drewKey(OverlayKeys.LADDER));
    }

    @Test
    @DisplayName("ADR-0078: with the foot of the view reserved for the caller's controls, no word is drawn in it")
    void noWordInTheReservedFoot() {
        // The Tactical View's foot carries its command row and read-out. In the first live capture of a lock the
        // range ladder ran down behind them, its lowest label under the read-out's first line. Fourteen contacts
        // in plain sight, one of them low in the view, where its tag would land in the foot.
        List<ContactProjection> crowd = new ArrayList<>();
        crowd.add(OverlayFixtures.hostileAt(1, 0, -360, -600));
        for (int index = 2; index <= 14; index++) {
            crowd.add(OverlayFixtures.hostileAt(index, -300 + index * 40, (index % 3) * 60 - 60, -600));
        }
        ScienceProjection report = OverlayFixtures.report().with(crowd.toArray(ContactProjection[]::new))
                .lock(2, LockState.LOCKED, 1000).select(2).build();
        int reserved = 250;
        int wordsBottom = OverlayFixtures.HEIGHT - reserved;

        Recorder open = draw(OverlayFixtures.north(), report, DEFAULTS, TacticalOverlay.LineOfSight.CLEAR, 0);
        Drawn lowTag = open.tags().stream().filter(tag -> tag.text().startsWith("#1 ")).findFirst().orElseThrow();
        assertTrue(lowTag.y() + TacticalOverlayPanel.LINE > wordsBottom,
                "unreserved, the low contact's tag lies where the controls would be: " + lowTag);

        Recorder footed = draw(OverlayFixtures.north(), report, DEFAULTS, TacticalOverlay.LineOfSight.CLEAR, reserved);
        assertTrue(footed.drewKey(OverlayKeys.LADDER), "the ladder is drawn, shorter");
        assertTrue(footed.drewKey(OverlayKeys.LISTING_MORE), "the listing is cut above the foot and says so");
        assertTrue(listed(footed) < listed(open), "fewer listing lines fit above the foot: " + listed(footed)
                + " of " + listed(open));
        assertEquals(open.tags().size(), footed.tags().size(), "every tag is still drawn: " + footed.tags());
        for (Drawn text : footed.texts) {
            assertTrue(text.y() >= 0 && text.y() + TacticalOverlayPanel.LINE <= wordsBottom,
                    text + " lies in the reserved foot, below " + wordsBottom);
        }
        assertEquals(1, footed.rings.size(), "marks and rings are drawn wherever their contacts are");
    }

    private static long listed(Recorder recorder) {
        return recorder.texts.stream().filter(text -> text.keys().contains(OverlayKeys.LISTING_LINE)).count();
    }

    @Test
    @DisplayName("jamming washes the view with the band's speckles and says so, naming no direction")
    void jammingWashesTheView() {
        ScienceProjection report = OverlayFixtures.report().jammed(InterferenceBand.MODERATE)
                .with(OverlayFixtures.hostileAt(1, 0, 0, -600)).build();
        Recorder recorder = draw(report, DEFAULTS);
        assertTrue(recorder.drewKey(OverlayKeys.JAMMED));
        long speckles = recorder.fills.stream().filter(fill -> fill.endsWith("#90c0d0e0")).count();
        assertEquals(ContactPlot.Jamming.of(InterferenceBand.MODERATE).speckles(), speckles);
    }

    @Test
    @DisplayName("contacts past the draw cap are counted on screen, not dropped silently")
    void theHiddenCountIsShown() {
        List<ContactProjection> crowd = new ArrayList<>();
        for (int index = 0; index < 30; index++) {
            crowd.add(OverlayFixtures.hostileAt(index + 1, index, 0, -900));
        }
        Recorder recorder = draw(OverlayFixtures.report().with(crowd.toArray(ContactProjection[]::new)).build(),
                DEFAULTS);
        assertTrue(recorder.texts.stream().anyMatch(text -> text.text().equals("+6 more not marked")));
        assertTrue(recorder.texts.stream().anyMatch(text -> text.text().equals("+18 more: the Plot lists all")),
                "the listing names twelve contacts and says how many more there are");
    }

    @Test
    @DisplayName("a decoy is drawn exactly as a ship: every fill, every ring and every word but its number")
    void aDecoyIsDrawnExactlyAsAShip() {
        ContactProjection ship = OverlayFixtures.contact(90001).bearing(0, 16).range(5, 16).position(30, 10, -700)
                .velocity(8, 0, -3).relation(IffRelation.HOSTILE).build();
        ContactProjection decoy = new ContactProjection(new ContactToken(90002), ship.state(), ship.tier(),
                ship.confidence(), ship.ageTicks(), ship.provenance(), ship.grants(), ship.fields());
        Recorder shipDrawn = draw(OverlayFixtures.report().with(ship).lock(90001, LockState.LOCKED, 1000).build(),
                DEFAULTS);
        Recorder decoyDrawn = draw(OverlayFixtures.report().with(decoy).lock(90002, LockState.LOCKED, 1000).build(),
                DEFAULTS);
        assertEquals(1, shipDrawn.rings.size());
        assertEquals(shipDrawn.fills, decoyDrawn.fills);
        assertEquals(shipDrawn.rings.stream().map(ring -> ring.replace("90001", "#")).toList(),
                decoyDrawn.rings.stream().map(ring -> ring.replace("90002", "#")).toList());
        List<String> shipWords = shipDrawn.texts.stream().map(text -> text.text().replace("90001", "#")).toList();
        List<String> decoyWords = decoyDrawn.texts.stream().map(text -> text.text().replace("90002", "#")).toList();
        assertEquals(shipWords, decoyWords);
    }

    @Test
    @DisplayName("prepared text is reused while the report and the setting hold")
    void preparedTextIsReused() {
        OverlayContacts contacts = OverlayContacts.of(OverlayFixtures.report()
                .with(OverlayFixtures.hostileAt(1, 0, 0, -600)).build());
        TacticalOverlayPanel.Prepared first = TacticalOverlayPanel.prepare(null, contacts, DEFAULTS, new Counter());
        assertSame(first, TacticalOverlayPanel.prepare(first, contacts, DEFAULTS, new Counter()));
        assertTrue(first != TacticalOverlayPanel.prepare(first, contacts, NO_TEXT, new Counter()));
        assertTrue(first != TacticalOverlayPanel.prepare(first, OverlayContacts.of(OverlayFixtures.report()
                .with(OverlayFixtures.hostileAt(1, 0, 0, -600)).build()), DEFAULTS, new Counter()));
    }

    @Test
    @DisplayName("a frame at the draw cap is bounded, and drawing it again allocates nothing")
    void aFrameIsBoundedAndAllocationFree() {
        List<ContactProjection> contacts = new ArrayList<>();
        for (int index = 0; index < ContactPayloadCodec.MAXIMUM_CONTACTS; index++) {
            contacts.add(index % 3 == 0
                    ? OverlayFixtures.bearingOnly(index + 1, index % 4)
                    : OverlayFixtures.contact(index + 1).bearing(0, 16).position(index * 4.0 - 500, index % 9, -1200)
                            .velocity(20, 0, 0).relation(IffRelation.values()[index % 4]).build());
        }
        OverlayFixtures.Report builder = OverlayFixtures.report().jammed(InterferenceBand.SEVERE)
                .with(contacts.toArray(ContactProjection[]::new));
        for (int lock = 0; lock < 16; lock++) {
            builder.lock(3L * lock + 2, LockState.LOCKED, 1000);
        }
        ScienceProjection report = builder.select(2).build();
        OverlayContacts decoded = OverlayContacts.of(report);
        LockTracker locks = locksOf(report);
        ViewPose pose = OverlayFixtures.north();
        OverlayFrame frame = new OverlayFrame();
        Counter counter = new Counter();
        TacticalOverlay.compute(pose, decoded, DEFAULTS, ROUND_SPEED, 0L, frame);
        TacticalOverlayPanel.Prepared prepared = TacticalOverlayPanel.prepare(null, decoded, DEFAULTS, counter);
        TacticalOverlayPanel.render(counter, 0, 0, pose.width(), pose.height(), frame, prepared, locks, 0L, DEFAULTS);
        assertEquals(16, counter.rings, "one ring per lock, never more");
        assertTrue(counter.texts <= OverlayFrame.DRAW_CAP + 4 + pose.height() / TacticalOverlayPanel.LINE,
                counter.texts + " texts: the tags, four status lines and the listing that fits");

        Assumptions.assumeTrue(ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation needs HotSpot's ThreadMXBean");
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(threads.isThreadAllocatedMemorySupported() && threads.isThreadAllocatedMemoryEnabled());
        for (int warm = 0; warm < 5_000; warm++) {
            TacticalOverlay.compute(pose, decoded, DEFAULTS, ROUND_SPEED, warm, frame);
            TacticalOverlayPanel.render(counter, 0, 0, pose.width(), pose.height(), frame, prepared, locks, warm,
                    DEFAULTS);
        }
        long before = threads.getCurrentThreadAllocatedBytes();
        for (int tick = 0; tick < 2_000; tick++) {
            TacticalOverlay.compute(pose, decoded, DEFAULTS, ROUND_SPEED, tick, frame);
            prepared = TacticalOverlayPanel.prepare(prepared, decoded, DEFAULTS, counter);
            TacticalOverlayPanel.render(counter, 0, 0, pose.width(), pose.height(), frame, prepared, locks, tick,
                    DEFAULTS);
        }
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        assertTrue(allocated < 64 * 1024, "2,000 frames at the ceiling allocated " + allocated + " bytes");
    }

    private static JsonObject lang() {
        try (InputStream stream = TacticalOverlayPanelTest.class.getResourceAsStream(
                "/assets/voidcraft/lang/en_us.json")) {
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
                boolean argument = c == '%' && index + 1 < pattern.length() && pattern.charAt(index + 1) == 's';
                if (argument && next < args.length) {
                    Object arg = args[next++];
                    out.append(arg instanceof Component nested ? resolve(nested) : String.valueOf(arg));
                    index++;
                    continue;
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
