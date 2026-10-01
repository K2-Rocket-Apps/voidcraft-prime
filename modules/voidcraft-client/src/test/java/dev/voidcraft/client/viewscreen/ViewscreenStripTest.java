package dev.voidcraft.client.viewscreen;

import static dev.voidcraft.client.hud.OverlayFixtures.hostileAt;
import static dev.voidcraft.client.hud.OverlayFixtures.report;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.lock.LockIndicatorPresentation;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.viewscreen.ViewerView;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToIntFunction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0078 D7: the main viewscreen's two-line header never reaches the Tactical badge. Both lines are
 * laid out in the room left of the badge, measured with a font-width function, and drop their least
 * important trailing fields — or, as a last resort, end in an ellipsis — rather than run on under it.
 *
 * <p>The first live capture of a tracked, locked target (frames 13–14 of
 * {@code verification/issue-286-viewscreen}) showed the read-out running the width of the picture, its end
 * lying across the "TAC MANNED" badge on a panel seen at an angle.
 */
class ViewscreenStripTest {

    /** The overlay's logical width on a viewscreen: {@code ViewscreenTacticalOverlay.WIDTH}. */
    private static final int STRIP_WIDTH = 256;

    private static final Map<String, String> LANG = lang();

    /** The vanilla font's advances, near enough: six a glyph, four a space, two or three for the thin ones. */
    private static final ToIntFunction<String> FONT = ViewscreenStripTest::vanillaWidth;

    /** A font half again as wide, so every line has to shorten and some have to be cut. */
    private static final ToIntFunction<String> WIDE = text -> vanillaWidth(text) * 3 / 2 + text.length();

    @Test
    @DisplayName("no header line ever reaches the badge, for every view, zoom, track, crew state, read-out and"
            + " overlay layout")
    void neverReachesTheBadge() {
        int checked = 0;
        for (ViewscreenImage.Layout layout : ViewscreenImage.Layout.values()) {
            checked += neverReachesTheBadge(layout.width());
        }
        assertEquals(STRIP_WIDTH, ViewscreenImage.Layout.SMALL.width(), "Issue #215's strip is the small layout's");
        assertTrue(checked > 3_000, "checked " + checked);
    }

    /**
     * ADR-0083: a larger panel's overlay is laid out wider, and every layout's strip keeps its lines short of
     * its badge; a wider strip lets a line keep more of its fields, never fewer.
     */
    @Test
    @DisplayName("a wider layout's strip keeps at least as much of every header line")
    void aWiderLayoutKeepsMore() {
        for (TargetStatus status : statuses()) {
            int badgeWidth = FONT.applyAsInt(resolve(ViewerHeader.tactical(status.source())));
            int previousForm = Integer.MAX_VALUE;
            for (ViewscreenImage.Layout layout : ViewscreenImage.Layout.values()) {
                ViewscreenStrip.Line line = ViewscreenStrip.fit(resolveAll(status.compactForms()),
                        ViewscreenStrip.room(layout.width(), badgeWidth), FONT);
                assertTrue(line.form() <= previousForm, layout + ": " + line);
                previousForm = line.form();
            }
        }
    }

    private static int neverReachesTheBadge(int stripWidth) {
        int checked = 0;
        for (ToIntFunction<String> font : List.of(FONT, WIDE)) {
            for (TargetStatus status : statuses()) {
                String badge = resolve(ViewerHeader.tactical(status.source()));
                int badgeWidth = font.applyAsInt(badge);
                int badgeX = ViewscreenStrip.badgeX(stripWidth, badgeWidth);
                int room = ViewscreenStrip.room(stripWidth, badgeWidth);
                assertEquals(stripWidth - ViewscreenStrip.MARGIN, badgeX + badgeWidth, "the badge is right-aligned");
                ViewscreenStrip.Line readout = ViewscreenStrip.fit(resolveAll(status.compactForms()), room, font);
                assertClear(readout, badgeX, font, status.compact().key());
                for (ViewerView view : ViewerView.values()) {
                    for (int zoom = 1; zoom <= 8; zoom *= 2) {
                        for (ViewerHeader.Track track : ViewerHeader.Track.values()) {
                            ViewscreenStrip.Line camera = ViewscreenStrip.fit(
                                    resolveAll(ViewerHeader.leftForms(view, zoom, track)), room, font);
                            assertClear(camera, badgeX, font, stripWidth + ": " + view + " " + zoom + "x " + track);
                            checked++;
                        }
                    }
                }
            }
        }
        return checked;
    }

    @Test
    @DisplayName("the live frame's read-out keeps the target, its relation and its lock, and drops trailing fields")
    void theLiveReadoutDropsTrailingFields() {
        // Frame 14's picture: a designated, locked contact about 100 m off.
        TargetStatus status = statusOf(report().with(hostileAt(1, 0, 0, -100)).lock(1, LockState.LOCKED, 1000)
                .select(1).build());
        List<String> forms = resolveAll(status.compactForms());
        assertEquals(4, forms.size());
        assertEquals(resolve(status.compact()), forms.get(0), "the fullest form is the read-out as it always was");
        int room = ViewscreenStrip.room(STRIP_WIDTH, FONT.applyAsInt(resolve(ViewerHeader.tactical(status.source()))));
        ViewscreenStrip.Line line = ViewscreenStrip.fit(forms, room, FONT);
        assertTrue(FONT.applyAsInt(forms.get(0)) > room, "the whole line does not fit left of the badge: "
                + forms.get(0) + " " + FONT.applyAsInt(forms.get(0)) + " > " + room);
        assertFalse(line.shortened(), "a sparser form fits whole: " + line);
        assertTrue(line.form() > 0);
        assertTrue(line.text().startsWith("> 1 HOS"), line.text());
        assertTrue(line.text().contains("locked"), "the lock is never the field dropped: " + line.text());
        for (int form = 0; form < forms.size(); form++) {
            assertTrue(forms.get(form).startsWith("> 1 HOS · locked"), "every form keeps the target, its relation"
                    + " and its lock: " + forms.get(form));
            if (form > 0) {
                assertTrue(FONT.applyAsInt(forms.get(form).strip()) < FONT.applyAsInt(forms.get(form - 1).strip()),
                        "each form is shorter than the one before: " + forms);
            }
        }
    }

