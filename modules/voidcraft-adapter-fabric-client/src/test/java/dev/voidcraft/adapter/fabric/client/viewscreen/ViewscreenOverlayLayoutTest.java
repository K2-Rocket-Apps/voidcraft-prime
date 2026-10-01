package dev.voidcraft.adapter.fabric.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.client.hud.TacticalOverlayPanel;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.OverlayFixtures;
import dev.voidcraft.client.hud.OverlayFrame;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.lock.LockCueSink;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.client.viewscreen.ViewscreenImage;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.lock.LockState;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.LiteralContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0083: the lock-on overlay drawn into a viewscreen's picture is laid out in the picture's own
 * logical view — 256×144, 320×180 or 384×216 by the panel's height — and in every one of them its words
 * stay inside the picture and below the header strip, with the vanilla font's widths.
 */
class ViewscreenOverlayLayoutTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();
    private static final JsonObject LANG = lang();
    private static final int LINE = 9;

    /** One word drawn, where, and how wide in the vanilla font. */
    private record Drawn(String text, List<String> keys, int x, int y, int width) {
    }

    /** Every word the overlay drew. */
    private static final class Recorder implements TacticalOverlayPanel.Surface {

        final List<Drawn> texts = new ArrayList<>();

        @Override
        public void fill(int left, int top, int right, int bottom, int argb) {
        }

        @Override
        public void text(Component text, int x, int y, int argb) {
            String resolved = resolve(text);
            texts.add(new Drawn(resolved, keysOf(text), x, y, vanillaWidth(resolved)));
        }

        @Override
        public void lockRing(int centreX, int centreY, int radius, LockTracker.Track track, long tick,
                AccessibilityConfig config) {
        }

        @Override
        public int width(Component text) {
            return vanillaWidth(resolve(text));
        }

        @Override
        public Component clip(Component text, int maxWidth) {
            String resolved = resolve(text);
            if (vanillaWidth(resolved) <= maxWidth) {
                return text;
            }
            StringBuilder cut = new StringBuilder();
            for (char c : resolved.toCharArray()) {
                if (vanillaWidth(cut.toString() + c + "…") > maxWidth) {
                    break;
                }
                cut.append(c);
            }
            return Component.literal(cut + "…");
        }
    }

    @Test
    @DisplayName("in every layout, the compact overlay's words stay inside the picture and below the header")
    void everyLayoutKeepsItsWordsInThePicture() {
        int drawn = 0;
        for (ViewscreenImage.Layout layout : ViewscreenImage.Layout.values()) {
            for (ScienceProjection report : reports()) {
                Recorder recorder = draw(layout, report);
                for (Drawn text : recorder.texts) {
                    String what = layout + " '" + text.text() + "' at " + text.x() + "," + text.y();
                    assertTrue(text.x() >= 0 && text.x() + text.width() <= layout.width(), what + " is inside across");
                    assertTrue(text.y() >= 0 && text.y() + LINE <= layout.height(), what + " is inside up and down");
                    if (text.keys().contains(OverlayKeys.TAG)) {
                        assertTrue(text.y() >= ViewscreenTacticalOverlay.STRIP, what + " is below the header");
                    }
                    drawn++;
                }
            }
        }
        assertTrue(drawn > 30, "words audited: " + drawn);
    }

    @Test
    @DisplayName("no two tags lie over each other in any layout")
    void tagsDoNotOverlap() {
        for (ViewscreenImage.Layout layout : ViewscreenImage.Layout.values()) {
            for (ScienceProjection report : reports()) {
                List<Drawn> tags = draw(layout, report).texts.stream()
                        .filter(text -> text.keys().contains(OverlayKeys.TAG)).toList();
                for (int first = 0; first < tags.size(); first++) {
                    for (int second = first + 1; second < tags.size(); second++) {
                        Drawn a = tags.get(first);
                        Drawn b = tags.get(second);
                        boolean overlap = a.x() < b.x() + b.width() && b.x() < a.x() + a.width()
                                && a.y() < b.y() + LINE && b.y() < a.y() + LINE;
                        assertFalse(overlap, layout + ": '" + a.text() + "' and '" + b.text() + "' overlap");
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("a larger layout gives the same scene more room: its words take a smaller share of the picture")
    void aLargerLayoutGivesMoreRoom() {
        ScienceProjection report = OverlayFixtures.report()
                .with(OverlayFixtures.hostileAt(1, 30, 5, -400), OverlayFixtures.hostileAt(2, -60, -8, -900))
                .lock(1, LockState.LOCKED, 1000).select(1).build();
        double previous = Double.MAX_VALUE;
        for (ViewscreenImage.Layout layout : ViewscreenImage.Layout.values()) {
            Recorder recorder = draw(layout, report);
            assertFalse(recorder.texts.isEmpty(), layout + " draws the target's words");
            double widest = recorder.texts.stream().mapToInt(Drawn::width).max().orElseThrow()
                    / (double) layout.width();
            assertTrue(widest <= previous + 1e-9, layout + ": the widest word is " + widest + " of the picture");
            previous = widest;
        }
        assertEquals(ViewscreenImage.Layout.SMALL.width(), ViewscreenTacticalOverlay.WIDTH);
        assertEquals(ViewscreenImage.Layout.SMALL.height(), ViewscreenTacticalOverlay.HEIGHT);
    }

    private static List<ScienceProjection> reports() {
        List<ScienceProjection> reports = new ArrayList<>();
        reports.add(OverlayFixtures.report().build());
        reports.add(OverlayFixtures.report().with(OverlayFixtures.hostileAt(1, 0, 0, -600)).select(1).build());
        reports.add(OverlayFixtures.report()
                .with(OverlayFixtures.hostileAt(1, 20, 4, -300), OverlayFixtures.hostileAt(2, 24, 4, -310),
                        OverlayFixtures.hostileAt(3, -80, -10, -2_000), OverlayFixtures.hostileAt(4, 0, 30, -150))
                .lock(1, LockState.ACQUIRING, 450).lock(2, LockState.LOCKED, 1000).select(1).build());
        // Off to the side and behind: edge chevrons carry the words.
        reports.add(OverlayFixtures.report()
                .with(OverlayFixtures.hostileAt(5, 900, 0, -100), OverlayFixtures.hostileAt(6, 0, 0, 500))
                .lock(5, LockState.LOCKED, 1000).select(5).build());
        return reports;
    }

    private static Recorder draw(ViewscreenImage.Layout layout, ScienceProjection report) {
        ViewPose pose = ViewPose.looking(0, 0, 0, 0, 0, -1, 0, 1, 0, OverlayFixtures.FOV, layout.width(),
                layout.height()).withObserverVelocity(0, 0, 0);
        OverlayContacts contacts = OverlayContacts.of(report);
        OverlayFrame frame = new OverlayFrame();
        TacticalOverlay.compute(pose, contacts, DEFAULTS, 300.0, 0L, 0, TacticalOverlay.LineOfSight.CLEAR, frame);
        Recorder recorder = new Recorder();
        TacticalOverlayPanel.Prepared prepared = TacticalOverlayPanel.prepare(null, contacts, DEFAULTS, recorder);
        LockTracker locks = new LockTracker(LockCueSink.NONE);
        locks.accept(ScienceHudPresentation.lockRowsOf(report), 0L);
        for (long tick = 1; tick < 200; tick++) {
            locks.advance(tick, DEFAULTS);
        }
        TacticalOverlayPanel.renderCompact(recorder, 0, 0, layout.width(), layout.height(), frame, prepared, locks,
                0L, DEFAULTS, ViewscreenTacticalOverlay.STRIP);
        return recorder;
    }

    /** The vanilla font's advances, near enough: six a glyph, four a space, two or three for the thin ones. */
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

    private static JsonObject lang() {
        try (InputStream stream = ViewscreenOverlayLayoutTest.class.getResourceAsStream(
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