    @Test
    @DisplayName("a line whose sparsest form does not fit is cut short with an ellipsis that fits, never run on")
    void cutShortWithAnEllipsis() {
        ViewscreenStrip.Line cut = ViewscreenStrip.fit(List.of("VENTRAL CAM 8x TRACK: nothing designated at all"),
                60, FONT);
        assertTrue(cut.shortened());
        assertTrue(cut.text().endsWith(ViewscreenStrip.ELLIPSIS), cut.text());
        assertTrue(cut.width() <= 60, cut.toString());
        assertEquals(FONT.applyAsInt(cut.text()), cut.width());
        assertTrue(cut.text().length() > 1, "as much as fits is kept: " + cut.text());

        ViewscreenStrip.Line none = ViewscreenStrip.fit(List.of("FWD CAM"), 2, FONT);
        assertEquals("", none.text(), "no room even for the ellipsis draws nothing");
        assertEquals(0, ViewscreenStrip.room(20, 40), "a badge wider than the strip leaves no room, not negative");

        ViewscreenStrip.Line first = ViewscreenStrip.fit(List.of("FWD CAM  ", "FWD"), 200, FONT);
        assertEquals(new ViewscreenStrip.Line("FWD CAM", FONT.applyAsInt("FWD CAM"), 0, false), first,
                "the fullest form that fits is taken, trimmed");
    }

    private static void assertClear(ViewscreenStrip.Line line, int badgeX, ToIntFunction<String> font, String what) {
        assertEquals(font.applyAsInt(line.text()), line.width(), what);
        int right = ViewscreenStrip.MARGIN + line.width();
        assertTrue(right <= badgeX - ViewscreenStrip.BADGE_GAP, what + ": '" + line.text() + "' ends at " + right
                + ", the badge starts at " + badgeX);
    }

    /** Read-outs the strip is drawn with: no picture, nobody at Tactical, no target, and targets near and far. */
    private static List<TargetStatus> statuses() {
        List<TargetStatus> statuses = new ArrayList<>();
        statuses.add(TargetStatus.NO_PICTURE);
        statuses.add(TargetStatus.UNMANNED);
        statuses.add(statusOf(report().with(hostileAt(2, 40, 0, -800)).build()));
        for (double range : new double[] {90, 1_234, 98_765}) {
            for (LockState lock : List.of(LockState.ACQUIRING, LockState.LOCKED, LockState.DEGRADED)) {
                ScienceProjection report = report()
                        .with(hostileAt(123_456, 30, 5, -range), hostileAt(7, -30, 0, -range))
                        .lock(123_456, lock, 450).lock(7, LockState.LOCKED, 1000)
                        .select(123_456).build();
                statuses.add(statusOf(report));
            }
        }
        return statuses;
    }

    private static TargetStatus statusOf(ScienceProjection report) {
        List<Readout> readouts = new ArrayList<>();
        for (var row : ScienceHudPresentation.lockRowsOf(report)) {
            readouts.add(LockIndicatorPresentation.readoutOf(row, Optional.empty()));
        }
        return TargetStatus.of(Optional.of(report), readouts,
                Optional.of(new TargetStatus.Viewpoint(0, 0, 0, true, 0, 0, 0)), 0);
    }

    private static List<String> resolveAll(List<ConsoleText> forms) {
        List<String> texts = new ArrayList<>();
        for (ConsoleText form : forms) {
            texts.add(resolve(form));
        }
        return texts;
    }

    /** A translation as the client resolves it: the English format with each argument resolved in turn. */
    private static String resolve(ConsoleText text) {
        String format = LANG.get(text.key());
        assertTrue(format != null, "no English string for " + text.key());
        StringBuilder out = new StringBuilder();
        int argument = 0;
        for (int index = 0; index < format.length(); index++) {
            char c = format.charAt(index);
            if (c == '%' && index + 1 < format.length()) {
                char next = format.charAt(++index);
                if (next == '%') {
                    out.append('%');
                } else if (next == 's') {
                    Object value = text.args().get(argument++);
                    out.append(value instanceof ConsoleText nested ? resolve(nested) : String.valueOf(value));
                } else {
                    out.append(c).append(next);
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static int vanillaWidth(String text) {
        int width = 0;
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            width += switch (c) {
                case ' ' -> 4;
                case 'i', '.', ',', ':', ';', '!', '\'', '|' -> 2;
                case 'l', '`' -> 3;
                case 'I', 't', '[', ']', '(', ')', '*' -> 4;
                case 'f', 'k', '<', '>', '{', '}', '"' -> 5;
                default -> 6;
            };
        }
        return width;
    }

    private static Map<String, String> lang() {
        try (InputStream in = ViewscreenStripTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json");
                Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
            Map<String, String> entries = new HashMap<>();
            for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
                entries.put(entry.getKey(), entry.getValue().getAsString());
            }
            return entries;
        } catch (IOException | NullPointerException failed) {
            throw new IllegalStateException("en_us.json is not on the test classpath", failed);
        }
    }
}
